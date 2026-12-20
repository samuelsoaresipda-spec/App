package app.gimbaltrack

import android.content.Context
import android.os.SystemClock

/** Ponto único de acesso ao gimbal (usado pela tela e pelo serviço de rastreio). */
object GimbalHub {
    lateinit var ble: GimbalBle
    lateinit var prefs: Prefs

    private var lastP = 0
    private var lastT = 0
    private var lastSend = 0L
    private var zeroLeft = 0

    fun init(ctx: Context) {
        if (!::ble.isInitialized) {
            ble = GimbalBle(ctx.applicationContext)
            prefs = Prefs(ctx.applicationContext)
        }
    }

    /**
     * Convenção lógica: pan > 0 = câmera vira para a DIREITA, tilt > 0 = câmera sobe.
     * Inversão, troca de eixos e comando vêm das configurações.
     */
    @Synchronized
    fun sendLogical(pan: Int, tilt: Int) {
        val now = SystemClock.elapsedRealtime()
        val nonZero = pan != 0 || tilt != 0
        val changed = pan != lastP || tilt != lastT
        if (changed && !nonZero) zeroLeft = 4
        val due = changed || (nonZero && now - lastSend >= 70) ||
            (!nonZero && zeroLeft > 0) || (!nonZero && now - lastSend >= 1000)
        if (!due) return
        if (!nonZero && zeroLeft > 0) zeroLeft--
        lastP = pan
        lastT = tilt
        lastSend = now
        var a = pan
        var b = tilt
        if (prefs.invPan) a = -a
        if (prefs.invTilt) b = -b
        if (prefs.swap) { val t = a; a = b; b = t }
        ble.send(Protocol.frame(if (prefs.cmd == 0) 0x64 else 0x6E, a, b))
    }

    /** Para o gimbal já (envia vários quadros zerados). */
    @Synchronized
    fun stopNow() {
        lastP = 0
        lastT = 0
        zeroLeft = 4
        repeat(3) { ble.send(Protocol.frame(if (prefs.cmd == 0) 0x64 else 0x6E, 0, 0)) }
        lastSend = SystemClock.elapsedRealtime()
    }
}
