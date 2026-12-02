package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MultibotSyncModelTest {

    private fun jsonEqual(expected: Any?, actual: Any?): Boolean = when {
        expected == null || expected === JSONObject.NULL -> actual == null || actual === JSONObject.NULL
        actual == null || actual === JSONObject.NULL -> false
        expected is JSONObject && actual is JSONObject -> expected.length() == actual.length() &&
            expected.keys().asSequence().all { key -> actual.has(key) && jsonEqual(expected.get(key), actual.get(key)) }
        expected is JSONArray && actual is JSONArray -> expected.length() == actual.length() &&
            (0 until expected.length()).all { jsonEqual(expected.get(it), actual.get(it)) }
        expected is Number && actual is Number -> expected.toString().toBigDecimal().compareTo(actual.toString().toBigDecimal()) == 0
        else -> expected == actual
    }

    @Test
    fun jsonComparisonHandlesNestedValuesWithoutDependingOnKeyOrderOrNumberTypes() {
        val expected = JSONObject("""{"a":[1,null,{"ok":true}],"b":"text"}""")
        val actual = JSONObject("""{"b":"text","a":[1.0,null,{"ok":true}]}""")
        assertTrue(jsonEqual(expected, actual))
        assertTrue(jsonEqual(null, JSONObject.NULL))
        assertFalse(jsonEqual(JSONObject("""{"a":null}"""), JSONObject("""{"b":null}""")))
        assertFalse(jsonEqual(JSONArray("[1,2]"), JSONArray("[2,1]")))
        assertFalse(jsonEqual(JSONArray("[1]"), JSONArray("[1,2]")))
        assertFalse(jsonEqual(JSONObject.NULL, "null"))
        assertFalse(jsonEqual(1, "1"))
        assertFalse(jsonEqual(9007199254740992L, 9007199254740993L))
    }

    private val legacyEmpty = """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}"""

    private val empty = """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"section_collapse":null,"unread_boundaries":{},"waiting_sessions":{},"inbox_excluded":{},"favicon_hashes":{}}"""

    private val sidebarState = """"section_collapse":{"id":"section_collapse","updated_at_ms":1730000000700,"deleted_at_ms":null,"value":{"pinned":true,"recents":false,"rooms":true}},"unread_boundaries":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":1730000000800,"deleted_at_ms":null,"value":{"last_read_assistant_id":"msg-9","last_read_ms":1730000000800,"manual_unread":null}}},"waiting_sessions":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":1730000000900,"deleted_at_ms":null,"value":{"archived_at_ms":1730000000900,"last_activity_ms":1730000000000,"last_assistant_id":"msg-9","was_unread":false,"quiet_at_archive":true,"approval_at_archive":false}}},"inbox_excluded":{"vps:claude:old":{"id":"vps:claude:old","updated_at_ms":1730000001000,"deleted_at_ms":null,"value":true},"vps:claude:back":{"id":"vps:claude:back","updated_at_ms":1730000001100,"deleted_at_ms":1730000001100,"value":null}},"""

    private val full = """{"schema_version":1,"hosts":{"vps":{"id":"vps","updated_at_ms":1730000000000,"deleted_at_ms":null,"value":{"label":"vps","hostname":"host.example","user":"dev","port":22,"auto_deploy":true}}},"workspaces":{"ws1":{"id":"ws1","updated_at_ms":1730000000100,"deleted_at_ms":null,"value":{"folders":[{"host":null,"path":"/srv/app"}],"favicon":null,"id":"ws1","name":"App","color":null,"archived":false,"snoozed":false,"snoozed_until_ms":null,"position":0,"last_active_session":null}}},"groups":{"g1":{"id":"g1","updated_at_ms":1730000000200,"deleted_at_ms":1730000000300,"value":null}},"session_meta":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":1730000000400,"deleted_at_ms":null,"value":{"workspace_id":"ws1","group_id":null,"pinned":true,"last_input_ms":1730000000400,"last_used_ms":1730000000400,"frequent_visits_ms":[1730000000400],"hibernate_reply_boundary":{"archived_at_ms":1730000000400},"future_field":{"nested":true}}}},"favorites":{"vps:claude:work":{"id":"vps:claude:work","updated_at_ms":1730000000500,"deleted_at_ms":null,"value":true}},"inbox_splits":{"id":"inbox_splits","updated_at_ms":1730000000600,"deleted_at_ms":null,"value":{"frequent":false,"favorites":true,"all":true,"frequent_first":false}},$sidebarState"favicon_hashes":{"icon.png":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}"""

    @Test
    fun emptySnapshotRoundTripsExactly() {
        val snapshot = SyncSnapshot.parse(empty.toByteArray())
        assertTrue(jsonEqual(JSONObject(empty), snapshot.json()))
        assertTrue(snapshot.sameContent(SyncSnapshot.EMPTY))
    }

    @Test
    fun legacySnapshotWithoutSidebarStateDefaultsAndEmitsTheCanonicalShape() {
        val snapshot = SyncSnapshot.parse(legacyEmpty.toByteArray())
        assertNull(snapshot.sectionCollapse)
        assertTrue(snapshot.unreadBoundaries.isEmpty())
        assertTrue(snapshot.waitingSessions.isEmpty())
        assertTrue(snapshot.inboxExcluded.isEmpty())
        assertEquals(0, snapshot.extra.length())
        assertTrue(jsonEqual(JSONObject(empty), snapshot.json()))
        assertTrue(snapshot.sameContent(SyncSnapshot.EMPTY))
    }

    @Test
    fun explicitNullSidebarMapsReadAsEmpty() {
        val text = JSONObject(legacyEmpty).put("unread_boundaries", JSONObject.NULL)
            .put("waiting_sessions", JSONObject.NULL).put("inbox_excluded", JSONObject.NULL).toString()
        val snapshot = SyncSnapshot.parse(text.toByteArray())
        assertTrue(snapshot.sameContent(SyncSnapshot.EMPTY))
    }

    @Test
    fun sidebarStateParsesIntoFirstClassFields() {
        val snapshot = SyncSnapshot.parse(full.toByteArray())
        listOf("section_collapse", "unread_boundaries", "waiting_sessions", "inbox_excluded")
            .forEach { field -> assertFalse(snapshot.extra.has(field)) }
        val collapse = requireNotNull(snapshot.sectionCollapse)
        assertEquals("section_collapse", collapse.id)
        assertEquals(SyncSectionCollapse(pinned = true, recents = false), SyncSectionCollapse.read(collapse))
        assertEquals(true, collapse.liveObject()!!.getBoolean("rooms"))
        val boundary = snapshot.unreadBoundaries.getValue("vps:claude:work").liveObject()!!
        assertEquals("msg-9", boundary.getString("last_read_assistant_id"))
        assertTrue(boundary.isNull("manual_unread"))
        val waiting = snapshot.waitingSessions.getValue("vps:claude:work").liveObject()!!
        assertEquals(true, waiting.getBoolean("quiet_at_archive"))
        assertEquals(true, snapshot.inboxExcluded.getValue("vps:claude:old").value)
        assertTrue(snapshot.inboxExcluded.getValue("vps:claude:back").deleted)
        assertEquals(1730000001100L, snapshot.moments())
    }

    @Test
    fun momentsCountEverySingletonAndMap() {
        assertEquals(0L, SyncSnapshot.EMPTY.moments())
        val inboxOnly = SyncSnapshot(
            hosts = mapOf("a" to SyncEntity("a", 5)),
            inboxSplits = SyncEntity(SyncInboxValue.ID, 9),
        )
        assertEquals(9L, inboxOnly.moments())
        assertEquals(12L, SyncSnapshot(sectionCollapse = SyncEntity(SyncSectionCollapse.ID, 12)).moments())
        assertEquals(13L, SyncSnapshot(waitingSessions = mapOf("s" to SyncEntity("s", 4, 13))).moments())
    }

    @Test
    fun fullSnapshotRoundTripsExactly() {
        val snapshot = SyncSnapshot.parse(full.toByteArray())
        assertTrue(jsonEqual(JSONObject(full), snapshot.json()))
        assertTrue(SyncSnapshot.parse(snapshot.json()).sameContent(snapshot))
    }

    @Test
    fun unknownValueFieldsSurviveRoundTrip() {
        val snapshot = SyncSnapshot.parse(full.toByteArray())
        val text = snapshot.json().toString()
        assertTrue(text.contains("\"hibernate_reply_boundary\""))
        assertTrue(text.contains("\"future_field\""))
        assertTrue(text.contains("\"nested\":true"))
    }

    @Test
    fun tombstonesAndFavoritesSurviveRoundTrip() {
        val snapshot = SyncSnapshot.parse(full.toByteArray())
        val group = snapshot.groups.getValue("g1")
        assertTrue(group.deleted)
        assertEquals(1730000000300L, group.deletedAtMs)
        assertNull(group.liveValue())
        assertEquals(true, snapshot.favorites.getValue("vps:claude:work").value)
        assertTrue(snapshot.json().toString().contains("\"deleted_at_ms\":1730000000300"))
        assertTrue(snapshot.json().toString().contains("\"value\":null"))
    }

    @Test
    fun typedReadersExposeKnownFields() {
        val snapshot = SyncSnapshot.parse(full.toByteArray())
        val host = requireNotNull(SyncHostValue.read(snapshot.hosts.getValue("vps")))
        assertEquals("host.example", host.hostname)
        assertEquals(22, host.port)
        val meta = requireNotNull(SyncSessionValue.read(snapshot.sessionMeta.getValue("vps:claude:work")))
        assertTrue(meta.pinned)
        assertEquals(1730000000400L, meta.lastInputMs)
        assertEquals(listOf(1730000000400L), meta.visits)
        val inbox = requireNotNull(SyncInboxValue.read(snapshot.inboxSplits))
        assertEquals(false, inbox.frequent)
        assertEquals(false, inbox.frequentFirst)
        assertNull(SyncInboxValue.read(null))
    }

    @Test
    fun unknownEntityFieldsSurvive() {
        val text = full.replace(
            "\"deleted_at_ms\":null,\"value\":{\"label\":\"vps\"",
            "\"deleted_at_ms\":null,\"future_entity_field\":7,\"value\":{\"label\":\"vps\"",
        )
        val snapshot = SyncSnapshot.parse(text.toByteArray())
        assertTrue(snapshot.json().toString().contains("\"future_entity_field\":7"))
    }

    @Test
    fun rejectsBrokenContracts() {
        val broken = listOf(
            """{"schema_version":2,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":[],"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null}""",
            """{"schema_version":1,"hosts":{"x":{"id":"x","updated_at_ms":-1,"deleted_at_ms":null,"value":null}},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":{"x":{"id":"x","updated_at_ms":1.5,"deleted_at_ms":null,"value":null}},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":{"x":{"id":"x","updated_at_ms":1,"deleted_at_ms":null,"value":"text"}},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{"../x":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}""",
            """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{"icon.png":"ABC"}}""",
            """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"unread_boundaries":[],"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"section_collapse":true,"favicon_hashes":{}}""",
            """{"schema_version":1,"hosts":{},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"inbox_excluded":{"x":{"id":"x","updated_at_ms":1,"deleted_at_ms":null,"value":"yes"}},"favicon_hashes":{}}""",
        )
        broken.forEach { text ->
            runCatching { SyncSnapshot.parse(text.toByteArray()) }
                .onSuccess { fail("Accepted invalid snapshot: $text") }
        }
    }

    @Test
    fun clocksRequireExactSafeIntegers() {
        for (value in listOf(-1, 1.5, java.math.BigDecimal("1.5"),
            java.math.BigDecimal("9007199254740990.5"), java.math.BigInteger("18446744073709551616"),
            MAX_SAFE_MS + 1, Double.NaN, Double.POSITIVE_INFINITY, "1", JSONObject.NULL)) {
            assertNull("Accepted invalid clock: $value", safeClock(value))
        }
        assertEquals(0L, safeClock(0))
        assertEquals(1L, safeClock(java.math.BigDecimal("1.0")))
        assertEquals(MAX_SAFE_MS, safeClock(MAX_SAFE_MS))
    }

    @Test
    fun snapshotLargerThanFourMiBIsRejected() {
        val huge = "{\"schema_version\":1,\"hosts\":{},\"workspaces\":{},\"groups\":{},\"session_meta\":{},\"favorites\":{},\"inbox_splits\":null,\"favicon_hashes\":{},\"pad\":\"" +
            "x".repeat(MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES) + "\"}"
        runCatching { SyncSnapshot.parse(huge.toByteArray()) }.onSuccess { fail("Accepted oversized snapshot") }
    }

    @Test
    fun duplicateEntityIdsAreRejected() {
        val text = """{"schema_version":1,"hosts":{"a":{"id":"same","updated_at_ms":1,"deleted_at_ms":null,"value":null},"b":{"id":"same","updated_at_ms":2,"deleted_at_ms":null,"value":null}},"workspaces":{},"groups":{},"session_meta":{},"favorites":{},"inbox_splits":null,"favicon_hashes":{}}"""
        runCatching { SyncSnapshot.parse(text.toByteArray()) }.onSuccess { fail("Accepted duplicate ids") }
    }

    @Test
    fun exportNeverCarriesCredentialsOrChatHistory() {
        val profile = dev.multiprompt.companion.model.HostProfile(
            id = "host-1",
            label = "vps",
            hostname = "host.example",
            username = "dev",
            keySecretId = "host_key_host-1",
            passphraseSecretId = "passphrase_host-1",
            hostKeyType = "ssh-ed25519",
            hostKeyFingerprint = "SHA256:kept",
            hostKeys = listOf("ssh-ed25519 AAAAC3Nza"),
        )
        val session = dev.multiprompt.companion.model.TmuxSession(
            hostId = "host-1",
            name = "work",
            windows = 1,
            attachedClients = 0,
            lastActivityEpochSeconds = 1,
            preview = "secret chat message",
            title = "Secret title",
        )
        val state = MultibotLocalState.build(
            layout = AccountLayout(
                revision = 1,
                workspaces = listOf("App"),
                tabs = listOf(AccountTab("Work", "work", 0, "App")),
            ),
            profiles = listOf(profile),
            mapping = mapOf(0 to profile),
            sessions = listOf(session),
            pinnedKeys = emptyList(),
        )
        val encoded = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, state, 1_000L).json().toString()
        listOf("keySecretId", "host_key_host-1", "passphrase", "SHA256:kept", "AAAAC3Nza", "secret chat message", "Secret title")
            .forEach { forbidden -> assertFalse("Leaked $forbidden", encoded.contains(forbidden)) }
        assertTrue(encoded.contains("\"hostname\":\"host.example\""))
        assertTrue(encoded.contains("\"vps:shell:work\""))
    }

    @Test
    fun snapshotExtraKeysSurvive() {
        val text = JSONObject(empty).put("future_top", JSONObject().put("a", 1)).toString()
        val snapshot = SyncSnapshot.parse(text.toByteArray())
        assertEquals(1, snapshot.extra.getJSONObject("future_top").getInt("a"))
        assertTrue(snapshot.json().toString().contains("\"future_top\""))
    }
}
