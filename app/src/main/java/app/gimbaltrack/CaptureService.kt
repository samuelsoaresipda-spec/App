package app.gimbaltrack

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import kotlin.math.max
import kotlin.math.min

/**
 * Serviço em primeiro plano: captura a tela (o app da câmera Leica fica na frente),
 * rastreia o alvo e manda comandos ao gimbal. Painel flutuante + cantoneiras sobre o alvo.
 */
class CaptureService : Service() {
    private lateinit var wm: WindowManager
    private val main = Handler(android.os.Looper.getMainLooper())
    private val procT = HandlerThread("gt-proc").apply { start() }
    private val ctlT = HandlerThread("gt-ctl").apply { start() }
    private lateinit var proc: Handler
    private lateinit var ctl: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var capW = 0
    private var capH = 0
    private lateinit var prefs: Prefs
    private lateinit var tracker: TargetTracker
    private lateinit var controller: Controller
    private lateinit var cal: Calibrator
    @Volatile private var obs: Obs? = null
    private var panel: View? = null
    private var box: BoxOverlay? = null
    private var statusTv: TextView? = null
    private var sel: View? = null
    private var lastUi = 0L
    private var lastCtl = 0L
    private var started = false
    private var pendingRect: Rect? = null
    private var pendingAt = 0L
    private var procMs = 0f
    private var calRunning = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        proc = Handler(procT.looper)
        ctl = Handler(ctlT.looper)
        GimbalHub.init(this)
        prefs = GimbalHub.prefs
        try { System.loadLibrary("opencv_java4") } catch (e: Throwable) { }
        tracker = TargetTracker(this, prefs)
        controller = Controller(prefs)
        cal = Calibrator()
        controller.onEvent = { m -> main.post { toast(m) } }
    }

    private fun startFg() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("gt", "GimbalTrack 1.2 B", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, "gt")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("GimbalTrack 1.2 B ativo")
            .setContentText("Rastreando por captura de tela")
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.getBooleanExtra("stop", false) == true) { stopSelf(); return START_NOT_STICKY }
        if (started) return START_NOT_STICKY
        val code = i?.getIntExtra("code", 0) ?: 0
        val data = i?.getParcelableExtra<Intent>("data")
        startFg()
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }
        }, main)
        started = true
        setupCapture()
        showOverlays()
        lastCtl = System.nanoTime()
        ctl.postDelayed(ctlRun, 100)
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!started) return
        proc.post { tracker.reset(); controller.reset(); obs = null; pendingRect = null }
        GimbalHub.stopNow()
        main.post { removeSel(); setupCapture() }
    }

    @Suppress("DEPRECATION")
    private fun setupCapture() {
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        val longSide = max(dm.widthPixels, dm.heightPixels).toFloat()
        val sc = min(1f, 1024f / longSide)
        val w = ((dm.widthPixels * sc).toInt() / 2) * 2
        val h = ((dm.heightPixels * sc).toInt() / 2) * 2
        val old = reader
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        r.setOnImageAvailableListener({ rd -> onImage(rd) }, proc)
        capW = w
        capH = h
        val v = vd
        if (v == null) {
            vd = projection!!.createVirtualDisplay(
                "gt", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null
            )
        } else {
            v.resize(w, h, dm.densityDpi)
            v.surface = r.surface
        }
        reader = r
        old?.close()
    }

    /** Apaga das cantoneiras/seleção (magenta puro, linhas finas) antes de rastrear: sem realimentação. */
    private fun eraseOverlay(bgr: Mat) {
        val o = obs
        val w = bgr.cols()
        val h = bgr.rows()
        var rx = 0
        var ry = 0
        var rw = w
        var rh = h
        if (o != null && (o.state == TState.TRACKING || o.state == TState.COASTING)) {
            val hw = (o.bw * w / 2f) * 1.7f + 24f
            val hh = (o.bh * h / 2f) * 1.7f + 24f
            rx = max(0, (o.cx * w - hw).toInt())
            ry = max(0, (o.cy * h - hh).toInt())
            rw = min(w - rx, (2 * hw).toInt())
            rh = min(h - ry, (2 * hh).toInt())
        }
        if (rw < 16 || rh < 16) return
        val sub = Mat(bgr, Rect(rx, ry, rw, rh))
        val ch = ArrayList<Mat>()
        Core.split(sub, ch)
        val d1 = Mat()
        val d2 = Mat()
        val mask = Mat()
        Core.subtract(ch[0], ch[1], d1)
        Core.subtract(ch[2], ch[1], d2)
        Imgproc.threshold(d1, d1, 110.0, 255.0, Imgproc.THRESH_BINARY)
        Imgproc.threshold(d2, d2, 110.0, 255.0, Imgproc.THRESH_BINARY)
        Core.bitwise_and(d1, d2, mask)
        if (Core.countNonZero(mask) > 0) {
            val k = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
            val thin = Mat()
            Imgproc.morphologyEx(mask, thin, Imgproc.MORPH_TOPHAT, k)
            if (Core.countNonZero(thin) > 0) {
                val k3 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
                Imgproc.dilate(thin, thin, k3)
                val out = Mat()
                Photo.inpaint(sub, thin, out, 3.0, Photo.INPAINT_TELEA)
                out.copyTo(sub)
                out.release()
                k3.release()
            }
            k.release()
            thin.release()
        }
        for (m in ch) m.release()
        d1.release(); d2.release(); mask.release(); sub.release()
    }

    private fun calFrame(bgr: Mat): Mat {
        val w = bgr.cols()
        val h = bgr.rows()
        val roi = Mat(bgr, Rect((w * 0.1).toInt(), (h * 0.25).toInt(), (w * 0.8).toInt(), (h * 0.4).toInt()))
        val g = Mat()
        Imgproc.cvtColor(roi, g, Imgproc.COLOR_BGR2GRAY)
        val s = Mat()
        Imgproc.resize(g, s, Size(Calibrator.SZ.toDouble(), Calibrator.SZ.toDouble()))
        val f = Mat()
        s.convertTo(f, CvType.CV_32F, 1.0 / 255.0)
        roi.release(); g.release(); s.release()
        return f
    }

    private fun onImage(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (e: Exception) { null } ?: return
        val bgr = Mat()
        try {
            val pl = img.planes[0]
            val rs = pl.rowStride
            val w = img.width
            val h = img.height
            val buf = pl.buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val full = Mat(h, rs / 4, CvType.CV_8UC4)
            full.put(0, 0, bytes)
            val rgba = if (rs / 4 != w) full.submat(0, h, 0, w) else full
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            if (rgba !== full) rgba.release()
            full.release()
        } catch (e: Exception) {
            img.close(); bgr.release(); return
        }
        img.close()
        val now = System.nanoTime()
        try {
            if (cal.active) {
                val res = cal.onFrame(calFrame(bgr), now)
                if (res != null) main.post { finishCal(res) }
            } else {
                if (prefs.showBox || sel != null) eraseOverlay(bgr)
                val pr = pendingRect
                if (pr != null && now >= pendingAt) {
                    pendingRect = null
                    val ok = tracker.start(bgr, pr, now)
                    controller.reset()
                    if (!ok) main.post { toast("Não consegui iniciar o rastreio") }
                    if (ok && prefs.kPan == 0f) main.post { toast("Dica: toque em ⚙ Calibrar antes de rastrear — o movimento fica bem mais preciso") }
                }
                val o = tracker.process(bgr, now)
                obs = o
                box?.let { b -> b.obs = if (prefs.showBox) o else null; b.postInvalidate() }
                val ms = (System.nanoTime() - now) / 1e6f
                procMs = if (procMs == 0f) ms else 0.9f * procMs + 0.1f * ms
                if (now - lastUi > 200_000_000L) {
                    lastUi = now
                    main.post { updateStatus(o) }
                }
            }
        } catch (e: Exception) {
        }
        bgr.release()
    }

    private val ctlRun = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            val dt = ((now - lastCtl) / 1e9f).coerceIn(0.005f, 0.2f)
            lastCtl = now
            if (cal.active) {
                val c = cal.cmds(now)
                GimbalHub.sendRaw(c[0], c[1])
            } else {
                val c = controller.step(obs, now, dt)
                GimbalHub.sendLogical(c[0], c[1])
            }
            ctl.postDelayed(this, 40)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun mini(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        textSize = 11f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { f() }
    }

    private fun fullLp(touchable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return lp
    }

    private fun showOverlays() {
        val bv = BoxOverlay(this)
        wm.addView(bv, fullLp(false))
        box = bv

        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xAA000000.toInt())
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val st = TextView(this).apply { text = "○ PARADO — toque em Alvo"; setTextColor(Color.LTGRAY); textSize = 13f }
        statusTv = st
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(mini("◎ Alvo") { onSelect() })
        row1.addView(mini("■ Parar") { onStopTrack() })
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(mini("⚙ Calibrar") { onCalib() })
        row2.addView(mini("✕ Sair") { stopSelf() })
        ll.addView(st)
        ll.addView(row1)
        ll.addView(row2)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(6); y = dp(80) }
        var dx = 0f
        var dy = 0f
        st.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX - lp.x; dy = e.rawY - lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (e.rawX - dx).toInt()
                    lp.y = (e.rawY - dy).toInt()
                    wm.updateViewLayout(ll, lp)
                }
            }
            true
        }
        wm.addView(ll, lp)
        panel = ll
    }

    private fun updateStatus(o: Obs) {
        val tv = statusTv ?: return
        val ms = " · ${procMs.toInt()} ms"
        when (o.state) {
            TState.TRACKING -> { tv.text = "● SEGUINDO ${(o.score * 100).toInt().coerceIn(0, 99)}%$ms"; tv.setTextColor(Color.GREEN) }
            TState.COASTING -> { tv.text = "● SEGURANDO…$ms"; tv.setTextColor(Color.YELLOW) }
            TState.SEARCHING -> { tv.text = "● PROCURANDO (gimbal parado)"; tv.setTextColor(0xFFFFA500.toInt()) }
            TState.IDLE -> { tv.text = "○ ${if (o.msg.isEmpty()) "PARADO — toque em Alvo" else o.msg}"; tv.setTextColor(Color.LTGRAY) }
        }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun onStopTrack() {
        proc.post { tracker.reset(); controller.reset(); pendingRect = null; obs = tracker.snapshotNow() }
        GimbalHub.stopNow()
    }

    private fun onSelect() {
        if (calRunning) return
        GimbalHub.stopNow()
        proc.post { tracker.reset(); controller.reset(); pendingRect = null; obs = tracker.snapshotNow() }
        showSelect()
    }

    private fun showSelect() {
        removeSel()
        val v = SelectView(this) { rn ->
            removeSel()
            if (rn != null) {
                val r = Rect(
                    (rn.left * capW).toInt(), (rn.top * capH).toInt(),
                    ((rn.right - rn.left) * capW).toInt(), ((rn.bottom - rn.top) * capH).toInt()
                )
                // espera ~220 ms para o retângulo de seleção sumir do quadro e começa com imagem limpa
                proc.post { pendingRect = r; pendingAt = System.nanoTime() + 220_000_000L }
            }
        }
        wm.addView(v, fullLp(true))
        sel = v
    }

    private fun removeSel() {
        sel?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        sel = null
    }

    private fun onCalib() {
        if (calRunning) return
        if (!GimbalHub.ble.ready) { toast("Gimbal desconectado"); return }
        calRunning = true
        onStopTrack()
        toast("Calibrando: o gimbal vai se mexer um pouco. Segure firme e aponte para uma cena com detalhes.")
        panel?.visibility = View.INVISIBLE
        box?.visibility = View.INVISIBLE
        proc.postDelayed({ cal.begin(System.nanoTime()) }, 900)
        main.postDelayed({
            if (calRunning) { cal.cancel(); finishCal(CalResult(false, "tempo esgotado (sem imagem?)")) }
        }, 14000)
    }

    private fun finishCal(res: CalResult) {
        calRunning = false
        panel?.visibility = View.VISIBLE
        box?.visibility = View.VISIBLE
        GimbalHub.stopNow()
        if (res.ok) {
            prefs.swap = res.swap
            prefs.invPan = res.invPan
            prefs.invTilt = res.invTilt
            prefs.kPan = res.kPan
            prefs.kTilt = res.kTilt
            prefs.lead = res.latencyMs
            toast("Calibrado ✓  latência ≈ ${res.latencyMs} ms. Agora toque em Alvo.")
        } else {
            toast("Calibração falhou: ${res.msg}")
        }
    }

    override fun onDestroy() {
        ctl.removeCallbacksAndMessages(null)
        GimbalHub.stopNow()
        removeSel()
        panel?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        box?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        panel = null
        box = null
        try { vd?.release() } catch (e: Exception) { }
        try { reader?.close() } catch (e: Exception) { }
        try { projection?.stop() } catch (e: Exception) { }
        proc.post {
            tracker.reset()
            cal.cancel()
            procT.quitSafely()
        }
        ctlT.quitSafely()
        super.onDestroy()
    }
}
