package dev.multiprompt.companion.account

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class CohereAccountKeyTest {
    private val storage = mutableMapOf<String, String>()
    private val requests = mutableListOf<Triple<String, String, String?>>()
    private val goodKey = "cohere-test-key-aaaa-bbbb-cccc"
    private var reply = AccountReply(200, JSONObject().put("key", goodKey))
    private var saveReply = AccountReply(200, JSONObject())
    private var refreshReply = AccountReply(200, tokens("b"))
    private var failure: IOException? = null
    private val bodies = mutableListOf<JSONObject?>()
    private val http = AccountHttp { method, path, token, json ->
        requests += Triple(method, path, token)
        bodies += json
        failure?.let { throw it }
        if (path == "/oauth/token") {
            refreshReply
        } else {
            if (method == "PUT") saveReply else reply
        }
    }
    private val auth = AccountAuth("dev.multiprompt.companion://auth/callback", http, storage::get,
        { key, value -> if (value == null) storage.remove(key) else storage[key] = value }, { 10_000L })
    private val client = CohereAccountKey(http, auth)

    private fun signIn() { storage[AccountAuth.TOKENS] = tokens("a").put("expires_at", 610_000L).toString() }

    @Test fun signedOutNeverCallsTheAccount() {
        assertNull(client.fetch())
        assertFalse(client.save(goodKey))
        assertTrue(requests.isEmpty())
    }

    @Test fun signedInGetsTheKeyWithTheDeviceToken() {
        signIn()
        assertEquals(goodKey, client.fetch())
        assertEquals(listOf(Triple("GET", "/v1/secrets/cohere", "a".repeat(43))), requests)
    }

    @Test fun theOpaqueKeyIsKeptWhole() {
        signIn()
        val long = "Ab_Cd-" + "x".repeat(60)
        reply = AccountReply(200, JSONObject().put("key", "\"$long\""))
        assertEquals(long, client.fetch())
    }

    @Test fun missingSecretAnswersNothing() {
        signIn()
        for (status in listOf(404, 403, 429, 500, 503)) {
            reply = AccountReply(status, JSONObject().put("key", goodKey))
            assertNull(client.fetch())
            assertTrue(auth.hasSession())
        }
    }

    @Test fun malformedKeysAreRefused() {
        signIn()
        val bad = listOf("", "short key", "Bearer $goodKey", "$goodKey.x", "kéy$goodKey", "x".repeat(257))
        for (value in bad) {
            reply = AccountReply(200, JSONObject().put("key", value))
            assertNull(value, client.fetch())
        }
        reply = AccountReply(200, JSONObject())
        assertNull(client.fetch())
    }

    @Test fun unauthorizedRefreshesOnceThenRetriesOnce() {
        signIn()
        var gets = 0
        val retryHttp = AccountHttp { method, path, token, json ->
            if (path == "/oauth/token") http.request(method, path, token, json)
            else {
                requests += Triple(method, path, token)
                bodies += json
                if (gets++ == 0) AccountReply(401, JSONObject()) else AccountReply(200, JSONObject().put("key", goodKey))
            }
        }
        assertEquals(goodKey, CohereAccountKey(retryHttp, auth).fetch())
        assertEquals(
            listOf("GET" to "a".repeat(43), "POST" to null, "GET" to "b".repeat(43)),
            requests.map { it.first to it.third },
        )
        assertTrue(auth.hasSession())
    }

    @Test fun savePutsTheKeyOnTheAccount() {
        signIn()
        assertTrue(client.save("  \"$goodKey\"  "))
        val put = requests.single()
        assertEquals("PUT", put.first)
        assertEquals("/v1/secrets/cohere", put.second)
        assertEquals("a".repeat(43), put.third)
        assertEquals(goodKey, bodies.single()!!.getString("key"))
    }

    @Test fun saveFallsBackSilentlyWhenTheAccountDoesNotServeThePath() {
        signIn()
        for (status in listOf(404, 501, 503, 500)) {
            requests.clear()
            saveReply = AccountReply(status, JSONObject())
            assertFalse("status $status", client.save("$goodKey"))
        }
        assertTrue(auth.hasSession())
    }

    @Test fun saveRetriesOnceAfterUnauthorized() {
        signIn()
        var puts = 0
        val retryHttp = AccountHttp { method, path, token, json ->
            if (path == "/oauth/token") http.request(method, path, token, json)
            else {
                requests += Triple(method, path, token)
                bodies += json
                if (puts++ == 0) AccountReply(401, JSONObject()) else AccountReply(200, JSONObject())
            }
        }
        assertTrue(CohereAccountKey(retryHttp, auth).save(goodKey))
        assertEquals(
            listOf("PUT" to "a".repeat(43), "POST" to null, "PUT" to "b".repeat(43)),
            requests.map { it.first to it.third },
        )
    }

    @Test fun saveRejectsAnInvalidKeyWithoutAnyRequest() {
        signIn()
        for (value in listOf("", "Bearer $goodKey", "has space", "x".repeat(300))) {
            assertFalse(value, client.save(value))
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun hangingNetworkFailureLeavesTheLoginAlone() {
        signIn()
        failure = IOException("offline")
        try { client.fetch(); fail("expected IOException") } catch (_: IOException) { }
        assertTrue(auth.hasSession())
    }

    private companion object {
        fun tokens(access: String) = JSONObject().put("access_token", access.repeat(43))
            .put("refresh_token", "r".repeat(43)).put("token_type", "Bearer").put("expires_in", 600)
            .put("device_id", "test-device").put("account_id", "test-account")
    }
}
