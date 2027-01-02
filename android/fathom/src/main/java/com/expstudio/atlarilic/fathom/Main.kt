package com.expstudio.atlarilic.fathom

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Main : Screen() {
    private var talk = JSONArray(); private var id = 0L; private var busy = false; private var serving = false; private var model: JSONObject? get() = Models.info; set(v) { Models.info = v; if (v == null) Models.now = null }; private var live: TextView? = null; private var status: TextView? = null; private var end: JSONObject? = null; private var column: Col? = null
    private val chats get() = File(filesDir, "chats").apply { mkdirs() }
    override fun tools(p: Page): List<Triple<Int, String, () -> Unit>> = if (stack.size > 1) emptyList() else listOf(Triple(R.drawable.ic_plus, "New chat", { tool("c_new") }), Triple(R.drawable.ic_more, "Menu", { menu() }))
    private val box: LinearLayout by lazy { LinearLayout(this).apply { gravity = Gravity.BOTTOM; setPadding(dp(14), dp(6), dp(14), dp(10)) } }
    private lateinit var input: EditText
    override val bottom: View? get() { if (stack.size > 1 || model == null) return null; if (box.childCount == 0) { val c = Col(this).apply { setPadding(0, 0, 0, 0) }; input = c.field("Ask anything", lines = 1).apply { inputType = 0x24001; maxLines = 6 }; box.addView(c, LinearLayout.LayoutParams(0, -2, 1f)); box.addView(iconButton(R.drawable.ic_send, "Send") { if (busy) tool("c_stop") else send(input.text.toString()) }.apply { background = pearl(Pearl.look.accent, 27); setColorFilter(Pearl.look.onAccent) }, LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginStart = dp(8); bottomMargin = dp(5) }) }; (box.getChildAt(1) as ImageButton).run { setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_send); contentDescription = if (busy) "Stop" else "Send" }; return box }

    override fun home(): Page = Page("AI Chat") {
        column = this; live = null; status = null
        row("Atla", if (Atla.lacks(this@Main) == null) "Your helper. Sees the screen and does things for you" else "Your helper. Tap to set it up", R.drawable.mark_fathom) { atla() }
        if (model == null) return@Page start()
        if (P.b("stats")) status = text(line())
        if (talk.length() == 0) { put(View(context), 0, context.dp(40)); text("Everything stays on this phone. No account, no internet needed.") }
        for (m in talk.objects()) bubble(m.getString("role"), m.getString("content"))
        if (busy) live = bubble("assistant", "")
    }
    private fun Col.bubble(role: String, t: String): TextView { val me = role == "user"; return label(shown(t), 16.5f, if (me) Pearl.look.ink else Pearl.look.ink).also { v -> v.setTextIsSelectable(true); v.background = if (me) pearl(Pearl.look.soft, 22) else null; v.setPadding(dp(if (me) 16 else 6), dp(11), dp(if (me) 16 else 6), dp(11)); addView(v, LinearLayout.LayoutParams(if (me) -2 else -1, -2).apply { gravity = if (me) Gravity.END else Gravity.START; topMargin = dp(5); bottomMargin = dp(5); if (me) marginStart = dp(48) }) } }
    /** Simple formatting: bold and code, and thinking kept apart from the answer. */
    private fun shown(t: String): CharSequence {
        val x = t.replace(Regex("<think>\\s*</think>\\s*"), "").replace("<think>", "Thinking\n").replace("</think>", "\n\n"); val s = android.text.SpannableStringBuilder(); var i = 0
        for (m in Regex("```\\w*\\n?([\\s\\S]*?)```|`([^`\\n]+)`|\\*\\*([^*\\n]+)\\*\\*").findAll(x)) { s.append(x, i, m.range.first); val a = s.length; val code = m.groupValues[1].ifEmpty { m.groupValues[2] }; s.append(code.ifEmpty { m.groupValues[3] }); s.setSpan(if (code.isNotEmpty()) android.text.style.TypefaceSpan("monospace") else android.text.style.StyleSpan(1), a, s.length, 33); i = m.range.last + 1 }
        return s.append(x, i, x.length)
    }
    private fun line(): String { val m = model ?: return ""; val how = if (m.getBoolean("streaming")) "streaming from storage" else "running in memory"; val e = end; return "${m.getString("name")}, $how" + if (e != null && e.has("speed")) "  ·  %.1f words or word pieces a second, %s of memory".format(e.getDouble("speed"), size(e.getLong("ram"))) else "" }
    private fun Col.start() {
        val h = Models.have(this@Main); Models.busy?.let { row("Getting $it", size(Models.got), R.drawable.ic_download) { tool("m_get") } }
        if (h.isEmpty()) { text("AI Chat runs models on the phone itself. Models bigger than the phone's memory work too: they stream from storage in small pieces, which is slower but has no memory limit."); button("Get a model", icon = R.drawable.ic_download) { tool("m_get") }; button("Use a model file", false) { tool("m_import") } }
        else { text("Choose a model to talk to."); for (f in h) row(f.name.removeSuffix(".gguf"), size(f.length()) + if (P.s("mode") == "fast" || P.s("mode") == "auto" && Models.fits(this@Main, f)) ", runs in memory" else ", streams from storage", R.drawable.ic_chip) { load(f) }; button("Get another model", false, R.drawable.ic_download) { tool("m_get") } }
        head("Options"); settings(this)
    }
    override fun onCreate(b: Bundle?) { super.onCreate(b); id = System.currentTimeMillis(); if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2); if (Models.info == null) P.data("model")?.let { File(Models.dir(this), it) }?.takeIf { it.exists() && P.data("crash") == null }?.let(::load); P.save("crash", null); take(intent) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i) }
    private var waiting: String? = null
    private fun take(i: Intent) { if (i.getStringExtra("page") == "atla") { i.removeExtra("page"); while (stack.size > 1) stack.removeAt(1); atla() }; val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString() ?: return; i.removeExtra(Intent.EXTRA_TEXT); i.removeExtra(Intent.EXTRA_PROCESS_TEXT); waiting = t; if (model != null) fill() }
    private fun fill() { waiting?.let { if (stack.size == 1 && bottom != null) { input.setText(it); input.setSelection(it.length); waiting = null } } }
    private fun load(f: File) { val d = sheet("Loading ${f.name.removeSuffix(".gguf")}") { text("A model that runs in memory is read once now. A streaming one starts at once.") }; P.save("crash", "1"); Native.run({ Models.load(this, f) }, { P.save("crash", null); d.dismiss(); note("That model cannot run here: $it") }) { P.save("crash", null); P.save("model", f.name); model = it; end = null; d.dismiss(); while (stack.size > 1) stack.removeAt(1); render(); fill() } }

    private fun send(t: String) {
        if (t.isBlank() || busy) return; talk.put(JSONObject().put("role", "user").put("content", t.trim())); input.setText(""); save(); answer()
    }
    private fun answer() {
        val sys = P.s("system"); val m = ArrayList<List<String>>(); if (sys.isNotEmpty()) m.add(listOf("system", sys)); talk.objects().forEach { m.add(listOf(it.getString("role"), it.getString("content").substringAfter("</think>").trim())) }
        val seed = P.i("seed").let { if (it == 0) (System.nanoTime() ushr 8) or 1 else it.toLong() }
        runCatching { Native.ask("fathom.ask", "messages" to m, "max" to P.i("max"), "temp" to P.i("temp") / 100.0, "top_p" to P.i("top_p") / 100.0, "top_k" to P.i("top_k"), "repeat" to P.i("repeat") / 100.0, "seed" to seed, "guess" to P.i("guess"), "think" to P.b("think")) }.onFailure { return note(it.message ?: "") }
        busy = true; Work.on(this, "Writing an answer"); if (P.b("awake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); render(); down(); poll()
    }
    private fun down() { (column?.parent as? ScrollView)?.let { s -> s.post { s.fullScroll(View.FOCUS_DOWN) } } }
    private fun poll() {
        val p = runCatching { Native.obj("fathom.poll") }.getOrNull(); val t = p?.optString("text") ?: ""; val v = live
        if (v != null && p != null) { val s = v.parent?.parent as? ScrollView; val stick = s != null && s.getChildAt(0).bottom - s.height - s.scrollY < dp(90); if (t.isNotEmpty()) v.text = shown(t) else v.text = "Reading, part ${p.getInt("layer")} of ${p.getInt("layers")}"; if (stick) down() }
        if (p != null && !p.getBoolean("done")) { Native.ui.postDelayed(::poll, 90); return }
        busy = false; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (!serving) Work.off(this); end = p?.optJSONObject("end"); if (t.isNotBlank()) { talk.put(JSONObject().put("role", "assistant").put("content", t.trim())); save() }; end?.optString("error")?.takeIf { it.isNotEmpty() && it != "stopped" }?.let(::note); if (!isFinishing && stack.size == 1) refresh()
    }
    private fun save() { if (talk.length() > 0) File(chats, "$id.json").writeText(talk.toString()) }
    private fun last() = talk.objects().lastOrNull { it.getString("role") == "assistant" }?.getString("content")
    private fun menu() = sheet("AI Chat") { d -> acts("Tools", { when (it) { "c_new" -> R.drawable.ic_plus; "c_copy" -> R.drawable.ic_copy; "c_share" -> R.drawable.ic_share; "c_history" -> R.drawable.ic_clock; "c_forget", "m_erase" -> R.drawable.ic_trash; "m_get" -> R.drawable.ic_download; "m_serve" -> R.drawable.ic_server; "c_again" -> R.drawable.ic_refresh; else -> R.drawable.ic_chip } }, keep = { when (it) { "c_stop" -> busy; "c_again", "c_copy" -> last() != null && !busy; "c_share", "c_forget" -> talk.length() > 0; "m_info", "m_unload", "m_serve" -> model != null; else -> true } }) { d.dismiss(); tool(it) }; row("Options", icon = R.drawable.ic_sliders) { d.dismiss(); open("Options") { settings(this) } } }
    private fun tool(k: String) { when (k) {
        "c_new" -> { if (busy) tool("c_stop"); talk = JSONArray(); id = System.currentTimeMillis(); end = null; render() }
        "c_again" -> { val l = talk.objects().toMutableList(); while (l.isNotEmpty() && l.last().getString("role") == "assistant") l.removeAt(l.size - 1); if (l.isNotEmpty()) { talk = JSONArray(l); answer() } }
        "c_copy" -> last()?.let { copy(it.substringAfter("</think>").trim()) }
        "c_share" -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, talk.objects().joinToString("\n\n") { (if (it.getString("role") == "user") "Me: " else "AI Chat: ") + it.getString("content") }), "Share the chat"))
        "c_history" -> open("Earlier chats") { val l = chats.listFiles()?.sortedByDescending { it.name } ?: emptyList(); if (l.isEmpty()) text("Your chats will be listed here."); for (f in l.take(100)) { val a = runCatching { JSONArray(f.readText()) }.getOrNull() ?: continue; row(a.getJSONObject(0).getString("content").take(70), day(f.nameWithoutExtension.toLong() / 1000), hold = { confirm("Delete this chat?", "It cannot be brought back.", "Delete") { f.delete(); refresh() } }) { if (busy) return@row note("Wait for the answer first"); talk = a; this@Main.id = f.nameWithoutExtension.toLong(); back(); down() } } }
        "c_forget" -> confirm("Delete this chat?", "It cannot be brought back.", "Delete") { File(chats, "$id.json").delete(); talk = JSONArray(); render() }
        "c_stop" -> runCatching { Native.ask("fathom.stop") }
        "m_get" -> open("Get a model") { text("From Hugging Face, checked after download. ${size(Models.dir(this@Main).usableSpace)} free."); Models.busy?.let { b -> val v = row("Getting $b", size(Models.got), R.drawable.ic_download, hold = null) { Models.stop = true }; text("Tap to pause."); val u = object : Runnable { override fun run() { if (v.isAttachedToWindow) { refresh() } } }; Native.ui.postDelayed(u, 2000) }
            for (o in Models.offers) { val have = File(Models.dir(this@Main), o.file).exists(); row(o.name, "${size(o.size)}. ${o.about}", if (have) R.drawable.ic_check else R.drawable.ic_download) { if (have) load(File(Models.dir(this@Main), o.file)) else if (Models.busy != null) note("One download at a time") else confirm("Get ${o.name}?", "${size(o.size)} will be downloaded. Use Wi-Fi if you pay for data.", "Download") { Work.on(this@Main, "Getting ${o.name}"); Native.run({ Models.fetch(this@Main, o) }, { Work.off(this@Main); note(it); refresh() }) { Work.off(this@Main); note("${o.name} is ready"); refresh() }; Native.ui.postDelayed(::refresh, 600) } } }; button("Use a model file", false) { tool("m_import") } }
        "m_import" -> { note("Pick a .gguf file"); @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 3) }
        "m_info" -> Native.run({ Native.obj("fathom.info", "path" to File(Models.dir(this), P.data("model")!!).path) }, ::note) { i -> sheet(i.getString("name").ifEmpty { "Model" }) { text("Family ${i.getString("family")}\nSize ${size(i.getLong("bytes"))}\n${line()}"); end?.let { e -> if (e.has("read")) text("Read from storage so far: ${size(e.getLong("read"))}\nGuesses that were right: ${e.getInt("accepted")} of ${e.getInt("guessed")}") } } }
        "m_erase" -> open("Delete a model") { for (f in Models.have(this@Main)) row(f.name, size(f.length()), R.drawable.ic_trash, tint = Pearl.look.danger) { confirm("Delete ${f.name}?", "This frees ${size(f.length())}.", "Delete") { if (P.data("model") == f.name) tool("m_unload"); f.delete(); if (f.name == Near.brain.file) File(Models.dir(this@Main), Models.EYES).delete(); refresh() } } }
        "m_unload" -> { if (serving) serve(false); Native.ask("fathom.unload"); model = null; P.save("model", null); render() }
        "m_serve" -> open("Serve the model") { text("Other apps can use this model through the same kind of address as the big AI services. Choose \"OpenAI compatible\" in the app and enter this address."); val s = Native.obj("fathom.serving"); switch("Serve ${model?.optString("name") ?: "the model"}", "", serving) { serve(it); refresh() }; if (serving) { val a = "http://${if (P.b("api_lan") && !s.isNull("ip")) s.getString("ip") else "127.0.0.1"}:${P.i("api_port")}/v1"; row(a, "Tap to copy", R.drawable.ic_copy) { copy(a) }; text("${count(s.getInt("asked"), "question")} answered.") }; P.all.filter { it.app == "fathom" && it.group == "Server" }.forEach { settingRow(this, it) { if (serving) serve(true) } }; text("Traffic is not encrypted, so only allow other devices on a network you trust.") }
        "at_go" -> startActivity(Intent(this, Pop::class.java))
        "at_key" -> key()
        "at_model" -> { val s = Atla.service(); models(s) { l -> if (l.isEmpty()) ask("Model", "Name of the model", P.data("model.$s") ?: "") { P.save("model.$s", it.trim().ifEmpty { null }); again() } else choose("Model", l, P.data("model.$s")) { i -> P.save("model.$s", l[i]); again() } } }
        "at_notes" -> open("What Atla remembers") { val l = Notes.all(); text(if (l.isEmpty()) "Nothing yet. Say \"remember that...\" and it will ask before it keeps something." else "Tap a note to delete it."); for (n in l) row(n, icon = R.drawable.ic_book) { confirm("Forget this?", n, "Forget") { Notes.drop(n); refresh() } } }
        // Any app with an assist screen may be the phone's digital assistant. Android lets only the person choose it, on its own page.
        "at_side" -> { note("Choose AI Chat as the digital assistant app"); val l = listOf(Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS), Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(android.provider.Settings.ACTION_SETTINGS))
            l.firstOrNull { runCatching { startActivity(it) }.isSuccess } }
        "at_eyes" -> if (Eyes.now != null) Eyes.now?.disableSelf().also { Native.ui.postDelayed({ refresh() }, 600) } else confirm("Let Atla use this phone?", "Atla can then see what is on the screen and tap and type for you, but only while you have given it something to do. Android calls this an accessibility service and warns about it, which is right: switch it on only if you want this. On the next page open \"Atla\" and switch it on.", "Open settings") { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        else -> error("No code for $k")
    } }
    // --- Atla ---
    private fun atla() = open("Atla") {
        val s = Atla.service(); val lack = Atla.lacks(this@Main); val hands = Eyes.now != null; val own = ours
        put(Orb(context).apply { setOnClickListener { poke(); tool("at_go") } }, 2, context.dp(140))
        text(lack ?: "Ready. Open it with its button in the water panel, a gesture of the home screen, its tile, or hold the home or power key if your phone offers that.", if (lack != null) Pearl.look.danger else Pearl.look.muted)
        button("Ask Atla", icon = R.drawable.ic_mic) { tool("at_go") }
        head("The AI behind it"); settingRow(this, P.def("a_service")) { refresh() }
        when (s) {
            "local" -> { val b = Near.brain; val have = Near.model(context) != null; val free = Models.ram(context).totalMem; row(b.name, Models.busy?.let { "$it, ${size(Models.got)}" } ?: if (!have) "${size(b.size + 370320064)}. Tap to get it" else if (Models.fits(context, Near.model(context)!!)) "Here. It fits in memory" else "Here. It streams from storage, which is slow", if (have) R.drawable.ic_check else R.drawable.ic_download) { tool("m_get") }
                text("Nothing leaves the phone. Honestly: with ${size(free)} of memory each step takes " + (if (free > 7_500_000_000) "tens of seconds" else "minutes") + ". A key for a big AI is much faster and smarter.") }
            else -> { if (s == "own") settingRow(this, P.def("a_url")) { refresh() }; row("Key for this AI", if (Keys.has(s)) "Saved, locked by this phone" else if (s == "own") "Not set. Many own servers need none" else "Not set", R.drawable.ic_key) { tool("at_key") }; row("Model", P.data("model.$s") ?: (Native.ask("atla.first", "service" to s) as String).ifEmpty { "Not picked" }, R.drawable.ic_chip) { tool("at_model") }
                text("While Atla works, what you ask and pictures of your screen go to ${if (s == "own") "your server" else nice(P.s("a_service"))}, and its maker may charge for them. Protected screens such as bank apps stay black.") }
        }
        if (!own) { head("This phone"); row("Let Atla use this phone", if (hands) "On. It looks and taps only while you have given it something to do" else "Off. It can only chat", if (hands) R.drawable.ic_check else R.drawable.ic_eye) { tool("at_eyes") }
            row("Hold the side key for Atla", if (side()) "On. Holding the side key or home button opens Atla" else "Pick AI Chat as the phone's digital assistant, then holding the side key opens Atla", if (side()) R.drawable.ic_check else R.drawable.ic_power) { tool("at_side") } }
        head("How it behaves"); for (k in listOf("a_quick", "a_cool", "a_listen", "a_speak", "a_ask_all", "a_steps", "a_think", "a_pictures", "a_look", "a_about")) if (k != "a_look" || s == "local") settingRow(this, P.def(k)) {}
        row("What Atla remembers", count(Notes.all().size, "note"), R.drawable.ic_book) { tool("at_notes") }
        text("Before it pays, buys, sends, deletes, installs or signs in, Atla always asks you. Passwords it leaves to you. Stop is always on the screen. It can make mistakes, so keep an eye on it.")
    }
    /** True when Atla is the phone's digital assistant. */
    private fun side() = android.os.Build.VERSION.SDK_INT >= 29 && runCatching { getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) }.getOrDefault(false)
    private val ours by lazy { packageManager.hasSystemFeature("com.expstudio.atlarilic.os") }
    private fun key() { val s = Atla.service(); val where = mapOf("gemini" to "aistudio.google.com/apikey", "claude" to "platform.claude.com", "chatgpt" to "platform.openai.com/api-keys", "openrouter" to "openrouter.ai/keys")[s]
        ask("Key for ${nice(P.s("a_service"))}", if (where == null) "Key" else "From $where", "", "Save", true) { k -> if (k.isBlank()) { if (Keys.has(s)) confirm("Remove this key?", "Atla cannot use this AI without one.", "Remove") { Keys.put(s, ""); again() } } else { Keys.put(s, k); again(); models(s) { note("The key works") } } } }
    private fun again() { Atla.tell(this, "new"); refresh() }
    private fun models(s: String, f: (List<String>) -> Unit) = Native.run({ val (c, t, _) = Net.ask(Native.obj("atla.models", "service" to s, "url" to if (s == "own") P.s("a_url") else "", "key" to Keys.get(s))); if (c == 0) throw EngineError("No connection to the AI"); if (c != 200) throw EngineError(if (c in listOf(400, 401, 403)) "The AI did not accept this key" else "The AI answered with error $c"); Native.arr("atla.models_read", "service" to s, "text" to t).strings() }, ::note, f)
    private fun serve(on: Boolean) { serving = runCatching { if (on) Native.ask("fathom.serve", "port" to P.i("api_port"), "lan" to P.b("api_lan"), "key" to P.s("api_key")) else Native.ask("fathom.unserve"); on }.getOrElse { note(it.message ?: ""); false }; if (serving) Work.on(this, "Serving the model to other apps") else Work.off(this) }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) { val u: Uri = d?.data ?: return; val n = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringAfterLast('/') ?: "model.gguf"
        if (!n.endsWith(".gguf")) return note("AI Chat uses .gguf files"); note("Copying $n"); Work.on(this, "Copying $n"); Native.run({ val f = File(Models.dir(this), n); try { contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it, 1 shl 20) } }; Native.obj("fathom.info", "path" to f.path) } catch (e: Exception) { f.delete(); throw e }; f }, { Work.off(this); note("That file cannot be used: $it") }) { Work.off(this); load(it) } }
}
