package dev.multiprompt.companion.data

import dev.multiprompt.companion.reader.MultibotDirectory
import dev.multiprompt.companion.reader.MultibotHarnessChoice
import dev.multiprompt.companion.reader.MultibotHandoverContext
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.reader.toMultibotSummary
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeepWorkProtocolTest {
    private fun summary(extra: String = "") = (MultibotProtocol.decodeEvent(
        """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"Chat","cwd":"/repo","source_path":"/chat.jsonl","updated_at_ms":123456,"working":false$extra}]}""",
    ) as MultibotProtocol.Event.Sessions).sessions.single()

    @Test
    fun attentionFieldsSurviveDirectoryCacheAndHarnessWire() {
        for (origin in listOf("human", "cross_session", "system", "background")) {
            for (escalation in listOf("notify", "silent")) {
                val summary = summary(""", "last_turn_origin":"$origin", "escalation":"$escalation", "blocked_reason":"Sign in again", "waiting_for_permission":true, "needs_attention":true, "last_assistant_id":"reply-1", "last_assistant_ms":123123, "last_assistant_preview":"Please approve" """)
                val session = MultibotDirectory.sessions(emptyList(), MultibotProtocol.Event.SessionUpdated(summary), "host").single()
                assertEquals(origin, session.multibotLastTurnOrigin)
                assertTrue(session.multibotWaitingForPermission)
                assertTrue(session.multibotNeedsAttention)
                assertEquals("reply-1", session.multibotLastAssistantId)
                assertEquals(123123L, session.multibotLastAssistantMs)
                assertEquals("Please approve", session.preview)
                assertEquals(escalation, session.multibotEscalation)
                assertEquals("Sign in again", session.multibotBlockedReason)
                val cached = SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(session))).single()
                assertEquals(session, cached)
                val roundTrip = cached.toMultibotSummary()
                assertEquals(summary, roundTrip)
                val request = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
                    roundTrip, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()),
                ))).getJSONObject("session")
                assertEquals(origin, request.getString("last_turn_origin"))
                assertTrue(request.getBoolean("waiting_for_permission"))
                assertEquals(escalation, request.getString("escalation"))
                assertEquals("Sign in again", request.getString("blocked_reason"))
            }
        }
    }

    @Test
    fun nativeSessionIdSurvivesCacheAndWireAndMayBeMissing() {
        fun wire(summary: dev.multiprompt.companion.reader.MultibotSessionSummary) = JSONObject(MultibotProtocol.encodeRequest(
            MultibotProtocol.Request.SwitchHarness(summary, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList())),
        )).getJSONObject("session")
        val known = summary(""", "native_session_id":"native-1" """)
        assertEquals("native-1", known.nativeSessionId)
        val session = known.toTmuxSession("host")
        assertEquals("native-1", session.multibotNativeSessionId)
        val cached = SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(session))).single()
        assertEquals(session, cached)
        assertEquals("native-1", cached.toMultibotSummary().nativeSessionId)
        assertEquals("native-1", wire(cached.toMultibotSummary()).getString("native_session_id"))

        for (extra in listOf("", """, "native_session_id":null""")) {
            val unknown = summary(extra)
            assertNull(unknown.nativeSessionId)
            val decoded = SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(unknown.toTmuxSession("host")))).single()
            assertNull(decoded.multibotNativeSessionId)
            assertFalse(wire(decoded.toMultibotSummary()).has("native_session_id"))
        }
    }

    @Test
    fun missingAndNullFieldsKeepOldDaemonsCompatible() {
        for (extra in listOf("", """, "last_turn_origin":null, "waiting_for_permission":null, "escalation":null, "blocked_reason":null""")) {
            val summary = summary(extra)
            assertEquals("human", summary.lastTurnOrigin)
            assertFalse(summary.waitingForPermission)
            assertNull(summary.escalation)
            assertNull(summary.blockedReason)
            val session = summary.toTmuxSession("host")
            assertEquals("human", session.multibotLastTurnOrigin)
            assertFalse(session.multibotWaitingForPermission)
            assertNull(session.multibotEscalation)
            assertNull(session.multibotBlockedReason)
            assertEquals("New chat", session.preview)
        }
    }

    @Test
    fun blockedReasonOnlyReplacesMissingOrBlankPreview() {
        for (preview in listOf("", "   ")) {
            val session = summary(""", "blocked_reason":"Sign in again", "last_assistant_preview":"$preview" """).toTmuxSession("host")
            assertEquals("Sign in again", session.preview)
            assertEquals(session, SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(session))).single())
            val blank = session.copy(preview = preview)
            assertEquals("Sign in again", SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(blank))).single().preview)
            assertEquals("Sign in again", SessionCacheCodec.persisted("host", blank).preview)
        }
        assertEquals("A real reply", summary(""", "blocked_reason":"Sign in again", "last_assistant_preview":"A real reply" """).toTmuxSession("host").preview)
        assertEquals("New chat", summary(""", "blocked_reason":"   " """).toTmuxSession("host").preview)
    }

    @Test
    fun directoryReplacesAndClearsEscalationFields() {
        val notifying = summary(""", "last_turn_origin":"background", "escalation":"notify", "blocked_reason":"Quota reached" """)
        val initial = MultibotDirectory.sessions(emptyList(), MultibotProtocol.Event.Sessions(listOf(notifying)), "host")
        assertEquals("notify", initial.single().multibotEscalation)
        val silent = MultibotDirectory.sessions(initial, MultibotProtocol.Event.SessionUpdated(notifying.copy(escalation = "silent")), "host")
        assertEquals("silent", silent.single().multibotEscalation)
        val cleared = MultibotDirectory.sessions(silent, MultibotProtocol.Event.SessionUpdated(summary()), "host").single()
        assertNull(cleared.multibotEscalation)
        assertNull(cleared.multibotBlockedReason)
        assertEquals("human", cleared.multibotLastTurnOrigin)
    }

    @Test
    fun blankAssistantPreviewNeverUsesTheShellOrFolderAsFallback() {
        val session = summary(""", "last_assistant_preview":"   " """).toTmuxSession("host")
        assertEquals("New chat", session.preview)
        for (extra in listOf("", """, "multibotLastTurnOrigin":null, "multibotWaitingForPermission":null, "multibotEscalation":null, "multibotBlockedReason":null""")) {
            val cached = SessionCacheCodec.decode("host", """[{"name":"s1","multibotSessionId":"s1","workingDirectory":"/repo/bash","paneCommand":"bash","preview":""$extra}]""").single()
            assertEquals("human", cached.multibotLastTurnOrigin)
            assertFalse(cached.multibotWaitingForPermission)
            assertNull(cached.multibotEscalation)
            assertNull(cached.multibotBlockedReason)
            assertEquals("New chat", cached.preview)
        }
    }
}
