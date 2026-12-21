package com.example.data.oauth

import java.security.MessageDigest
import java.security.SecureRandom

data class OAuthCallbackParams(
    val code: String? = null,
    val state: String? = null,
    val error: String? = null,
    val errorDescription: String? = null,
)

object PkceHelper {
    private const val VERIFIER_BYTE_LENGTH = 48
    private const val STATE_BYTE_LENGTH = 24
    private const val BASE64_URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val secureRandom = SecureRandom()

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(VERIFIER_BYTE_LENGTH)
        secureRandom.nextBytes(bytes)
        return base64UrlEncode(bytes)
    }

    fun generateCodeChallengeS256(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return base64UrlEncode(digest)
    }

    fun generateState(): String {
        val bytes = ByteArray(STATE_BYTE_LENGTH)
        secureRandom.nextBytes(bytes)
        return base64UrlEncode(bytes)
    }

    /**
     * Pure-Kotlin RFC 4648 base64url encoder without padding.
     * Works on Android API 24+ (unlike java.util.Base64 which requires API 26) and on pure JVM tests.
     */
    fun base64UrlEncode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        val out = StringBuilder((input.size * 4 + 2) / 3)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val hasB1 = i + 1 < input.size
            val hasB2 = i + 2 < input.size
            val b1 = if (hasB1) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) input[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(BASE64_URL_ALPHABET[(triple ushr 18) and 0x3F])
            out.append(BASE64_URL_ALPHABET[(triple ushr 12) and 0x3F])
            if (hasB1) out.append(BASE64_URL_ALPHABET[(triple ushr 6) and 0x3F])
            if (hasB2) out.append(BASE64_URL_ALPHABET[triple and 0x3F])
            i += 3
        }
        return out.toString()
    }

    /**
     * Parses either a full callback URL (e.g. mcpbridge://oauth/callback?code=...&state=...)
     * or a raw authorization code pasted manually by the user.
     */
    fun parseCallbackInput(rawInput: String): OAuthCallbackParams {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return OAuthCallbackParams()

        val queryPart = when {
            trimmed.contains("?") -> trimmed.substringAfter("?").substringBefore("#")
            trimmed.contains("code=") || trimmed.contains("error=") -> trimmed
            else -> return OAuthCallbackParams(code = trimmed)
        }

        val params = mutableMapOf<String, String>()
        queryPart.split("&").forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = decodeQueryComponent(pair.substring(0, idx))
                val v = decodeQueryComponent(pair.substring(idx + 1))
                params[k] = v
            }
        }

        return OAuthCallbackParams(
            code = params["code"]?.takeIf { it.isNotBlank() },
            state = params["state"]?.takeIf { it.isNotBlank() },
            error = params["error"]?.takeIf { it.isNotBlank() },
            errorDescription = params["error_description"]?.takeIf { it.isNotBlank() },
        )
    }

    fun extractWwwAuthParam(headerValue: String?, paramName: String): String? {
        if (headerValue.isNullOrBlank()) return null
        val regex = Regex("""\b${Regex.escape(paramName)}\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
        val quoted = regex.find(headerValue)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted
        val unquotedRegex = Regex("""\b${Regex.escape(paramName)}\s*=\s*([^\s,]+)""", RegexOption.IGNORE_CASE)
        return unquotedRegex.find(headerValue)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    private fun decodeQueryComponent(value: String): String =
        java.net.URLDecoder.decode(value, Charsets.UTF_8.name())
}
