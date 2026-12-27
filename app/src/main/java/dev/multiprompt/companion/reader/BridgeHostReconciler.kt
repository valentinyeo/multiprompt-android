package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.bridgedHostId
import java.util.Locale

object BridgeHostReconciler {
    data class Diff(
        val activeHosts: List<HostProfile>,
        val added: List<HostProfile>,
        val relayChanged: List<HostProfile>,
        val removed: List<HostProfile>,
    ) {
        val changed: Boolean get() = added.isNotEmpty() || relayChanged.isNotEmpty() || removed.isNotEmpty()
    }

    fun reconcile(
        configuredHosts: List<HostProfile>,
        announcedByRelay: Map<String, List<MultibotProtocol.BridgeMachineInfo>>,
        currentBridged: Map<String, HostProfile>,
    ): Diff {
        val direct = configuredHosts.filterNot { it.isBridged }
        val taken = direct.flatMap { listOf(it.label, it.hostname) }
            .mapTo(HashSet()) { it.trim().lowercase(Locale.ROOT) }
        val relaysByMachine = sortedMapOf<String, MutableList<HostProfile>>()
        direct.filter { it.backend == HostBackend.MULTIBOT }
            .sortedWith(compareBy({ it.label.lowercase(Locale.ROOT) }, { it.id }))
            .forEach { relay ->
                announcedByRelay[relay.id].orEmpty()
                    .mapNotNull { MultibotProtocol.normalizeBridgeMachine(it.machine) }
                    .distinct()
                    .filterNot { it in taken }
                    .forEach { machine -> relaysByMachine.getOrPut(machine) { mutableListOf() } += relay }
            }
        val active = relaysByMachine.map { (machine, relays) ->
            val stickyId = currentBridged[machine]?.bridgeRelayHostId
            bridgedHost(machine, relays.firstOrNull { it.id == stickyId } ?: relays.first())
        }
        return Diff(
            activeHosts = active,
            added = active.filter { it.bridgeMachine.orEmpty() !in currentBridged },
            relayChanged = active.filter { host -> currentBridged[host.bridgeMachine.orEmpty()]?.let { it != host } == true },
            removed = currentBridged.filterKeys { it !in relaysByMachine }.values.toList(),
        )
    }

    private fun bridgedHost(machine: String, relay: HostProfile) = HostProfile(
        id = bridgedHostId(machine),
        label = machine,
        hostname = relay.hostname,
        port = relay.port,
        username = relay.username,
        keySecretId = relay.keySecretId,
        passphraseSecretId = relay.passphraseSecretId,
        hostKeyType = relay.hostKeyType,
        hostKeyFingerprint = relay.hostKeyFingerprint,
        hostKeys = relay.hostKeys,
        backend = HostBackend.MULTIBOT,
        backendPinned = true,
        bridgeRelayHostId = relay.id,
        bridgeMachine = machine,
    )
}
