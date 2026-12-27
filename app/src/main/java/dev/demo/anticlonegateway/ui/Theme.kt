package dev.demo.anticlonegateway.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.TextView

/** Design tokens taken from the public Swish site CSS / Play Store screenshots (see design-references/SOURCES-AND-FINDINGS.md). */
object Sw {
    const val GREEN = 0xFF34C363.toInt()
    const val DEEP = 0xFF2EAE58.toInt()
    const val MINT = 0xFFF0FFF5.toInt()
    const val MINT2 = 0xFFCFF8DC.toInt()
    const val INK = 0xFF1E1E1E.toInt()
    const val GREY = 0xFF757575.toInt()
    const val BORDER = 0xFFE5E7EB.toInt()
    const val BG = 0xFFFCFCFC.toInt()
    const val YELLOW = 0xFFFFE600.toInt()      // estimated from screenshots
    const val PILL = 0xFFFFF3C4.toInt()        // estimated from screenshots
    const val VEG = 0xFF0F8A3C.toInt()
    const val NONVEG = 0xFFD32F2F.toInt()
    const val WHITE = Color.WHITE
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

private val faces = HashMap<Int, Typeface>()

/** Figtree (SIL OFL) from assets; weight via variable-font axis on API 26+, bold fallback below. */
fun Context.figtree(weight: Int): Typeface = faces.getOrPut(weight) {
    try {
        if (Build.VERSION.SDK_INT >= 26) Typeface.Builder(assets, "Figtree.ttf").setFontVariationSettings("'wght' $weight").build()
        else Typeface.create(Typeface.createFromAsset(assets, "Figtree.ttf"), if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
    } catch (e: Exception) { Typeface.create(Typeface.DEFAULT, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL) }
}

fun Context.tv(s: CharSequence, size: Float, weight: Int = 500, color: Int = Sw.INK): TextView = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); typeface = figtree(weight); setTextColor(color); includeFontPadding = false
}

fun Context.round(color: Int, radiusDp: Float, strokeColor: Int = 0, strokeDp: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = dpf(radiusDp); if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
}

fun View.clipRound(radiusPx: Float) { outlineProvider = object : ViewOutlineProvider() {
    override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, radiusPx) } }; clipToOutline = true }
