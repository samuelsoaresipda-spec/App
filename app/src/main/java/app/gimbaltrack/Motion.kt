package app.gimbaltrack

import kotlin.math.abs
import kotlin.math.hypot

internal object Motion {
    // Limit combined extrapolation (processing + user lead), especially after a slow frame.
    fun offset(v: Float, age: Float, leadMs: Int): Float =
        (v * (age + leadMs / 1000f).coerceIn(0f, .16f)).coerceIn(-.085f, .085f)

    fun velocity(old: Float, delta: Float, dt: Float, span: Float): Float {
        val measured = (delta / dt).coerceIn(-2f, 2f)
        val turning = delta * old < 0f && abs(delta) > .06f * span
        val gain = if (turning) .70f else (dt / (.095f + dt)).coerceIn(.12f, .65f)
        return (if (turning) 0f else old * (1f - gain)) + gain * measured
    }
}

internal class Confirmation {
    private var x = 0f
    private var y = 0f
    private var time = 0L
    var hits = 0
        private set
    fun clear() { hits = 0 }
    fun add(nx: Float, ny: Float, now: Long): Boolean {
        val gap = now - time
        hits = if (hits > 0 && gap in 1L..300_000_000L && hypot(nx-x, ny-y) < .08f) hits+1 else 1
        x = nx
        y = ny
        time = now
        return hits >= 3
    }
}
