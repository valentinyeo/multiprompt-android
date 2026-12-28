package dev.multiprompt.companion.account

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class MultibotSyncEngineTest {

    private val account = "account-1"
    private val syncUrl = "https://account.example/v1/multibot/sync"
    private val emptySnapshot =
        """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}"""

    private class FakeTransport(var respond: (String, String) -> MultibotSyncReply) : MultibotSyncTransport {
        val calls = mutableListOf<Pair<String, String>>()

        override fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply {
            calls += method to url
            return respond(method, url)
        }

        fun count(method: String): Int = calls.count { it.first == method }
    }

    private fun tempDir(): File = Files.createTempDirectory("multibot-sync").toFile()

    private fun engine(transport: MultibotSyncTransport, journal: MultibotSyncStore, favicons: MultibotFaviconStore, now: Long = 1_000L) =
        MultibotSyncEngine(
            MultibotSyncClient(transport, "https://account.example", MultibotSyncTokens({ "token" }, {})),
            journal,
            favicons,
            { now },
        )

    private fun png(payload: String = "icon"): ByteArray =
        byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10) + payload.toByteArray(Charsets.US_ASCII)

    private val local = SyncLocalState(
        hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, true)),
        workspaces = listOf(SyncLocalWorkspace("App", 0)),
    )

    @Test
    fun undeployedSyncLeavesEverythingAlone() {
        val transport = FakeTransport { _, _ -> MultibotSyncReply(404, null, null) }
        val journal = MultibotSyncStore(tempDir())
        val run = engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local)
        assertEquals(SyncRun.NotDeployed, run)
        assertNull(journal.load(account))
        assertEquals(0, transport.count("PUT"))
    }

    @Test
    fun offlineSyncLeavesEverythingAlone() {
        val transport = FakeTransport { _, _ -> throw IOException("offline") }
        val journal = MultibotSyncStore(tempDir())
        assertEquals(SyncRun.Unavailable, engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local))
        assertNull(journal.load(account))
    }

    @Test
    fun outageAfterPullStillAppliesRemoteStateWithoutLosingLocalEdits() {
        val journal = MultibotSyncStore(tempDir())
        val transport = FakeTransport { method, _ ->
            if (method == "GET") MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json")
            else MultibotSyncReply(503, null, null)
        }
        val run = engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local)
        assertTrue(run is SyncRun.Done)
        assertNull(journal.load(account))
    }

    @Test
    fun firstRunPushesLocalStateAndJournalsTheMergedSnapshot() {
        val journal = MultibotSyncStore(tempDir())
        val transport = FakeTransport { method, _ ->
            when (method) {
                "GET" -> MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json")
                else -> MultibotSyncReply(
                    200,
                    """{"schema_version":1,"hosts":{"vps":{"id":"vps","updated_at_ms":1000,"deleted_at_ms":null,"value":{"label":"vps","hostname":"host.example","user":"dev","port":22,"auto_deploy":true}}},"workspaces":{"App":{"id":"App","updated_at_ms":1000,"deleted_at_ms":null,"value":{"id":"App","name":"App","position":0}}},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""".toByteArray(),
                    "application/json",
                )
            }
        }
        val run = engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local)
        assertTrue(run is SyncRun.Done)
        assertEquals(1, transport.count("PUT"))
        assertEquals("host.example", SyncHostValue.read(run.let { (it as SyncRun.Done).merged }.hosts.getValue("vps"))?.hostname)
        assertNotNull(journal.load(account))
        assertEquals(1000L, journal.load(account)!!.hosts.getValue("vps").updatedAtMs)
    }

    @Test
    fun aSecondRunWithNoLocalChangesDoesNotPush() {
        val journal = MultibotSyncStore(tempDir())
        val server = SyncSnapshot.parse(emptySnapshot.toByteArray())
        journal.save(
            account,
            MultibotSyncExport.snapshot(server, local, 1_000L),
        )
        val body = journal.load(account)!!.encoded()
        val transport = FakeTransport { _, _ -> MultibotSyncReply(200, body, "application/json") }
        val run = engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local)
        assertTrue(run is SyncRun.Done)
        assertEquals(0, transport.count("PUT"))
    }

    @Test
    fun referencedFaviconsAreDownloadedVerifiedAndCached() {
        val bytes = png()
        val hash = MultibotFaviconStore.sha256(bytes)
        val favicons = MultibotFaviconStore(tempDir())
        val snapshot = """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":10,"deleted_at_ms":null,"value":{"favicon":"work.png"}}},"favorites":{},"inbox_splits":null,"favicon_hashes":{"work.png":"$hash"}}"""
        val transport = FakeTransport { method, url ->
            if (method == "GET" && url.startsWith(syncUrl)) MultibotSyncReply(200, snapshot.toByteArray(), "application/json")
            else if (url.endsWith("/v1/multibot/favicons/$hash")) MultibotSyncReply(200, bytes, "image/png")
            else MultibotSyncReply(404, null, null)
        }
        val run = engine(transport, MultibotSyncStore(tempDir()), favicons).run(account, local)
        val done = run as SyncRun.Done
        assertEquals(favicons.path(hash), done.iconFiles.getValue("work.png"))
        assertNotNull(favicons.file(hash))
    }

    @Test
    fun aCorruptFaviconIsNotCachedAndNeverBlocksTheRun() {
        val bytes = png()
        val hash = MultibotFaviconStore.sha256(bytes)
        val favicons = MultibotFaviconStore(tempDir())
        val snapshot = """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":10,"deleted_at_ms":null,"value":{"favicon":"work.png"}}},"favorites":{},"inbox_splits":null,"favicon_hashes":{"work.png":"$hash"}}"""
        val transport = FakeTransport { method, url ->
            if (method == "GET" && url.startsWith(syncUrl)) MultibotSyncReply(200, snapshot.toByteArray(), "application/json")
            else MultibotSyncReply(200, "not-a-png".toByteArray(), "image/png")
        }
        val run = engine(transport, MultibotSyncStore(tempDir()), favicons).run(account, local)
        assertTrue(run is SyncRun.Done)
        assertNull(favicons.file(hash))
        assertTrue((run as SyncRun.Done).iconFiles.isEmpty())
    }

    @Test
    fun oneDeviceEditReachesTheServerAsTheMergedWinner() {
        val journal = MultibotSyncStore(tempDir())
        var server = SyncSnapshot.parse(emptySnapshot.toByteArray())
        journal.save(account, MultibotSyncExport.snapshot(server, local, 1_000L))
        val renamed = local.copy(hosts = listOf(SyncHostValue("vps", "host.example", "dev", 2222, true)))
        var puts = 0
        val transport = object : MultibotSyncTransport {
            override fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply {
                if (method == "GET") return MultibotSyncReply(200, server.encoded(), "application/json")
                puts++
                val merged = MultibotSyncMerge.merge(SyncSnapshot.parse(json!!), server)
                server = merged
                return MultibotSyncReply(200, merged.encoded(), "application/json")
            }
        }
        val run = engine(transport, journal, MultibotFaviconStore(tempDir()), 5_000L).run(account, renamed)
        assertTrue(run is SyncRun.Done)
        assertEquals(1, puts)
        assertEquals(2222, SyncHostValue.read((run as SyncRun.Done).merged.hosts.getValue("vps"))!!.port)
        assertEquals(2222, SyncHostValue.read(journal.load(account)!!.hosts.getValue("vps"))!!.port)
    }

    @Test
    fun freshDevicePullsExistingRemoteSnapshotWithoutPushingLegacyStateOverTombstones() {
        val journal = MultibotSyncStore(tempDir())
        val remote = """{"schema_version":1,"hosts":{},"workspaces":{"Hypertask":{"id":"Hypertask","updated_at_ms":1000,"deleted_at_ms":null,"value":{"id":"Hypertask","name":"Hypertask","position":0}},"Yeo UX":{"id":"Yeo UX","updated_at_ms":2000,"deleted_at_ms":2000,"value":null}},"groups":{},"session_meta":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":3000,"deleted_at_ms":null,"value":{"workspace_id":"Hypertask"}}},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}"""
        val transport = FakeTransport { method, _ ->
            if (method == "GET") MultibotSyncReply(200, remote.toByteArray(), "application/json")
            else MultibotSyncReply(500, null, null)
        }
        val legacyLocal = SyncLocalState(
            hosts = listOf(SyncHostValue("vps", "host.example", "dev", 22, true)),
            workspaces = listOf(SyncLocalWorkspace("Yeo UX", 0)),
            sessions = listOf(
                SyncLocalSession(
                    key = "vps:claude:work",
                    workspaceName = "Yeo UX",
                    groupName = null,
                    pinned = false,
                    muted = false,
                    face = null,
                    lastUsedMs = 0L,
                    lastInputMs = null,
                    visits = emptyList(),
                ),
            ),
        )
        val run = engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, legacyLocal)
        assertEquals(0, transport.count("PUT"))
        val done = run as SyncRun.Done
        assertTrue(done.merged.workspaces.getValue("Yeo UX").deleted)
        assertFalse(done.merged.workspaces.getValue("Hypertask").deleted)
        assertEquals("Hypertask", done.merged.sessionMeta.getValue("vps:claude:work").liveObject()!!.opt("workspace_id"))
        assertTrue(done.merged.sameContent(SyncSnapshot.parse(remote.toByteArray())))
        assertEquals(true, journal.load(account)?.sameContent(done.merged))
    }

    @Test
    fun aCorruptJournalPausesSyncInsteadOfInventingAnEmptyBaseline() {
        val dir = tempDir()
        val journal = MultibotSyncStore(dir)
        journal.save(account, SyncSnapshot.EMPTY)
        dir.listFiles()!!.single().writeText("{corrupt")
        var calls = 0
        val transport = FakeTransport { _, _ ->
            calls++
            MultibotSyncReply(200, emptySnapshot.toByteArray(), "application/json")
        }
        assertEquals(SyncRun.Unavailable, engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local))
        assertEquals(0, calls)
    }

    @Test
    fun missingJournalStartsFromAnEmptyBaseline() {
        val dir = tempDir()
        dir.mkdirs()
        val journal = MultibotSyncStore(dir)
        val transport = FakeTransport { _, _ -> MultibotSyncReply(404, null, null) }
        val run = engine(transport, journal, MultibotFaviconStore(tempDir())).run(account, local)
        assertEquals(SyncRun.NotDeployed, run)
        assertFalse(dir.listFiles().orEmpty().any { it.extension == "json" })
    }

    private val chatKey = "vps:claude:work"

    private fun chatSnapshot(clock: Long, value: JSONObject) = SyncSnapshot(
        workspaces = listOf("general" to "General", "ws-hypertask-1" to "Hypertask", "ws-ops" to "Ops").associate { (id, name) ->
            id to SyncEntity(id, 10, null, JSONObject().put("id", id).put("name", name).put("position", 0))
        },
        groups = mapOf(
            "grp-2" to SyncEntity(
                "grp-2", 10, null,
                JSONObject().put("id", "grp-2").put("name", "Leads").put("workspace_id", "ws-hypertask-1"),
            ),
        ),
        sessionMeta = mapOf(chatKey to SyncEntity(chatKey, clock, null, value)),
    )

    private fun visited(workspace: String?, vararg visits: Long) = SyncLocalState(
        sessions = listOf(
            SyncLocalSession(
                key = chatKey,
                workspaceName = workspace,
                groupName = null,
                pinned = false,
                muted = false,
                face = null,
                lastUsedMs = 0L,
                lastInputMs = visits.lastOrNull(),
                visits = visits.toList(),
                layoutOwned = false,
            ),
        ),
        workspaces = listOf("General", "Hypertask", "Ops").map { SyncLocalWorkspace(it, 0) },
    )

    private class RecordingServer(
        var remote: SyncSnapshot,
        var online: Boolean = true,
        val knowsMoveStamps: Boolean = true,
    ) : MultibotSyncTransport {
        val pushes = mutableListOf<SyncSnapshot>()

        override fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply {
            if (method == "GET") return MultibotSyncReply(200, remote.encoded(), "application/json")
            pushes += SyncSnapshot.parse(json!!)
            val stamped = "workspace_updated_at_ms" in String(json, Charsets.UTF_8)
            return when {
                !online -> MultibotSyncReply(503, null, null)
                stamped && !knowsMoveStamps -> MultibotSyncReply(400, null, null)
                else -> MultibotSyncReply(200, json, "application/json")
            }
        }
    }

    private fun chatOf(snapshot: SyncSnapshot): SyncSessionValue =
        SyncSessionValue.read(snapshot.sessionMeta.getValue(chatKey))!!

    @Test
    fun visitingAChatNeverPushesItBackToTheWorkspaceDesktopMovedItFrom() {
        val journal = MultibotSyncStore(tempDir())
        journal.save(account, chatSnapshot(100, JSONObject().put("workspace_id", "general")))
        val server = RecordingServer(
            chatSnapshot(
                2_000,
                JSONObject().put("workspace_id", "ws-hypertask-1").put("group_id", "grp-2").put("workspace_updated_at_ms", 2_000L),
            ),
        )
        val run = engine(server, journal, MultibotFaviconStore(tempDir()), 3_000L)
            .run(account, visited("General", 2_900L)) as SyncRun.Done
        listOf(server.pushes.single(), run.merged, journal.load(account)!!).map(::chatOf).forEach { chat ->
            assertEquals("ws-hypertask-1", chat.workspaceId)
            assertEquals("grp-2", chat.groupId)
            assertEquals(2_000L, chat.workspaceUpdatedAtMs)
            assertEquals(listOf(2_900L), chat.visits)
        }
    }

    @Test
    fun aServerThatDoesNotKnowMoveStampsStillReceivesTheMove() {
        val journal = MultibotSyncStore(tempDir())
        journal.save(account, chatSnapshot(100, JSONObject().put("workspace_id", "general")))
        val server = RecordingServer(
            chatSnapshot(100, JSONObject().put("workspace_id", "general")),
            knowsMoveStamps = false,
        )
        val run = engine(server, journal, MultibotFaviconStore(tempDir()), 3_000L).run(account, visited("Hypertask", 2_900L))
        assertEquals(2, server.pushes.size)
        assertEquals(3_000L, chatOf(server.pushes.first()).workspaceUpdatedAtMs)
        val accepted = chatOf((run as SyncRun.Done).merged)
        assertEquals("ws-hypertask-1", accepted.workspaceId)
        assertNull(accepted.workspaceUpdatedAtMs)
        assertEquals(listOf(2_900L), accepted.visits)
    }

    @Test
    fun repairingACorruptBaselineDoesNotBeatANewerDesktopMove() {
        val journal = MultibotSyncStore(tempDir())
        journal.save(account, chatSnapshot(100, JSONObject().put("workspace_id", "general").put("group_id", "grp-2")))
        val server = RecordingServer(
            chatSnapshot(2_000, JSONObject().put("workspace_id", "ws-ops").put("workspace_updated_at_ms", 2_000L)),
        )
        engine(server, journal, MultibotFaviconStore(tempDir()), 3_000L).run(account, visited("Hypertask", 2_900L))
        val chat = chatOf(server.pushes.single())
        assertEquals("ws-ops", chat.workspaceId)
        assertNull(chat.groupId)
    }

    @Test
    fun aFailedPushDoesNotTurnAReceivedMoveIntoAnAndroidMove() {
        val journal = MultibotSyncStore(tempDir())
        journal.save(account, chatSnapshot(100, JSONObject().put("workspace_id", "general")))
        val server = RecordingServer(
            chatSnapshot(2_000, JSONObject().put("workspace_id", "ws-hypertask-1").put("workspace_updated_at_ms", 2_000L)),
            online = false,
        )
        val favicons = MultibotFaviconStore(tempDir())
        engine(server, journal, favicons, 3_000L).run(account, visited("General", 2_900L))
        server.online = true
        server.remote = chatSnapshot(4_000, JSONObject().put("workspace_id", "ws-ops").put("workspace_updated_at_ms", 4_000L))
        engine(server, journal, favicons, 5_000L).run(account, visited("Hypertask", 2_900L, 4_900L))
        val chat = chatOf(server.pushes.last())
        assertEquals("ws-ops", chat.workspaceId)
        assertEquals(4_000L, chat.workspaceUpdatedAtMs)
        assertEquals(listOf(2_900L, 4_900L), chat.visits)
    }
}
