package app.gimbaltrack

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.Button

internal object LabStyle {
    val ink = Color.rgb(10, 18, 24)
    val panel = Color.rgb(21, 33, 42)
    val edge = Color.rgb(44, 62, 73)
    val mint = Color.rgb(105, 242, 191)
    val white = Color.rgb(240, 247, 249)
    val muted = Color.rgb(177, 196, 206)
    val red = Color.rgb(255, 170, 161)

    fun surface(v: View, fill: Int, radius: Int, border: Boolean = false) = GradientDrawable().apply {
        val d = v.resources.displayMetrics.density
        cornerRadius = radius * d
        setColor(fill)
        if (border) setStroke(d.toInt().coerceAtLeast(1), edge)
    }

    fun button(b: Button, primary: Boolean = false) {
        val d = b.resources.displayMetrics.density
        b.isAllCaps = false
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = (48 * d).toInt()
        b.minimumHeight = b.minHeight
        b.textSize = 14f
        b.letterSpacing = 0f
        b.setPadding((6*d).toInt(),(8*d).toInt(),(6*d).toInt(),(8*d).toInt())
        b.stateListAnimator = null
        b.backgroundTintList = null
        b.background = RippleDrawable(ColorStateList.valueOf(0x3393bcbc),
            surface(b, if (primary) mint else edge, 12), null)
        b.setTextColor(if (primary) ink else white)
    }
}
