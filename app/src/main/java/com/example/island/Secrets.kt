package com.example.island

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// API keys, encrypted with a key that lives in the phone's hardware keystore and never leaves it.
// They are never written to logs, the settings backup, or the repo.
object Secrets {
    private const val ALIAS = "jarvis_secrets_v1"
    private const val FILE = "secrets"
    @Volatile private var cache = HashMap<String, String>()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }

    private fun store(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(c: Context, name: String): String {
        cache[name]?.let { return it }
        migrate(c, name)
        val enc = store(c).getString(name, null) ?: return ""
        return try {
            val raw = Base64.decode(enc, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            val out = String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
            cache[name] = out
            out
        } catch (e: Exception) {
            ""
        }
    }

    fun set(c: Context, name: String, value: String) {
        val v = value.trim()
        if (v.isEmpty()) {
            store(c).edit().remove(name).apply()
            cache.remove(name)
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val body = cipher.doFinal(v.toByteArray(Charsets.UTF_8))
        val all = cipher.iv + body
        store(c).edit().putString(name, Base64.encodeToString(all, Base64.NO_WRAP)).apply()
        cache[name] = v
    }

    fun has(c: Context, name: String): Boolean = get(c, name).isNotBlank()

    // older versions kept the Groq key in plain settings: move it into encrypted storage and wipe the old copy
    private fun migrate(c: Context, name: String) {
        if (name != GROQ) return
        val old = c.getSharedPreferences("orb", Context.MODE_PRIVATE)
        val plain = old.getString("groq_key", null) ?: return
        try {
            if (plain.isNotBlank() && store(c).getString(name, null) == null) set(c, name, plain)
        } catch (e: Exception) {
            return
        }
        old.edit().remove("groq_key").apply()
    }

    const val GROQ = "groq_key"

    fun groq(c: Context) = get(c, GROQ)
}
