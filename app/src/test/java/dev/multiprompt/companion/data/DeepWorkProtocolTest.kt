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
        for (origin in listOf("human", "cross_session", "system")) {
            val summary = summary(""", "last_turn_origin":"$origin", "waiting_for_permission":true, "needs_attention":true, "last_assistant_id":"reply-1", "last_assistant_ms":123123, "last_assistant_preview":"Please approve" """)
            val session = MultibotDirectory.sessions(emptyList(), MultibotProtocol.Event.SessionUpdated(summary), "host").single()
            assertEquals(origin, session.multibotLastTurnOrigin)
            assertTrue(session.multibotWaitingForPermission)
            assertTrue(session.multibotNeedsAttention)
            assertEquals("reply-1", session.multibotLastAssistantId)
            assertEquals(123123L, session.multibotLastAssistantMs)
            assertEquals("Please approve", session.preview)
            val cached = SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(session))).single()
            assertEquals(session, cached)
            val roundTrip = cached.toMultibotSummary()
            assertEquals(summary, roundTrip)
            val request = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
                roundTrip, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()),
            ))).getJSONObject("session")
            assertEquals(origin, request.getString("last_turn_origin"))
            assertTrue(request.getBoolean("waiting_for_permission"))
        }
    }

    @Test
    fun missingAndNullFieldsKeepOldDaemonsCompatible() {
        for (extra in listOf("", """, "last_turn_origin":null, "waiting_for_permission":null""")) {
            val summary = summary(extra)
            assertEquals("human", summary.lastTurnOrigin)
            assertFalse(summary.waitingForPermission)
            val session = summary.toTmuxSession("host")
            assertEquals("human", session.multibotLastTurnOrigin)
            assertFalse(session.multibotWaitingForPermission)
            assertEquals("New chat", session.preview)
        }
    }

    @Test
    fun blankAssistantPreviewNeverUsesTheShellOrFolderAsFallback() {
        val session = summary(""", "last_assistant_preview":"   " """).toTmuxSession("host")
        assertEquals("New chat", session.preview)
        for (extra in listOf("", """, "multibotLastTurnOrigin":null, "multibotWaitingForPermission":null""")) {
            val cached = SessionCacheCodec.decode("host", """[{"name":"s1","multibotSessionId":"s1","workingDirectory":"/repo/bash","paneCommand":"bash","preview":""$extra}]""").single()
            assertEquals("human", cached.multibotLastTurnOrigin)
            assertFalse(cached.multibotWaitingForPermission)
            assertEquals("New chat", cached.preview)
        }
    }
}
