package com.example

import com.example.data.mcp.McpClient
import com.example.data.oauth.PkceHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolLogicTest {

    @Test
    fun pkceChallengeMatchesRfc7636Vector() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, PkceHelper.generateCodeChallengeS256(verifier))
    }

    @Test
    fun parseCallbackExtractsCodeAndState() {
        val uri = "mcpbridge://oauth/callback?code=abc_123&state=xyz_789"
        val parsed = PkceHelper.parseCallbackInput(uri)
        assertEquals("abc_123", parsed.code)
        assertEquals("xyz_789", parsed.state)
    }

    @Test
    fun parseCallbackAcceptsRawCode() {
        val parsed = PkceHelper.parseCallbackInput("  raw-auth-code-42  ")
        assertEquals("raw-auth-code-42", parsed.code)
    }

    @Test
    fun extractWwwAuthParamFindsWebflowResourceMetadata() {
        val header =
            """Bearer realm="OAuth", resource_metadata="https://mcp.webflow.com/.well-known/oauth-protected-resource/beta/mcp", error="invalid_token""""
        val meta = PkceHelper.extractWwwAuthParam(header, "resource_metadata")
        assertEquals(
            "https://mcp.webflow.com/.well-known/oauth-protected-resource/beta/mcp",
            meta,
        )
    }

    @Test
    fun extractJsonRpcFromSsePicksMatchingId() {
        val sse = """
            event: message
            data: {"jsonrpc":"2.0","id":1,"result":{"ok":false}}

            event: message
            data: {"jsonrpc":"2.0","id":2,"result":{"ok":true}}
        """.trimIndent()
        val payload = McpClient.extractJsonRpcPayload(sse, "text/event-stream", expectedId = 2L)
        assertNotNull(payload)
        assertTrue(payload.contains("\"ok\":true"))
    }
}
