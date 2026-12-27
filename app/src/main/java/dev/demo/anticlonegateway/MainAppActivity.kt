package dev.demo.anticlonegateway

import android.animation.ValueAnimator
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.window.OnBackInvokedDispatcher
import android.widget.*
import com.swishapp.anticlone.gateway.Gateway
import dev.demo.anticlonegateway.ui.*
import kotlin.concurrent.thread

/**
 * Swish Security Demo — presentation UI (mock data only). Reachable only through the invisible startup gateway;
 * the guard calls below are unchanged from the frozen Gateway build.
 */
class MainAppActivity : Activity() {
    private companion object { const val REQ_MIC = 7 }
    private lateinit var content: FrameLayout
    private lateinit var cartBar: LinearLayout
    private lateinit var cartText: TextView
    private lateinit var nav: LinearLayout
    private lateinit var navItems: List<Triple<VIcon, TextView, FrameLayout>>
    private val cart = LinkedHashMap<Int, Int>()
    private var ordered = false
    private var query = ""
    private var tab = 0
    private var onSubBack: (() -> Unit)? = null          // non-null while a sub-page (View all / Help) is open
    private var cartOnPage = false
    private var accountResult: TextView? = null
    private lateinit var homeSections: LinearLayout
    private var searchBox: EditText? = null
    private var micIcon: VIcon? = null
    private var micHint: TextView? = null
    private var recognizer: SpeechRecognizer? = null
    private var listening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Gateway.guard(this)) return          // direct launch / restored task / dead process -> back through the gateway
        build()
        // targetSdk 36 uses predictive back: register a callback so Back closes sub-pages first, then leaves the app.
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        show(0)
    }

    @Deprecated("pre-33 back handling") override fun onBackPressed() { goBack() }
    private fun goBack() { val b = onSubBack; if (b != null) b() else if (tab != 0) show(0) else finish() }

    override fun onResume() {
        super.onResume()
        Gateway.guard(this)                        // session expired while in background -> re-verify invisibly
    }

    // ---------- shell: content, cart bar, bottom nav ----------
    @Suppress("DEPRECATION")
    private fun build() {
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Sw.GREEN) }   // green status area, white status icons
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, 0); nav.setPadding(0, dp(6), 0, dp(6) + ins.systemWindowInsetBottom); ins }
        val frame = FrameLayout(this).apply { setBackgroundColor(Sw.BG) }
        content = FrameLayout(this)
        frame.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        cartBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            background = round(Sw.GREEN, 16f); setPadding(dp(18), dp(14), dp(18), dp(14)); elevation = dpf(6f)
            setOnClickListener { placeOrder() }
        }
        cartText = tv("", 15f, 700, Sw.WHITE); cartBar.addView(cartText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        cartBar.addView(tv("Place mock order", 15f, 800, Sw.WHITE)); cartBar.addView(icon(Ic.CHEVRON_RIGHT, Sw.WHITE, 18))
        frame.addView(cartBar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(dp(14), 0, dp(14), dp(10)) })
        root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Bottom navigation: icon in a mint pill when selected (animated), bold green label.
        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Sw.WHITE); elevation = dpf(10f); setPadding(0, dp(6), 0, dp(6)) }
        navItems = listOf(Ic.HOME to "Home", Ic.ORDERS to "Orders", Ic.USER to "Account").mapIndexed { i, (kind, label) ->
            val vi = VIcon(kind, Sw.GREY)
            val pill = FrameLayout(this).apply { addView(ImageView(context).apply { setImageDrawable(vi) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)) }
            val lab = tv(label, 11f, 600, Sw.GREY).apply { gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) }
            nav.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(pill, LinearLayout.LayoutParams(dp(60), dp(30))); addView(lab); setOnClickListener { show(i) } }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            Triple(vi, lab, pill)
        }
        root.addView(nav, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(root)
    }

    private fun setPage(page: View, showCart: Boolean) {
        content.removeAllViews()
        content.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        page.alpha = 0f; page.animate().alpha(1f).setDuration(180).start()
        cartOnPage = showCart; refreshCart()
    }

    private fun show(i: Int) {
        tab = i; onSubBack = null
        navItems.forEachIndexed { k, (ic, lab, pill) -> val on = k == i
            ic.tint(if (on) Sw.GREEN else Sw.GREY); lab.setTextColor(if (on) Sw.GREEN else Sw.GREY); lab.typeface = figtree(if (on) 800 else 600)
            pill.background = if (on) round(Sw.MINT2, 15f) else null }
        setPage(when (i) { 0 -> homePage(); 1 -> ordersPage(); else -> accountPage() }, i == 0)
    }

    private fun refreshCart() {
        val n = cart.values.sum()
        if (n == 0 || !cartOnPage) { cartBar.visibility = View.GONE; return }
        val total = cart.entries.sumOf { e -> MockData.all.first { it.id == e.key }.price * e.value }
        cartText.text = "$n item${if (n > 1) "s" else ""}  ·  ₹$total"
        if (cartBar.visibility != View.VISIBLE) { cartBar.visibility = View.VISIBLE; cartBar.translationY = dpf(80f); cartBar.animate().translationY(0f).setDuration(220).start() }
    }

    // ---------- Home ----------
    private fun homePage(): View {
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false; setBackgroundColor(Sw.GREEN) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(header())
        homeSections = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(96))
            background = GradientDrawable().apply { setColor(Sw.BG); cornerRadii = floatArrayOf(dpf(26f), dpf(26f), dpf(26f), dpf(26f), 0f, 0f, 0f, 0f) } }
        col.addView(homeSections, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = -dp(4) })
        renderSections(true)
        sv.addView(col)
        return sv
    }

    private fun header(): View {
        val h = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(20)); setBackgroundColor(Sw.GREEN) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(tv("In 10 minutes", 24f, 900, Sw.WHITE))
        val loc = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, 0) }
        loc.addView(tv("Home", 13f, 800, Sw.WHITE)); loc.addView(icon(Ic.PIN, Sw.WHITE, 14).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(dp(6), 0, dp(3), 0) })
        loc.addView(tv("Demo Street, Bengaluru", 13f, 600, Sw.WHITE)); loc.addView(icon(Ic.CHEVRON_DOWN, Sw.WHITE, 16))
        left.addView(loc)
        top.addView(left, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        fun chip(k: Ic, onClick: () -> Unit) = FrameLayout(this).apply { background = round(Sw.WHITE, 20f); setOnClickListener { onClick() }
            addView(icon(k, Sw.GREEN, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)) }
        top.addView(chip(Ic.HEADSET) { openHelp() }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(8) })
        top.addView(chip(Ic.USER) { show(2) }, LinearLayout.LayoutParams(dp(38), dp(38)))
        h.addView(top)

        val searchRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(Sw.WHITE, 14f); setPadding(dp(14), 0, dp(14), 0) }
        searchRow.addView(icon(Ic.SEARCH, Sw.GREEN, 20))
        searchRow.addView(EditText(this).also { searchBox = it }.apply {
            hint = "Search Swish dishes"; setHintTextColor(Sw.GREY); setTextColor(Sw.INK); typeface = figtree(500); textSize = 15f
            background = null; setPadding(dp(10), dp(13), dp(6), dp(13)); setSingleLine(); setText(query)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty().trim(); renderSections(false) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val mic = VIcon(Ic.MIC, Sw.GREY).also { micIcon = it }
        searchRow.addView(ImageView(this).apply { setImageDrawable(mic); setPadding(dp(8), dp(8), dp(4), dp(8)); contentDescription = "Voice search"; setOnClickListener { onMicClick() } }, LinearLayout.LayoutParams(dp(40), dp(40)))
        h.addView(searchRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        h.addView(tv("", 12f, 700, Sw.WHITE).also { micHint = it }.apply { visibility = View.GONE; setPadding(dp(4), dp(8), 0, 0) })

        val trust = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        listOf(Ic.QUALITY to "High quality\ningredients", Ic.HEART to "Loved by\n5L+ people", Ic.CHEF to "Curated by\ntop-rated chefs").forEach { (k, s) ->
            val cell = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            cell.addView(icon(k, Sw.WHITE, 18)); cell.addView(tv(s, 10.5f, 700, Sw.WHITE).apply { setPadding(dp(6), 0, 0, 0); setLineSpacing(0f, 1.05f) })
            trust.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        h.addView(trust)

        // Promotional banners (swipeable, mock copy modelled on the Play Store promo style).
        val pager = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val rowB = LinearLayout(this)
        fun banner(build: LinearLayout.() -> Unit): View = Sunburst(this).also { s ->
            s.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(18)); build() }) }
        val sh = 0xFF14502B.toInt()
        rowB.addView(banner {
            addView(tv("DELICIOUS", 32f, 900, Sw.YELLOW).apply { setShadowLayer(0.1f, dpf(2.5f), dpf(3f), sh) })
            addView(tv("MEALS, SNACKS", 20f, 900, Sw.WHITE).apply { setShadowLayer(0.1f, dpf(2f), dpf(2.5f), sh); setPadding(0, dp(2), 0, 0) })
            addView(tv("& DRINKS", 20f, 900, Sw.WHITE).apply { setShadowLayer(0.1f, dpf(2f), dpf(2.5f), sh) })
            addView(tv("MOCK MENU FOR THE SECURITY DEMO", 10f, 800, Sw.MINT2).apply { setPadding(0, dp(8), 0, 0); letterSpacing = 0.08f })
        }, LinearLayout.LayoutParams(dp(300), dp(158)).apply { rightMargin = dp(10) })
        rowB.addView(banner {
            addView(tv("50% OFF", 32f, 900, Sw.WHITE).apply { setShadowLayer(0.1f, dpf(2.5f), dpf(3f), sh) })
            addView(tv("ON YOUR FIRST ORDER", 16f, 900, Sw.YELLOW).apply { setShadowLayer(0.1f, dpf(2f), dpf(2.5f), sh); setPadding(0, dp(2), 0, 0) })
            addView(tv("+ FREE COLD COFFEE", 16f, 900, Sw.WHITE).apply { setShadowLayer(0.1f, dpf(2f), dpf(2.5f), sh) })
            addView(tv("USE CODE  DEMO50  ·  MOCK OFFER", 10f, 800, Sw.MINT2).apply { setPadding(0, dp(8), 0, 0); letterSpacing = 0.08f })
        }, LinearLayout.LayoutParams(dp(300), dp(158)))
        pager.addView(rowB)
        pager.setPadding(dp(16), 0, dp(16), 0)   // bleed to the screen edges so the next banner peeks in cleanly
        h.addView(pager, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16); leftMargin = -dp(16); rightMargin = -dp(16) })
        return h
    }

    private fun renderSections(animate: Boolean) {
        homeSections.removeAllViews()
        var n = 0
        MockData.categories.forEach { cat ->
            val dishes = cat.dishes.filter { query.isEmpty() || it.name.contains(query, true) }
            if (dishes.isEmpty()) return@forEach
            val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(10)) }
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            t.addView(tv(cat.title, 19f, 800)); t.addView(tv("${dishes.size} item${if (dishes.size == 1) "" else "s"}", 12f, 500, Sw.GREY).apply { setPadding(0, dp(2), 0, 0) })
            head.addView(t, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val va = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), 0, dp(6)); setOnClickListener { openCategory(cat) } }
            va.addView(tv("View all", 13f, 700, Sw.GREEN)); va.addView(icon(Ic.CHEVRON_RIGHT, Sw.GREEN, 16)); head.addView(va)
            homeSections.addView(head)
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false }
            val row = LinearLayout(this).apply { setPadding(dp(12), dp(2), dp(12), dp(8)) }
            dishes.forEach { d -> val c = card(d); row.addView(c, LinearLayout.LayoutParams(dp(128), WRAP_CONTENT).apply { setMargins(dp(4), 0, dp(4), 0) })
                if (animate) { c.alpha = 0f; c.translationY = dpf(18f); c.animate().alpha(1f).translationY(0f).setStartDelay(60L * n++).setDuration(260).start() } }
            hs.addView(row); homeSections.addView(hs)
        }
        if (homeSections.childCount == 0) homeSections.addView(tv("No dishes match “$query”.", 14f, 600, Sw.GREY).apply { setPadding(dp(16), dp(24), dp(16), 0) })
    }

    /** Food card (reference proportions): tall rounded photo tile with tag, veg badge and the green + button on the tile; pill, 2-line name, price below. */
    private fun card(d: Dish): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tile = FrameLayout(this).apply { clipRound(dpf(14f)) }
        tile.addView(ImageView(this).apply { setImageDrawable(FoodArt(d)); scaleType = ImageView.ScaleType.FIT_XY }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        d.tag?.let { tile.addView(tv(it, 8.5f, 800, Sw.DEEP).apply { background = round(Sw.WHITE, 6f); setPadding(dp(5), dp(2), dp(5), dp(2)) },
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) }) }
        val vc = if (d.veg) Sw.VEG else Sw.NONVEG
        tile.addView(View(this).apply { background = GradientDrawable().apply { setColor(Sw.WHITE); cornerRadius = dpf(3f); setStroke(dp(1), vc) } },
            FrameLayout.LayoutParams(dp(14), dp(14), Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(6), 0, 0, dp(6)) })
        tile.addView(View(this).apply { background = round(vc, 4f) },
            FrameLayout.LayoutParams(dp(7), dp(7), Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(10), 0, 0, dp(10)) })
        val plus = tv("+", 20f, 800, Sw.WHITE).apply { gravity = Gravity.CENTER; background = round(Sw.GREEN, 9f); elevation = dpf(3f) }
        plus.setOnClickListener { v -> add(d); v.animate().scaleX(1.25f).scaleY(1.25f).setDuration(90).withEndAction { v.animate().scaleX(1f).scaleY(1f).setInterpolator(OvershootInterpolator()).setDuration(160).start() }.start() }
        tile.addView(plus, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(6), dp(6)) })
        box.addView(tile, LinearLayout.LayoutParams(MATCH_PARENT, dp(128)))
        box.addView(tv(d.serves, 9.5f, 700, 0xFF6B5800.toInt()).apply { background = round(Sw.PILL, 5f); setPadding(dp(6), dp(2), dp(6), dp(2)) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        box.addView(tv(d.name, 13f, 600).apply { minLines = 2; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.05f) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(5) })
        box.addView(tv("₹${d.price}", 15f, 800).apply { setPadding(0, dp(4), 0, dp(6)) })
        return box
    }

    private fun add(d: Dish) { cart[d.id] = (cart[d.id] ?: 0) + 1; refreshCart() }
    private fun placeOrder() { ordered = true; cart.clear(); cartBar.visibility = View.GONE; show(1) }

    // ---------- Sub-pages ----------
    private fun subHeader(title: String, sub: String?, onBack: () -> Unit): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(14), dp(16), dp(12))
        addView(FrameLayout(context).apply { background = round(Sw.WHITE, 18f, Sw.BORDER, 1); setOnClickListener { onBack() }
            addView(icon(Ic.BACK, Sw.GREEN, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(tv(title, 19f, 800)); sub?.let { addView(tv(it, 12f, 500, Sw.GREY)) } }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    /** "View all": full category as a two-column grid. Back returns to Home (system Back too). */
    private fun openCategory(cat: Category) {
        onSubBack = { show(0) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Sw.BG) }
        col.addView(subHeader(cat.title, "${cat.dishes.size} items") { show(0) })
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(96)) }
        cat.dishes.chunked(2).forEach { pair ->
            val r = LinearLayout(this)
            pair.forEach { d -> r.addView(card(d).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
            if (pair.size == 1) r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            grid.addView(r)
        }
        sv.addView(grid); col.addView(sv, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setPage(col, true)
    }

    /** Local, offline Help centre: topics, expandable answers, and a canned "chat" reply. No network, no Swish content. */
    private fun openHelp() {
        onSubBack = { show(tab) }
        val faqs = linkedMapOf(
            "Orders" to listOf("Where is my order?" to "Open the Orders tab. The map shows the rider moving along the route and the arrival estimate. (Demo data.)",
                "Can I change my order?" to "In this demo, orders are placed locally and cannot be edited after you tap “Place mock order”."),
            "Payments" to listOf("How do I pay?" to "This demo has no payment step. Nothing is charged and no payment provider is contacted.",
                "Where are my offers?" to "Banners on Home show mock offers such as DEMO50. They have no real value."),
            "Security" to listOf("Why was my installation blocked?" to "Additional installations (for example a second copy in a work or clone profile) must be approved from your primary installation. Ask the owner to approve it, then tap “Check again”.",
                "Why is there no login screen?" to "The startup security gateway verifies this installation silently each time the app opens. You only see a screen if something needs your attention."))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Sw.BG) }
        col.addView(subHeader("Help", "Demo help centre · works offline") { show(tab) })
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(24)) }
        val reply = tv("", 13f, 600, Sw.DEEP).apply { background = round(Sw.MINT, 12f); setPadding(dp(14), dp(12), dp(14), dp(12)); visibility = View.GONE }
        faqs.forEach { (topic, items) ->
            body.addView(tv(topic, 15f, 800).apply { setPadding(0, dp(14), 0, dp(8)) })
            items.forEach { (q, a) ->
                val ans = tv(a, 13f, 500, Sw.GREY).apply { visibility = View.GONE; setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.1f) }
                val chev = icon(Ic.CHEVRON_DOWN, Sw.GREEN, 18)
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(Sw.WHITE, 14f, Sw.BORDER, 1); setPadding(dp(14), dp(12), dp(14), dp(12)) }
                val qr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                qr.addView(tv(q, 14f, 700), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); qr.addView(chev)
                row.addView(qr); row.addView(ans)
                row.setOnClickListener { val open = ans.visibility != View.VISIBLE; ans.visibility = if (open) View.VISIBLE else View.GONE; chev.rotation = if (open) 180f else 0f }
                body.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
            }
        }
        body.addView(tv("Still need help?", 15f, 800).apply { setPadding(0, dp(16), 0, dp(8)) })
        body.addView(tv("Chat with support (demo)", 15f, 800, Sw.WHITE).apply { gravity = Gravity.CENTER; background = round(Sw.GREEN, 12f); setPadding(0, dp(13), 0, dp(13))
            setOnClickListener { reply.text = "Demo support: thanks for reaching out! This is a local mock reply — no message was sent anywhere."; reply.visibility = View.VISIBLE } })
        body.addView(reply, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        sv.addView(body); col.addView(sv, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setPage(col, false)
    }

    // ---------- Orders: mock tracking ----------
    private fun ordersPage(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Sw.BG) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(14), dp(16), dp(12)) }
        bar.addView(FrameLayout(this).apply { background = round(Sw.WHITE, 18f, Sw.BORDER, 1); setOnClickListener { show(0) }
            addView(icon(Ic.BACK, Sw.GREEN, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })
        bar.addView(tv("Order status", 19f, 800), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val help = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(Sw.WHITE, 16f, Sw.GREEN, 1); setPadding(dp(12), dp(6), dp(14), dp(6)); setOnClickListener { openHelp() } }
        help.addView(icon(Ic.HEADSET, Sw.GREEN, 16)); help.addView(tv("Help", 13f, 700, Sw.GREEN).apply { setPadding(dp(5), 0, 0, 0) }); bar.addView(help)
        col.addView(bar)
        if (!ordered) { col.addView(tv("No active order. Add dishes on Home and tap “Place mock order”.", 15f, 600, Sw.GREY).apply { setPadding(dp(16), dp(24), dp(16), 0) }); return col }
        val mapBox = FrameLayout(this).apply { clipRound(dpf(18f)) }
        mapBox.addView(MockMap(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        mapBox.addView(FrameLayout(this).apply { background = round(Sw.WHITE, 14f); elevation = dpf(2f); setOnClickListener { openMap() }
            addView(icon(Ic.EXPAND, Sw.GREY, 16), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)) }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(10), 0) })
        val eta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = round(Sw.WHITE, 12f); elevation = dpf(3f); setPadding(dp(22), dp(7), dp(22), dp(8)) }
        eta.addView(tv("ARRIVING IN", 9f, 800, Sw.GREY).apply { letterSpacing = 0.1f }); eta.addView(tv("9 minutes", 17f, 900))
        mapBox.addView(eta, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) })
        mapBox.setOnClickListener { openMap() }
        col.addView(mapBox, LinearLayout.LayoutParams(MATCH_PARENT, dp(250)).apply { setMargins(dp(16), 0, dp(16), dp(12)) })
        val prog = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progressTintList = android.content.res.ColorStateList.valueOf(Sw.GREEN) }
        col.addView(prog, LinearLayout.LayoutParams(MATCH_PARENT, dp(6)).apply { setMargins(dp(16), 0, dp(16), dp(12)) })
        ValueAnimator.ofInt(5, 70).apply { duration = 4000; addUpdateListener { prog.progress = it.animatedValue as Int }; start() }
        val addr = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(16), dp(10)) }
        addr.addView(tv("Delivering to", 12.5f, 600, Sw.GREY)); addr.addView(tv("  Home", 12.5f, 800)); addr.addView(icon(Ic.PIN, Sw.GREEN, 14).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(dp(6), 0, dp(3), 0) })
        addr.addView(tv("Demo Street, Bengaluru", 12.5f, 600, Sw.GREY)); col.addView(addr)
        fun status(k: Ic, a: String, b: String, c: Int) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(c, 14f); setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(FrameLayout(context).apply { background = round(Sw.WHITE, 17f); addView(icon(k, Sw.DEEP, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)) }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(12) })
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(tv(a, 14f, 700)); addView(tv(b, 12f, 500, Sw.GREY)) }) }
        col.addView(status(Ic.CHEF, "Chef Demo & team", "have prepared your order", Sw.PILL), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), 0, dp(16), dp(8)) })
        col.addView(status(Ic.PIN, "Rider Demo", "is on the way to deliver", Sw.MINT), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), 0, dp(16), 0) })
        return col
    }

    // ---------- Account (shows the gateway-protected call) ----------
    private fun accountPage(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Sw.BG); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        col.addView(tv("Account", 20f, 800))
        col.addView(tv("Installation verified at startup by the security gateway. This screen is only reachable after verification.", 13.5f, 500, Sw.GREY).apply { setPadding(0, dp(8), 0, dp(16)) })
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(Sw.WHITE, 16f, Sw.BORDER, 1); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        card.addView(tv("Demo user", 16f, 700)); card.addView(tv("swish-security-demo · mock profile", 12.5f, 500, Sw.GREY))
        val btn = tv("Call protected API", 15f, 800, Sw.WHITE).apply { gravity = Gravity.CENTER; background = round(Sw.GREEN, 12f); setPadding(0, dp(13), 0, dp(13)); setOnClickListener { callProtected() } }
        card.addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        accountResult = tv("", 12.5f, 500, Sw.GREY).apply { setPadding(0, dp(10), 0, 0) }
        card.addView(accountResult)
        col.addView(card)
        val helpRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(Sw.WHITE, 16f, Sw.BORDER, 1); setPadding(dp(16), dp(14), dp(16), dp(14)); setOnClickListener { openHelp() } }
        helpRow.addView(icon(Ic.HEADSET, Sw.GREEN, 20)); helpRow.addView(tv("Help & support", 15f, 700).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); helpRow.addView(icon(Ic.CHEVRON_RIGHT, Sw.GREY, 18))
        col.addView(helpRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        return col
    }

    // ---------- Voice search (Android SpeechRecognizer; RECORD_AUDIO is requested only when the mic is tapped) ----------
    private fun onMicClick() {
        if (listening) { stopListening(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening()
        else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListening()
        else hint(if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) "Microphone permission is needed for voice search."
                  else "Microphone access is off. Enable it in Settings > Apps > Swish Security Demo > Permissions, or type to search.")
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { hint("Speech recognition is not available on this device. Type to search."); return }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { setListening(true); hint("Listening…") }
                override fun onResults(res: Bundle?) {
                    setListening(false)
                    val text = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    if (text.isEmpty()) hint("Did not catch that. Try again.") else { hint(null); searchBox?.setText(text); searchBox?.setSelection(text.length) }
                }
                override fun onError(code: Int) { setListening(false); hint(when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Did not catch that. Try again."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed for voice search."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "Voice search needs the speech service; try again or type."
                    else -> "Voice search is not available right now. Type to search." }) }
                override fun onBeginningOfSpeech() {}; override fun onRmsChanged(v: Float) {}; override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}; override fun onPartialResults(b: Bundle?) {}; override fun onEvent(t: Int, b: Bundle?) {}
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName))
        }
    }

    private fun stopListening() { recognizer?.cancel(); setListening(false); hint(null) }
    private fun setListening(on: Boolean) { listening = on; micIcon?.tint(if (on) Sw.GREEN else Sw.GREY) }
    private fun hint(msg: String?) { micHint?.let { it.text = msg.orEmpty(); it.visibility = if (msg == null) View.GONE else View.VISIBLE } }
    override fun onPause() { super.onPause(); if (listening) stopListening() }
    override fun onDestroy() { recognizer?.destroy(); recognizer = null; super.onDestroy() }

    // ---------- Expanded mock tracking map ----------
    private fun openMap() {
        onSubBack = { show(1) }
        val page = FrameLayout(this).apply { setBackgroundColor(Sw.BG) }
        page.addView(MockMap(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        page.addView(FrameLayout(this).apply { background = round(Sw.WHITE, 20f, Sw.BORDER, 1); elevation = dpf(3f); setOnClickListener { show(1) }
            addView(icon(Ic.BACK, Sw.GREEN, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)) }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.START).apply { setMargins(dp(14), dp(14), 0, 0) })
        page.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(Sw.WHITE, 16f); elevation = dpf(3f); setPadding(dp(12), dp(8), dp(14), dp(8))
            addView(icon(Ic.HEADSET, Sw.GREEN, 16)); addView(tv("Help", 13f, 700, Sw.GREEN).apply { setPadding(dp(5), 0, 0, 0) }); setOnClickListener { openHelp() } },
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(18), dp(14), 0) })
        val sheet = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(Sw.WHITE, 20f); elevation = dpf(8f); setPadding(dp(18), dp(16), dp(18), dp(18)) }
        sheet.addView(tv("ARRIVING IN", 10f, 800, Sw.GREY).apply { letterSpacing = 0.1f }); sheet.addView(tv("9 minutes", 24f, 900))
        sheet.addView(tv("Rider Demo is on the way · Demo Street, Bengaluru", 13f, 600, Sw.GREY).apply { setPadding(0, dp(4), 0, dp(10)) })
        val prog = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 70; progressTintList = android.content.res.ColorStateList.valueOf(Sw.GREEN) }
        sheet.addView(prog, LinearLayout.LayoutParams(MATCH_PARENT, dp(6)))
        sheet.addView(tv("Mock map · no real location or map data", 11f, 600, Sw.GREY).apply { setPadding(0, dp(10), 0, 0) })
        page.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
        setPage(page, false)
    }

    private fun callProtected() = thread {
        val r = try { Gateway.client(this).signed("GET", "/v1/protected/ping") } catch (e: Exception) { null }
        runOnUiThread { accountResult?.text = r?.let { "Protected API: HTTP ${it.code} ${it.json}" } ?: "Network error" }
    }
}
