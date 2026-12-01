package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.security.SecretStore
import dev.multiprompt.companion.ssh.SshRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SessionReaderActionErrorTest {
    @get:Rule val temporary = TemporaryFolder()
    private val host = HostProfile(id = "host", label = "multibot", hostname = "", port = 0,
        username = "user", keySecretId = "missing", backend = HostBackend.MULTIBOT)

    private fun reader() = SessionReaderConnection(
        SshRepository(SecretStore(RuntimeEnvironment.getApplication())), host, "live-abc",
        agent = AgentKind.CLAUDE, historyScript = byteArrayOf(),
        historyCache = ChatHistoryCache(temporary.newFolder()),
    )

    @Test fun scrollLiveOnMultibotDoesNotShowAnUnsupportedActionError() {
        reader().use { reader ->
            assertNull(reader.state.value.actionError)
            reader.scrollLive()
            assertNull(reader.state.value.actionError)
        }
    }

    @Test fun scrollBackPageOnMultibotDoesNotShowAnUnsupportedActionError() {
        reader().use { reader ->
            assertNull(reader.state.value.actionError)
            reader.scrollBackPage()
            assertNull(reader.state.value.actionError)
        }
    }

    @Test fun clearActionErrorRemovesTheLegacyOnlyActionNotice() {
        reader().use { reader ->
            reader.sendEnter()
            assertEquals(MultibotProtocol.READ_ONLY, reader.state.value.actionError)
            reader.clearActionError()
            assertNull(reader.state.value.actionError)
        }
    }

    @Test fun clearActionErrorIsSafeWhenThereIsNothingToClear() {
        reader().use { reader ->
            assertNull(reader.state.value.actionError)
            reader.clearActionError()
            assertNull(reader.state.value.actionError)
        }
    }
}
