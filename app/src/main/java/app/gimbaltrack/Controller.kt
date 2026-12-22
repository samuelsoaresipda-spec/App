package app.gimbaltrack

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Lei de controle:
 *  - erro em relação ao ponto de enquadramento escolhido (centro, terços…), com antecipação do atraso;
 *  - zona morta + curva suave; P (calibrado em constante de tempo, ou ganho simples) + integral pequena;
 *  - filtro passa-baixa + rampa de aceleração (nada de tranco);
 *  - dados velhos (>250 ms) ou alvo perdido => desacelera rápido e para.
 */
class Controller(private val s: Prefs) {
    private val integ = FloatArray(2)
    private val flt = FloatArray(2)
    private val out = FloatArray(2)

    @Synchronized
    fun reset() {
        integ.fill(0f)
        flt.fill(0f)
        out.fill(0f)
    }

    /** Retorna comando em unidades do gimbal (já limitado a +-maxU). */
    private fun law(ax: Int, e: Float, v: Float, dt: Float, maxU: Float): Float {
        val dz = s.deadzone / 1000f
        val el = e + (s.lead / 1000f) * v
        val a = abs(el)
        if (a < dz && abs(v) < 0.05f) {
            integ[ax] *= 0.9f
            return 0f
        }
        val shaped = if (a < dz) 0f else sign(el) * ((a - dz) / (1f - dz)).pow(1.25f)
        integ[ax] = (integ[ax] + shaped * 0.3f * dt).coerceIn(-0.25f, 0.25f)
        val k = if (ax == 0) s.kPan else s.kTilt
        return if (k > 1e-6f) {
            // calibrado: corrige o erro com constante de tempo tau (menor = mais agressivo)
            val tau = 0.35f * 100f / s.sens.coerceAtLeast(20)
            ((shaped * 0.5f) / (tau * k) + integ[ax] * maxU).coerceIn(-maxU, maxU)
        } else {
            ((s.sens / 100f * shaped + integ[ax]) * maxU).coerceIn(-maxU, maxU)
        }
    }

    /** Retorna (pan, tilt) lógicos em -510..510. */
    @Synchronized
    fun step(o: Obs?, nowNs: Long, dt: Float): IntArray {
        val maxU = 510f * s.maxSpeed / 100f
        val t = FloatArray(2)
        val stale = o != null && (nowNs - o.tNs) > 250_000_000L
        val tracking = o != null && o.state == TState.TRACKING && !stale
        val coasting = o != null && o.state == TState.COASTING && !stale
        if (tracking && o != null) {
            val age = ((nowNs - o.tNs) / 1e9f).coerceIn(0f, 0.15f)
            val ex = ((o.cx + o.vx * age) - s.frameX / 100f) * 2f
            val ey = ((o.cy + o.vy * age) - s.frameY / 100f) * 2f
            t[0] = law(0, ex, o.vx * 2f, dt, maxU)
            t[1] = -law(1, ey, o.vy * 2f, dt, maxU)
        } else if (coasting) {
            t[0] = out[0] * 0.8f
            t[1] = out[1] * 0.8f
        } else {
            integ.fill(0f)
            flt[0] *= 0.6f
            flt[1] *= 0.6f
        }
        val tau = 0.04f + s.smooth / 100f * 0.30f
        val alpha = dt / (tau + dt)
        val acc = 3000f - s.smooth * 22f
        for (i in 0..1) {
            flt[i] += alpha * (t[i] - flt[i])
            val shrinking = abs(flt[i]) < abs(out[i])
            val step = acc * dt * (if (shrinking) 2f else 1f)
            out[i] += (flt[i] - out[i]).coerceIn(-step, step)
            if (t[i] == 0f && abs(out[i]) < 4f) { out[i] = 0f; flt[i] = 0f }
        }
        return intArrayOf(
            out[0].roundToInt().coerceIn(-510, 510),
            out[1].roundToInt().coerceIn(-510, 510)
        )
    }
}
