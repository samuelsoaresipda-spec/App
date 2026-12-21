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
        const val FA = 0.6f   // alfa do filtro alfa-beta
        const val FB = 0.15f  // beta do filtro alfa-beta
    }

    private var vit: TrackerVit? = null
    private var nano: TrackerNano? = null
    private var usingNano = false

    var state = TState.IDLE
        private set
    private var refBox = Rect(0, 0, 1, 1)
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
    private var candHits = 0
    private var candCx = 0f
    private var candCy = 0f
    private var frameNo = 0
    private var score = 0f
    private var lastDist = 0.0
    private var msg = ""
    private var lastBox: TrackBox? = null

    private fun cp(r: Rect) = Rect(r.x, r.y, r.width, r.height)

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

    private fun crop(bgr: Mat, r: Rect): Mat = Mat(bgr, clampRect(r, bgr.cols(), bgr.rows())).clone()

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
        msg = ""
        patternRef?.release(); patternRef = null
        refHist?.release(); refHist = null
        recentHist?.release(); recentHist = null
        refTmpl?.release(); refTmpl = null
        recentTmpl?.release(); recentTmpl = null
        vx = 0f; vy = 0f; bad = 0; areaEma = 0f; lastT = 0L; candHits = 0; score = 0f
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
            if (adaptLight) patternRef = pattern(ref)
            light(ref)
        } finally { ref.release() }
        refBox = cp(c)
        rememberBox(c, bgr.cols(), bgr.rows())
        refHist = hist(bgr, c)
        recentHist = hist(bgr, c)
        refTmpl = crop(bgr, c)
        recentTmpl = crop(bgr, c)
        cx = (c.x + c.width / 2f) / bgr.cols()
        cy = (c.y + c.height / 2f) / bgr.rows()
        vx = 0f; vy = 0f; bad = 0; lastT = now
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
                    bad = 0
                    state = TState.TRACKING
                    msg = "Seguindo"
                } else {
                    bad++
                    cx += vx * dt; cy += vy * dt
                    vx *= 0.85f; vy *= 0.85f
                    if (bad <= COAST_FRAMES) {
                        state = TState.COASTING
                        msg = "Segurando…"
                    } else {
                        state = TState.SEARCHING
                        searchStart = now
                        candHits = 0
                        msg = "Procurando o alvo…"
                    }
                }
            } else {
                searchStep(bgr, now, w, h)
            }
        } catch (e: Exception) {
            msg = "Erro: ${e.message}"
            state = TState.SEARCHING
        }
        return snapshotNow()
    }

    private fun judge(bgr: Mat, nb: Rect, w: Int, h: Int, dt: Float): Boolean {
        val rigor = prefs.rigor / 100f
        val minScore = 0.25f + 0.35f * rigor
        val histMax = 0.66 - 0.26 * rigor
        if (score < minScore) return false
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
        if (lastDist <= histMax) return true
        if (!adaptLight || score < 0.75f) return false
        val residual = hypot((ncx - cx - vx * dt) * w, (ncy - cy - vy * dt) * h)
        return residual <= 0.32f * min(nb.width, nb.height) && brightnessMatch(bgr, nb, histMax)
    }

    private fun accept(nb: Rect, bgr: Mat, w: Int, h: Int, dt: Float) {
        rememberBox(nb, w, h)
        val mcx = (nb.x + nb.width / 2f) / w
        val mcy = (nb.y + nb.height / 2f) / h
        val pcx = cx + vx * dt
        val pcy = cy + vy * dt
        val rx = mcx - pcx
        val ry = mcy - pcy
        cx = pcx + FA * rx
        cy = pcy + FA * ry
        vx = (vx + (FB / dt) * rx).coerceIn(-2f, 2f)
        vy = (vy + (FB / dt) * ry).coerceIn(-2f, 2f)
        val area = nb.width.toFloat() * nb.height
        areaEma = if (areaEma == 0f) area else 0.9f * areaEma + 0.1f * area
        if (score > 0.6f && lastDist < 0.3 && frameNo % 20 == 0) {
            recentHist?.release(); recentHist = hist(bgr, nb)
            recentTmpl?.release(); recentTmpl = crop(bgr, nb)
        }
    }

    private class Cand(val rect: Rect, val score: Double)

    private fun findCandidate(bgr: Mat): Cand? {
        val half = 0.5
        val small = Mat()
        Imgproc.resize(bgr, small, Size(), half, half, Imgproc.INTER_AREA)
        val refArea = max(1f, refBox.width.toFloat() * refBox.height)
        val ratio = sqrt(max(areaEma, 1f) / refArea).toDouble().coerceIn(0.4, 2.5)
        var best: Cand? = null
        for (tm in listOf(refTmpl, recentTmpl)) {
            if (tm == null) continue
            for (sc in doubleArrayOf(0.8, 1.0, 1.25)) {
                val t = Mat()
                Imgproc.resize(tm, t, Size(), ratio * sc * half, ratio * sc * half, Imgproc.INTER_AREA)
                if (t.cols() < 12 || t.rows() < 12 || t.cols() >= small.cols() || t.rows() >= small.rows()) {
                    t.release(); continue
                }
                val res = Mat()
                Imgproc.matchTemplate(small, t, res, Imgproc.TM_CCOEFF_NORMED)
                val mm = Core.minMaxLoc(res)
                if (best == null || mm.maxVal > best.score) {
                    best = Cand(
                        Rect((mm.maxLoc.x / half).toInt(), (mm.maxLoc.y / half).toInt(),
                            (t.cols() / half).toInt(), (t.rows() / half).toInt()),
                        mm.maxVal
                    )
                }
                t.release(); res.release()
            }
        }
        small.release()
        return best
    }

    private fun searchStep(bgr: Mat, now: Long, w: Int, h: Int) {
        vx = 0f; vy = 0f
        if ((now - searchStart) / 1e9f > SEARCH_TIMEOUT_S) {
            state = TState.IDLE
            msg = "Alvo perdido — selecione de novo"
            return
        }
        msg = "Procurando o alvo…"
        if (frameNo % 3 != 0) return
        val c = findCandidate(bgr)
        if (c == null) { candHits = 0; return }
        val r = clampRect(c.rect, w, h)
        val hh = hist(bgr, r)
        val d = if (hh != null) appearance(hh) else 1.0
        hh?.release()
        val histMax = 0.66 - 0.26 * (prefs.rigor / 100f)
        if (c.score >= 0.68 && d <= histMax * 0.85 && r.width >= 12 && r.height >= 12) {
            val ncx = (r.x + r.width / 2f) / w
            val ncy = (r.y + r.height / 2f) / h
            candHits = if (candHits > 0 && hypot(ncx - candCx, ncy - candCy) < 0.08f) candHits + 1 else 1
            candCx = ncx
            candCy = ncy
            if (candHits >= 3) {
                trkInit(bgr, r)
                rememberBox(r, w, h)
                cx = ncx; cy = ncy; vx = 0f; vy = 0f
                bad = 0
                areaEma = r.width.toFloat() * r.height
                score = c.score.toFloat()
                state = TState.TRACKING
                msg = "Alvo recuperado"
                candHits = 0
            }
        } else {
            candHits = 0
        }
    }
}
