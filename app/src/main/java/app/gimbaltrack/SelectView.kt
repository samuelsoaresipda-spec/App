package app.gimbaltrack

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Camada transparente sobre a câmera; nunca desenha um bitmap congelado. */
class SelectView(ctx: Context, private val done: (RectF?) -> Unit) : View(ctx) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(14f)
        setShadowLayer(dp(3f), 0f, 0f, Color.BLACK)
    }
    private val bar = Paint().apply { color = 0xB0000000.toInt() }
    private var x0 = 0f
    private var y0 = 0f
    private var x1 = 0f
    private var y1 = 0f
    private var drag = false

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), dp(66f), bar)
        c.drawText("✕ Cancelar", dp(12f), dp(26f), txt)
        c.drawText("Toque ou desenhe sobre o alvo ao vivo", dp(12f), dp(50f), txt)
        if (drag) c.drawRect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), stroke)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (e.y < dp(34f) && e.x < dp(120f)) { done(null); return true }
                if (e.y < dp(66f)) return true
                x0 = e.x; y0 = e.y; x1 = e.x; y1 = e.y; drag = true
            }
            MotionEvent.ACTION_MOVE -> if (drag) { x1 = e.x; y1 = e.y }
            MotionEvent.ACTION_UP -> if (drag) {
                x1 = e.x; y1 = e.y
                drag = false
                finishSelection()
            }
            MotionEvent.ACTION_CANCEL -> { drag = false; done(null) }
        }
        invalidate()
        return true
    }

    private fun finishSelection() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) { done(null); return }
        val l = min(x0, x1)
        val r = max(x0, x1)
        val t = min(y0, y1)
        val b = max(y0, y1)
        val half = 0.08f * w
        val box = if (r - l < dp(12f) || b - t < dp(12f))
            RectF(x0 - half, y0 - half, x0 + half, y0 + half)
        else RectF(l, t, r, b)
        done(RectF(
            (box.left / w).coerceIn(0f, 1f), (box.top / h).coerceIn(0f, 1f),
            (box.right / w).coerceIn(0f, 1f), (box.bottom / h).coerceIn(0f, 1f)
        ))
    }
}
