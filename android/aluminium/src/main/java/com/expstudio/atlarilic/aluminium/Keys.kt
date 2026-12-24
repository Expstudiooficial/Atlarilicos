package com.expstudio.atlarilic.aluminium

import android.app.Activity
import android.app.KeyguardManager
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Key(val site: String, val user: String, val secret: String)

/** Saved passwords. They are locked with a key that never leaves the phone's security chip, and are not part of any backup. */
object Keys {
    private const val NAME = "aluminium.keys"; private var list: List<Key>? = null; private var open = 0L
    private fun key(): SecretKey { val s = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; (s.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build()) }.generateKey() }
    fun all(): List<Key> { list?.let { return it }; if (Start.hidden) return emptyList(); val s = P.data("secret.keys") ?: return emptyList()
        return runCatching { val b = Base64.decode(s, 0); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)); JSONArray(String(c.doFinal(b, 12, b.size - 12))).objects().map { Key(it.getString("s"), it.getString("u"), it.getString("p")) } }.getOrDefault(emptyList()).also { list = it } }
    fun of(site: String) = all().filter { it.site == site }
    fun put(k: Key) = save(all().filter { it.site != k.site || it.user != k.user } + k)
    fun drop(k: Key) = save(all().filter { it.site != k.site || it.user != k.user })
    private fun save(l: List<Key>) { list = l; if (Start.hidden) return; if (l.isEmpty()) return P.save("secret.keys", null); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); val x = c.doFinal(JSONArray(l.map { JSONObject().put("s", it.site).put("u", it.user).put("p", it.secret) }).toString().toByteArray()); P.save("secret.keys", Base64.encodeToString(c.iv + x, Base64.NO_WRAP)) }
    /** Passwords are shown and filled in only after the screen lock, and stay open for five minutes. */
    fun unlock(a: Activity, ask: (android.content.Intent, (Int) -> Unit) -> Unit, f: () -> Unit) { val k = a.getSystemService(KeyguardManager::class.java); if (!k.isDeviceSecure || open > 0 && SystemClock.elapsedRealtime() - open < 300_000) return f(); @Suppress("DEPRECATION") ask(k.createConfirmDeviceCredentialIntent("Passwords", "Unlock to use your passwords")) { r -> if (r == Activity.RESULT_OK) { open = SystemClock.elapsedRealtime(); f() } } }
    fun unlock(a: Main, f: () -> Unit) = unlock(a, { i, g -> a.result(i) { r, _ -> g(r) } }, f)
    /** A strong password, made by the phone. */
    fun make(): String { val r = java.security.SecureRandom(); val a = "abcdefghijkmnopqrstuvwxyz"; val b = "ABCDEFGHJKLMNPQRSTUVWXYZ"; val c = "23456789"; val d = "-_.!*"; val l = (listOf(a, b, c, d).map { it[r.nextInt(it.length)] } + List(16) { (a + b + c).let { s -> s[r.nextInt(s.length)] } }).toMutableList(); for (i in l.size - 1 downTo 1) { val j = r.nextInt(i + 1); val x = l[i]; l[i] = l[j]; l[j] = x }; return l.joinToString("") }
}
