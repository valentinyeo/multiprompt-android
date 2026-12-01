package dev.multiprompt.companion.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class MultibotSyncClientTest {

    private val emptySnapshot =
        """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}"""

    private class FakeTransport(var respond: (String, String) -> MultibotSyncReply) : MultibotSyncTransport {
        val calls = mutableListOf<Triple<String, String, String>>()
        var lastJson: ByteArray? = null
        var lastPng: ByteArray? = null

        override fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply {
            calls += Triple(method, url, token)
            lastJson = json
            lastPng = png
            return respond(method, url)
        }
    }

    private fun client(transport: MultibotSyncTransport, invalidated: MutableList<Unit> = mutableListOf()) =
        MultibotSyncClient(transport, "https://account.example/", MultibotSyncTokens({ "token-1" }, { invalidated += Unit }))

    private fun png(): ByteArray = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10) + "icon".toByteArray()

    @Test
    fun pullUsesTheVersionedEndpointWithABearerToken() {
        val transport = FakeTransport { _, _ -> MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json") }
        val reply = client(transport).pull()
        assertTrue(reply is SyncCall.Ok)
        assertEquals("https://account.example/v1/multibot/sync", transport.calls.single().second)
        assertEquals("GET", transport.calls.single().first)
        assertEquals("token-1", transport.calls.single().third)
    }

    @Test
    fun pullToleratesAnUndeployedServiceAndOutages() {
        assertTrue(client(FakeTransport { _, _ -> MultibotSyncReply(404, null, null) }).pull() is SyncCall.NotDeployed)
        assertTrue(client(FakeTransport { _, _ -> MultibotSyncReply(503, null, null) }).pull() is SyncCall.Unavailable)
        assertTrue(client(FakeTransport { _, _ -> throw IOException("offline") }).pull() is SyncCall.Unavailable)
        assertTrue(client(FakeTransport { _, _ -> MultibotSyncReply(200, "{oops".toByteArray(), null) }).pull() is SyncCall.Unavailable)
    }

    @Test
    fun rejectedTokenIsRefreshedOnceThenRetried() {
        val invalidated = mutableListOf<Unit>()
        var count = 0
        val transport = FakeTransport { _, _ ->
            count++
            if (count == 1) MultibotSyncReply(401, null, null)
            else MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json")
        }
        val reply = client(transport, invalidated).pull()
        assertTrue(reply is SyncCall.Ok)
        assertEquals(2, transport.calls.size)
        assertEquals(1, invalidated.size)
    }

    @Test
    fun secondRejectionStopsWithoutAnErrorBanner() {
        val invalidated = mutableListOf<Unit>()
        val transport = FakeTransport { _, _ -> MultibotSyncReply(401, null, null) }
        assertTrue(client(transport, invalidated).pull() is SyncCall.Unauthorized)
        assertEquals(2, transport.calls.size)
        assertEquals(1, invalidated.size)
    }

    @Test
    fun pushSendsTheSnapshotAndParsesTheAtomicMerge() {
        val transport = FakeTransport { method, _ ->
            if (method == "PUT") MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json")
            else MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json")
        }
        val reply = client(transport).push(SyncSnapshot.EMPTY)
        assertTrue(reply is SyncCall.Ok)
        assertEquals("PUT", transport.calls.single().first)
        assertTrue(transport.lastJson!!.contentEquals(SyncSnapshot.EMPTY.encoded()))
    }

    @Test
    fun pushRejectsOversizedOrInvalidPayloadsWithoutCallingTheNetwork() {
        val transport = FakeTransport { _, _ -> MultibotSyncReply(200, emptySnapshot.toByteArray(), null) }
        val oversized = SyncSnapshot(
            hosts = mapOf("big" to SyncEntity("big", 1, null, org.json.JSONObject().put("pad", "x".repeat(MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES)))),
        )
        assertTrue(client(transport).push(oversized) is SyncCall.Rejected)
        assertTrue(transport.calls.isEmpty())
        val rejected = FakeTransport { _, _ -> MultibotSyncReply(413, null, null) }
        assertTrue(client(rejected).push(SyncSnapshot.EMPTY) is SyncCall.Rejected)
    }

    @Test
    fun faviconDownloadVerifiesTheHashShapeAndSize() {
        val bytes = png()
        val hash = MultibotFaviconStore.sha256(bytes)
        val transport = FakeTransport { _, url ->
            assertTrue(url.endsWith("/v1/multibot/favicons/$hash"))
            MultibotSyncReply(200, bytes, "image/png")
        }
        val reply = client(transport).downloadFavicon(hash)
        val ok = reply as SyncCall.Ok<ByteArray>
        assertTrue(ok.value.contentEquals(bytes))
        assertTrue(client(transport).downloadFavicon("../etc/passwd") is SyncCall.Rejected)
        val huge = FakeTransport { _, _ -> MultibotSyncReply(200, ByteArray(MULTIBOT_SYNC_MAX_FAVICON_BYTES + 1), "image/png") }
        assertTrue(client(huge).downloadFavicon(hash) is SyncCall.Rejected)
        assertTrue(client(FakeTransport { _, _ -> MultibotSyncReply(404, null, null) }).downloadFavicon(hash) is SyncCall.NotDeployed)
    }

    @Test
    fun faviconUploadOnlySendsVerifiedPngBytes() {
        val bytes = png()
        val hash = MultibotFaviconStore.sha256(bytes)
        val transport = FakeTransport { method, _ ->
            assertEquals("PUT", method)
            MultibotSyncReply(204, null, null)
        }
        assertTrue(client(transport).uploadFavicon(hash, bytes) is SyncCall.Ok)
        assertTrue(transport.lastPng!!.contentEquals(bytes))
        assertNull(transport.lastJson)
        assertTrue(client(transport).uploadFavicon("a".repeat(64), bytes) is SyncCall.Rejected)
        assertTrue(client(transport).uploadFavicon(hash, "nope".toByteArray()) is SyncCall.Rejected)
    }

    @Test
    fun unknownStatusCodesAreSoftFailures() {
        assertTrue(client(FakeTransport { _, _ -> MultibotSyncReply(500, null, null) }).pull() is SyncCall.Unavailable)
        assertTrue(client(FakeTransport { _, _ -> MultibotSyncReply(429, null, null) }).pull() is SyncCall.Unavailable)
    }
}
