package com.expstudio.atlarilic.fathom

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.expstudio.atlarilic.kit.P
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keys for AI services, locked with a key that never leaves the phone's security chip. They are in no backup and in no log. */
object Keys {
    private fun lock(): SecretKey { val s = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; (s.getKey("atla", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(KeyGenParameterSpec.Builder("atla", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey() } }
    fun put(service: String, key: String) { if (key.isBlank()) return P.save("secret.$service", null); val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, lock()) }; P.save("secret.$service", Base64.encodeToString(c.iv + c.doFinal(key.trim().toByteArray()), Base64.NO_WRAP)) }
    fun get(service: String): String = runCatching { val b = Base64.decode(P.data("secret.$service") ?: return "", Base64.NO_WRAP); String(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, lock(), GCMParameterSpec(128, b, 0, 12)) }.doFinal(b, 12, b.size - 12)) }.getOrDefault("")
    fun has(service: String) = P.data("secret.$service") != null
}
