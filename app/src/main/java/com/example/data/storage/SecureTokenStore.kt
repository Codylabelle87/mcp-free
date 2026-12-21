package com.example.data.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.model.OAuthClientRegistration
import com.example.data.model.OAuthTokenRecord
import com.example.data.model.PendingOAuthSession
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores OAuth tokens, registered clients, bearer keys, and in-flight PKCE sessions locally
 * using Android Keystore-backed AES/GCM/NoPadding encryption.
 */
class SecureTokenStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "mcp_secure_tokens"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "mcp_bridge_token_master_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private const val PREFIX_TOKEN = "tok_"
        private const val PREFIX_CLIENT = "cli_"
        private const val PREFIX_BEARER = "brr_"
        private const val PREFIX_TOKEN_ENDPOINT = "tep_"
        private const val PREFIX_SCOPE = "scp_"
        private const val KEY_PENDING_OAUTH = "pending_oauth_session"
    }

    fun saveToken(serverId: String, token: OAuthTokenRecord) {
        val json = JSONObject().apply {
            put("accessToken", token.accessToken)
            token.refreshToken?.let { put("refreshToken", it) }
            put("tokenType", token.tokenType)
            token.expiresAtEpochMs?.let { put("expiresAtEpochMs", it) }
            token.scope?.let { put("scope", it) }
            put("updatedAtEpochMs", token.updatedAtEpochMs)
        }
        putEncrypted("$PREFIX_TOKEN$serverId", json.toString())
    }

    fun getToken(serverId: String): OAuthTokenRecord? {
        val raw = getDecrypted("$PREFIX_TOKEN$serverId") ?: return null
        return try {
            val j = JSONObject(raw)
            OAuthTokenRecord(
                accessToken = j.getString("accessToken"),
                refreshToken = j.optString("refreshToken").takeIf { it.isNotBlank() },
                tokenType = j.optString("tokenType", "Bearer"),
                expiresAtEpochMs = if (j.has("expiresAtEpochMs")) j.getLong("expiresAtEpochMs") else null,
                scope = j.optString("scope").takeIf { it.isNotBlank() },
                updatedAtEpochMs = j.optLong("updatedAtEpochMs", System.currentTimeMillis()),
            )
        } catch (_: Exception) {
            null
        }
    }

    fun saveClientRegistration(serverId: String, registration: OAuthClientRegistration) {
        val json = JSONObject().apply {
            put("clientId", registration.clientId)
            registration.clientSecret?.let { put("clientSecret", it) }
            put("redirectUri", registration.redirectUri)
            put("tokenEndpointAuthMethod", registration.tokenEndpointAuthMethod)
        }
        putEncrypted("$PREFIX_CLIENT$serverId", json.toString())
    }

    fun getClientRegistration(serverId: String): OAuthClientRegistration? {
        val raw = getDecrypted("$PREFIX_CLIENT$serverId") ?: return null
        return try {
            val j = JSONObject(raw)
            OAuthClientRegistration(
                clientId = j.getString("clientId"),
                clientSecret = j.optString("clientSecret").takeIf { it.isNotBlank() },
                redirectUri = j.optString("redirectUri"),
                tokenEndpointAuthMethod = j.optString("tokenEndpointAuthMethod", "none"),
            )
        } catch (_: Exception) {
            null
        }
    }

    fun saveTokenEndpoint(serverId: String, tokenEndpoint: String) {
        putEncrypted("$PREFIX_TOKEN_ENDPOINT$serverId", tokenEndpoint)
    }

    fun getTokenEndpoint(serverId: String): String? = getDecrypted("$PREFIX_TOKEN_ENDPOINT$serverId")

    fun saveBearerToken(serverId: String, token: String) {
        if (token.isBlank()) {
            prefs.edit().remove("$PREFIX_BEARER$serverId").apply()
        } else {
            putEncrypted("$PREFIX_BEARER$serverId", token.trim())
        }
    }

    fun getBearerToken(serverId: String): String? = getDecrypted("$PREFIX_BEARER$serverId")

    fun saveOAuthScope(serverId: String, scope: String?) {
        if (scope.isNullOrBlank()) {
            prefs.edit().remove("$PREFIX_SCOPE$serverId").apply()
        } else {
            prefs.edit().putString("$PREFIX_SCOPE$serverId", scope.trim()).apply()
        }
    }

    fun getOAuthScope(serverId: String): String? = prefs.getString("$PREFIX_SCOPE$serverId", null)

    fun savePendingOAuthSession(session: PendingOAuthSession?) {
        if (session == null) {
            prefs.edit().remove(KEY_PENDING_OAUTH).apply()
            return
        }
        val json = JSONObject().apply {
            put("serverId", session.serverId)
            put("serverName", session.serverName)
            put("serverUrl", session.serverUrl)
            put("state", session.state)
            put("codeVerifier", session.codeVerifier)
            put("redirectUri", session.redirectUri)
            put("clientId", session.clientId)
            session.clientSecret?.let { put("clientSecret", it) }
            put("tokenEndpoint", session.tokenEndpoint)
            session.resource?.let { put("resource", it) }
            put("authorizationUrl", session.authorizationUrl)
            put("createdAtEpochMs", session.createdAtEpochMs)
        }
        putEncrypted(KEY_PENDING_OAUTH, json.toString())
    }

    fun getPendingOAuthSession(): PendingOAuthSession? {
        val raw = getDecrypted(KEY_PENDING_OAUTH) ?: return null
        return try {
            val j = JSONObject(raw)
            PendingOAuthSession(
                serverId = j.getString("serverId"),
                serverName = j.getString("serverName"),
                serverUrl = j.getString("serverUrl"),
                state = j.getString("state"),
                codeVerifier = j.getString("codeVerifier"),
                redirectUri = j.getString("redirectUri"),
                clientId = j.getString("clientId"),
                clientSecret = j.optString("clientSecret").takeIf { it.isNotBlank() },
                tokenEndpoint = j.getString("tokenEndpoint"),
                resource = j.optString("resource").takeIf { it.isNotBlank() },
                authorizationUrl = j.getString("authorizationUrl"),
                createdAtEpochMs = j.optLong("createdAtEpochMs", System.currentTimeMillis()),
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clearTokensForServer(serverId: String) {
        prefs.edit()
            .remove("$PREFIX_TOKEN$serverId")
            .remove("$PREFIX_TOKEN_ENDPOINT$serverId")
            .apply()
    }

    fun clearAllForServer(serverId: String) {
        prefs.edit()
            .remove("$PREFIX_TOKEN$serverId")
            .remove("$PREFIX_CLIENT$serverId")
            .remove("$PREFIX_BEARER$serverId")
            .remove("$PREFIX_TOKEN_ENDPOINT$serverId")
            .remove("$PREFIX_SCOPE$serverId")
            .apply()
    }

    private fun putEncrypted(key: String, plainText: String) {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        prefs.edit().putString(key, encoded).apply()
    }

    private fun getDecrypted(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        val sep = stored.indexOf(':')
        if (sep <= 0) return null
        return try {
            val iv = Base64.decode(stored.substring(0, sep), Base64.NO_WRAP)
            val cipherBytes = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            prefs.edit().remove(key).apply()
            null
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        keyStore.getKey(KEY_ALIAS, null)?.let { return it as SecretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
