package dev.multiprompt.companion.ui

import android.app.Application
import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.reader.ChatHistory
import dev.multiprompt.companion.reader.ChatHistoryCache
import dev.multiprompt.companion.reader.ChatHistoryConnection
import dev.multiprompt.companion.reader.ChatHistoryProtocol
import dev.multiprompt.companion.reader.ChatHistoryState
import dev.multiprompt.companion.reader.ChatPollGate
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.reader.ReaderState
import dev.multiprompt.companion.reader.ReaderStatus
import dev.multiprompt.companion.reader.SessionReaderConnection
import dev.multiprompt.companion.skills.NativeSkill
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerPickerOverlayTest {
    private val scheduler = TestCoroutineScheduler()
    @get:Rule val compose = createComposeRule(effectContext = UnconfinedTestDispatcher(scheduler))
    private lateinit var f: SessionActivityFixture
    private lateinit var connection: SessionReaderConnection

    private val usedSkills = mutableListOf<String>()
    private val lastReply = "Bottom reply ready"
    private val designLead = MentionChat("Design lead", "two", hostLabel = "Hetzner")

    @Before fun setup() {
        f = SessionActivityFixture()
        val cache = ChatHistoryCache(f.app.cacheDir.resolve("picker-overlay-history"))
        connection = SessionReaderConnection(
            f.app.sshRepository, f.host, f.session.name,
            agent = AgentKind.CLAUDE, historyScript = byteArrayOf(), historyCache = cache,
        )
        val identity = ChatHistoryProtocol.Identity(AgentKind.CLAUDE, f.session.name, f.session.workingDirectory)
        val chat = ChatHistoryConnection(f.app.sshRepository, f.host, identity, byteArrayOf(), cache, pollGate = ChatPollGate())
        f.field<MutableStateFlow<ChatHistoryState>>(chat, "_state").value = ChatHistoryState(
            history = ChatHistory(sid = "fixture", inode = 1, offset = 2, rows = listOf(
                ChatHistoryProtocol.Row("user", "Is the build green?", "user", "", 0, 1),
                ChatHistoryProtocol.Row("assistant", lastReply, "assistant", "", 1, 2),
            )),
            loaded = true,
        )
        f.field<MutableStateFlow<ReaderState>>(connection, "_state").value = ReaderState(
            status = ReaderStatus.Live,
            nativeSkills = listOf(NativeSkill("review-native", "Review the current native change")),
        )
        ReflectionHelpers.setField(connection, "historyIdentity", identity)
        ReflectionHelpers.setField(connection, "historyConnection", chat)
    }

    @After fun cleanup() {
        connection.close()
        f.close()
    }

    private fun render() {
        compose.setContent {
            ReaderScreen(
                connection = connection, dictation = f.app.deepgramDictation,
                screencast = f.app.screencastUploader,
                signedIn = true, onSignIn = {}, onSignOut = {},
                session = f.session.copy(paneCommand = "claude"),
                unread = false, archived = false, initialFontScale = 1f,
                onBack = {}, onMarkRead = {}, onArchiveToggle = {},                 onOpenTerminal = {}, onFontScaleChanged = {},
                onRename = { null }, onDissolve = {}, onEnd = {}, onSessionInteraction = {},
                onSessionInput = {}, technicalMode = false, onTechnicalModeChanged = {},
                sunlightMode = true, onSetAppTheme = {}, onResetFontScale = { 1f },
                sessionActionError = null, onClearSessionActionError = {}, onForget = {},
                onShowEtaAccuracy = {}, onReleaseNotes = {},
                mentionChats = listOf(designLead),
                onSlashSkillsUsed = { usedSkills += it },
            )
        }
    }

    private fun settle() {
        repeat(8) {
            compose.waitForIdle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
        }
    }

    private data class Layout(val bar: Rect, val thread: Rect, val reply: Rect)

    private fun layout(): Layout {
        val replies = compose.onAllNodesWithText(lastReply, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("the last reply must be on screen", replies.isNotEmpty())
        return Layout(
            bar = compose.onNodeWithTag("floating-bottom-bar").fetchSemanticsNode().boundsInRoot,
            thread = compose.onNodeWithTag("chat-history").fetchSemanticsNode().boundsInRoot,
            reply = replies.first().boundsInRoot,
        )
    }

    private fun assertFloatsOverTheThread(before: Layout) {
        val after = layout()
        assertEquals("opening a picker must not grow the composer", before.bar, after.bar)
        assertEquals("opening a picker must not resize the chat list", before.thread, after.thread)
        assertEquals("opening a picker must not move the last reply", before.reply, after.reply)
        val picker = compose.onNodeWithTag("composer-picker").fetchSemanticsNode().boundsInRoot
        assertTrue("the picker floats above the composer: picker=$picker bar=${after.bar}", picker.bottom <= after.bar.top)
        assertTrue("the picker sits over the chat list: picker=$picker thread=${after.thread}", picker.top >= after.thread.top)
    }

    @Test fun theSlashPickerFloatsAboveTheChatWithoutMovingIt() {
        render()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("hi ")
        settle()
        val before = layout()

        field.performTextInput("/")
        settle()
        compose.onNodeWithText("/review-native").assertIsDisplayed()
        assertFloatsOverTheThread(before)

        compose.onNodeWithText("/review-native").performClick()
        settle()
        field.assertTextEquals("hi /review-native ")
        assertEquals(listOf("review-native"), usedSkills)
        compose.onNodeWithTag("composer-picker").assertDoesNotExist()
    }

    @Test fun theMentionPickerFloatsAboveTheChatWithoutMovingIt() {
        render()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("hi ")
        settle()
        val before = layout()

        field.performTextInput("@")
        settle()
        compose.onNodeWithText("Design lead").assertIsDisplayed()
        assertFloatsOverTheThread(before)

        compose.onNodeWithText("Design lead").performClick()
        settle()
        field.assertTextEquals("hi @Design lead ")
        compose.onNodeWithTag("composer-picker").assertDoesNotExist()
    }
}
