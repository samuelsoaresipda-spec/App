package app.gimbaltrack

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var tv: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val reqCap = 1001
    private val reqPerm = 1002
    private val reqNotif = 1003
    private val testSpeed = 120
    private var visualOnly = true
    private var held: Runnable? = null

    private fun releaseButton() {
        held?.let { ui.removeCallbacks(it); GimbalHub.stopNow() }
        held = null
    }

    override fun onPause() {
        releaseButton()
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("visualOnly", visualOnly)
        super.onSaveInstanceState(out)
    }

    private fun lpw() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        minWidth = 0
        setOnClickListener { f() }
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 15f
        setPadding(0, dp(14), 0, dp(2))
    }

    private fun slider(root: LinearLayout, title: String, min: Int, max: Int, unit: String, get: () -> Int, set: (Int) -> Unit) {
        val l = label("$title: ${get()}$unit")
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = get() - min
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                set(p + min)
                l.text = "$title: ${p + min}$unit"
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        root.addView(l)
        root.addView(sb)
    }

    private fun check(root: LinearLayout, t: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        root.addView(CheckBox(this).apply {
            text = t
            isChecked = get()
            setOnCheckedChangeListener { _, c -> set(c) }
        })
    }

    private fun hold(label: String, pan: Int, tilt: Int): Button {
        val b = Button(this).apply { text = label; textSize = 20f }
        val r = object : Runnable {
            override fun run() {
                if (held !== this || !GimbalHub.ble.ready || CaptureService.active) {
                    releaseButton()
                    return
                }
                GimbalHub.sendLogical(pan * testSpeed, tilt * testSpeed)
                ui.postDelayed(this, 40)
            }
        }
        b.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    releaseButton()
                    when {
                        CaptureService.active -> toast("Encerre a captura para testar as setas")
                        !GimbalHub.ble.ready -> toast("Conecte o M7 primeiro")
                        else -> { held = r; ui.post(r); v.isPressed = true }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (held === r) releaseButton()
                    v.isPressed = false
                }
            }
            true
        }
        return b
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        visualOnly = b?.getBoolean("visualOnly", true) ?: true
        GimbalHub.init(this)
        prefs = GimbalHub.prefs
        Protocol.selfTest().let { if (!it) toast("Aviso: autoteste do protocolo falhou") }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(28), dp(16), dp(28))
        }
        root.addView(TextView(this).apply { text = "GimbalTrack Lab"; textSize = 26f })
        tv = TextView(this).apply {
            text = if (GimbalHub.ble.ready) "Gimbal pronto: ${GimbalHub.ble.deviceName}" else "Desconectado"
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(tv)
        GimbalHub.ble.onState = { m -> runOnUiThread { tv.text = m } }

        check(root, "Usar NanoTrack (desmarque para ViTTrack)", { prefs.tracker == 1 }, { prefs.tracker = if (it) 1 else 0 })
        check(root, "Compensar mudanças de luz no NanoTrack", { prefs.adaptLight }, { prefs.adaptLight = it })
        root.addView(btn("Testar só a câmera · sem motores") { startFlow(true) }.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xff006b59.toInt())
            setTextColor(android.graphics.Color.WHITE)
        })
        val bt = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bt.addView(btn("Conectar M7") { if (!CaptureService.active) connectFlow() else toast("Encerre a captura primeiro") }, lpw())
        bt.addView(btn("Desconectar") {
            releaseButton()
            stopService(Intent(this, CaptureService::class.java))
            GimbalHub.stopNow(); GimbalHub.ble.close(); tv.text = "Desconectado"
        }, lpw())
        root.addView(bt)
        root.addView(btn("Rastrear com o M7") { startFlow(false) })
        root.addView(label("Permita a captura da tela inteira. Na câmera, toque em Alvo e marque a região ao vivo."))
        val settings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val toggle = btn("Mostrar calibração dos eixos") { }
        toggle.setOnClickListener {
            val open = settings.visibility != View.VISIBLE
            settings.visibility = if (open) View.VISIBLE else View.GONE
            toggle.text = if (open) "Ocultar calibração dos eixos" else "Mostrar calibração dos eixos"
        }
        root.addView(toggle)
        root.addView(settings)
        settings.addView(label("Teste de direção (segure o botão)"))
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(View(this), lpw())
        r1.addView(hold("▲", 0, 1), lpw())
        r1.addView(View(this), lpw())
        r2.addView(hold("◀", -1, 0), lpw())
        r2.addView(hold("▼", 0, -1), lpw())
        r2.addView(hold("▶", 1, 0), lpw())
        settings.addView(r1)
        settings.addView(r2)
        settings.addView(TextView(this).apply {
            text = "A seta deve mover a câmera nessa direção. Se não mover, marque abaixo."
            textSize = 12f
        })
        check(settings, "Inverter pan (esquerda/direita)", { prefs.invPan }, { prefs.invPan = it })
        check(settings, "Inverter tilt (cima/baixo)", { prefs.invTilt }, { prefs.invTilt = it })
        check(settings, "Trocar eixos (pan ↔ tilt)", { prefs.swap }, { prefs.swap = it })
        check(settings, "Comando alternativo 0x6E (se 0x64 não mexer)", { prefs.cmd == 1 }, { prefs.cmd = if (it) 1 else 0 })

        root.addView(label("Ajustes de rastreio e movimento"))
        val pr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pr.addView(btn("Suave") { prefs.preset(0); recreate() }, lpw())
        pr.addView(btn("Equilibrado") { prefs.preset(1); recreate() }, lpw())
        pr.addView(btn("Ágil") { prefs.preset(2); recreate() }, lpw())
        root.addView(pr)
        slider(root, "Velocidade máxima", 5, 100, "%", { prefs.maxSpeed }, { prefs.maxSpeed = it })
        slider(root, "Suavidade (rampa)", 0, 100, "", { prefs.smooth }, { prefs.smooth = it })
        slider(root, "Sensibilidade", 20, 200, "%", { prefs.sens }, { prefs.sens = it })
        slider(root, "Zona morta central", 0, 100, "‰", { prefs.deadzone }, { prefs.deadzone = it })
        slider(root, "Antecipação (atraso da captura)", 0, 300, " ms", { prefs.lead }, { prefs.lead = it })
        slider(root, "Rigor anti-fantasma", 0, 100, "", { prefs.rigor }, { prefs.rigor = it })
        setContentView(ScrollView(this).apply { addView(root) })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), reqNotif)
    }

    private fun blePerms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasBlePerms() = blePerms().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun connectFlow() {
        if (!hasBlePerms()) { requestPermissions(blePerms(), reqPerm); return }
        tv.text = "Procurando o gimbal (7 s)… ligue-o e deixe perto"
        GimbalHub.ble.scan(7000) { list -> runOnUiThread { pickDevice(list) } }
    }

    @Suppress("MissingPermission")
    private fun pickDevice(list: List<BluetoothDevice>) {
        if (list.isEmpty()) { tv.text = "Nenhum aparelho encontrado"; return }
        val rx = Regex("(?i)(hohem|m7|joy|isteady|hj)")
        val named = list.filter { try { it.name != null } catch (e: Exception) { false } }
        val sorted = named.sortedBy { if (rx.containsMatchIn(it.name ?: "")) 0 else 1 }
        if (sorted.isEmpty()) { tv.text = "Achei aparelhos sem nome; tente de novo"; return }
        val labels = sorted.map { "${it.name}  (${it.address})" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Escolha o gimbal")
            .setItems(labels) { _, i -> GimbalHub.ble.connect(sorted[i]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (rc == reqPerm) { if (hasBlePerms()) connectFlow() else toast("Permissão de Bluetooth negada") }
    }

    @Suppress("DEPRECATION")
    private fun startFlow(onlyCamera: Boolean) {
        if (CaptureService.active) { toast("Use Sair no painel antes de trocar de modo"); return }
        visualOnly = onlyCamera
        if (!onlyCamera && !GimbalHub.ble.ready) { toast("Conecte o gimbal primeiro"); return }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            toast("Ative “Exibir sobre outros apps” para o GimbalTrack")
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), reqCap)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == reqCap) {
            if (res == RESULT_OK && data != null) {
                val i = Intent(this, CaptureService::class.java).putExtra("code", res).putExtra("data", data).putExtra("visualOnly", visualOnly)
                startForegroundService(i)
                val cam = packageManager.getLaunchIntentForPackage("com.android.camera")
                if (cam != null) startActivity(cam) else moveTaskToBack(true)
            } else {
                toast("Captura de tela não autorizada")
            }
        }
    }
}
