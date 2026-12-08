package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.performSemanticsAction
import org.robolectric.shadows.ShadowDialog
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.reader.ChatHistoryConnection
import dev.multiprompt.companion.reader.ChatPollGate
import dev.multiprompt.companion.reader.ChatHistoryProtocol
import dev.multiprompt.companion.reader.ChatHistoryState
import dev.multiprompt.companion.reader.ChatHistoryCache
import org.robolectric.util.ReflectionHelpers
import dev.multiprompt.companion.reader.QueuedMessages
import dev.multiprompt.companion.reader.ReaderState
import dev.multiprompt.companion.reader.ReaderStatus
import dev.multiprompt.companion.reader.SessionReaderConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderActionsMenuTest {
    private val scheduler = TestCoroutineScheduler()
    @get:Rule val compose = createComposeRule(effectContext = UnconfinedTestDispatcher(scheduler))
    private lateinit var f: SessionActivityFixture
    private lateinit var connection: SessionReaderConnection
    private var archives = 0
    private var ends = 0
    private var waits = 0
    private var restarts = 0
    private val hibernations = mutableListOf<HibernateChoice>()
    private val archived = mutableStateOf(false)

    @Before fun setup() {
        f = SessionActivityFixture()
        val cache = ChatHistoryCache(f.app.cacheDir.resolve("actions-history"))
        connection = SessionReaderConnection(f.app.sshRepository, f.host, f.session.name,
            agent = AgentKind.CLAUDE, historyScript = byteArrayOf(), historyCache = cache)
        val identity = ChatHistoryProtocol.Identity(AgentKind.CLAUDE, f.session.name, f.session.workingDirectory)
        val chat = ChatHistoryConnection(f.app.sshRepository, f.host, identity, byteArrayOf(), cache, pollGate = ChatPollGate())
        f.field<MutableStateFlow<ChatHistoryState>>(chat, "_state").value = ChatHistoryState(loaded = true)
        ReflectionHelpers.setField(connection, "historyIdentity", identity)
        ReflectionHelpers.setField(connection, "historyConnection", chat)
    }

    @After fun cleanup() { connection.close(); f.close() }

    private fun render(
        material3: Boolean = false,
        sending: Boolean = false,
        hostSessionId: String = "",
        paneCommand: String = "claude",
        hostProvider: String = "",
    ) {
        f.field<MutableStateFlow<ReaderState>>(connection, "_state").value = ReaderState(status = ReaderStatus.Live, sending = sending)
        compose.setContent {
            ReaderScreen(
                connection = connection, dictation = f.app.deepgramDictation,
                screencast = f.app.screencastUploader,
                signedIn = true, onSignIn = {}, onSignOut = {},
                session = f.session.copy(paneCommand = paneCommand, hostSessionId = hostSessionId, hostProvider = hostProvider),
                unread = false, archived = archived.value, initialFontScale = 1f,
                onBack = {}, onMarkRead = {}, onArchiveToggle = { waits++; archived.value = !archived.value },
                onHibernate = { hibernations.add(it) }, onOpenTerminal = {},
                onFontScaleChanged = {}, onRename = { null }, onDissolve = { archives++ }, onEnd = { ends++ },
                onRestartNewest = { restarts++ },
                onSessionInteraction = {}, onSessionInput = {}, technicalMode = false,
                onTechnicalModeChanged = {}, sunlightMode = false, onSetAppTheme = {},
                onResetFontScale = { 1f }, sessionActionError = null, onClearSessionActionError = {},
                onForget = {}, onShowEtaAccuracy = {}, onReleaseNotes = {}, material3 = material3,
            )
        }
    }

    private fun openMenu() { compose.onNodeWithContentDescription("Session actions").performClick() }

    @Test fun dissolveFromOverflowKeepsTheExistingDirectDissolveBehaviour() {
        render()
        openMenu()
        compose.onNodeWithText("Dissolve").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, archives); assertEquals(0, waits) }
        compose.onNodeWithText("Dissolve").assertDoesNotExist()
    }

    @Test fun endConfirmationCancelsAndConfirms() {
        render()
        val title = "End ${f.session.displayName} completely?"
        val warning = "This kills the coding agent and tmux session without saving a restore record."
        openMenu()
        compose.onNodeWithText("End tmux session").performScrollTo().performClick()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText(warning).assertIsDisplayed()
        compose.onNodeWithText("End session").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(0, ends) }
        compose.onNodeWithText(title).assertDoesNotExist()
        openMenu()
        compose.onNodeWithText("End tmux session").performScrollTo().performClick()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText("End session").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, ends) }
        compose.onNodeWithText(title).assertDoesNotExist()
    }

    @Test fun hibernateFromOverflowOpensThePickerAndDispatchesItsDueTime() {
        render(material3 = true)
        openMenu()
        val remind = compose.onNodeWithText("Hibernate…").performScrollTo().assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        remind.performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        scheduler.runCurrent()
        compose.runOnUiThread {
            val dialog = checkNotNull(ShadowDialog.getLatestDialog())
            val viewport = dialog.context.resources.displayMetrics
            checkNotNull(dialog.window).setLayout(viewport.widthPixels, viewport.heightPixels)
        }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Tomorrow · 9:00 AM").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, hibernations.size)
            val choice = hibernations.single()
            assertEquals(false, choice.indefinitely)
            assertEquals(
                dev.multiprompt.companion.data.ReminderTimeParser.tomorrowMorning(java.time.ZonedDateTime.now()).toEpochSecond(),
                choice.remindAtEpochSeconds,
            )
            assertEquals(0, archives)
            assertEquals(0, waits)
        }
        compose.onNodeWithText("Tomorrow · 9:00 AM").assertDoesNotExist()
    }

    @Test fun untilIWakeItHibernatesIndefinitely() {
        render(material3 = true)
        openMenu()
        val hibernate = compose.onNodeWithText("Hibernate…").performScrollTo().assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        hibernate.performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        scheduler.runCurrent()
        compose.runOnUiThread {
            val dialog = checkNotNull(ShadowDialog.getLatestDialog())
            val viewport = dialog.context.resources.displayMetrics
            checkNotNull(dialog.window).setLayout(viewport.widthPixels, viewport.heightPixels)
        }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Until I wake it").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(hibernations.single().indefinitely)
            assertNull(hibernations.single().remindAtEpochSeconds)
            assertFalse(hibernations.single().wakeOnReply)
            assertEquals(0, archives)
            assertEquals(0, waits)
        }
    }

    @Test fun doneFromOverflowTogglesBackToInboxEvenWhileSending() {
        render(sending = true)
        openMenu()
        compose.onNodeWithText("Done").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, waits); assertTrue(archived.value) }
        compose.onNodeWithText("Return to Inbox").assertDoesNotExist()
        openMenu()
        compose.onNodeWithText("Return to Inbox").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, waits); assertTrue(!archived.value); assertEquals(0, archives) }
    }

    @Test fun composerHoldsPlusFieldMicrophoneAndSendInOneRow() {
        render()
        val input = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        val mic = compose.onNodeWithContentDescription("Start dictation").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val plus = compose.onNodeWithContentDescription("Attach").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val send = compose.onNodeWithContentDescription("Send prompt").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(Kit.ControlInnerSize.value, plus.width, 0.01f)
        assertEquals(Kit.ControlInnerSize.value, mic.width, 0.01f)
        assertEquals(Kit.ControlInnerSize.value, send.width, 0.01f)
        assertTrue("plus=$plus input=$input", plus.right < input.left)
        assertTrue("mic=$mic input=$input", input.right < mic.left)
        assertTrue("mic=$mic send=$send", mic.right < send.left)
        listOf(plus, mic, send).forEach { circle ->
            assertEquals("circle=$circle input=$input", input.center.y, circle.center.y, 0.01f)
        }
        compose.onNodeWithTag("reader-waveform").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        compose.onNodeWithText(f.session.displayName).assertIsDisplayed()
    }

    @Test fun sessionActionsAreNotDuplicatedAboveTheComposer() {
        render(material3 = true)
        listOf("Archive", "Remind", "Wait", "Open", "Delete", "Hibernate…", "Done").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        openMenu()
        listOf("Dissolve", "Hibernate…", "Done").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun paletteGroupsRowsUnderThisViewAndGlobalSections() {
        render(material3 = true)
        openMenu()
        val labels = listOf("THIS VIEW", "SESSIONS", "LOOK & SETTINGS")
        labels.forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("RECONNECT").assertDoesNotExist()
        val top = labels.map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(top.sorted(), top)
        compose.onNodeWithText("Bot look").assertDoesNotExist()
        listOf("Enter / approve", "Interrupt session", "Read reply", "Voice Mode", "Reset this chat")
            .forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        compose.onNodeWithTag("command-palette-search").assertIsDisplayed()
    }

    @Test fun reconnectCommandIsAlwaysAvailableInThePalette() {
        render(material3 = true)
        f.field<MutableStateFlow<ReaderState>>(connection, "_state").value = ReaderState(status = ReaderStatus.Closed)
        openMenu()
        compose.onNodeWithText("Reattach / reconnect").performScrollTo().assertIsDisplayed()
    }

    @Test fun paletteHoldsEveryChatActionInOneSearchableList() {
        render(material3 = true, hostSessionId = "session-123")
        openMenu()
        listOf(
            "Enter / approve", "Interrupt session", "Open live terminal", "Rename", "Hibernate…", "Done",
            "Dissolve", "Model & options", "Reset this chat", "End tmux session", "Hide from sidebar",
            "Search in chat", "Toggle dictation", "Copy Chat ID", "Copy latest code block",
        ).forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        listOf("Already read", "Change ›").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun resyncChatEntryPreservesUnconfirmedMessagesAndClosesTheMenu() {
        render(material3 = true)
        f.field<MutableStateFlow<ReaderState>>(connection, "_state").value = ReaderState(
            status = ReaderStatus.Live, sentPrompts = listOf("hello there"),
            sentRecord = listOf(QueuedMessages.SentPrompt("hello there", System.currentTimeMillis())),
        )
        openMenu()
        compose.onNodeWithText("Reset this chat").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf("hello there"), connection.state.value.sentRecord.map { it.text })
            assertEquals(listOf("hello there"), connection.state.value.sentPrompts)
        }
        compose.onNodeWithText("Reset this chat").assertDoesNotExist()
    }

    @Test fun paletteHoldsModelAndEffortChoicesWithoutSubPages() {
        render(material3 = true)
        openMenu()
        listOf("Open model picker (/model)", "Use Claude Opus", "Use Claude Sonnet", "Use Claude Fable", "Set effort: low", "Set effort: max")
            .forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("Current: Unknown").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("‹ Back").assertDoesNotExist()
    }

    @Test fun paletteHoldsDisplayAndMoreOptionsWithoutSubPages() {
        render(material3 = true)
        openMenu()
        listOf("Show terminal details", "Use default font size", "Release notes", "Estimate accuracy", "Dictation API key", "Screencast2 upload key")
            .forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("Copy raw transcript", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Theme: Day (Alabaster Paper)").performScrollTo().assertIsDisplayed()
    }

    @Test fun reopeningTheMenuAlwaysStartsEmpty() {
        render(material3 = true)
        openMenu()
        compose.onNodeWithText("Show terminal details").performScrollTo().performClick()
        compose.onNodeWithTag("command-palette-search").assertDoesNotExist()
        openMenu()
        compose.onNodeWithTag("command-palette-search").assertIsDisplayed()
        compose.onNodeWithText("Enter / approve").performScrollTo().assertIsDisplayed()
    }

    @Test fun restartOnNewestVersionIsHiddenForNonHostedChats() {
        render(material3 = true)
        openMenu()
        compose.onNodeWithText("Restart on newest version").assertDoesNotExist()
    }

    @Test fun hostedChatMenuIncludesRestartOnNewestVersion() {
        render(
            material3 = true,
            hostSessionId = "c001c001-2681-4000-8000-000000002681",
            paneCommand = "claude",
            hostProvider = "claude",
        )
        openMenu()
        compose.onNodeWithText("Restart on newest version").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Restart on newest version").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, restarts) }
    }
}
