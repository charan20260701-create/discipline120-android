package com.littlewonder.discipline120

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM encrypted localStorage-compatible key/value store.
 * Key material is generated and held by Android Keystore; the encrypted
 * payload lives only in this app's private no-backup directory.
 */
class SecureStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "tracker-vault.bin")
    private val prefs = mutableMapOf<String, String>()
    private val alias = "discipline120_tracker_key"
    private val lock = Any()

    init { synchronized(lock) { load() } }

    @Synchronized fun getItem(key: String): String? = synchronized(lock) { prefs[key] }
    @Synchronized fun setItem(key: String, value: String) = synchronized(lock) {
        prefs[key] = value
        persist()
    }
    @Synchronized fun removeItem(key: String) = synchronized(lock) {
        prefs.remove(key); persist()
    }
    @Synchronized fun clear() = synchronized(lock) {
        prefs.clear(); persist()
    }
    @Synchronized fun key(index: Int): String? = synchronized(lock) {
        if (index < 0) null else prefs.keys.elementAtOrNull(index)
    }
    @Synchronized fun length(): Int = synchronized(lock) { prefs.size }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun persist() {
        val plain = org.json.JSONObject(prefs as Map<*, *>).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plain)
        val payload = cipher.iv + encrypted
        val temp = File(file.parentFile, "tracker-vault.tmp")
        temp.writeText(Base64.encodeToString(payload, Base64.NO_WRAP), Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
            temp.delete()
        }
    }

    private fun load() {
        if (!file.exists()) return
        try {
            val payload = Base64.decode(file.readText(Charsets.UTF_8), Base64.NO_WRAP)
            require(payload.size > 12) { "Invalid encrypted vault" }
            val iv = payload.copyOfRange(0, 12)
            val encrypted = payload.copyOfRange(12, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            val json = org.json.JSONObject(String(cipher.doFinal(encrypted), Charsets.UTF_8))
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                prefs[key] = json.getString(key)
            }
        } catch (e: Exception) {
            // Never overwrite unreadable encrypted data automatically.
            throw IllegalStateException("Unable to unlock the encrypted tracker data.", e)
        }
    }
}
