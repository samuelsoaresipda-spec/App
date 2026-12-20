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
        // A linha fica fora da caixa observada para não cobrir a aparência do alvo.
        val margin = 4f * density
        val l = (box.left * width - margin).coerceAtLeast(stroke.strokeWidth)
        val t = (box.top * height - margin).coerceAtLeast(stroke.strokeWidth)
        val r = (box.right * width + margin).coerceAtMost(width - stroke.strokeWidth)
        val b = (box.bottom * height + margin).coerceAtMost(height - stroke.strokeWidth)
        if (r > l && b > t) canvas.drawRect(l, t, r, b, stroke)
    }
}
