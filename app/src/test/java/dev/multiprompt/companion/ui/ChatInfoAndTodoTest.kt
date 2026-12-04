package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.multiprompt.companion.data.SessionCacheCodec
import dev.multiprompt.companion.model.SessionWorker
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotSessionSummary
import dev.multiprompt.companion.reader.MultibotSubworker
import dev.multiprompt.companion.reader.MultibotTodoItem
import dev.multiprompt.companion.reader.toMultibotSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatInfoAndTodoTest {
    private val scheduler = TestCoroutineScheduler()
    @get:Rule val compose = createComposeRule(effectContext = UnconfinedTestDispatcher(scheduler))

    private fun summary(
        contextTokens: Long? = 42_000L,
        contextLimit: Long? = 200_000L,
        todosDone: Int = 2,
        todosTotal: Int = 5,
    ) = MultibotSessionSummary(
        id = "s1",
        agent = "claude",
        title = "Chat info work",
        cwd = "/home/valentin/projects/multiprompt",
        sourcePath = "/tmp/s1.jsonl",
        updatedAtMs = 1_700_000_000_000,
        working = false,
        subworkers = listOf(MultibotSubworker(42L, "worker", "MBRU-412", "/tmp", "claude", "sonnet", 1)),
        model = "claude-sonnet-4-5",
        effort = "high",
        contextTokens = contextTokens,
        contextLimit = contextLimit,
        todosDone = todosDone,
        todosTotal = todosTotal,
    )

    private fun session(name: String = "s1", working: Boolean = false, subworkers: List<SessionWorker> = emptyList()) = TmuxSession(
        hostId = "h1",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 100,
        workingDirectory = "/home/valentin/projects/multiprompt",
        title = "Chat info work",
        hostSessionId = "host-session-1",
        multibotSessionId = "s1",
        multibotAgent = "claude",
        multibotWorking = working,
        multibotSubworkers = subworkers,
        multibotModel = "claude-sonnet-4-5",
        multibotEffort = "high",
        multibotContextTokens = 42_000,
        multibotContextLimit = 200_000,
        multibotTodosDone = 2,
        multibotTodosTotal = 5,
    )

    @Test
    fun summaryCarriesContextAndTodoTotals() {
        val converted = summary().toTmuxSession("h1")
        assertEquals(42_000L, converted.multibotContextTokens)
        assertEquals(200_000L, converted.multibotContextLimit)
        assertEquals(2, converted.multibotTodosDone)
        assertEquals(5, converted.multibotTodosTotal)
        assertNull(summary(contextTokens = null, contextLimit = null).toTmuxSession("h1").multibotContextTokens)
    }

    @Test
    fun summaryRoundTripThroughCacheKeepsContextAndTodos() {
        val decoded = SessionCacheCodec.decode("h1", SessionCacheCodec.encode(listOf(summary().toTmuxSession("h1")))).single()
        assertEquals(42_000L, decoded.multibotContextTokens)
        assertEquals(200_000L, decoded.multibotContextLimit)
        assertEquals(2, decoded.multibotTodosDone)
        assertEquals(5, decoded.multibotTodosTotal)
    }

    @Test
    fun cacheKeepsMissingContextAsNull() {
        val bare = session().copy(multibotContextTokens = null, multibotContextLimit = null)
        val decoded = SessionCacheCodec.decode("h1", SessionCacheCodec.encode(listOf(bare))).single()
        assertNull(decoded.multibotContextTokens)
        assertNull(decoded.multibotContextLimit)
        assertEquals(0, SessionCacheCodec.decode("h1", """[{"name":"old"}]""").single().multibotTodosTotal)
    }

    @Test
    fun tmuxSessionRoundTripsBackToSummary() {
        val back = session().toMultibotSummary()
        assertEquals(42_000L, back.contextTokens)
        assertEquals(200_000L, back.contextLimit)
        assertEquals(2, back.todosDone)
        assertEquals(5, back.todosTotal)
    }

    @Test
    fun contextUsageMatchesDesktopFormatting() {
        assertEquals("42k / 200k (21%)", ChatInfoFormat.contextUsage(42_000, 200_000))
        assertEquals("500 / 1k (50%)", ChatInfoFormat.contextUsage(500, 1_000))
        assertEquals("1.5M / 2M (75%)", ChatInfoFormat.contextUsage(1_500_000, 2_000_000))
        assertEquals("0 / 200k (0%)", ChatInfoFormat.contextUsage(0, 200_000))
        assertEquals("200k / 200k (100%)", ChatInfoFormat.contextUsage(200_000, 200_000))
        assertEquals("42k used · limit not reported", ChatInfoFormat.contextUsage(42_000, 0))
        assertEquals("Not reported", ChatInfoFormat.contextUsage(null, 200_000))
        assertNull(ChatInfoFormat.contextUsage(null, null))
    }

    @Test
    fun contextPercentClampsAndRejectsBadLimits() {
        assertEquals(21, ChatInfoFormat.percent(42_000, 200_000))
        assertEquals(100, ChatInfoFormat.percent(500_000, 200_000))
        assertEquals(0, ChatInfoFormat.percent(0, 200_000))
        assertNull(ChatInfoFormat.percent(10, 0))
        assertNull(ChatInfoFormat.percent(10, null))
        assertNull(ChatInfoFormat.percent(null, 10))
    }

    @Test
    fun tokenCountCompactsThousandsAndMillions() {
        assertEquals("999", ChatInfoFormat.tokenCount(999))
        assertEquals("1k", ChatInfoFormat.tokenCount(1_000))
        assertEquals("42.5k", ChatInfoFormat.tokenCount(42_500))
        assertEquals("1M", ChatInfoFormat.tokenCount(1_000_000))
    }

    @Test
    fun doneWorkingCountsSubworkersWithoutTheWorkingFlag() {
        val busy = session(name = "busy", working = true)
        val withWorker = session(name = "worker", subworkers = listOf(SessionWorker(7, "worker", "MBRU-412", null, null, null, null)))
        val idle = session(name = "idle")
        val doneBucket = DoneWorkingCount.inDoneBucket(
            archivedKeys = setOf("h1::${busy.name}", "h1::${withWorker.name}", "h1::${idle.name}"),
        )
        assertEquals(2, DoneWorkingCount.count(listOf(busy, withWorker, idle), doneBucket))
        assertTrue(isWorkingOrHasSubworkers(withWorker))
        assertTrue(isWorkingOrHasSubworkers(busy))
        assertFalse(isWorkingOrHasSubworkers(idle))
        assertEquals("Done · 2 working", doneWorkingTitle(2))
        assertEquals("Done", doneWorkingTitle(0))
    }

    @Test
    fun chatInfoRowsOmitMissingValues() {
        val rows = chatInfoRows(session(), "VPS")
        assertEquals(listOf("Runtime", "Model", "Context window", "Working directory", "Session ID"), rows.map { it.label })
        assertEquals("Claude · VPS", rows.first { it.label == "Runtime" }.value)
        assertEquals("42k / 200k (21%)", rows.first { it.label == "Context window" }.value)
        val bare = TmuxSession(hostId = "h1", name = "", windows = 1, attachedClients = 0, lastActivityEpochSeconds = 1)
        assertEquals(listOf("Runtime"), chatInfoRows(bare, "").map { it.label })
    }

    @Test
    fun chatInfoSheetShowsTitleRuntimeModelContextAndCopyables() {
        compose.setContent { ChatInfoSheet(session(), "VPS") }
        compose.onNodeWithTag(CHAT_INFO_SHEET).assertIsDisplayed()
        compose.onNodeWithText("Chat info work").assertIsDisplayed()
        compose.onNodeWithText("Claude · VPS").assertIsDisplayed()
        compose.onNodeWithText("claude-sonnet-4-5 · high").assertIsDisplayed()
        compose.onNodeWithText("42k / 200k (21%)").assertIsDisplayed()
        compose.onNodeWithTag(CHAT_INFO_FOLDER).performClick()
        compose.runOnIdle { assertEquals(FOLDER_COPIED, ShadowToast.getTextOfLatestToast()) }
        compose.onNodeWithTag(CHAT_INFO_SESSION_ID).performClick()
        compose.runOnIdle { assertEquals("Chat ID copied", ShadowToast.getTextOfLatestToast()) }
    }

    @Test
    fun chatInfoCopyGoesToTheClipboard() {
        val copied = arrayOfNulls<ClipboardManager>(1)
        compose.setContent {
            copied[0] = LocalClipboardManager.current
            ChatInfoSheet(session(), "VPS")
        }
        compose.onNodeWithTag(CHAT_INFO_SESSION_ID).performClick()
        compose.runOnIdle { assertEquals("host-session-1", copied[0]?.getText()?.text) }
    }

    @Test
    fun todoDrawerListsEveryItemAndItsStatus() {
        val todos = listOf(
            MultibotTodoItem("Add Chat Info sheet", "completed"),
            MultibotTodoItem("Count subworkers", "in_progress"),
            MultibotTodoItem("Ship the PR", "pending"),
        )
        compose.setContent { TodoDrawerSheet(todos) {} }
        compose.onNodeWithTag(TODO_DRAWER_SHEET).assertIsDisplayed()
        compose.onNodeWithText("1 / 3 done").assertIsDisplayed()
        compose.onNodeWithText("Add Chat Info sheet").assertIsDisplayed()
        compose.onNodeWithText("Completed").assertIsDisplayed()
        compose.onNodeWithText("In progress").assertIsDisplayed()
        compose.onNodeWithText("Pending").assertIsDisplayed()
        assertEquals(1, todoDoneCount(todos))
        assertEquals("◐", todoMark("in_progress"))
    }

    @Test
    fun todoDrawerFallsBackToSummaryTotalsAndEmptyState() {
        compose.setContent { TodoDrawerSheet(emptyList(), doneTotal = 2, totalTotal = 5) {} }
        compose.onNodeWithText("2 / 5 done").assertIsDisplayed()
        compose.onNodeWithText("The agent has not written a task list for this chat.").assertIsDisplayed()
        assertNull(ChatInfoFormat.todoProgress(0, 0))
    }
}
