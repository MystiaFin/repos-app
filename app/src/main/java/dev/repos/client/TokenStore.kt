package dev.repos.client

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface TokenStore {
    fun load(): String?
    fun save(token: String)
    fun clear()
}

/** Keeps one secret encrypted with a key that never leaves the phone's Android Keystore. */
class KeystoreTokenStore(context: Context, private val slot: String = "token") : TokenStore {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    override fun load(): String? = runCatching {
        val (iv, data) = prefs.getString(slot, null)!!.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        Cipher.getInstance(MODE).run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            doFinal(data).decodeToString()
        }
    }.getOrNull()

    override fun save(token: String) {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.doFinal(token.encodeToByteArray())
        val text = listOf(cipher.iv, data).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        prefs.edit().putString(slot, text).apply()
    }

    override fun clear() = prefs.edit().remove(slot).apply()

    private companion object {
        const val ALIAS = "session"
        const val MODE = "AES/GCM/NoPadding"
    }
}
