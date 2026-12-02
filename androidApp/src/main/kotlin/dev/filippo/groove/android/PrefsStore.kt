package dev.filippo.groove.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.platform.SecretKeys
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings in SharedPreferences; credentials are sealed with a key that never leaves the Android Keystore. */
class PrefsStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("groove", Context.MODE_PRIVATE)

    override fun read(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        if (!SecretKeys.isSecret(key)) return raw
        if (!raw.startsWith(SEALED)) return raw.also { write(key, it) }
        return runCatching { open(raw.removePrefix(SEALED)) }.getOrNull()
    }

    override fun write(key: String, value: String?) {
        val stored = if (value != null && SecretKeys.isSecret(key)) SEALED + seal(value) else value
        prefs.edit().apply { if (stored == null) remove(key) else putString(key, stored) }.apply()
    }

    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keystore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private fun seal(value: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(value.encodeToByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun open(text: String): String {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES)) }
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "groove-settings"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val SEALED = "sealed1:"
    }
}
