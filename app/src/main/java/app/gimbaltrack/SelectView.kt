package app.gimbaltrack

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Tela congelada (quadro limpo, sem overlay) para o usuário desenhar a caixa em volta do alvo. */
class SelectView(ctx: Context, private val bmp: Bitmap, private val done: (RectF?) -> Unit) : View(ctx) {
    private val dst = Rect()
    private val pb = Paint()
    private val stroke = Paint().apply { color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 5f }
    private val txt = Paint().apply { color = Color.WHITE; textSize = 46f; isAntiAlias = true; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
    private var x0 = 0f
    private var y0 = 0f
    private var x1 = 0f
    private var y1 = 0f
    private var drag = false

    override fun onDraw(c: Canvas) {
        dst.set(0, 0, width, height)
        c.drawBitmap(bmp, null, dst, pb)
        c.drawText("✕ Cancelar", 30f, 110f, txt)
        c.drawText("Desenhe um retângulo no alvo (ou toque nele)", 30f, 190f, txt)
        if (drag) c.drawRect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), stroke)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                if (e.x < 380f && e.y < 140f) { done(null); return true }
                x0 = e.x; y0 = e.y; x1 = e.x; y1 = e.y; drag = true
            }
            MotionEvent.ACTION_MOVE -> { x1 = e.x; y1 = e.y }
            MotionEvent.ACTION_UP -> { drag = false; finishSelection() }
            MotionEvent.ACTION_CANCEL -> { drag = false; done(null) }
        }
        invalidate()
        return true
    }

    private fun finishSelection() {
        val w = width.toFloat()
        val h = height.toFloat()
        val l = min(x0, x1)
        val r = max(x0, x1)
        val t = min(y0, y1)
        val b = max(y0, y1)
        if (r - l < 30f || b - t < 30f) {
            val half = 0.08f * w
            done(RectF(
                ((x0 - half) / w).coerceIn(0f, 1f), ((y0 - half) / h).coerceIn(0f, 1f),
                ((x0 + half) / w).coerceIn(0f, 1f), ((y0 + half) / h).coerceIn(0f, 1f)
            ))
        } else {
            done(RectF(l / w, t / h, r / w, b / h))
        }
    }
}
