package io.github.yahyatamur.photodrop

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class InboxSettings(
    val repo: String,
    val token: String,
    val tag: String = "inbox",
    /** Debug builds only: base URL of a mock GitHub API used for testing. */
    val apiOverride: String = "",
) {
    val isComplete get() = repo.contains('/') && token.isNotBlank()
}

/**
 * Stores the inbox settings. The token is encrypted with an AES key that lives in the
 * Android Keystore and never leaves the device; it is excluded from backups.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): InboxSettings = InboxSettings(
        repo = prefs.getString(KEY_REPO, "").orEmpty(),
        token = prefs.getString(KEY_TOKEN, null)?.let { runCatching { decrypt(it) }.getOrNull() }.orEmpty(),
        tag = prefs.getString(KEY_TAG, null) ?: "inbox",
        apiOverride = if (BuildConfig.ALLOW_API_OVERRIDE) prefs.getString(KEY_API, "").orEmpty() else "",
    )

    val hasToken get() = prefs.contains(KEY_TOKEN)

    /** A blank [token] keeps the saved one. */
    fun save(repo: String, token: String, apiOverride: String, tag: String = "inbox") {
        prefs.edit().apply {
            putString(KEY_REPO, repo.trim())
            putString(KEY_TAG, tag.trim().ifEmpty { "inbox" })
            if (token.isNotBlank()) putString(KEY_TOKEN, encrypt(token.trim()))
            if (BuildConfig.ALLOW_API_OVERRIDE) putString(KEY_API, apiOverride.trim())
        }.apply()
    }

    /** Long edge photos are downscaled to, or null to keep them full size. */
    var maxEdge: Int?
        get() = prefs.getInt(KEY_MAX_EDGE, PhotoProcessor.DEFAULT_MAX_EDGE).takeIf { it > 0 }
        set(value) = prefs.edit().putInt(KEY_MAX_EDGE, value ?: 0).apply()

    fun clearToken() = prefs.edit().remove(KEY_TOKEN).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        }
        return c.doFinal(all, 12, all.size - 12).decodeToString()
    }

    private companion object {
        const val ALIAS = "photo-drop-token"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val KEY_REPO = "repo"
        const val KEY_TOKEN = "token"
        const val KEY_API = "api_override"
        const val KEY_TAG = "tag"
        const val KEY_MAX_EDGE = "max_edge"
    }
}
