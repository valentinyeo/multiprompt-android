package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.security.SecretStore
import dev.multiprompt.companion.ssh.SshRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SessionHarnessCatalogLoadTest {
    @get:Rule val temporary = TemporaryFolder()
    private val host = HostProfile(id = "host", label = "daemon", hostname = "invalid", port = 0,
        username = "user", keySecretId = "missing", backend = HostBackend.MULTIBOT)

    private fun reader(): SessionReaderConnection {
        val connection = MultibotConnection(host.id, { error("The harness catalog test never dials the host") }, 5_000)
        return SessionReaderConnection(
            SshRepository(SecretStore(RuntimeEnvironment.getApplication())), host, "live-abc",
            agent = AgentKind.CLAUDE, historyScript = byteArrayOf(),
            historyCache = ChatHistoryCache(temporary.newFolder()),
            multibotConnection = connection,
        )
    }

    @Test fun aLoadedCatalogFillsBothTheHarnessesAndTheLiveModels(): Unit = runBlocking {
        val choices = listOf(
            MultibotHarnessChoice("claude", null, "Claude"),
            MultibotHarnessChoice("pi", "pi-35", "Pi 3.5"),
        )
        val models = listOf(
            MultibotModelChoice("codex", "gpt-6.2-sol", "GPT-6.2-Sol"),
            MultibotModelChoice("pi", "pi-35", "Pi 3.5"),
        )
        reader().use { reader ->
            reader.loadHarnesses { MultibotProtocol.Event.Harnesses(choices, models) }
            assertEquals(choices, withTimeout(10_000) { reader.harnesses.first { it.isNotEmpty() } })
            assertEquals(models, withTimeout(10_000) { reader.harnessModels.first { it.isNotEmpty() } })
        }
    }

    @Test fun aCatalogWithoutCliVersionsKeepsTheKnownOnes(): Unit = runBlocking {
        val versions = mapOf("claude" to MultibotCliVersionInfo("2.1.358"))
        val later = listOf(MultibotHarnessChoice("codex", null, "Codex"))
        reader().use { reader ->
            reader.loadHarnesses {
                MultibotProtocol.Event.Harnesses(emptyList(), listOf(MultibotModelChoice("claude", "opus", "Opus")), versions)
            }
            assertEquals(versions, withTimeout(10_000) { reader.harnessCliVersions.first { it.isNotEmpty() } })
            withTimeout(10_000) {
                while (reader.harnesses.value != later) {
                    reader.loadHarnesses { MultibotProtocol.Event.Harnesses(later) }
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(versions, reader.harnessCliVersions.value)
        }
    }

    @Test fun aLegacyCatalogWithoutModelsClearsTheLiveModels(): Unit = runBlocking {
        val choices = listOf(MultibotHarnessChoice("claude", null, "Claude"))
        reader().use { reader ->
            reader.loadHarnesses {
                MultibotProtocol.Event.Harnesses(choices, listOf(MultibotModelChoice("claude", "claude-opus-5-5", "Opus 5.5")))
            }
            withTimeout(10_000) { reader.harnessModels.first { it.isNotEmpty() } }
            reader.loadHarnesses { MultibotProtocol.Event.Harnesses(choices) }
            assertEquals(choices, withTimeout(10_000) { reader.harnesses.first { it == choices } })
            assertTrue(withTimeout(10_000) { reader.harnessModels.first { it.isEmpty() } }.isEmpty())
        }
    }
}
