package dev.multiprompt.companion.reader

import dev.multiprompt.companion.account.AccountHostMap
import dev.multiprompt.companion.account.MultibotLocalState
import dev.multiprompt.companion.account.MultibotSyncApply
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.ProjectDirs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ANNOUNCEMENT =
    """{"event":"bridge_machines","machines":[{"machine":"valp1gen7","os":"windows","arch":"x86_64","daemon_version":"0.1.898","connected_at_ms":1798300000000}]}"""

private val laptop = MultibotProtocol.BridgeMachineInfo("valp1gen7", "windows", "x86_64", "0.1.898", 1_798_300_000_000L)

private fun relay(id: String, label: String, hostname: String) = HostProfile(
    id = id, label = label, hostname = hostname, username = "valentin", backend = HostBackend.MULTIBOT,
)

class BridgeHostTest {
    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(64)
        override val stderr = Channel<ByteArray>(64)
        val requests = Channel<JSONObject>(64)

        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
        }

        suspend fun emit(line: String) = stdout.send((line + "\n").toByteArray())
        override suspend fun exitDescription(): String = "exit 0"
        override suspend fun close() {
            stdout.close()
            stderr.close()
        }
    }

    private fun hello(bridgeMachines: Boolean) =
        JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.Hello("android", bridgeMachines)))

    @Test fun helloAsksForLaptopsOnlyWhenOptedIn() {
        assertTrue(hello(true).getBoolean("bridge_machines"))
        assertTrue(hello(true).getBoolean("queue_snapshots"))
        assertFalse(hello(false).has("bridge_machines"))
    }

    @Test fun announcementsDecodeAndStreamEventsAreIgnored() {
        assertEquals(MultibotProtocol.Event.BridgeMachines(listOf(laptop)), MultibotProtocol.decodeEvent(ANNOUNCEMENT))
        assertEquals(
            MultibotProtocol.Event.BridgeMachines(emptyList()),
            MultibotProtocol.decodeEvent("""{"event":"bridge_machines","machines":[]}"""),
        )
        listOf("bridge_stream_open", "bridge_stream_data", "bridge_stream_close").forEach { event ->
            assertEquals(
                MultibotProtocol.Event.Unknown(event),
                MultibotProtocol.decodeEvent("""{"event":"$event","channel_id":"s1","line":"x"}"""),
            )
        }
    }

    @Test fun safeMachineNamesBuildTheBridgeCommand() {
        assertEquals("valp1gen7", MultibotProtocol.normalizeBridgeMachine("valp1gen7"))
        assertEquals("valx13s", MultibotProtocol.normalizeBridgeMachine(" VALX13S "))
        assertEquals("a".repeat(128), MultibotProtocol.normalizeBridgeMachine("a".repeat(128)))
        assertEquals(
            "\"\$HOME/.multibot/multibotd\" --bridge-stdio my_host-1",
            MultibotProtocol.bridgeCommand("my_host-1"),
        )
    }

    @Test fun unsafeMachineNamesNeverReachTheShell() {
        listOf("", "   ", "two words", "a;b", "a&b", "\$(id)", "a/b", "a\nb", "-rf", "a.b", "é", "a".repeat(129)).forEach { name ->
            assertNull(name, MultibotProtocol.normalizeBridgeMachine(name))
            assertNull(name, MultibotProtocol.bridgeCommand(name))
        }
    }

    @Test fun directConnectionAsksForLaptopsAndForgetsThemOnDisconnect(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000, bridgeMachines = true)
        try {
            val announced = async(start = CoroutineStart.UNDISPATCHED) {
                connection.directory.first { it is MultibotProtocol.Event.BridgeMachines }
            }
            connection.watchDirectory()
            assertTrue(transport.requests.receive().getBoolean("bridge_machines"))
            transport.emit(ANNOUNCEMENT)
            assertEquals(MultibotProtocol.Event.BridgeMachines(listOf(laptop)), withTimeout(5_000) { announced.await() })
            assertEquals(listOf(laptop), withTimeout(5_000) { connection.bridges.first { it != null } })
            connection.disconnect()
            assertNull(connection.bridges.value)
        } finally { connection.close() }
    }

    @Test fun droppedServerForgetsItsLaptops(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000, bridgeMachines = true)
        try {
            connection.watchDirectory()
            transport.emit(ANNOUNCEMENT)
            withTimeout(5_000) { connection.bridges.first { it != null } }
            transport.stdout.close()
            transport.stderr.close()
            assertNull(withTimeout(5_000) { connection.bridges.first { it == null } })
        } finally { connection.close() }
    }

    @Test fun bridgedConnectionNeverAsksForLaptops(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("bridge:valp1gen7", { transport }, 5_000, bridgeMachines = false)
        try {
            connection.watchDirectory()
            assertFalse(transport.requests.receive().has("bridge_machines"))
        } finally { connection.close() }
    }

    @Test fun bridgedHostsStayOutOfTheSyncedServerListAndServerSlots() {
        val contabo = relay("c", "Contabo UK", "10.0.0.1")
        val bridged = BridgeHostReconciler.reconcile(listOf(contabo), mapOf("c" to listOf(laptop)), emptyMap()).activeHosts
        val hosts = listOf(contabo) + bridged
        val mapping = AccountHostMap.resolve(hosts, emptyMap())
        assertEquals("c", mapping[1]?.id)
        assertTrue(AccountHostMap.resolve(hosts, mapOf(2 to "bridge:valp1gen7")).values.none { it.isBridged })
        val local = MultibotLocalState.build(null, hosts, mapping, emptyList(), emptyList())
        assertEquals(listOf("Contabo UK"), local.hosts.map { it.label })
        assertTrue(
            MultibotSyncApply.apply(
                dev.multiprompt.companion.account.SyncSnapshot.EMPTY, hosts, null, mapping, emptyList(),
            ).hosts.none { it.isBridged },
        )
    }

    @Test fun windowsFoldersShowTheirLastName() {
        assertEquals("app", ProjectDirs.folderName("C:\\Users\\val\\app\\"))
        assertEquals("app", ProjectDirs.folderName("C:/Users/val/app"))
        assertEquals("app", ProjectDirs.folderName("/srv/app/"))
    }
}

class BridgeHostReconcilerTest {
    private val contabo = relay("c", "Contabo", "10.0.0.1")
    private val hetzner = relay("h", "Hetzner", "10.0.0.2")
    private val servers = listOf(hetzner, contabo)

    private fun announced(vararg relays: String, machine: String = "valp1gen7") =
        relays.associateWith { listOf(laptop.copy(machine = machine)) }

    private fun current(diff: BridgeHostReconciler.Diff) = diff.activeHosts.associateBy { it.bridgeMachine.orEmpty() }

    @Test fun twoServersAnnouncingOneLaptopGiveOneHost() {
        val diff = BridgeHostReconciler.reconcile(servers, announced("c", "h"), emptyMap())
        val host = diff.activeHosts.single()
        assertEquals("bridge:valp1gen7", host.id)
        assertEquals("valp1gen7", host.label)
        assertEquals("c", host.bridgeRelayHostId)
        assertEquals("10.0.0.1", host.hostname)
        assertEquals(contabo.keySecretId, host.keySecretId)
        assertTrue(host.isBridged)
        assertFalse(host.allowsBackendProbe)
        assertEquals(diff.activeHosts, diff.added)
    }

    @Test fun keepsItsServerWhileThatServerStillAnnouncesIt() {
        val first = BridgeHostReconciler.reconcile(servers, announced("h"), emptyMap())
        val second = BridgeHostReconciler.reconcile(servers, announced("c", "h"), current(first))
        assertEquals("h", second.activeHosts.single().bridgeRelayHostId)
        assertFalse(second.changed)
    }

    @Test fun movesToTheOtherServerWhenItsServerStopsAnnouncing() {
        val first = BridgeHostReconciler.reconcile(servers, announced("c", "h"), emptyMap())
        val second = BridgeHostReconciler.reconcile(servers, announced("h"), current(first))
        assertEquals("h", second.relayChanged.single().bridgeRelayHostId)
        assertEquals("bridge:valp1gen7", second.relayChanged.single().id)
        assertTrue(second.added.isEmpty() && second.removed.isEmpty())
    }

    @Test fun movesWhenItsServerIsNoLongerConfigured() {
        val first = BridgeHostReconciler.reconcile(servers, announced("c", "h"), emptyMap())
        val second = BridgeHostReconciler.reconcile(listOf(hetzner), announced("c", "h"), current(first))
        assertEquals("h", second.relayChanged.single().bridgeRelayHostId)
    }

    @Test fun removesTheLaptopWhenNobodyAnnouncesIt() {
        val first = BridgeHostReconciler.reconcile(servers, announced("c", "h"), emptyMap())
        val second = BridgeHostReconciler.reconcile(servers, emptyMap(), current(first))
        assertTrue(second.activeHosts.isEmpty())
        assertEquals(first.activeHosts, second.removed)
    }

    @Test fun skipsNamesOfConfiguredHosts() {
        val byLabel = relay("x", "VALP1GEN7", "10.0.0.3")
        val byHostname = relay("y", "Laptop", "ValP1Gen7")
        listOf(byLabel, byHostname).forEach { host ->
            assertTrue(BridgeHostReconciler.reconcile(servers + host, announced("c"), emptyMap()).activeHosts.isEmpty())
        }
    }

    @Test fun rejectsInvalidNamesAndNormalizesValidOnes() {
        val machines = mapOf("c" to listOf("a;b", "", "-x", "VALX13S", "valx13s").map { laptop.copy(machine = it) })
        assertEquals(
            listOf("bridge:valx13s"),
            BridgeHostReconciler.reconcile(servers, machines, emptyMap()).activeHosts.map { it.id },
        )
    }

    @Test fun onlyMultibotServersCanSponsorALaptop() {
        val legacy = contabo.copy(backend = HostBackend.LEGACY)
        assertTrue(BridgeHostReconciler.reconcile(listOf(legacy), announced("c", "gone"), emptyMap()).activeHosts.isEmpty())
    }
}
