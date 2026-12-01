package dev.multiprompt.companion

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostDraft
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.ssh.PresentedHostKey
import dev.multiprompt.companion.ssh.SshProblem
import dev.multiprompt.companion.ssh.SshRepository
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HostBackendAutoDetectTest {
    @get:Rule val compose = createComposeRule()
    private val models = ViewModelStore()
    private lateinit var model: MainViewModel
    private lateinit var state: MutableStateFlow<AppUiState>
    private lateinit var app: MultipromptApplication
    private val host = HostProfile("host", "VPS", "", port = 0, username = "user", keySecretId = "missing")
    private val daemonSession = TmuxSession(host.id, "multibot-chat", 1, 0, 10, multibotSessionId = "multibot-chat", multibotAgent = "claude")
    private val legacySession = TmuxSession(host.id, "tmux-chat", 1, 0, 20)
    private val daemonProbes = mutableListOf<String>()
    private val legacyListings = mutableListOf<String>()
    private var daemonAnswers = true

    @Before fun setup() {
        app = MultipromptApplication()
        ReflectionHelpers.callInstanceMethod<Unit>(app, "attach",
            ReflectionHelpers.ClassParameter.from(Context::class.java, RuntimeEnvironment.getApplication()))
        app.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("last_check_ms", System.currentTimeMillis()).commit()
        model = MainViewModel(app).also { models.put("main", it) }
        state = ReflectionHelpers.getField(model, "_state")
        model.daemonReader = { candidate ->
            daemonProbes += candidate.id
            if (daemonAnswers) listOf(daemonSession.copy()) else error("Multibot daemon is missing or stopped on this host")
        }
        model.legacyLister = { candidate ->
            legacyListings += candidate.id
            SshRepository.HostSessions(listOf(legacySession.copy()))
        }
        model.historyPrefetcher = { _, _ -> }
        model.historyWarmer = { _, _ -> }
        app.hostStore.upsert(host)
        state.value = AppUiState(hosts = listOf(host))
        advance(0)
    }

    @After fun cleanup() { models.clear() }

    private fun advance(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.state.value.refreshing
        }
    }

    private fun savedHost(): HostProfile? = app.hostStore.load().firstOrNull { it.id == host.id }

    @Test fun aLegacyHostWithADaemonBecomesAMultibotHostAndPersists() {
        compose.runOnIdle { model.refresh() }
        advance(0)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.hosts.single().backend == HostBackend.MULTIBOT
        }
        assertEquals(HostBackend.MULTIBOT, savedHost()?.backend)
        assertEquals(listOf("multibot-chat"), model.state.value.sessions.map { it.name })
        assertTrue(daemonProbes.contains(host.id))
        assertTrue(legacyListings.isEmpty())
    }

    @Test fun aLegacyHostWithoutADaemonFallsBackToLegacySessionsSilently() {
        daemonAnswers = false
        compose.runOnIdle { model.refresh() }
        advance(0)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.sessions.isNotEmpty()
        }
        assertEquals(HostBackend.LEGACY, model.state.value.hosts.single().backend)
        assertEquals(HostBackend.LEGACY, savedHost()?.backend)
        assertEquals(listOf("tmux-chat"), model.state.value.sessions.map { it.name })
        assertNull(model.state.value.hostErrors[host.id])
        assertTrue(model.state.value.pendingHostKeys.isEmpty())
        val probesAfterFirstRefresh = daemonProbes.count { it == host.id }
        assertTrue(probesAfterFirstRefresh >= 1)
        compose.runOnIdle { model.refresh() }
        advance(0)
        assertEquals(probesAfterFirstRefresh, daemonProbes.count { it == host.id })
        assertTrue(legacyListings.isNotEmpty())
        assertTrue(legacyListings.all { it == host.id })
    }

    @Test fun anUntrustedHostKeyDoesNotBlockAutoDetectAfterTrust() {
        val presented = PresentedHostKey("ssh-ed25519", "SHA256:trustme", changed = false, publicKey = "ssh-ed25519 dHJ1c3Q=")
        model.daemonReader = { candidate ->
            daemonProbes += candidate.id
            if (candidate.hostKeyFingerprint != presented.fingerprint) throw SshProblem.HostKeyRequired(presented)
            listOf(daemonSession.copy())
        }
        compose.runOnIdle { model.refresh() }
        advance(0)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.pendingHostKeys.containsKey(host.id)
        }
        assertEquals(presented, model.state.value.pendingHostKeys[host.id])
        val probesBeforeTrust = daemonProbes.count { it == host.id }
        assertTrue(probesBeforeTrust >= 1)
        assertTrue(legacyListings.isEmpty())

        compose.runOnIdle { model.trustHostKey(host.id) }
        advance(0)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.hosts.single().backend == HostBackend.MULTIBOT
        }
        assertTrue(daemonProbes.count { it == host.id } > probesBeforeTrust)
        assertEquals(HostBackend.MULTIBOT, savedHost()?.backend)
        assertEquals(listOf("multibot-chat"), model.state.value.sessions.map { it.name })
    }

    @Test fun aHostSavedAsLegacyByTheUserIsNeverProbed() {        state.value = state.value.copy(hosts = listOf(host.copy(backendPinned = true)))
        compose.runOnIdle { model.refresh() }
        advance(0)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.sessions.isNotEmpty()
        }
        assertEquals(HostBackend.LEGACY, model.state.value.hosts.single().backend)
        assertEquals(listOf("tmux-chat"), model.state.value.sessions.map { it.name })
        assertTrue(daemonProbes.isEmpty())
        assertEquals(listOf(host.id), legacyListings)
    }

    @Test fun theHostEditorSavesAnExplicitLegacyChoiceAsPinned() {
        compose.runOnIdle {
            model.saveHost(
                HostDraft(id = host.id, label = host.label, hostname = "example.com", port = "22",
                    username = host.username, backend = HostBackend.LEGACY),
                null,
            )
        }
        val saved = savedHost()!!
        assertTrue(saved.backendPinned)
        assertFalse(saved.allowsBackendProbe)
        assertEquals(HostBackend.LEGACY, saved.backend)
        advance(0)
        assertEquals(HostBackend.LEGACY, model.state.value.hosts.single().backend)
        assertTrue(daemonProbes.isEmpty())
    }
}
