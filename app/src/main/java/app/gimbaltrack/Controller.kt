package app.gimbaltrack

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Lei de controle do movimento:
 *  1. erro do alvo em relação ao centro (com antecipação para o atraso da captura);
 *  2. zona morta + curva suave (sem tranco perto do centro);
 *  3. P + integral pequena (segue alvo em velocidade constante sem ficar atrasado);
 *  4. filtro passa-baixa + limite de aceleração (rampa), então o gimbal nunca "dá tapa";
 *  5. se o alvo some, desacelera rápido e para (nunca continua andando às cegas).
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

    private fun law(ax: Int, e: Float, v: Float, dt: Float): Float {
        val dz = s.deadzone / 1000f
        val el = e
        val a = abs(el)
        if (a < dz && abs(v) < 0.05f) {
            integ[ax] *= 0.9f
            return 0f
        }
        val shaped = if (a < dz) 0f else sign(el) * ((a - dz) / (1f - dz)).pow(1.25f)
        integ[ax] = (integ[ax] + shaped * 0.3f * dt).coerceIn(-0.25f, 0.25f)
        return (s.sens / 100f * shaped + integ[ax]).coerceIn(-1f, 1f)
    }

    /** Retorna (pan, tilt) lógicos em -510..510. */
    @Synchronized
    fun step(o: Obs?, nowNs: Long, dt: Float): IntArray {
        val maxU = 510f * s.maxSpeed / 100f
        val t = FloatArray(2)
        val tracking = o != null && o.state == TState.TRACKING
        val coasting = o != null && o.state == TState.COASTING
        if (tracking && o != null) {
            val age = ((nowNs - o.receivedNs) / 1e9f).coerceIn(0f, 0.15f)
            val ex = ((o.cx + Motion.offset(o.vx, age, s.lead)) - 0.5f) * 2f
            val ey = ((o.cy + Motion.offset(o.vy, age, s.lead)) - 0.5f) * 2f
            t[0] = law(0, ex, o.vx * 2f, dt) * maxU
            t[1] = -law(1, ey, o.vy * 2f, dt) * maxU
        } else if (coasting) {
            integ.fill(0f)
            flt[0] *= .55f
            flt[1] *= .55f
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
