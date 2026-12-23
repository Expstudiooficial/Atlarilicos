package com.expstudio.atlarilic.kit

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** One line of features.tsv. */
class Feature(val app: String, val group: String, val key: String, val type: String, val default: String, val options: String, val title: String) {
    /** "@" stands for every gesture action. */
    val choices: List<String> by lazy { options.split('|').flatMap { o -> if (o == "@") P.all.filter { it.type == "act" && it.group == "Gesture action" && it.key != "a_menu" }.map { it.key } else listOf(o) } }
    val range get() = options.split("..").let { it[0].toInt()..it[1].toInt() }
}

/** Settings. The registry is the only list of what exists, so a setting cannot be used without being shown. */
object P {
    lateinit var sp: SharedPreferences; private set
    lateinit var all: List<Feature>; private set
    private lateinit var by: Map<String, Feature>
    var app = ""; private set

    fun init(c: Context) {
        if (::sp.isInitialized) return
        app = c.packageName.substringAfterLast('.')
        sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
        all = c.assets.open("features.tsv").bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> l.split('\t').let { Feature(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) } }
        by = all.filter { it.app == app }.associateBy { it.key }
    }
    fun def(k: String) = by[k] ?: error("No feature named $k in $app")
    /** How a choice reads on screen. */
    fun say(v: String) = by[v]?.title ?: v.replace('_', ' ').replaceFirstChar { it.uppercase() }
    fun b(k: String) = sp.getString(k, null)?.toBoolean() ?: def(k).default.toBoolean()
    fun i(k: String): Int { val d = def(k); return (sp.getString(k, null)?.toIntOrNull() ?: d.default.toInt()).coerceIn(d.range) }
    fun s(k: String): String { val d = def(k); val v = sp.getString(k, null) ?: return d.default; return if (d.type == "pick" && v !in d.choices) d.default else v }
    fun set(k: String, v: Any) { def(k); sp.edit().putString(k, v.toString()).apply() }
    fun reset(k: String) = sp.edit().remove(k).apply()

    /** Free-form saved data that is not a setting. */
    fun data(k: String): String? = sp.getString("data.$k", null)
    fun save(k: String, v: String?) = sp.edit().putString("data.$k", v).apply()

    fun export(): JSONObject = JSONObject().also { o -> sp.all.forEach { (k, v) -> if (!k.startsWith("data.secret")) o.put(k, v.toString()) } }
    /** Only known settings and data are accepted, and values are checked again when read. */
    fun import(o: JSONObject) { val e = sp.edit(); o.keys().forEach { k -> if (k in by || k.startsWith("data.") && !k.startsWith("data.secret")) e.putString(k, o.getString(k)) }; e.apply() }
}
