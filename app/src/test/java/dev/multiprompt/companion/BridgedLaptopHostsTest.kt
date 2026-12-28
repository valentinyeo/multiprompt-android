package dev.multiprompt.companion

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostDraft
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.ssh.SshRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BridgedLaptopHostsTest {
    private val models = ViewModelStore()
    private lateinit var app: MultipromptApplication
    private lateinit var model: MainViewModel
    private lateinit var state: MutableStateFlow<AppUiState>
    private val contabo = HostProfile("c", "Contabo", "127.0.0.1", port = 1, username = "user", backend = HostBackend.MULTIBOT)
    private val hetzner = HostProfile("h", "Hetzner", "127.0.0.1", port = 2, username = "user", backend = HostBackend.MULTIBOT)
    private val chat = TmuxSession(
        "bridge:valp1gen7", "chat", 1, 0, 1, workingDirectory = "C:\\app",
        multibotSessionId = "chat", multibotAgent = "claude", multibotNativeSessionId = "native-1",
    )

    @Before fun setup() {
        app = MultipromptApplication()
        ReflectionHelpers.callInstanceMethod<Unit>(app, "attach",
            ReflectionHelpers.ClassParameter.from(Context::class.java, RuntimeEnvironment.getApplication()))
        app.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("last_check_ms", System.currentTimeMillis()).commit()
        model = MainViewModel(app).also { models.put("main", it) }
        model.sessionLister = { host -> SshRepository.HostSessions(if (host.isBridged) listOf(chat) else emptyList()) }
        state = ReflectionHelpers.getField(model, "_state")
        state.value = AppUiState(hosts = listOf(contabo, hetzner))
    }

    @After fun teardown() {
        models.clear()
    }

    private fun announce(relayId: String, vararg machines: String) {
        ReflectionHelpers.callInstanceMethod<Unit>(model, "announceBridges",
            ReflectionHelpers.ClassParameter.from(String::class.java, relayId),
            ReflectionHelpers.ClassParameter.from(List::class.java, machines.map {
                MultibotProtocol.BridgeMachineInfo(it, "windows", "x86_64", "0.1.898", 1L)
            }))
    }

    private fun laptop() = state.value.hosts.singleOrNull { it.isBridged }

    @Test fun aLaptopAppearsMovesServerAndLeaves() {
        announce("c", "valp1gen7")
        announce("h", "valp1gen7")
        assertEquals("c", laptop()?.bridgeRelayHostId)

        announce("c")
        assertEquals("h", laptop()?.bridgeRelayHostId)
        assertEquals("bridge:valp1gen7", laptop()?.id)

        state.value = state.value.copy(sessions = listOf(chat), readerSession = chat)
        announce("h")
        assertNull(laptop())
        assertNull(state.value.readerSession)
        assertTrue(state.value.sessions.none { it.hostId == chat.hostId })
        assertEquals(listOf("c", "h"), state.value.hosts.map { it.id })
    }

    @Test fun aLaptopIsNeverSavedEditedOrDeletedAsAServer() {
        announce("c", "valp1gen7")
        val laptop = laptop()!!
        app.hostStore.upsert(laptop)
        model.saveHost(HostDraft(laptop.id, "renamed", "10.0.0.9", "22", "user"), null)
        model.deleteHost(laptop)
        model.showHostEditor(laptop)
        assertTrue(app.hostStore.load().none { it.id == laptop.id })
        assertEquals(laptop, laptop())
        assertNull(state.value.editorHost)
    }

    @Test fun terminalAndServerFilesAreRefusedOnALaptop(): Unit = runBlocking {
        announce("c", "valp1gen7")
        model.openTerminal(chat)
        assertEquals("Terminal is not available for bridged laptops", state.value.sessionActionError)
        state.value = state.value.copy(sessionActionError = null)
        model.openSessionInCli(chat)
        assertEquals("Terminal is not available for bridged laptops", state.value.sessionActionError)
        assertNull(state.value.terminal)
        assertNull(model.loadMultibotImage(chat, "C:\\app\\shot.png"))
    }

    @Test fun theCliShortcutPassesThroughOnALaptop() {
        announce("c", "valp1gen7")
        state.value = state.value.copy(sessions = listOf(chat), readerSession = chat)
        assertFalse(model.openReaderInCliFromShortcut())
        assertNull(state.value.sessionActionError)
        assertNull(state.value.terminal)
    }
}
