package app.gimbaltrack

import android.content.Context
import android.os.SystemClock

/** Ponto único de acesso ao gimbal (usado pela tela e pelo serviço de rastreio). */
object GimbalHub {
    lateinit var ble: GimbalBle
    lateinit var prefs: Prefs

    private var lastA = 0
    private var lastB = 0
    private var lastSend = 0L
    private var zeroLeft = 0

    fun init(ctx: Context) {
        if (!::ble.isInitialized) {
            ble = GimbalBle(ctx.applicationContext)
            prefs = Prefs(ctx.applicationContext)
        }
    }

    private fun cmdByte() = if (prefs.cmd == 0) 0x64 else 0x6E

    @Synchronized
    private fun push(a: Int, b: Int) {
        val now = SystemClock.elapsedRealtime()
        val nonZero = a != 0 || b != 0
        val changed = a != lastA || b != lastB
        if (changed && !nonZero) zeroLeft = 4
        val due = changed || (nonZero && now - lastSend >= 70) ||
            (!nonZero && zeroLeft > 0) || (!nonZero && now - lastSend >= 1000)
        if (!due) return
        if (!nonZero && zeroLeft > 0) zeroLeft--
        lastA = a
        lastB = b
        lastSend = now
        ble.send(Protocol.frame(cmdByte(), a, b))
    }

    /**
     * Convenção lógica: pan > 0 = câmera vira para a DIREITA, tilt > 0 = câmera sobe.
     * Inversão e troca de eixos vêm das configurações (ou da calibração automática).
     */
    fun sendLogical(pan: Int, tilt: Int) {
        var a = pan
        var b = tilt
        if (prefs.invPan) a = -a
        if (prefs.invTilt) b = -b
        if (prefs.swap) { val t = a; a = b; b = t }
        push(a, b)
    }

    /** Valores brutos do pacote (usado só na calibração). */
    fun sendRaw(a: Int, b: Int) = push(a, b)

    @Synchronized
    fun stopNow() {
        lastA = 0
        lastB = 0
        zeroLeft = 4
        repeat(3) { ble.send(Protocol.frame(cmdByte(), 0, 0)) }
        lastSend = SystemClock.elapsedRealtime()
    }
}
