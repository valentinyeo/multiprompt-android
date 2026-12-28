package dev.multiprompt.companion

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.lifecycle.ViewModelStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.terminal.CLI_BUSY_NOTICE
import dev.multiprompt.companion.ui.isOpenInCliShortcut
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpenSessionInCliTest {
    private val models = ViewModelStore()
    private lateinit var model: MainViewModel
    private lateinit var state: MutableStateFlow<AppUiState>
    private val host = HostProfile("host", "VPS", "127.0.0.1", port = 1, username = "user", backend = HostBackend.MULTIBOT)
    private val chat = TmuxSession(
        "host", "chat", 1, 0, 1, workingDirectory = "/srv/app",
        multibotSessionId = "chat", multibotAgent = "claude", multibotNativeSessionId = "native-1",
    )

    @Before fun setup() {
        val app = MultipromptApplication()
        ReflectionHelpers.callInstanceMethod<Unit>(app, "attach",
            ReflectionHelpers.ClassParameter.from(Context::class.java, RuntimeEnvironment.getApplication()))
        app.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("last_check_ms", System.currentTimeMillis()).commit()
        model = MainViewModel(app).also { models.put("main", it) }
        state = ReflectionHelpers.getField(model, "_state")
        ShadowToast.reset()
    }

    @After fun teardown() {
        models.clear()
    }

    private fun show(session: TmuxSession) {
        state.value = AppUiState(hosts = listOf(host), sessions = listOf(session), readerSession = session)
    }

    @Test fun aBusyChatStaysInTheReaderAndSaysWhy() {
        show(chat.copy(multibotWorking = true))
        model.openSessionInCli(chat)
        assertNull(state.value.terminal)
        assertEquals("chat", state.value.readerSession?.name)
        assertEquals(CLI_BUSY_NOTICE, ShadowToast.getTextOfLatestToast())
    }

    @Test fun aChatWithoutANativeIdNeverOpensATerminal() {
        val unknown = chat.copy(multibotNativeSessionId = null)
        show(unknown)
        model.openSessionInCli(unknown)
        assertNull(state.value.terminal)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test fun anIdleChatOpensItsCliAndBackReturnsToTheChat() {
        show(chat)
        model.openSessionInCli(chat)
        val terminal = state.value.terminal
        assertNotNull(terminal)
        assertFalse(terminal!!.attachesTmux)
        assertEquals("chat", state.value.terminalSession?.name)
        assertNull(state.value.readerSession)

        model.closeTerminal()
        assertNull(state.value.terminal)
        assertNotNull(state.value.reader)
        assertEquals("chat", state.value.readerSession?.name)
        model.closeReader()
    }

    @Test fun aChatStillCannotAttachToRawTmux() {
        show(chat)
        model.openTerminal(chat)
        assertNull(state.value.terminal)
    }

    private fun opensCli(keyCode: Int, metaState: Int, action: Int = KeyEvent.ACTION_DOWN): Boolean =
        isOpenInCliShortcut(androidx.compose.ui.input.key.KeyEvent(KeyEvent(0L, 0L, action, keyCode, 0, metaState)))

    @Test fun onlyAltCPressedDownIsTheShortcut() {
        assertTrue(opensCli(KeyEvent.KEYCODE_C, KeyEvent.META_ALT_ON))
        assertFalse(opensCli(KeyEvent.KEYCODE_C, 0))
        assertFalse(opensCli(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON))
        assertFalse(opensCli(KeyEvent.KEYCODE_C, KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON))
        assertFalse(opensCli(KeyEvent.KEYCODE_C, KeyEvent.META_ALT_ON or KeyEvent.META_META_ON))
        assertFalse(opensCli(KeyEvent.KEYCODE_C, KeyEvent.META_ALT_ON, KeyEvent.ACTION_UP))
        assertFalse(opensCli(KeyEvent.KEYCODE_T, KeyEvent.META_ALT_ON))
    }

    @Test fun theShortcutOpensTheChatBeingReadOnlyOnce() {
        show(chat)
        assertTrue(model.openReaderInCliFromShortcut())
        val terminal = state.value.terminal
        assertNotNull(terminal)
        assertFalse(model.openReaderInCliFromShortcut())
        assertEquals(terminal, state.value.terminal)
        model.closeTerminal()
        model.closeReader()
    }

    @Test fun theShortcutOnABusyChatSaysWhy() {
        show(chat.copy(multibotWorking = true))
        assertTrue(model.openReaderInCliFromShortcut())
        assertNull(state.value.terminal)
        assertEquals(CLI_BUSY_NOTICE, ShadowToast.getTextOfLatestToast())
    }

    @Test fun theShortcutPassesThroughWithoutAResumableChat() {
        assertFalse(model.openReaderInCliFromShortcut())
        show(chat.copy(multibotNativeSessionId = null))
        assertFalse(model.openReaderInCliFromShortcut())
        assertNull(state.value.terminal)
    }
}
