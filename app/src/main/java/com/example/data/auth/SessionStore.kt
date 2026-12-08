package com.example.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class OAuthSession(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtEpochSec: Long,
    val clientId: String,
    val tokenEndpoint: String,
    val userId: String? = null
)

@Serializable
data class PendingOAuthRequest(
    val state: String,
    val codeVerifier: String,
    val redirectUri: String,
    val clientId: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String
)

@Serializable
data class RegisteredOAuthClient(
    val clientId: String,
    val redirectUri: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String
)

interface SessionStore {
    fun loadSession(): OAuthSession?
    fun saveSession(session: OAuthSession)
    fun clearSession()

    fun loadPendingAuth(): PendingOAuthRequest?
    fun savePendingAuth(pending: PendingOAuthRequest)
    fun clearPendingAuth()

    fun loadRegisteredClient(): RegisteredOAuthClient?
    fun saveRegisteredClient(client: RegisteredOAuthClient)
    fun clearRegisteredClient()
}

class KeystoreEncryptedSessionStore(context: Context) : SessionStore {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun loadSession(): OAuthSession? = readEncrypted(KEY_SESSION)

    @Synchronized
    override fun saveSession(session: OAuthSession) = writeEncrypted(KEY_SESSION, session)

    @Synchronized
    override fun clearSession() {
        prefs.edit().remove(KEY_SESSION).apply()
    }

    @Synchronized
    override fun loadPendingAuth(): PendingOAuthRequest? = readEncrypted(KEY_PENDING)

    @Synchronized
    override fun savePendingAuth(pending: PendingOAuthRequest) = writeEncrypted(KEY_PENDING, pending)

    @Synchronized
    override fun clearPendingAuth() {
        prefs.edit().remove(KEY_PENDING).apply()
    }

    @Synchronized
    override fun loadRegisteredClient(): RegisteredOAuthClient? = readEncrypted(KEY_CLIENT)

    @Synchronized
    override fun saveRegisteredClient(client: RegisteredOAuthClient) = writeEncrypted(KEY_CLIENT, client)

    @Synchronized
    override fun clearRegisteredClient() {
        prefs.edit().remove(KEY_CLIENT).apply()
    }

    private inline fun <reified T> readEncrypted(key: String): T? {
        val encoded = prefs.getString(key, null) ?: return null
        return try {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val buffer = ByteBuffer.wrap(raw)
            val ivLength = buffer.int
            if (ivLength <= 0 || ivLength > 32 || buffer.remaining() <= ivLength) {
                prefs.edit().remove(key).apply()
                return null
            }
            val iv = ByteArray(ivLength)
            buffer.get(iv)
            val ciphertext = ByteArray(buffer.remaining())
            buffer.get(ciphertext)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            json.decodeFromString<T>(plaintext)
        } catch (_: Exception) {
            prefs.edit().remove(key).apply()
            null
        }
    }

    private inline fun <reified T> writeEncrypted(key: String, value: T) {
        val plaintext = json.encodeToString(value).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)

        val payload = ByteBuffer.allocate(4 + iv.size + ciphertext.size)
            .putInt(iv.size)
            .put(iv)
            .put(ciphertext)
            .array()

        prefs.edit().putString(key, Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "duospect_secure_session"
        private const val KEY_SESSION = "oauth_session"
        private const val KEY_PENDING = "oauth_pending"
        private const val KEY_CLIENT = "oauth_client"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "duospect_session_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
