package com.expstudio.atlarilic.reef

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.jar.JarFile

/** The catalogue behind Atlarium. One comes with the app, so the store is full at once. Newer ones come from the shops themselves and count only with the shop's own signature. */
object Market {
    /** They came with the system and get their updates here. */
    val GOOGLE = setOf("com.google.android.gms", "com.android.vending")
    @Volatile var size = 0; private set
    @Volatile var looking = false; private set
    private fun dir(c: Context) = File(c.filesDir, "market")
    private val shops by lazy { Native.arr("market.shops").objects() }
    private fun base(id: String) = shops.first { it.getString("id") == id }.getString("url")
    fun shop(a: JSONObject) = shops.firstOrNull { it.getString("id") == a.getString("shop") }?.getString("name").orEmpty()
    fun url(a: JSONObject) = base(a.getString("shop")) + a.getString("file")
    fun art(a: JSONObject, name: String = a.optString("icon")): String? = if (name.isEmpty()) null else base(a.getString("shop")) + name

    /** Not from the main thread. */
    @Synchronized fun ready(c: Context): Boolean {
        if (size > 0) return true; val d = dir(c)
        // An app that is newer than its catalogue brings a better one along.
        val mine = c.packageManager.getPackageInfo(c.packageName, 0).let { "${it.longVersionCodeSafe}" }
        if (!File(d, "list").exists() || P.data("market_at") == null && P.data("market_seed") != mine) runCatching { d.mkdirs(); for (n in listOf("texts", "list")) c.assets.open("market/$n").use { i -> File(d, "$n.part").outputStream().use { i.copyTo(it) } }; for (n in listOf("texts", "list")) File(d, "$n.part").renameTo(File(d, n)); P.save("market_seed", mine) }
        runCatching { size = (Native.ask("market.open", "dir" to d.path) as Number).toInt() }.onFailure { File(d, "list").delete() }
        return size > 0
    }
    private val android.content.pm.PackageInfo.longVersionCodeSafe: Long get() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong()
    fun old() = System.currentTimeMillis() - (P.data("market_at")?.toLongOrNull() ?: 0) > 20 * 3_600_000L

    private fun open(u: String): HttpURLConnection { val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 20_000; c.readTimeout = 45_000; c.setRequestProperty("User-Agent", "Atlarilic"); if (c.responseCode != 200 || c.url.protocol != "https") throw EngineError("The site answered ${c.responseCode}"); return c }
    private fun save(u: String, f: File, most: Long) { f.parentFile!!.mkdirs(); open(u).inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; n += k; if (n > most) throw EngineError("The list is far larger than it should be"); o.write(b, 0, k) } } } }
    /** The signed slip that says which catalogue is the right one. */
    private fun slip(f: File, key: String): JSONObject = JarFile(f, true).use { j ->
        val e = j.getJarEntry("entry.json") ?: throw EngineError("The list is damaged"); val t = j.getInputStream(e).use { String(it.readBytes()) }
        val by = e.codeSigners?.flatMap { it.signerCertPath.certificates.take(1) }?.map { x -> MessageDigest.getInstance("SHA-256").digest(x.encoded).joinToString("") { "%02x".format(it) } }.orEmpty()
        if (by != listOf(key)) throw EngineError("The list is not signed by its shop, so it was not used"); JSONObject(t)
    }
    /** Gets newer catalogues. Nothing changes unless all of it is there and right. */
    fun renew(c: Context) {
        synchronized(this) { if (looking) return; looking = true }
        val t = File(c.cacheDir, "market"); try {
            val from = ArrayList<List<String>>(); val at = ArrayList<String>()
            for (s in shops) if (s.getString("id") != "m" || GOOGLE.any { Shop.info(c, it) != null }) { val (id, u) = s.getString("id") to s.getString("url"); val f = File(t, "$id.jar"); save("$u/entry.jar", f, 4_000_000); val e = slip(f, s.getString("key")); val n = e.getJSONObject("index")
                if (e.getLong("timestamp") < (P.data("market_$id")?.toLongOrNull() ?: 0)) throw EngineError("The list is older than the one that is here")
                val big = File(t, "$id.json"); save(u + n.getString("name"), big, n.getLong("size") + 1); if (Native.ask("market.sum", "path" to big.path) != n.getString("sha256")) throw EngineError("The list is damaged"); from += listOf(id, big.path); at += "${e.getLong("timestamp")}" }
            Native.ask("market.make", "dir" to dir(c).path, "from" to from, "abi" to Build.SUPPORTED_ABIS[0], "sdk" to Build.VERSION.SDK_INT, "lang" to java.util.Locale.getDefault().toLanguageTag())
            size = (Native.ask("market.open", "dir" to dir(c).path) as Number).toInt(); from.forEachIndexed { i, s -> P.save("market_${s[0]}", at[i]) }; P.save("market_at", "${System.currentTimeMillis()}")
        } finally { looking = false; t.deleteRecursively() }
    }
    fun app(id: String): JSONObject? = runCatching { Native.ask("market.app", "id" to id) as? JSONObject }.getOrNull()
    fun pick(c: Context, p: String): Pick? { if (!ready(c)) return null; val a = app(p) ?: return null; return Pick(listOf(a.getString("kind"), p, a.getString("name"), a.getString("sum"), "no", "market", "", "${a.getLong("size") / 1_000_000 + 1}", a.getJSONArray("keys").strings().joinToString(","))) }
    /** Newer versions of anything on this phone, no matter who installed it. */
    @Suppress("DEPRECATION") fun newer(c: Context): List<JSONObject> { if (!ready(c)) return emptyList(); val h = JSONObject()
        for (i in c.packageManager.getInstalledPackages(if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)) { if (i.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 && i.packageName !in GOOGLE) continue
            val s = (if (Build.VERSION.SDK_INT >= 28) i.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else i.signatures).orEmpty()
            h.put(i.packageName, org.json.JSONArray().put(i.longVersionCodeSafe).put(org.json.JSONArray(s.map { x -> MessageDigest.getInstance("SHA-256").digest(x.toByteArray()).joinToString("") { "%02x".format(it) } }))) }
        return Native.arr("market.newer", "have" to h).objects() }

    /** Icons and pictures, kept for next time. */
    fun picture(c: Context, u: String): InputStream { val f = File(c.cacheDir, "art/" + MessageDigest.getInstance("SHA-1").digest(u.toByteArray()).joinToString("") { "%02x".format(it) })
        if (!f.exists()) { val p = File(f.path + "." + Thread.currentThread().id); try { save(u, p, 12_000_000); p.renameTo(f) } finally { p.delete() } } else f.setLastModified(System.currentTimeMillis()); return f.inputStream() }
    fun tidy(c: Context) { val l = File(c.cacheDir, "art").listFiles()?.sortedByDescending { it.lastModified() } ?: return; var n = 0L; for (f in l) { n += f.length(); if (n > 60_000_000) f.delete() } }
}
