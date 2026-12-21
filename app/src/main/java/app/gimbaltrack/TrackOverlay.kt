package app.gimbaltrack

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** Indicador somente visual; o WindowManager não permite que capture toques. */
class TrackOverlay(ctx: Context, private val observation: () -> Obs?) : View(ctx) {
    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    override fun onDraw(canvas: Canvas) {
        val o = observation() ?: return
        val box = o.box ?: return
        if (o.state != TState.TRACKING && o.state != TState.COASTING) return
        stroke.color = if (o.state == TState.TRACKING) Color.GREEN else Color.YELLOW
        // Compensa apenas a idade da medição, sem aplicar a antecipação do motor.
        val age = ((System.nanoTime() - o.receivedNs) / 1e9f).coerceIn(0f, .08f)
        fun shift(v: Float, span: Float): Float {
            val cap = .20f * span
            return if (o.state == TState.TRACKING) Motion.offset(v, age, 0).coerceIn(-cap, cap) else 0f
        }
        val dx = shift(o.vx, box.right - box.left)
        val dy = shift(o.vy, box.bottom - box.top)
        // A linha fica fora da caixa observada para não cobrir a aparência do alvo.
        val margin = 4f * density
        val l = ((box.left + dx) * width - margin).coerceAtLeast(stroke.strokeWidth)
        val t = ((box.top + dy) * height - margin).coerceAtLeast(stroke.strokeWidth)
        val r = ((box.right + dx) * width + margin).coerceAtMost(width - stroke.strokeWidth)
        val b = ((box.bottom + dy) * height + margin).coerceAtMost(height - stroke.strokeWidth)
        if (r <= l || b <= t) return
        // Cantos curtos deixam menos traços na próxima captura da tela.
        val a = minOf((r - l) * .23f, (b - t) * .23f, 22f * density)
        fun corner(x: Float, y: Float, sx: Float, sy: Float) {
            canvas.drawLine(x, y, x + sx, y, stroke)
            canvas.drawLine(x, y, x, y + sy, stroke)
        }
        corner(l,t,a,a)
        corner(r,t,-a,a)
        corner(l,b,a,-a)
        corner(r,b,-a,-a)
    }
}
