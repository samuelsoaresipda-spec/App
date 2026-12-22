package app.gimbaltrack

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

class CalResult(
    val ok: Boolean, val msg: String = "",
    val swap: Boolean = false, val invPan: Boolean = false, val invTilt: Boolean = false,
    val kPan: Float = 0f, val kTilt: Float = 0f, val latencyMs: Int = 100
)

/**
 * Calibração automática: manda pequenos pulsos em cada valor do pacote (A e B) e mede, por
 * correlação de fase entre quadros, como a imagem desliza. Com isso descobre sozinho:
 * qual valor é pan e qual é tilt, o sentido (inverter ou não), o ganho (quanto a imagem
 * anda por unidade de comando) e a latência comando -> imagem.
 */
class Calibrator {
    companion object {
        const val U = 120
        const val SZ = 160
        const val T_SETTLE = 0.4
        const val T_PLUS = 1.1
        const val T_MINUS = 1.8
        const val T_END = 2.2
        const val T_MEAS = 0.6
    }

    @Volatile var active = false
        private set
    @Volatile private var t0 = 0L
    @Volatile private var step = 0
    private var prev: Mat? = null
    private val win = Mat()
    private var sign = 1
    private val vel = Array(2) { DoubleArray(2) }
    private val lat = doubleArrayOf(-1.0, -1.0)
    private val good = IntArray(2)
    private val total = IntArray(2)
    private var accX = 0.0
    private var accY = 0.0
    private var accT = 0.0
    private var cumX = 0.0
    private var cumY = 0.0
    private var lastT = 0L

    private fun resetStep() {
        accX = 0.0; accY = 0.0; accT = 0.0; cumX = 0.0; cumY = 0.0; lastT = 0L
        good[step] = 0; total[step] = 0
        prev?.release()
        prev = null
    }

    /** Descobre a convenção de sinal do phaseCorrelate com uma imagem sintética deslocada +6 px em x. */
    private fun detectSign(): Int {
        val a = Mat(SZ, SZ, CvType.CV_32F)
        Core.randu(a, 0.0, 1.0)
        Imgproc.GaussianBlur(a, a, Size(5.0, 5.0), 0.0)
        val m = Mat(2, 3, CvType.CV_64F)
        m.put(0, 0, 1.0, 0.0, 6.0, 0.0, 1.0, 0.0)
        val b = Mat()
        Imgproc.warpAffine(a, b, m, a.size())
        val p = Imgproc.phaseCorrelate(a, b, win)
        a.release(); b.release(); m.release()
        return if (p.x > 0) 1 else -1
    }

    fun begin(now: Long) {
        Imgproc.createHanningWindow(win, Size(SZ.toDouble(), SZ.toDouble()), CvType.CV_32F)
        sign = detectSign()
        lat[0] = -1.0; lat[1] = -1.0
        step = 0
        t0 = now
        resetStep()
        active = true
    }

    fun cancel() {
        active = false
        prev?.release()
        prev = null
    }

    /** Comando bruto (A, B) a enviar agora. */
    fun cmds(now: Long): IntArray {
        if (!active) return intArrayOf(0, 0)
        val tt = (now - t0) / 1e9
        val u = when {
            tt < T_SETTLE -> 0
            tt < T_PLUS -> U
            tt < T_MINUS -> -U
            else -> 0
        }
        return if (step == 0) intArrayOf(u, 0) else intArrayOf(0, u)
    }

    /** Recebe um quadro (SZxSZ, CV_32F). Assume a posse da Mat. Retorna resultado ao terminar. */
    fun onFrame(f: Mat, now: Long): CalResult? {
        if (!active) { f.release(); return null }
        val tt = (now - t0) / 1e9
        val p0 = prev
        if (p0 != null) {
            val resp = DoubleArray(1)
            val pt = Imgproc.phaseCorrelate(p0, f, win, resp)
            total[step]++
            if (resp[0] > 0.04) {
                good[step]++
                val sx = sign * pt.x / SZ * 0.8
                val sy = sign * pt.y / SZ * 0.4
                if (tt >= T_SETTLE) {
                    cumX += sx; cumY += sy
                    if (lat[step] < 0 && hypot(cumX, cumY) > 0.004) lat[step] = tt - T_SETTLE
                }
                if (tt >= T_MEAS && tt <= T_PLUS) {
                    accX += sx; accY += sy
                    accT += (now - lastT) / 1e9
                }
            }
        }
        prev?.release()
        prev = f
        lastT = now
        if (tt < T_END) return null

        if (total[step] < 20 || good[step] < total[step] * 0.5) {
            cancel()
            return CalResult(false, "cena sem detalhes — aponte para algo com textura")
        }
        if (accT < 0.15) { cancel(); return CalResult(false, "poucos quadros válidos") }
        vel[step][0] = accX / accT
        vel[step][1] = accY / accT
        if (step == 0) {
            step = 1
            t0 = now
            resetStep()
            return null
        }
        cancel()
        val a = vel[0]
        val b = vel[1]
        val domA = max(abs(a[0]), abs(a[1]))
        val domB = max(abs(b[0]), abs(b[1]))
        if (domA < 0.008 || domB < 0.008) return CalResult(false, "o gimbal quase não se moveu — confira a conexão")
        val aH = abs(a[0]) > abs(a[1])
        val bH = abs(b[0]) > abs(b[1])
        if (aH == bH) return CalResult(false, "não distingui pan de tilt — tente de novo")
        val sxPan = if (aH) a[0] else b[0]
        val syTilt = if (aH) b[1] else a[1]
        val l = lat.filter { it >= 0 }
        val latMs = if (l.isEmpty()) 100 else (l.average() * 1000 * 0.6).toInt().coerceIn(30, 250)
        return CalResult(
            true, "", !aH, sxPan > 0, syTilt < 0,
            (abs(sxPan) / U).toFloat(), (abs(syTilt) / U).toFloat(), latMs
        )
    }
}
