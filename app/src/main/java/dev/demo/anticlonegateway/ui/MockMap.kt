package dev.demo.anticlonegateway.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator

/** Mock street map with a delivery route and an animated rider marker (illustration only, no map data). */
class MockMap(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0.05f, 0.72f).apply { duration = 5000; interpolator = LinearInterpolator(); addUpdateListener { t = it.animatedValue as Float; invalidate() } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val d = resources.displayMetrics.density
        p.style = Paint.Style.FILL; p.color = 0xFFEAF7EE.toInt(); c.drawRect(0f, 0f, w, h, p)
        p.color = 0xFFD5F0DD.toInt()                                     // parks / blocks
        c.drawRoundRect(w * .08f, h * .62f, w * .30f, h * .88f, 8 * d, 8 * d, p); c.drawRoundRect(w * .62f, h * .08f, w * .90f, h * .28f, 8 * d, 8 * d, p)
        p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 9 * d; listOf(.22f, .52f, .80f).forEach { c.drawLine(w * it, 0f, w * it, h, p) }; listOf(.30f, .58f, .85f).forEach { c.drawLine(0f, h * it, w, h * it, p) }
        p.strokeWidth = 4 * d; c.drawLine(0f, h * .12f, w, h * .46f, p)
        val pts = route(w, h)
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
        p.color = 0xFF1F7A3C.toInt(); p.strokeWidth = 4 * d; p.pathEffect = null; c.drawPath(path, p)
        // rider position along the polyline
        val pm = PathMeasure(path, false); val pos = FloatArray(2); pm.getPosTan(pm.length * t, pos, null)
        p.style = Paint.Style.FILL; p.color = 0x4034C363; c.drawCircle(pos[0], pos[1], 16 * d, p); p.color = Sw.GREEN; c.drawCircle(pos[0], pos[1], 8 * d, p)
        p.color = Color.WHITE; c.drawCircle(pos[0], pos[1], 3 * d, p)
        pin(c, pts.first().x, pts.first().y, d, 0xFF1F7A3C.toInt(), false); pin(c, pts.last().x, pts.last().y, d, Sw.DEEP, true)
    }

    private fun route(w: Float, h: Float) = listOf(PointF(w * .22f, h * .85f), PointF(w * .22f, h * .58f), PointF(w * .52f, h * .58f), PointF(w * .52f, h * .30f), PointF(w * .80f, h * .30f), PointF(w * .80f, h * .18f))

    private fun pin(c: Canvas, x: Float, y: Float, d: Float, col: Int, home: Boolean) {
        p.style = Paint.Style.FILL; p.color = col; c.drawCircle(x, y - 14 * d, 13 * d, p)
        val tri = Path().apply { moveTo(x - 7 * d, y - 6 * d); lineTo(x + 7 * d, y - 6 * d); lineTo(x, y + 4 * d); close() }; c.drawPath(tri, p)
        p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.strokeJoin = Paint.Join.ROUND
        val cx = x; val cy = y - 14 * d
        if (home) { val h = Path().apply { moveTo(cx - 6 * d, cy); lineTo(cx, cy - 6 * d); lineTo(cx + 6 * d, cy); moveTo(cx - 4 * d, cy - 1 * d); lineTo(cx - 4 * d, cy + 5 * d); lineTo(cx + 4 * d, cy + 5 * d); lineTo(cx + 4 * d, cy - 1 * d) }; c.drawPath(h, p) }
        else { c.drawLine(cx - 3 * d, cy - 6 * d, cx - 3 * d, cy + 6 * d, p); c.drawLine(cx + 3 * d, cy - 6 * d, cx + 3 * d, cy + 6 * d, p); c.drawLine(cx - 3 * d, cy - 1 * d, cx + 3 * d, cy - 1 * d, p) }
    }
}
