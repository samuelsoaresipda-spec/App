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
import android.graphics.RectF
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
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Serviço em primeiro plano: captura a tela (o app da câmera Leica fica na frente),
 * rastreia o alvo e manda comandos ao gimbal. Mostra um painel flutuante pequeno.
 */
class CaptureService : Service() {
    companion object {
        @Volatile var active = false
            private set
    }
    private var visualOnly = true
    private val motorLock = Any()
    private var lastWindow = 0L
    private var samples = 0
    private var totalNs = 0L
    @Volatile private var metrics = ""
    @Volatile private var paused = false

    private fun stopMotion() {
        if (!visualOnly) synchronized(motorLock) { GimbalHub.stopNow() }
    }

    private lateinit var wm: WindowManager
    private val main = Handler(android.os.Looper.getMainLooper())
    private val procT = HandlerThread("gt-proc").apply { start() }
    private val ctlT = HandlerThread("gt-ctl").apply { start() }
    private lateinit var proc: Handler
    private lateinit var ctl: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null
    private lateinit var prefs: Prefs
    private lateinit var tracker: TargetTracker
    private lateinit var controller: Controller
    @Volatile private var obs: Obs? = null
    @Volatile private var hasFrame = false
    @Volatile private var selecting = false
    @Volatile private var selectEpoch = 0
    // Somente a thread de captura acessa esta solicitação.
    private data class SelectionRequest(val box: RectF, val epoch: Int)
    private var pendingSelection: SelectionRequest? = null
    @Volatile private var trackOverlay: TrackOverlay? = null
    private var panel: View? = null
    private var statusTv: TextView? = null
    private var sel: View? = null
    private var lastUi = 0L
    private var lastCtl = 0L
    private var started = false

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
    }

    private fun startFg() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("gt", "GimbalTrack", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, "gt")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("GimbalTrack Motion ativo")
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
        visualOnly = i?.getBooleanExtra("visualOnly", true) ?: true
        active = true
        started = true
        setupCapture()
        showTrackOverlay()
        showPanel()
        lastCtl = System.nanoTime()
        if (!visualOnly) ctl.postDelayed(ctlRun, 100)
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!started) return
        cancelSelection()
        panel?.let { view ->
            val lp = view.layoutParams as WindowManager.LayoutParams
            lp.x = dp(6); lp.y = dp(60)
            wm.updateViewLayout(view, lp)
        }
        hasFrame = false
        setupCapture()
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

    private fun onImage(r: ImageReader) {
        val receivedNs = System.nanoTime()
        val img = try { r.acquireLatestImage() } catch (e: Exception) { null } ?: return
        if (r !== reader) { img.close(); return }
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
        try {
            if (r !== reader) return
            hasFrame = true
            val now = System.nanoTime()
            if (selecting) {
                val req = pendingSelection
                if (req != null) {
                    pendingSelection = null
                    if (req.epoch == selectEpoch) {
                        val n = req.box
                        val w = bgr.cols()
                        val h = bgr.rows()
                        val box = Rect(
                            (n.left * w).toInt(), (n.top * h).toInt(),
                            ((n.right - n.left) * w).toInt(), ((n.bottom - n.top) * h).toInt()
                        )
                        val ok = tracker.start(bgr, box, receivedNs)
                        controller.reset()
                        if (req.epoch == selectEpoch) {
                            obs = tracker.snapshotNow().copy(receivedNs = receivedNs)
                            main.post {
                                if (req.epoch == selectEpoch && selecting) {
                                    selecting = false
                                    panel?.visibility = View.VISIBLE
                                    trackOverlay?.visibility = View.VISIBLE
                                    obs?.let { updateStatus(it) }
                                    trackOverlay?.invalidate()
                                    if (!ok) toast("Não consegui iniciar o rastreio")
                                }
                            }
                        }
                    }
                }
                return
            }

            val o = tracker.process(bgr, receivedNs)
            val finished = System.nanoTime()
            if (o.state == TState.IDLE) {
                samples = 0; lastWindow = 0; totalNs = 0; metrics = ""
            } else {
                if (lastWindow == 0L) lastWindow = now
                samples++
                totalNs += finished - now
                val elapsed = finished - lastWindow
                if (elapsed >= 1_000_000_000L) {
                    metrics = " · ${samples * 1_000_000_000L / elapsed} fps · ${totalNs / samples / 1_000_000L} ms"
                    samples = 0; lastWindow = finished; totalNs = 0
                }
            }
            // A seleção pode ter começado enquanto a inferência estava em execução.
            if (selecting) return
            obs = o.copy(receivedNs = receivedNs)
            trackOverlay?.postInvalidateOnAnimation()
            if (now - lastUi > 200_000_000L) {
                lastUi = now
                main.post { if (!selecting) obs?.let { updateStatus(it) } }
            }
        } finally {
            bgr.release()
        }
    }

    private val ctlRun = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            val dt = ((now - lastCtl) / 1e9f).coerceIn(0.005f, 0.2f)
            lastCtl = now
            synchronized(motorLock) {
                val current = obs
                if (selecting || current == null || current.state == TState.IDLE || paused) {
                    GimbalHub.sendLogical(0, 0)
                } else if (!GimbalHub.ble.ready || now - current.receivedNs > 450_000_000L) {
                    // A disconnected or stalled session never resumes on a stale target.
                    paused = true
                    controller.reset()
                    GimbalHub.stopNow()
                    main.post { if (paused) obs?.let { updateStatus(it) } }
                } else {
                    val c = if (current.state == TState.SEARCHING) {
                        controller.reset()
                        intArrayOf(0, 0)
                    } else controller.step(current, now, dt)
                    if (!selecting) GimbalHub.sendLogical(c[0], c[1])
                }
                Unit
            }
            ctl.postDelayed(this, 40)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun mini(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        LabStyle.button(this, t.contains("Alvo"))
        if (t.contains("Parar")) setTextColor(LabStyle.red)
        textSize = 12f
        minHeight = dp(42)
        minimumHeight = dp(42)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { f() }
    }

    private fun showPanel() {
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = LabStyle.surface(this, 0xe8101b22.toInt(), 16, true)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val st = TextView(this).apply { text = if (visualOnly) "Só câmera · toque em Alvo" else "M7 · toque em Alvo"; setTextColor(Color.LTGRAY); textSize = 13f }
        st.setPadding(dp(4), dp(3), dp(4), dp(8))
        statusTv = st
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(mini("◎ Alvo") { onSelect() })
        row.addView(View(this), dp(5), dp(1))
        row.addView(mini("■ Parar") { onStopTrack() })
        row.addView(View(this), dp(5), dp(1))
        row.addView(mini("✕ Sair") { selecting = true; stopMotion(); stopSelf() })
        ll.addView(st)
        ll.addView(row)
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
                    val dm = resources.displayMetrics
                    lp.x = (e.rawX - dx).toInt().coerceIn(0, (dm.widthPixels - ll.width).coerceAtLeast(0))
                    lp.y = (e.rawY - dy).toInt().coerceIn(0, (dm.heightPixels - ll.height - dp(36)).coerceAtLeast(0))
                    wm.updateViewLayout(ll, lp)
                }
            }
            true
        }
        wm.addView(ll, lp)
        panel = ll
    }

    private fun updateStatus(o: Obs) {
        trackOverlay?.visibility = if (!selecting && o.box != null) View.VISIBLE else View.INVISIBLE
        trackOverlay?.invalidate()
        val tv = statusTv ?: return
        if (paused) {
            tv.text = if (GimbalHub.ble.ready) "M7 pausado · selecione de novo" else "M7 desconectado · confira a parada"
            tv.setTextColor(Color.YELLOW)
            trackOverlay?.visibility = View.INVISIBLE
            return
        }
        when (o.state) {
            TState.TRACKING -> { tv.text = "● SEGUINDO ${(o.score * 100).toInt().coerceIn(0, 99)}%"; tv.setTextColor(LabStyle.mint) }
            TState.COASTING -> { tv.text = "● CONFERINDO"; tv.setTextColor(Color.YELLOW) }
            TState.SEARCHING -> { tv.text = "● PROCURANDO"; tv.setTextColor(0xFFFFA500.toInt()) }
            TState.IDLE -> { tv.text = "○ ${if (o.msg.isEmpty()) "PARADO — toque em Alvo" else o.msg}"; tv.setTextColor(Color.LTGRAY) }
        }
        tv.append("\n" + (if (visualOnly) "Só câmera" else "M7") + metrics)
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun onStopTrack() = cancelSelection()

    private fun cancelSelection() {
        val epoch = ++selectEpoch
        selecting = true
        paused = false
        obs = null
        stopMotion()
        removeSel()
        trackOverlay?.visibility = View.INVISIBLE
        panel?.visibility = View.VISIBLE
        proc.post {
            pendingSelection = null
            tracker.reset()
            metrics = ""; samples = 0; totalNs = 0; lastWindow = 0
            controller.reset()
            if (epoch == selectEpoch) {
                obs = tracker.snapshotNow().copy(msg = "")
                main.post {
                    if (epoch == selectEpoch) {
                        selecting = false
                        obs?.let { updateStatus(it) }
                        trackOverlay?.invalidate()
                    }
                }
            }
        }
    }

    private fun onSelect() {
        if (selecting) return
        if (!visualOnly && !GimbalHub.ble.ready) { toast("Reconecte o M7 antes de selecionar"); return }
        if (!hasFrame) { toast("Ainda sem imagem da tela"); return }
        val epoch = ++selectEpoch
        selecting = true
        paused = false
        obs = null
        stopMotion()
        panel?.visibility = View.INVISIBLE
        trackOverlay?.visibility = View.INVISIBLE
        proc.post {
            pendingSelection = null
            tracker.reset()
            metrics = ""; samples = 0; totalNs = 0; lastWindow = 0
            controller.reset()
        }
        showSelect(epoch)
    }

    /** Camada de seleção toca na tela ao vivo, sem bitmap e sem tomar foco da câmera. */
    private fun showSelect(epoch: Int) {
        removeSel()
        val v = SelectView(this) { rn ->
            if (epoch != selectEpoch) return@SelectView
            removeSel()
            if (rn == null) {
                cancelSelection()
            } else {
                // Espere a remoção do desenho; initialize no próximo quadro ao vivo.
                // Enquanto espera, nenhuma observação antiga move o gimbal.
                proc.postDelayed({
                    if (epoch == selectEpoch && selecting) {
                        pendingSelection = SelectionRequest(RectF(rn), epoch)
                    }
                }, 80)
                main.postDelayed({
                    if (epoch == selectEpoch && selecting) {
                        cancelSelection()
                        toast("Sem quadro para selecionar o alvo. Tente novamente.")
                    }
                }, 2500)
            }
        }
        try {
            wm.addView(v, fullOverlayParams(touchable = true))
            sel = v
        } catch (e: Exception) {
            cancelSelection()
            toast("Não foi possível abrir a seleção do alvo")
        }
    }

    private fun showTrackOverlay() {
        val v = TrackOverlay(this) { if (selecting) null else obs }
        try {
            v.visibility = View.INVISIBLE
            wm.addView(v, fullOverlayParams(touchable = false))
            trackOverlay = v
        } catch (e: Exception) {
            toast("Não foi possível exibir o indicador de alvo")
        }
    }

    private fun fullOverlayParams(touchable: Boolean): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            // Transparência abaixo do limite padrão de obscurecimento do Android.
            // Assim, o indicador não consome nem bloqueia os toques da câmera.
            if (!touchable) alpha = 0.7f
        }
    }

    private fun removeSel() {
        sel?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        sel = null
    }

    override fun onDestroy() {
        selecting = true
        selectEpoch++
        obs = null
        ctl.removeCallbacksAndMessages(null)
        stopMotion()
        removeSel()
        trackOverlay?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        trackOverlay = null
        panel?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        panel = null
        try { vd?.release() } catch (e: Exception) { }
        main.removeCallbacksAndMessages(null)
        val oldReader = reader
        reader = null
        try { oldReader?.close() } catch (e: Exception) { }
        try { projection?.stop() } catch (e: Exception) { }
        proc.post {
            tracker.reset()
            pendingSelection = null
            procT.quitSafely()
        }
        ctlT.quitSafely()
        active = false
        super.onDestroy()
    }
}
