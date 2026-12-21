package app.gimbaltrack

import android.content.Context
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfInt
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.video.TrackerNano
import org.opencv.video.TrackerNano_Params
import org.opencv.video.TrackerVit
import org.opencv.video.TrackerVit_Params
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class TState { IDLE, TRACKING, COASTING, SEARCHING }

/** Caixa observada, normalizada ao tamanho do quadro capturado. */
data class TrackBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Estimativa do alvo; posições normalizadas 0..1, velocidades em quadro/segundo. */
data class Obs(
    val state: TState, val cx: Float, val cy: Float, val vx: Float, val vy: Float,
    val score: Float, val tNs: Long, val msg: String, val box: TrackBox? = null, val receivedNs: Long = tNs
)

/**
 * Rastreador com proteção contra "rastreio fantasma":
 *  - ViTTrack/NanoTrack (OpenCV) dá a caixa e a confiança;
 *  - cada quadro só é aceito se passar em 5 testes: confiança, visibilidade, tamanho,
 *    salto de posição e aparência (histograma de cor comparado com o alvo de referência);
 *  - quadro ruim => COASTING (segura um instante) => SEARCHING (gimbal PARADO);
 *  - na busca, o alvo só volta se casar por template + cor, 3 vezes seguidas no mesmo lugar.
 */
class TargetTracker(private val ctx: Context, private val prefs: Prefs) {
    private companion object {
        const val COAST_FRAMES = 6
        const val SEARCH_TIMEOUT_S = 25f
    }

    private var vit: TrackerVit? = null
    private var nano: TrackerNano? = null
    private var usingNano = false

    var state = TState.IDLE
        private set
    private var refHist: Mat? = null
    private var recentHist: Mat? = null
    private var refTmpl: Mat? = null
    private var recentTmpl: Mat? = null
    private var cx = 0.5f
    private var cy = 0.5f
    private var vx = 0f
    private var vy = 0f
    private var lastT = 0L
    private var bad = 0
    private var areaEma = 0f
    private var searchStart = 0L
    private val confirm = Confirmation()
    private var lastGood = 0L
    private var lastScan = 0L
    private var mx = .5f
    private var my = .5f
    private var frameNo = 0
    private var score = 0f
    private var lastDist = 0.0
    private var msg = ""
    private var lastBox: TrackBox? = null


    private fun clampRect(r: Rect, w: Int, h: Int): Rect {
        val x = max(0, r.x)
        val y = max(0, r.y)
        val x2 = min(w, r.x + r.width)
        val y2 = min(h, r.y + r.height)
        return Rect(x, y, max(0, x2 - x), max(0, y2 - y))
    }

    private fun assetFile(name: String): String {
        val f = File(ctx.filesDir, name.replace('/', '_'))
        if (!f.exists() || f.length() == 0L) {
            ctx.assets.open(name).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        }
        return f.absolutePath
    }

    private fun ensure() {
        val wantNano = prefs.tracker == 1
        if (wantNano) {
            if (nano == null) {
                val p = TrackerNano_Params()
                p.set_backbone(assetFile("nanotrack/backbone.onnx"))
                p.set_neckhead(assetFile("nanotrack/head.onnx"))
                nano = TrackerNano.create(p)
            }
        } else if (vit == null) {
            val p = TrackerVit_Params()
            p.set_net(assetFile("vittrack/object_tracking_vittrack_2023sep.onnx"))
            vit = TrackerVit.create(p)
        }
        usingNano = wantNano
    }

    private fun trkInit(img: Mat, r: Rect) { if (usingNano) nano!!.init(img, r) else vit!!.init(img, r) }
    private fun trkUpdate(img: Mat, r: Rect): Boolean = if (usingNano) nano!!.update(img, r) else vit!!.update(img, r)
    private fun trkScore(): Float = if (usingNano) nano!!.getTrackingScore() else vit!!.getTrackingScore()

    private var patternRef: Mat? = null

    private fun pattern(roi: Mat): Mat? {
        val gray = Mat()
        val small = Mat()
        val mean = org.opencv.core.MatOfDouble()
        val deviation = org.opencv.core.MatOfDouble()
        try {
            Imgproc.cvtColor(roi, gray, Imgproc.COLOR_BGR2GRAY)
            Imgproc.resize(gray, small, Size(24.0, 24.0), 0.0, 0.0, Imgproc.INTER_AREA)
            Core.meanStdDev(small, mean, deviation)
            if (deviation.toArray()[0] < 8.0) {
                small.release()
                return null
            }
            return small
        } finally {
            gray.release(); mean.release(); deviation.release()
        }
    }

    private fun sameTexture(roi: Mat): Boolean {
        val ref = patternRef ?: return false
        val current = pattern(roi) ?: return false
        val result = Mat()
        return try {
            Imgproc.matchTemplate(current, ref, result, Imgproc.TM_CCOEFF_NORMED)
            result.get(0, 0)[0] >= 0.45
        } finally {
            current.release()
            result.release()
        }
    }

    private var referenceLight = 0.0
    private var adaptLight = false

    private fun inner(bgr: Mat, r: Rect): Mat? {
        val mx = (r.width * 0.2).toInt()
        val my = (r.height * 0.2).toInt()
        val c = clampRect(Rect(r.x + mx, r.y + my, r.width - 2 * mx, r.height - 2 * my), bgr.cols(), bgr.rows())
        if (c.width < 4 || c.height < 4) return null
        return Mat(bgr, c)
    }

    private fun light(roi: Mat): Double {
        val channels = Core.mean(roi).`val`
        return (channels[0] + channels[1] + channels[2]) / 3.0
    }

    private fun histogram(roi: Mat): Mat {
        val h = Mat()
        val channels = MatOfInt(0, 1, 2)
        val bins = MatOfInt(8, 8, 8)
        val bounds = MatOfFloat(0f, 256f, 0f, 256f, 0f, 256f)
        val mask = Mat()
        try {
            Imgproc.calcHist(listOf(roi), channels, mask, h, bins, bounds)
            Core.normalize(h, h, 1.0, 0.0, Core.NORM_L1)
            return h
        } finally {
            channels.release(); bins.release(); bounds.release(); mask.release()
        }
    }

    private fun hist(bgr: Mat, r: Rect): Mat? {
        val roi = inner(bgr, r) ?: return null
        return try { histogram(roi) } finally { roi.release() }
    }

    // Only retry a rejected color match during continuous tracking. No reference
    // updates from this fallback, and never relax the global search criteria.
    private fun brightnessMatch(bgr: Mat, r: Rect, limit: Double): Boolean {
        val roi = inner(bgr, r) ?: return false
        val adjusted = Mat()
        try {
            val gain = referenceLight / max(1.0, light(roi))
            if (gain <= 0.50 || gain >= 2.30 || abs(gain - 1.0) <= 0.10) return false
            if (!sameTexture(roi)) return false
            Core.convertScaleAbs(roi, adjusted, gain, 0.0)
            val h = histogram(adjusted)
            return try { cmp(h, refHist) <= limit * 0.92 } finally { h.release() }
        } finally {
            adjusted.release(); roi.release()
        }
    }

    private fun cmp(a: Mat?, b: Mat?): Double =
        if (a == null || b == null) 1.0 else Imgproc.compareHist(a, b, Imgproc.HISTCMP_BHATTACHARYYA)

    private fun appearance(h: Mat): Double = min(cmp(h, refHist), cmp(h, recentHist ?: refHist))

    private fun crop(bgr: Mat, r: Rect): Mat {
        val roi = Mat(bgr, clampRect(r, bgr.cols(), bgr.rows()))
        return try { roi.clone() } finally { roi.release() }
    }

    private fun rememberBox(r: Rect, w: Int, h: Int) {
        val c = clampRect(r, w, h)
        lastBox = if (c.width > 0 && c.height > 0)
            TrackBox(c.x.toFloat() / w, c.y.toFloat() / h,
                (c.x + c.width).toFloat() / w, (c.y + c.height).toFloat() / h)
        else null
    }

    fun snapshotNow(): Obs = Obs(state, cx, cy, vx, vy, score, System.nanoTime(), msg,
        if (state == TState.TRACKING || state == TState.COASTING) lastBox else null)

    fun reset() {
        state = TState.IDLE
        lastBox = null
        hasRecent = false
        msg = ""
        patternRef?.release(); patternRef = null
        refHist?.release(); refHist = null
        recentHist?.release(); recentHist = null
        refTmpl?.release(); refTmpl = null
        recentTmpl?.release(); recentTmpl = null
        vx = 0f; vy = 0f; bad = 0; areaEma = 0f; lastT = 0L; confirm.clear(); score = 0f; lastScan = 0L; frameNo = 0
    }

    fun start(bgr: Mat, r: Rect, now: Long): Boolean {
        reset()
        val c = clampRect(r, bgr.cols(), bgr.rows())
        if (c.width < 12 || c.height < 12) { msg = "Seleção muito pequena"; return false }
        try {
            ensure()
            trkInit(bgr, c)
        } catch (e: Exception) {
            msg = "Erro no rastreador: ${e.message}"
            return false
        }
        adaptLight = usingNano && prefs.adaptLight
        val ref = inner(bgr, c) ?: return false
        referenceLight = try {
            if (usingNano) patternRef = pattern(ref)
            light(ref)
        } finally { ref.release() }
        rememberBox(c, bgr.cols(), bgr.rows())
        refHist = hist(bgr, c)
        recentHist = hist(bgr, c)
        refTmpl = crop(bgr, c)
        recentTmpl = crop(bgr, c)
        cx = (c.x + c.width / 2f) / bgr.cols()
        cy = (c.y + c.height / 2f) / bgr.rows()
        vx = 0f; vy = 0f; bad = 0; lastT = now; lastGood = now; mx = cx; my = cy
        areaEma = c.width.toFloat() * c.height
        score = 1f
        state = TState.TRACKING
        msg = "Seguindo"
        return true
    }

    fun process(bgr: Mat, now: Long): Obs {
        frameNo++
        if (state == TState.IDLE) return snapshotNow()
        val w = bgr.cols()
        val h = bgr.rows()
        val dt = if (lastT == 0L) 0.033f else ((now - lastT) / 1e9f).coerceIn(0.005f, 0.25f)
        lastT = now
        try {
            if (state == TState.TRACKING || state == TState.COASTING) {
                val nb = Rect()
                val ok = try { trkUpdate(bgr, nb) } catch (e: Exception) { false }
                score = if (ok) trkScore() else 0f
                if (ok && judge(bgr, nb, w, h, dt)) {
                    accept(nb, bgr, w, h, dt)
                    lastGood = now
                    confirm.clear()
                    bad = 0
                    state = TState.TRACKING
                    msg = "Seguindo"
                } else {
                    bad++
                    if (bad == 1) {
                        searchStart = now
                        confirm.clear()
                    }
                    if (bad <= COAST_FRAMES && now - lastGood <= 320_000_000L) {
                        state = TState.COASTING
                        msg = "Conferindo"
                        if (usingNano) searchStep(bgr, now, w, h, true)
                    } else {
                        state = TState.SEARCHING
                        msg = "Procurando o alvo…"
                        searchStep(bgr, now, w, h)
                    }
                }
            } else {
                searchStep(bgr, now, w, h)
            }
        } catch (e: Exception) {
            if (state != TState.SEARCHING) searchStart = now
            confirm.clear()
            msg = "Erro: ${e.message}"
            state = TState.SEARCHING
        }
        return snapshotNow()
    }

    private fun judge(bgr: Mat, nb: Rect, w: Int, h: Int, dt: Float): Boolean {
        val rigor = prefs.rigor / 100f
        val minScore = 0.25f + 0.35f * rigor
        val histMax = 0.66 - 0.26 * rigor
        if (!score.isFinite() || score < minScore) return false
        val inter = clampRect(nb, w, h)
        val vis = (inter.width.toFloat() * inter.height) / max(1f, nb.width.toFloat() * nb.height)
        if (vis < 0.6f) return false
        val area = nb.width.toFloat() * nb.height
        if (areaEma > 0f && (area / areaEma < 0.4f || area / areaEma > 2.5f)) return false
        val ncx = (nb.x + nb.width / 2f) / w
        val ncy = (nb.y + nb.height / 2f) / h
        val jumpMax = min(0.5f, 0.25f + 0.03f * bad)
        if (hypot(ncx - (cx + vx * dt), ncy - (cy + vy * dt)) > jumpMax) return false
        val hh = hist(bgr, nb) ?: return false
        lastDist = appearance(hh)
        hh.release()
        if (lastDist <= histMax) {
            // A sudden change in the centre needs corroboration even at a high Nano score.
            if (usingNano && lastDist > histMax * .92 && patternRef != null) {
                val roi = inner(bgr, nb) ?: return false
                return try { sameTexture(roi) } finally { roi.release() }
            }
            return true
        }
        if (!adaptLight || score < 0.75f) return false
        val residual = hypot((ncx - cx - vx * dt) * w, (ncy - cy - vy * dt) * h)
        return residual <= 0.32f * min(nb.width, nb.height) && brightnessMatch(bgr, nb, histMax)
    }

    private fun accept(nb: Rect, bgr: Mat, w: Int, h: Int, dt: Float) {
        rememberBox(nb, w, h)
        val mcx = (nb.x + nb.width / 2f) / w
        val mcy = (nb.y + nb.height / 2f) / h
        if (bad > 0 || dt > .18f) {
            vx = 0f; vy = 0f; cx = mcx; cy = mcy
        } else {
            vx = Motion.velocity(vx, mcx - mx, dt, nb.width.toFloat() / w)
            vy = Motion.velocity(vy, mcy - my, dt, nb.height.toFloat() / h)
            cx += .80f * (mcx - cx)
            cy += .80f * (mcy - cy)
        }
        mx = mcx; my = mcy
        val area = nb.width.toFloat() * nb.height
        areaEma = if (areaEma == 0f) area else 0.9f * areaEma + 0.1f * area
        if (bad == 0 && score > 0.75f && lastDist < 0.28 && frameNo % 10 == 0) {
            recentHist?.release(); recentHist = hist(bgr, nb)
            recentTmpl?.release(); recentTmpl = crop(bgr, nb)
            hasRecent = true
        }
    }

    private class Cand(val rect: Rect, val score: Double)

    private fun findCandidate(bgr: Mat, region: Rect, local: Boolean): Cand? {
        val roi = Mat(bgr, region)
        val small = Mat()
        val t = Mat()
        val res = Mat()
        val half = .5
        val histMax = (0.66 - 0.26 * (prefs.rigor / 100f)) * .85
        val scales = if (local) doubleArrayOf(1.0) else doubleArrayOf(1.0, .8, 1.25)
        var best: Cand? = null
        try {
            Imgproc.resize(roi, small, Size(), half, half, Imgproc.INTER_AREA)
            for (tm in listOf(refTmpl, recentTmpl)) {
                if (tm == null || (tm === recentTmpl && !hasRecent)) continue
                // Each template has its own scale. Ignore the outer background for local recovery.
                val ratio = sqrt(max(areaEma, 1f).toDouble() / tm.total()).coerceIn(.4, 2.5)
                val dx = if (local) tm.cols() / 6 else 0
                val dy = if (local) tm.rows() / 6 else 0
                val core = tm.submat(dy, tm.rows()-dy, dx, tm.cols()-dx)
                try {
                    for (sc in scales) {
                        val scale = sc * ratio
                        if (core.cols()*scale < 16 || core.rows()*scale < 16) continue
                        Imgproc.resize(core, t, Size(), scale * half, scale * half, Imgproc.INTER_AREA)
                        if (t.cols() >= small.cols() || t.rows() >= small.rows()) continue
                        // Constant templates match every location with normalized correlation.
                        val texture = pattern(t) ?: continue
                        texture.release()
                        Imgproc.matchTemplate(small, t, res, Imgproc.TM_CCOEFF_NORMED)
                        val mm = Core.minMaxLoc(res)
                        val threshold = if (local) .75 else .68
                        if (!mm.maxVal.isFinite() || mm.maxVal < threshold || mm.maxVal <= (best?.score ?: 0.0)) continue
                        val r = Rect(region.x + (mm.maxLoc.x / half - dx*scale).toInt(),
                            region.y + (mm.maxLoc.y / half - dy*scale).toInt(),
                            (tm.cols()*scale).toInt(), (tm.rows()*scale).toInt())
                        if (r.x < 0 || r.y < 0 || r.x+r.width > bgr.cols() || r.y+r.height > bgr.rows()) continue
                        val h = hist(bgr, r) ?: continue
                        val valid = try { appearance(h) <= histMax && cmp(h, refHist) <= histMax * 1.15 }
                            finally { h.release() }
                        if (valid) best = Cand(r, mm.maxVal)
                    }
                } finally { core.release() }
            }
            return best
        } finally { roi.release(); small.release(); t.release(); res.release() }
    }

    private var hasRecent = false

    private fun searchStep(bgr: Mat, now: Long, w: Int, h: Int, local: Boolean = false) {
        if ((now - searchStart) / 1e9f > SEARCH_TIMEOUT_S) {
            reset()
            msg = "Alvo perdido — selecione de novo"
            return
        }
        if (!local && confirm.hits == 0 && now - lastScan < 100_000_000L) return
        lastScan = now
        val region = if (local) {
            val box = lastBox ?: return
            val px = (mx + Motion.offset(vx, (now-lastGood)/1e9f, 0)) * w
            val py = (my + Motion.offset(vy, (now-lastGood)/1e9f, 0)) * h
            val rx = max(40, ((box.right-box.left)*w*1.6f).toInt())
            val ry = max(40, ((box.bottom-box.top)*h*1.6f).toInt())
            clampRect(Rect(px.toInt()-rx, py.toInt()-ry, 2*rx, 2*ry), w, h)
        } else Rect(0,0,w,h)
        val c = findCandidate(bgr, region, local)
        if (c == null) { confirm.clear(); return }
        val r = c.rect
        val nx = (r.x + r.width / 2f) / w
        val ny = (r.y + r.height / 2f) / h
        if (!confirm.add(nx, ny, now)) return
        trkInit(bgr, r)
        rememberBox(r, w, h)
        mx = nx; my = ny; cx = nx; cy = ny; vx = 0f; vy = 0f
        lastGood = now
        bad = 0
        areaEma = r.width.toFloat() * r.height
        score = c.score.toFloat()
        state = TState.TRACKING
        msg = "Alvo recuperado"
        confirm.clear()
    }
}
