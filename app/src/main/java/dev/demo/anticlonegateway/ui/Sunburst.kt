package dev.demo.anticlonegateway.ui

import android.content.Context
import android.graphics.*
import android.widget.FrameLayout

/** Promo banner background: deep-green card with a lighter radial burst (original artwork inspired by the Play Store promo style). */
class Sunburst(ctx: Context) : FrameLayout(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { setWillNotDraw(false); clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(v: android.view.View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 18 * resources.displayMetrics.density) } } }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = Sw.DEEP; c.drawRect(0f, 0f, w, h, p)
        val cx = w * .86f; val cy = h * .5f; val n = 18; val r = w * 1.4f
        p.color = 0x2234C363 or 0x22000000
        for (i in 0 until n step 2) { val a0 = Math.toRadians(i * 360.0 / n); val a1 = Math.toRadians((i + 1) * 360.0 / n)
            val path = Path().apply { moveTo(cx, cy); lineTo(cx + (r * Math.cos(a0)).toFloat(), cy + (r * Math.sin(a0)).toFloat()); lineTo(cx + (r * Math.cos(a1)).toFloat(), cy + (r * Math.sin(a1)).toFloat()); close() }
            c.drawPath(path, p) }
        p.shader = RadialGradient(cx, cy, h * .9f, 0x5534C363, 0x0034C363, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, p); p.shader = null
        // small mock "plate" motif
        p.color = 0x33FFFFFF; c.drawCircle(cx, cy, h * .36f, p); p.color = 0x55FFFFFF; c.drawCircle(cx, cy, h * .26f, p)
    }
}
