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
    private var refreshConnection: (() -> Unit)? = null
    private var connectionListener: ((String) -> Unit)? = null
    override fun onDestroy() {
        if (GimbalHub.ble.onState === connectionListener) GimbalHub.ble.onState = null
        super.onDestroy()
    }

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
        LabStyle.button(this)
        setOnClickListener { f() }
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        setTextColor(LabStyle.muted)
        textSize = 15f
        setPadding(0, dp(14), 0, dp(2))
    }

    private fun slider(root: LinearLayout, title: String, min: Int, max: Int, unit: String, get: () -> Int, set: (Int) -> Unit) {
        val l = label("$title: ${get()}$unit")
        val sb = SeekBar(this).apply {
            thumbTintList = android.content.res.ColorStateList.valueOf(LabStyle.mint)
            progressTintList = android.content.res.ColorStateList.valueOf(LabStyle.mint)
            minimumHeight = dp(46)
            contentDescription = title
        }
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
            minHeight = dp(48)
            buttonTintList = android.content.res.ColorStateList.valueOf(LabStyle.mint)
            setOnCheckedChangeListener { _, c -> set(c) }
        })
    }

    private fun hold(label: String, pan: Int, tilt: Int): Button {
        val b = Button(this).apply { LabStyle.button(this); text = label; textSize = 20f }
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

        window.statusBarColor = LabStyle.ink
        window.navigationBarColor = LabStyle.ink
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(32))
        }
        fun row() = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        fun card(name: String): LinearLayout {
            val v = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = LabStyle.surface(this, LabStyle.panel, 20, true)
                setPadding(dp(16), dp(14), dp(16), dp(16))
            }
            root.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            v.addView(TextView(this).apply {
                text = name
                textSize = 18f
                setTextColor(LabStyle.white)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setPadding(0, 0, 0, dp(10))
            })
            return v
        }
        fun gap() = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), dp(9)) }
        fun fold(parent: LinearLayout, title: String): LinearLayout {
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            val toggle = btn("+   $title") { }
            toggle.setOnClickListener {
                val open = details.visibility != View.VISIBLE
                details.visibility = if (open) View.VISIBLE else View.GONE
                toggle.text = if (open) "−   $title" else "+   $title"
            }
            parent.addView(gap())
            parent.addView(toggle)
            parent.addView(details)
            return details
        }
        val head = row()
        head.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.lab_icon)
            background = LabStyle.surface(this, LabStyle.panel, 13)
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(46), dp(46)))
        head.addView(TextView(this).apply {
            text = "GimbalTrack Motion"
            textSize = 21f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(10), 0, 0, 0)
            setTextColor(LabStyle.white)
        }, lpw())
        head.addView(TextView(this).apply {
            text = "1.0.3"
            textSize = 13f
            setTextColor(LabStyle.muted)
        })
        root.addView(head)

        val tracking = card("Rastreamento")
        val models = row()
        val nano = btn("NanoTrack") { }
        val vit = btn("ViTTrack") { }
        models.addView(nano, lpw()); models.addView(gap()); models.addView(vit, lpw())
        tracking.addView(models)
        val light = CheckBox(this).apply {
            text = "Compensar mudanças de luz"
            isChecked = prefs.adaptLight
            minHeight = dp(48)
            buttonTintList = android.content.res.ColorStateList.valueOf(LabStyle.mint)
            setTextColor(LabStyle.white)
            setOnCheckedChangeListener { _, checked -> prefs.adaptLight = checked }
        }
        tracking.addView(light)
        fun renderModel() {
            val useNano = prefs.tracker == 1
            LabStyle.button(nano, useNano); LabStyle.button(vit, !useNano)
            nano.isSelected = useNano; vit.isSelected = !useNano
            light.visibility = if (useNano) View.VISIBLE else View.GONE
        }
        nano.setOnClickListener { prefs.tracker = 1; renderModel() }
        vit.setOnClickListener { prefs.tracker = 0; renderModel() }
        renderModel()
        tracking.addView(gap())
        tracking.addView(btn("Testar só a câmera") { startFlow(true) })
        tracking.addView(label("Sem motores. Selecione a tela inteira e toque em Alvo na câmera.").apply { textSize = 13f })

        val device = card("Hohem M7")
        tv = TextView(this).apply {
            text = if (GimbalHub.ble.ready) "Pronto · ${GimbalHub.ble.deviceName}" else "Desconectado"
            textSize = 14f
            setTextColor(if (GimbalHub.ble.ready) LabStyle.mint else LabStyle.muted)
            setPadding(0, 0, 0, dp(12))
        }
        device.addView(tv)
        val connect = btn("Conectar") {
            if (CaptureService.active) {
                toast("Encerre a captura pelo painel primeiro")
            } else if (GimbalHub.ble.ready) {
                releaseButton()
                GimbalHub.stopNow()
                GimbalHub.ble.close()
                tv.text = "Desconectado"
                refreshConnection?.invoke()
            } else connectFlow()
        }
        val follow = btn("Rastrear com o M7") { startFlow(false) }
        LabStyle.button(follow, true)
        device.addView(connect); device.addView(gap()); device.addView(follow)
        refreshConnection = {
            val ready = GimbalHub.ble.ready
            connect.text = if (ready) "Desconectar" else "Conectar"
            tv.setTextColor(if (ready) LabStyle.mint else LabStyle.muted)
            follow.isEnabled = ready
            follow.alpha = if (ready) 1f else 0.48f
        }
        refreshConnection?.invoke()
        connectionListener = { message ->
            runOnUiThread {
                if (!isDestroyed) { tv.text = message; refreshConnection?.invoke() }
            }
        }
        GimbalHub.ble.onState = connectionListener
        val settings = fold(device, "Calibrar eixos")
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

        val motion = card("Movimento")
        val pr = row()
        val options = listOf("Suave", "Equilibrado", "Ágil")
        val values = listOf(listOf(25,75,70,40),listOf(35,50,90,45),listOf(55,30,120,50))
        val presetButtons = options.mapIndexed { index, title ->
            if (index > 0) pr.addView(gap())
            btn(title) { prefs.preset(index); recreate() }.also { pr.addView(it, lpw()) }
        }
        fun renderPreset() {
            val current = listOf(prefs.maxSpeed,prefs.smooth,prefs.sens,prefs.rigor)
            presetButtons.forEachIndexed { index, button ->
                button.isSelected = current == values[index]
                LabStyle.button(button, button.isSelected)
                button.textSize = 12f
            }
        }
        renderPreset()
        motion.addView(pr)
        slider(motion, "Velocidade máxima", 5, 100, "%", { prefs.maxSpeed }, { prefs.maxSpeed = it; renderPreset() })
        slider(motion, "Suavidade", 0, 100, "", { prefs.smooth }, { prefs.smooth = it; renderPreset() })
        val advanced = fold(motion, "Ajustes avançados")
        slider(advanced, "Sensibilidade", 20, 200, "%", { prefs.sens }, { prefs.sens = it; renderPreset() })
        slider(advanced, "Zona morta central", 0, 100, "‰", { prefs.deadzone }, { prefs.deadzone = it })
        slider(advanced, "Antecipação", 0, 300, " ms", { prefs.lead }, { prefs.lead = it })
        slider(advanced, "Rigor de identidade", 0, 100, "", { prefs.rigor }, { prefs.rigor = it; renderPreset() })
        setContentView(ScrollView(this).apply {
            setBackgroundColor(LabStyle.ink)
            isFillViewport = true
            addView(root)
        })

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
