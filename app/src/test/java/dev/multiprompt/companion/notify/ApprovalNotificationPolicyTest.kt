package dev.multiprompt.companion.notify

import dev.multiprompt.companion.reader.ChatHistory
import dev.multiprompt.companion.reader.ChatHistoryProtocol
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.reader.PendingQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalNotificationPolicyTest {
    private fun history(vararg messages: Pair<String, String>) = ChatHistory(
        sid = "proof",
        rows = messages.mapIndexed { index, (role, text) ->
            ChatHistoryProtocol.Row(role, text, "$index", "", index.toLong(), index + 1L)
        },
    )

    private fun summary(json: String) = (MultibotProtocol.decodeEvent("""{"event":"sessions","sessions":[$json]}""") as MultibotProtocol.Event.Sessions).sessions.single()

    private fun session(escalation: String?, waiting: Boolean = false) = summary(
        """{"id":"s1","agent":"claude","title":"Work","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1,"working":true,"last_turn_origin":"background","waiting_for_permission":$waiting,"escalation":${escalation?.let { "\"$it\"" } ?: "null"}}""",
    )

    @Test
    fun protocolDecodesNotifySilentAndAbsentEscalation() {
        assertEquals("notify", session("notify").escalation)
        assertEquals("silent", session("silent").escalation)
        assertNull(session(null).escalation)
        assertEquals("notify", session("notify").toTmuxSession("host").multibotEscalation)
        assertNull(session(null).toTmuxSession("host").multibotEscalation)
        assertTrue(session("notify", waiting = true).waitingForPermission)
    }

    @Test
    fun unfavoritedSessionWaitingForPermissionNotifies() {
        val plan = ReplyNotificationPolicy.plan(
            baselined = true,
            replied = emptySet(),
            current = mapOf("a" to 0),
            frontKey = null,
            active = emptySet(),
            favorites = emptySet(),
            urgentKeys = setOf("a"),
        )
        assertEquals(listOf("a"), plan.notify)
    }

    @Test
    fun unfavoritedNotifyEscalationNotifiesWithoutAnyUnreadCount() {
        val plan = ReplyNotificationPolicy.plan(true, emptySet(), emptyMap(), null, emptySet(), emptySet(), setOf("a", "b"))
        assertEquals(listOf("a", "b"), plan.notify)
        assertTrue(plan.cancel.isEmpty())
    }

    @Test
    fun silentAndOrdinaryUnfavoritedRepliesStayQuiet() {
        val silent = ReplyNotificationPolicy.plan(true, setOf("a"), mapOf("a" to 3), null, emptySet(), emptySet(), emptySet())
        assertTrue(silent.notify.isEmpty())
        val ordinary = ReplyNotificationPolicy.plan(true, setOf("a", "b"), mapOf("a" to 2, "b" to 0), null, emptySet(), emptySet(), setOf("b"))
        assertEquals(listOf("b"), ordinary.notify)
    }

    @Test
    fun theOpenSessionIsNeverNotifiedAndLosesItsUrgentNotification() {
        val plan = ReplyNotificationPolicy.plan(true, emptySet(), mapOf("a" to 0), "a", setOf("a"), emptySet(), setOf("a"))
        assertTrue(plan.notify.isEmpty())
        assertEquals(setOf("a"), plan.cancel)
    }

    @Test
    fun urgentNotificationSurvivesSteadyTicksAndClearsOnceResolved() {
        val steady = ReplyNotificationPolicy.plan(true, emptySet(), mapOf("a" to 0), null, setOf("a"), emptySet(), setOf("a"))
        assertTrue(steady.cancel.isEmpty())
        assertEquals(listOf("a"), steady.notify)
        val resolved = ReplyNotificationPolicy.plan(true, emptySet(), mapOf("a" to 0), null, setOf("a"), emptySet(), emptySet())
        assertEquals(setOf("a"), resolved.cancel)
        assertTrue(resolved.notify.isEmpty())
    }

    @Test
    fun firstRefreshBaselinesWithoutAlerting() {
        val plan = ReplyNotificationPolicy.plan(false, emptySet(), emptyMap(), null, emptySet(), emptySet(), setOf("a"))
        assertTrue(plan.notify.isEmpty())
    }

    @Test
    fun urgentTextCoversApprovalsAndEscalation() {
        assertEquals(ReplyNotificationPolicy.APPROVAL, ReplyNotificationPolicy.urgentText(true, null, null))
        assertTrue(ReplyNotificationPolicy.urgentText(true, null, history("assistant" to "Ran the migration"))?.startsWith(ReplyNotificationPolicy.APPROVAL) == true)
        assertEquals(
            "Ship the release.",
            ReplyNotificationPolicy.urgentText(false, "notify", history("assistant" to "Ship the release. Then tag it.")),
        )
        assertEquals(ReplyNotificationPolicy.ATTENTION, ReplyNotificationPolicy.urgentText(false, "notify", null))
        assertNull(ReplyNotificationPolicy.urgentText(false, "silent", history("assistant" to "Quiet update.")))
        assertNull(ReplyNotificationPolicy.urgentText(false, null, history("assistant" to "Ordinary reply.")))
    }

    @Test
    fun approvalTextNamesTheBlockingQuestion() {
        val prompt = PendingQuestion(
            callId = "c1",
            index = 0,
            title = "Allow npm install?",
            header = "Permission",
            options = emptyList(),
            multiSelect = false,
            other = false,
            provider = "claude",
        )
        val text = ReplyNotificationPolicy.urgentText(true, null, ChatHistory(pendingQuestions = listOf(prompt)))
        assertEquals("Waiting for your approval: Allow npm install?", text)
    }

    @Test
    fun urgencyKeyExcludesMutedArchivedDissolvedAndHibernatingSessions() {
        assertTrue(ReplyNotificationPolicy.urgencyKey(true, null, false, false, false, false))
        assertTrue(ReplyNotificationPolicy.urgencyKey(false, "notify", false, false, false, false))
        assertEquals(false, ReplyNotificationPolicy.urgencyKey(true, null, true, false, false, false))
        assertEquals(false, ReplyNotificationPolicy.urgencyKey(false, "notify", false, true, false, false))
        assertEquals(false, ReplyNotificationPolicy.urgencyKey(true, null, false, false, true, false))
        assertEquals(false, ReplyNotificationPolicy.urgencyKey(true, null, false, false, false, true))
        assertEquals(false, ReplyNotificationPolicy.urgencyKey(false, "silent", false, false, false, false))
        assertEquals(false, ReplyNotificationPolicy.urgencyKey(false, null, false, false, false, false))
    }
}
