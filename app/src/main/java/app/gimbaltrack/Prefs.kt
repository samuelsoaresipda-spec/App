package app.gimbaltrack

import android.content.Context

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("gt", Context.MODE_PRIVATE)
    private fun geti(k: String, d: Int) = p.getInt(k, d)
    private fun puti(k: String, v: Int) { p.edit().putInt(k, v).apply() }

    /** Velocidade máxima do gimbal, % do limite (510). */
    var maxSpeed: Int
        get() = geti("maxSpeed", 35)
        set(v) = puti("maxSpeed", v)

    /** Suavidade 0..100 (mais alto = acelera e freia mais devagar). */
    var smooth: Int
        get() = geti("smooth", 50)
        set(v) = puti("smooth", v)

    /** Sensibilidade (ganho) em %. */
    var sens: Int
        get() = geti("sens", 90)
        set(v) = puti("sens", v)

    /** Zona morta no centro, em milésimos da meia-largura. */
    var deadzone: Int
        get() = geti("deadzone", 35)
        set(v) = puti("deadzone", v)

    /** Antecipação (compensa atraso da captura), em ms. */
    var lead: Int
        get() = geti("lead", 100)
        set(v) = puti("lead", v)

    /** Rigor contra rastreio fantasma 0..100. */
    var rigor: Int
        get() = geti("rigor", 45)
        set(v) = puti("rigor", v)

    /** 0 = ViTTrack (preciso), 1 = NanoTrack (leve). */
    var tracker: Int
        get() = geti("tracker", 0)
        set(v) = puti("tracker", v)

    /** 0 = comando 0x64 (TrackProtocol), 1 = comando 0x6E (joystick). */
    var cmd: Int
        get() = geti("cmd", 0)
        set(v) = puti("cmd", v)

    var invPan: Boolean
        get() = geti("invPan", 0) == 1
        set(v) = puti("invPan", if (v) 1 else 0)

    var invTilt: Boolean
        get() = geti("invTilt", 0) == 1
        set(v) = puti("invTilt", if (v) 1 else 0)

    var swap: Boolean
        get() = geti("swap", 0) == 1
        set(v) = puti("swap", if (v) 1 else 0)

    private fun getf(k: String, d: Float) = p.getFloat(k, d)
    private fun putf(k: String, v: Float) { p.edit().putFloat(k, v).apply() }

    /** Mostrar o retângulo (cantoneiras) sobre o alvo. */
    var showBox: Boolean
        get() = geti("showBox", 1) == 1
        set(v) = puti("showBox", if (v) 1 else 0)

    /** Onde o alvo deve ficar no quadro (%), 50 = centro. */
    var frameX: Int
        get() = geti("frameX", 50)
        set(v) = puti("frameX", v)

    var frameY: Int
        get() = geti("frameY", 50)
        set(v) = puti("frameY", v)

    /** Ganho medido na calibração: fração do quadro por segundo, por unidade de comando. 0 = não calibrado. */
    var kPan: Float
        get() = getf("kPan", 0f)
        set(v) = putf("kPan", v)

    var kTilt: Float
        get() = getf("kTilt", 0f)
        set(v) = putf("kTilt", v)

    var lastDevice: String
        get() = p.getString("dev", "") ?: ""
        set(v) { p.edit().putString("dev", v).apply() }

    fun preset(n: Int) {
        when (n) {
            0 -> { maxSpeed = 25; smooth = 75; sens = 70; rigor = 40 }
            1 -> { maxSpeed = 35; smooth = 50; sens = 90; rigor = 45 }
            else -> { maxSpeed = 55; smooth = 30; sens = 120; rigor = 50 }
        }
    }
}
