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

    private fun lpw() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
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
                GimbalHub.sendLogical(pan * testSpeed, tilt * testSpeed)
                ui.postDelayed(this, 40)
            }
        }
        b.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { ui.post(r); v.isPressed = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(r)
                    GimbalHub.stopNow()
                    v.isPressed = false
                }
            }
            true
        }
        return b
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        GimbalHub.init(this)
        prefs = GimbalHub.prefs
        Protocol.selfTest().let { if (!it) toast("Aviso: autoteste do protocolo falhou") }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(28), dp(16), dp(28))
        }
        root.addView(TextView(this).apply { text = "GimbalTrack 1.2 B"; textSize = 26f })
        tv = TextView(this).apply {
            text = if (GimbalHub.ble.ready) "Gimbal pronto: ${GimbalHub.ble.deviceName}" else "Desconectado"
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(tv)
        GimbalHub.ble.onState = { m -> runOnUiThread { tv.text = m } }

        root.addView(btn("1) Conectar ao gimbal") { connectFlow() })
        root.addView(btn("Desconectar") { GimbalHub.stopNow(); GimbalHub.ble.close(); tv.text = "Desconectado" })

        root.addView(label("2) Teste de direção (segure o botão)"))
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(View(this), lpw())
        r1.addView(hold("▲", 0, 1), lpw())
        r1.addView(View(this), lpw())
        r2.addView(hold("◀", -1, 0), lpw())
        r2.addView(hold("▼", 0, -1), lpw())
        r2.addView(hold("▶", 1, 0), lpw())
        root.addView(r1)
        root.addView(r2)
        root.addView(TextView(this).apply {
            text = "A seta deve mover a câmera nessa direção. Se não mover, marque abaixo."
            textSize = 12f
        })
        check(root, "Inverter pan (esquerda/direita)", { prefs.invPan }, { prefs.invPan = it })
        check(root, "Inverter tilt (cima/baixo)", { prefs.invTilt }, { prefs.invTilt = it })
        check(root, "Trocar eixos (pan ↔ tilt)", { prefs.swap }, { prefs.swap = it })
        check(root, "Comando alternativo 0x6E (se 0x64 não mexer)", { prefs.cmd == 1 }, { prefs.cmd = if (it) 1 else 0 })

        root.addView(label("3) Ajustes de rastreio e movimento"))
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
        slider(root, "Posição horizontal do alvo (50 = centro; 33/67 = terços)", 20, 80, "%", { prefs.frameX }, { prefs.frameX = it })
        slider(root, "Posição vertical do alvo (50 = centro)", 20, 80, "%", { prefs.frameY }, { prefs.frameY = it })
        check(root, "Mostrar retângulo de rastreio sobre o alvo", { prefs.showBox }, { prefs.showBox = it })
        check(root, "Rastreador leve (NanoTrack) em vez do ViTTrack", { prefs.tracker == 1 }, { prefs.tracker = if (it) 1 else 0 })

        root.addView(label("4) Iniciar"))
        root.addView(TextView(this).apply {
            text = if (prefs.kPan > 0f) "Calibração: feita ✓ (eixos, sentido, ganho e latência medidos)"
            else "Calibração: ainda não feita. Depois de iniciar, toque em ⚙ Calibrar no painel flutuante."
            textSize = 12f
        })
        root.addView(btn("INICIAR RASTREIO (captura de tela)") { startFlow() }.apply { textSize = 16f })
        root.addView(TextView(this).apply {
            text = "Depois de iniciar, o app abre a câmera Leica. Toque em ◎ Alvo no painel flutuante, " +
                "desenhe um retângulo no alvo (a imagem continua ao vivo) e grave pelo botão da própria câmera."
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(root) })

        if (hasBlePerms() && !GimbalHub.ble.ready && prefs.lastDevice.isNotEmpty()) {
            tv.text = "Reconectando ao último gimbal…"
            GimbalHub.ble.connectAddress(prefs.lastDevice)
        }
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
    private fun startFlow() {
        if (!GimbalHub.ble.ready) { toast("Conecte o gimbal primeiro"); return }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            toast("Ative “Exibir sobre outros apps” para o GimbalTrack 1.2 B")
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
                val i = Intent(this, CaptureService::class.java).putExtra("code", res).putExtra("data", data)
                startForegroundService(i)
                val cam = packageManager.getLaunchIntentForPackage("com.android.camera")
                if (cam != null) startActivity(cam) else moveTaskToBack(true)
            } else {
                toast("Captura de tela não autorizada")
            }
        }
    }
}
