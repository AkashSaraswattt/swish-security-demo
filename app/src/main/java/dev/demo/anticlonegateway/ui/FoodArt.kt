package dev.demo.anticlonegateway.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import java.util.Random

/** Original vector "dish" illustration (plate + food + garnish) used instead of licensed food photography. */
class FoodArt(private val d: Dish) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        val cx = bounds.exactCenterX(); val cy = bounds.exactCenterY(); val r = minOf(w, h) * 0.36f
        p.color = d.tint; c.drawRect(bounds, p)
        p.color = 0x22000000; c.drawCircle(cx, cy + r * 0.08f, r * 1.04f, p)       // shadow
        p.color = 0xFFFFFFFF.toInt(); c.drawCircle(cx, cy, r, p)                     // plate
        p.color = 0xFFF1F1F1.toInt(); c.drawCircle(cx, cy, r * 0.82f, p)
        p.color = d.food; c.drawCircle(cx, cy, r * 0.62f, p)                         // food
        val rnd = Random(d.id.toLong())
        p.color = (d.food and 0x00FFFFFF) or 0x66000000 or 0x00202020; repeat(5) {
            c.drawCircle(cx + (rnd.nextFloat() - 0.5f) * r, cy + (rnd.nextFloat() - 0.5f) * r, r * (0.08f + rnd.nextFloat() * 0.1f), p) }
        p.color = d.garnish; repeat(7) {
            c.drawCircle(cx + (rnd.nextFloat() - 0.5f) * r * 1.1f, cy + (rnd.nextFloat() - 0.5f) * r * 1.1f, r * 0.05f, p) }
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.OPAQUE
}
