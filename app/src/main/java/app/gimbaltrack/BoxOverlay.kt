package app.gimbaltrack

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.min

/**
 * Cantoneiras sobre o alvo. Ficam um pouco FORA da caixa e em magenta puro: o serviço apaga
 * (inpaint) essa cor de cada quadro antes de rastrear, então o desenho nunca vira "alvo fantasma".
 */
class BoxOverlay(ctx: Context) : View(ctx) {
    @Volatile var obs: Obs? = null
    private val p = Paint().apply {
        color = Color.rgb(255, 0, 255)
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.SQUARE
    }

    override fun onDraw(c: Canvas) {
        val o = obs ?: return
        if (o.state != TState.TRACKING && o.state != TState.COASTING) return
        val w = width.toFloat()
        val h = height.toFloat()
        val bw = o.bw * w
        val bh = o.bh * h
        val mx = bw * 0.12f + 6f
        val my = bh * 0.12f + 6f
        val l = o.cx * w - bw / 2f - mx
        val r = o.cx * w + bw / 2f + mx
        val t = o.cy * h - bh / 2f - my
        val b = o.cy * h + bh / 2f + my
        val arm = (min(bw, bh) * 0.25f).coerceIn(28f, 110f)
        c.drawLine(l, t, l + arm, t, p); c.drawLine(l, t, l, t + arm, p)
        c.drawLine(r, t, r - arm, t, p); c.drawLine(r, t, r, t + arm, p)
        c.drawLine(l, b, l + arm, b, p); c.drawLine(l, b, l, b - arm, p)
        c.drawLine(r, b, r - arm, b, p); c.drawLine(r, b, r, b - arm, p)
    }
}
