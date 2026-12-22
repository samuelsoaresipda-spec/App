package app.gimbaltrack

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Lei de controle (v1.2, mais calma e com autoproteção):
 *  - zona morta com HISTERESE: só começa a mexer se o erro passar de ~1,6x a zona e só para dentro de 0,8x;
 *  - ganho calibrado limitado pelo atraso medido (loop lento o bastante para não oscilar);
 *  - rampa de aceleração + filtro; dados velhos (>250 ms) ou alvo perdido => para;
 *  - GUARDA: se o erro cresce enquanto o gimbal "corrige", inverte o sentido do eixo sozinho;
 *    se detecta vai-e-volta (oscilação), reduz sensibilidade e velocidade automaticamente.
 */
class Controller(private val s: Prefs) {
    private val integ = FloatArray(2)
    private val flt = FloatArray(2)
    private val out = FloatArray(2)
    private val engaged = BooleanArray(2)
    private val winT = FloatArray(2)
    private val winE0 = FloatArray(2)
    private val winCmd = FloatArray(2)
    private val winN = IntArray(2)
    private val bad = IntArray(2)
    private val lastSign = IntArray(2)
    private val cross = IntArray(2)
    private val oscT = FloatArray(2)
    private var lastFlip = 0L
    var onEvent: ((String) -> Unit)? = null

    @Synchronized
    fun reset() {
        integ.fill(0f); flt.fill(0f); out.fill(0f)
        engaged.fill(false)
        winN.fill(0); winT.fill(0f); winCmd.fill(0f); bad.fill(0); cross.fill(0); oscT.fill(0f); lastSign.fill(0)
    }

    private fun law(ax: Int, e: Float, v: Float, dt: Float, maxU: Float): Float {
        val dz = s.deadzone / 1000f
        val a0 = abs(e)
        if (engaged[ax]) { if (a0 < dz * 0.8f) engaged[ax] = false } else { if (a0 > dz * 1.6f) engaged[ax] = true }
        if (!engaged[ax]) {
            integ[ax] *= 0.8f
            return 0f
        }
        val el = e + (s.lead / 1000f) * v
        val a = abs(el)
        val z = dz * 0.8f
        val shaped = if (a <= z) 0f else sign(el) * ((a - z) / (1f - z)).pow(1.25f)
        if (abs(out[ax]) < maxU * 0.9f) integ[ax] = (integ[ax] + shaped * 0.2f * dt).coerceIn(-0.2f, 0.2f)
        val k = if (ax == 0) s.kPan else s.kTilt
        return if (k > 1e-6f) {
            // calibrado: constante de tempo nunca menor que ~4x a latência medida (evita oscilar)
            val tau = max(0.35f * 100f / s.sens.coerceAtLeast(20), 0.15f + 4f * s.lead / 1000f)
            ((shaped * 0.5f) / (tau * k) + integ[ax] * maxU).coerceIn(-maxU, maxU)
        } else {
            ((s.sens / 100f * shaped * 0.6f + integ[ax]) * maxU).coerceIn(-maxU, maxU)
        }
    }

    private fun flipAxis(ax: Int, now: Long) {
        lastFlip = now
        if (ax == 0) s.invPan = !s.invPan else s.invTilt = !s.invTilt
        integ.fill(0f); flt.fill(0f); out.fill(0f)
        onEvent?.invoke("Sentido do ${if (ax == 0) "pan" else "tilt"} estava errado: invertido automaticamente")
    }

    private fun monitor(ax: Int, e: Float, maxU: Float, dt: Float, now: Long) {
        val frac = abs(out[ax]) / max(1f, maxU)
        if (winN[ax] == 0) winE0[ax] = abs(e)
        winN[ax]++; winT[ax] += dt; winCmd[ax] += frac
        val sg = if (out[ax] > 8f) 1 else if (out[ax] < -8f) -1 else 0
        if (sg != 0) {
            if (lastSign[ax] != 0 && sg != lastSign[ax]) cross[ax]++
            lastSign[ax] = sg
        }
        oscT[ax] += dt
        if (oscT[ax] >= 2.5f) {
            if (cross[ax] >= 6) {
                s.sens = (s.sens * 0.75f).toInt().coerceAtLeast(30)
                s.maxSpeed = (s.maxSpeed * 0.85f).toInt().coerceAtLeast(10)
                onEvent?.invoke("Oscilação detectada: reduzi sensibilidade (${s.sens}%) e velocidade (${s.maxSpeed}%)")
            }
            cross[ax] = 0
            oscT[ax] = 0f
        }
        if (winT[ax] < 1.0f) return
        val mean = winCmd[ax] / winN[ax]
        val e1 = abs(e)
        val diverging = mean > 0.25f && mean < 0.8f && e1 > winE0[ax] + 0.10f && e1 > 0.25f
        if (diverging) bad[ax]++ else if (e1 < winE0[ax]) bad[ax] = 0
        winN[ax] = 0; winT[ax] = 0f; winCmd[ax] = 0f
        if (bad[ax] >= 2 && now - lastFlip > 6_000_000_000L) {
            bad[ax] = 0
            flipAxis(ax, now)
        }
    }

    /** Retorna (pan, tilt) lógicos em -510..510. */
    @Synchronized
    fun step(o: Obs?, nowNs: Long, dt: Float): IntArray {
        val maxU = 510f * s.maxSpeed / 100f
        val t = FloatArray(2)
        val stale = o != null && (nowNs - o.tNs) > 250_000_000L
        val tracking = o != null && o.state == TState.TRACKING && !stale
        val coasting = o != null && o.state == TState.COASTING && !stale
        if (tracking && o != null) {
            val age = ((nowNs - o.tNs) / 1e9f).coerceIn(0f, 0.15f)
            val ex = ((o.cx + o.vx * age) - s.frameX / 100f) * 2f
            val ey = ((o.cy + o.vy * age) - s.frameY / 100f) * 2f
            t[0] = law(0, ex, o.vx * 2f, dt, maxU)
            t[1] = -law(1, ey, o.vy * 2f, dt, maxU)
            monitor(0, ex, maxU, dt, nowNs)
            monitor(1, ey, maxU, dt, nowNs)
        } else if (coasting) {
            t[0] = out[0] * 0.8f
            t[1] = out[1] * 0.8f
        } else {
            integ.fill(0f)
            engaged.fill(false)
            winN.fill(0); winT.fill(0f); winCmd.fill(0f); bad.fill(0)
            flt[0] *= 0.6f
            flt[1] *= 0.6f
        }
        val tau = 0.04f + s.smooth / 100f * 0.30f
        val alpha = dt / (tau + dt)
        val acc = 3000f - s.smooth * 22f
        for (i in 0..1) {
            flt[i] += alpha * (t[i] - flt[i])
            val shrinking = abs(flt[i]) < abs(out[i])
            val step = acc * dt * (if (shrinking) 2f else 1f)
            out[i] += (flt[i] - out[i]).coerceIn(-step, step)
            if (t[i] == 0f && abs(out[i]) < 4f) { out[i] = 0f; flt[i] = 0f }
        }
        return intArrayOf(
            out[0].roundToInt().coerceIn(-510, 510),
            out[1].roundToInt().coerceIn(-510, 510)
        )
    }
}
