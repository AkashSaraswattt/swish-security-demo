package dev.demo.anticlonegateway.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.widget.ImageView

enum class Ic { HOME, ORDERS, USER, SEARCH, MIC, WALLET, PIN, CHEVRON_DOWN, CHEVRON_RIGHT, BACK, QUALITY, HEART, CHEF, HEADSET, EXPAND }

/** Consistent original line icons drawn on a 24x24 grid (stroke style). Not the Swish icon set (not available). */
class VIcon(private val kind: Ic, color: Int, private val filled: Boolean = false) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    fun tint(c: Int) { p.color = c; invalidateSelf() }
    override fun draw(c: Canvas) {
        val s = minOf(bounds.width(), bounds.height()) / 24f
        c.save(); c.translate(bounds.left + (bounds.width() - 24 * s) / 2, bounds.top + (bounds.height() - 24 * s) / 2); c.scale(s, s)
        p.style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE; p.strokeWidth = 2f
        val path = Path()
        when (kind) {
            Ic.HOME -> { path.moveTo(3.5f, 11f); path.lineTo(12f, 3.8f); path.lineTo(20.5f, 11f); path.moveTo(5.5f, 9.5f); path.lineTo(5.5f, 20f); path.lineTo(18.5f, 20f); path.lineTo(18.5f, 9.5f)
                path.moveTo(10f, 20f); path.lineTo(10f, 14f); path.lineTo(14f, 14f); path.lineTo(14f, 20f); c.drawPath(path, p) }
            Ic.ORDERS -> { path.moveTo(6f, 3.5f); path.lineTo(18f, 3.5f); path.lineTo(18f, 20.5f); path.lineTo(15f, 18.5f); path.lineTo(12f, 20.5f); path.lineTo(9f, 18.5f); path.lineTo(6f, 20.5f); path.close()
                path.moveTo(9f, 8f); path.lineTo(15f, 8f); path.moveTo(9f, 12f); path.lineTo(15f, 12f); c.drawPath(path, p) }
            Ic.USER -> { c.drawCircle(12f, 8f, 4f, p); path.moveTo(4.5f, 20.5f); path.cubicTo(4.5f, 15f, 19.5f, 15f, 19.5f, 20.5f); c.drawPath(path, p) }
            Ic.SEARCH -> { c.drawCircle(10.5f, 10.5f, 6.5f, p); c.drawLine(15.3f, 15.3f, 20.5f, 20.5f, p) }
            Ic.MIC -> { c.drawRoundRect(9f, 3f, 15f, 14f, 3f, 3f, p); path.moveTo(5.5f, 11f); path.cubicTo(5.5f, 18f, 18.5f, 18f, 18.5f, 11f); c.drawPath(path, p); c.drawLine(12f, 17.5f, 12f, 21f, p) }
            Ic.WALLET -> { c.drawRoundRect(3f, 6f, 21f, 19f, 3f, 3f, p); c.drawLine(3f, 10f, 17f, 10f, p); c.drawCircle(16.5f, 14.5f, 1.2f, Paint(p).apply { style = Paint.Style.FILL }) }
            Ic.PIN -> { path.moveTo(12f, 21f); path.cubicTo(5f, 14f, 5f, 4f, 12f, 4f); path.cubicTo(19f, 4f, 19f, 14f, 12f, 21f); c.drawPath(path, p); c.drawCircle(12f, 10f, 2.4f, p) }
            Ic.CHEVRON_DOWN -> { path.moveTo(6f, 9f); path.lineTo(12f, 15f); path.lineTo(18f, 9f); c.drawPath(path, p) }
            Ic.CHEVRON_RIGHT -> { path.moveTo(9f, 5f); path.lineTo(16f, 12f); path.lineTo(9f, 19f); c.drawPath(path, p) }
            Ic.BACK -> { path.moveTo(15f, 5f); path.lineTo(8f, 12f); path.lineTo(15f, 19f); c.drawPath(path, p) }
            Ic.EXPAND -> { path.moveTo(4f, 9f); path.lineTo(4f, 4f); path.lineTo(9f, 4f); path.moveTo(20f, 15f); path.lineTo(20f, 20f); path.lineTo(15f, 20f); c.drawPath(path, p) }
            Ic.QUALITY -> { c.drawCircle(12f, 12f, 8.5f, p); path.moveTo(8f, 12.3f); path.lineTo(11f, 15.3f); path.lineTo(16.3f, 9.2f); c.drawPath(path, p) }
            Ic.HEART -> { path.moveTo(12f, 20f); path.cubicTo(2f, 13f, 5f, 4.5f, 12f, 9f); path.cubicTo(19f, 4.5f, 22f, 13f, 12f, 20f); c.drawPath(path, p) }
            Ic.CHEF -> { path.moveTo(7f, 20f); path.lineTo(7f, 14f); path.cubicTo(2.5f, 13f, 3.5f, 6f, 8.5f, 7.5f); path.cubicTo(9.5f, 3f, 14.5f, 3f, 15.5f, 7.5f); path.cubicTo(20.5f, 6f, 21.5f, 13f, 17f, 14f); path.lineTo(17f, 20f); path.close(); c.drawPath(path, p) }
            Ic.HEADSET -> { path.moveTo(4.5f, 14f); path.lineTo(4.5f, 12f); path.cubicTo(4.5f, 3f, 19.5f, 3f, 19.5f, 12f); path.lineTo(19.5f, 14f); c.drawPath(path, p)
                c.drawRoundRect(3f, 13f, 7f, 19f, 2f, 2f, p); c.drawRoundRect(17f, 13f, 21f, 19f, 2f, 2f, p) }
        }
        c.restore()
    }
    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun Context.icon(kind: Ic, color: Int, sizeDp: Int): ImageView = ImageView(this).apply {
    setImageDrawable(VIcon(kind, color)); layoutParams = android.widget.LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}
