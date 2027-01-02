package com.expstudio.atlarilic.fathom

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*

/** The pop-up: a drop of water over whatever is open. Say or type what you want, and it gets out of the way. */
class Pop : Activity() {
    private lateinit var orb: Orb; private lateinit var input: EditText; private lateinit var talk: Col; private lateinit var sheet: Col; private lateinit var mic: ImageButton; private lateinit var state: TextView; private var ear: Ear? = null; private var spoken = false
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); shown = true; if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        val l = Pearl.look; sheet = Col(this).apply { background = pearl(l.ground, 36); setPadding(dp(18), dp(10), dp(18), dp(16)); isClickable = true }
        orb = Orb(this); sheet.addView(FrameLayout(this).apply { addView(orb.apply { setOnClickListener { orb.poke(); if (ear?.open == true) ear?.finish() else listen() } }, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER)); addView(iconButton(R.drawable.ic_sliders, "Atla's settings") { startActivity(Intent(this@Pop, Main::class.java).putExtra("page", "atla")); finish() }, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.END or Gravity.TOP)); addView(iconButton(R.drawable.ic_plus, "Start over") { Atla.tell(this@Pop, "new"); fill() }, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.START or Gravity.TOP)) })
        state = label("", 15f, l.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(6)) }; sheet.addView(state, LinearLayout.LayoutParams(-1, -2))
        talk = Col(this).apply { setPadding(0, 0, 0, 0) }; val sv = object : ScrollView(this) { override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels * 2 / 5, View.MeasureSpec.AT_MOST)) }.apply { addView(talk); isVerticalScrollBarEnabled = false }; sheet.addView(sv)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }; val c = Col(this).apply { setPadding(0, 0, 0, 0) }; input = c.field("Ask, or say what to do") { go() }.apply { inputType = 0x24001; maxLines = 4; imeOptions = 4; setHorizontallyScrolling(false) }
        row.addView(c, LinearLayout.LayoutParams(0, -2, 1f)); mic = iconButton(R.drawable.ic_mic, "Speak") { if (ear?.open == true) ear?.finish() else listen() }; row.addView(mic, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginStart = dp(8) }); row.addView(iconButton(R.drawable.ic_send, "Send") { go() }, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginStart = dp(6) }); sheet.addView(row)
        val root = FrameLayout(this).apply { setOnClickListener { finish() }; addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)) }
        root.setOnApplyWindowInsetsListener { v, i -> if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()).let { v.setPadding(dp(8) + it.left, it.top, dp(8) + it.right, it.bottom + dp(8)) } else @Suppress("DEPRECATION") v.setPadding(dp(8), 0, dp(8), i.systemWindowInsetBottom + dp(8)); i }
        setContentView(root); if (Pearl.look.motion > 0) { sheet.translationY = dpf(120); sheet.alpha = 0f; sheet.animate().translationY(0f).alpha(1f).setDuration(Pearl.ms(340)).setInterpolator(android.view.animation.OvershootInterpolator(.9f)).start() }; orb.post { orb.poke() }
        Talk.told = told; fill(); intent.getStringExtra("text")?.let { input.setText(it) }; intent.getStringExtra("ask")?.let { q -> if (Atla.lacks(this) == null) { Atla.send(this, q.take(12000), false, intent.getStringExtra("shown")?.take(200)); intent.removeExtra("ask") } }
        if (Atla.lacks(this) == null && P.b("a_listen") && Ear.can(this) && !Atla.working && input.text.isEmpty()) listen() else if (Atla.lacks(this) == null) input.requestFocus()
    }
    private val told = { if (!isFinishing) fill() }
    private fun fill() {
        talk.removeAllViews(); val l = Pearl.look; val lack = Atla.lacks(this); orb.busy = Atla.working; state.text = if (Atla.working) Talk.state.ifEmpty { "Working" } else if (ear?.open == true) "I am listening" else if (Talk.lines.isEmpty()) "Hi, I am Atla" else ""; state.visibility = if (state.text.isEmpty()) View.GONE else View.VISIBLE
        if (lack != null) { talk.text(lack); talk.button("Set up Atla", icon = R.drawable.ic_sliders) { startActivity(Intent(this, Main::class.java).putExtra("page", "atla")); finish() }; return }
        for (x in Talk.lines.takeLast(12)) { val me = x.who == "me"; val v = label(x.text, 16f); v.setTextIsSelectable(true); v.setPadding(dp(14), dp(9), dp(14), dp(11)); if (me) v.background = pearl(l.soft, 20); talk.addView(v, LinearLayout.LayoutParams(-2, -2).apply { gravity = if (me) Gravity.END else Gravity.START; topMargin = dp(4); bottomMargin = dp(4) }) }
        if (Atla.working) talk.button("Stop", false, R.drawable.ic_stop) { Atla.tell(this, "stop") }
        else if (Talk.lines.isEmpty()) for (s in listOf("Open YouTube and scroll Shorts for 10 minutes", "What is on my screen?", "Set an alarm for 7:00")) talk.row(s, icon = R.drawable.ic_drop) { input.setText(s); go() }
        (talk.parent as? ScrollView)?.let { s -> s.post { s.fullScroll(View.FOCUS_DOWN) } }
    }
    private fun listen() {
        if (Atla.lacks(this) != null) return
        if (!Ear.can(this)) { Toast.makeText(this, "This phone has no speech service. Use the microphone of your keyboard, or add a Gemini key.", Toast.LENGTH_LONG).show(); return }
        if (checkSelfPermission("android.permission.RECORD_AUDIO") != 0) { requestPermissions(arrayOf("android.permission.RECORD_AUDIO"), 4); return }
        ear = Ear(this, { orb.hear(it) }, { input.setText(it) }, { t, err -> ear = null; mic.setColorFilter(Pearl.look.ink); err?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }; if (t.isNotBlank()) { input.setText(t); spoken = true; go() } else fill() }).also { it.start() }; mic.setColorFilter(Pearl.look.accent); fill()
    }
    override fun onRequestPermissionsResult(q: Int, p: Array<String>, r: IntArray) { if (q == 4 && r.firstOrNull() == 0) listen() else input.requestFocus() }
    private fun go() {
        val t = input.text.toString(); if (t.isBlank() || Atla.lacks(this) != null) return; ear?.drop(); ear = null; input.setText(""); val s = spoken; spoken = false
        // The pop-up leaves before Atla looks, so it sees the app and not itself.
        Native.run({ Body.here(this) != null }) { can -> if (can) { finish(); Native.ui.postDelayed({ Atla.send(applicationContext, t, s) }, 420) } else Atla.send(this, t, s) }
    }
    override fun finish() { super.finish(); if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out) else @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out) }
    override fun onStart() { super.onStart(); shown = true; Tilt.start(this) }
    override fun onStop() { super.onStop(); shown = false; Tilt.stop(this); ear?.drop(); ear = null; if (!isChangingConfigurations) finish() }
    override fun onDestroy() { if (Talk.told === told) Talk.told = null; super.onDestroy() }
    companion object { @Volatile var shown = false }
}
