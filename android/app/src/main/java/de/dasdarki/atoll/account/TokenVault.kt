package de.dasdarki.atoll.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What survives a restart: the refresh token and where it is valid. */
@Serializable
data class SavedSession(
    val server: String,
    val issuer: String,
    val clientId: String,
    val refresh: String,
    val name: String? = null,
)

/**
 * Keeps the sign-in encrypted with a key of the Android Keystore, which never leaves the secure
 * hardware of the device. Writes are synchronous, so a refresh token is kept before it is used.
 */
class TokenVault(context: Context) {
    private val preferences = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    fun load(): SavedSession? {
        val sealed = preferences.getString(SESSION, null) ?: return null
        return runCatching { Json.decodeFromString<SavedSession>(open(sealed)) }.getOrNull()
    }

    fun save(session: SavedSession) {
        preferences.edit(commit = true) { putString(SESSION, seal(Json.encodeToString(session))) }
    }

    fun clear() {
        preferences.edit(commit = true) { remove(SESSION) }
    }

    /** The data key of Atoll Sync unlocked on this device, `null` until it was. */
    fun loadDataKey(): ByteArray? {
        val sealed = preferences.getString(DATA_KEY, null) ?: return null
        return runCatching { Base64.decode(open(sealed), Base64.NO_WRAP) }.getOrNull()
    }

    fun saveDataKey(bytes: ByteArray) {
        preferences.edit(commit = true) { putString(DATA_KEY, seal(Base64.encodeToString(bytes, Base64.NO_WRAP))) }
    }

    fun clearDataKey() {
        preferences.edit(commit = true) { remove(DATA_KEY) }
    }

    private fun seal(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(text.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun open(text: String): String {
        val sealed = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_LENGTH))
        return String(cipher.doFinal(sealed, IV_LENGTH, sealed.size - IV_LENGTH))
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val SESSION = "session"
        const val DATA_KEY = "data_key"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "atoll-account"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
