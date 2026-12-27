package dev.multiprompt.companion.model

import java.util.UUID

enum class HostBackend(val wire: String) {
    LEGACY("legacy"), MULTIBOT("multibot");

    companion object {
        fun fromWire(raw: String?): HostBackend = entries.firstOrNull { it.wire == raw } ?: LEGACY
    }
}

data class HostProfile(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val hostname: String,
    val port: Int = 22,
    val username: String,
    val keySecretId: String = "host_key_$id",
    val passphraseSecretId: String? = null,
    val hostKeyType: String? = null,
    val hostKeyFingerprint: String? = null,
    val hostKeys: List<String> = emptyList(),
    val dismissedHostKeyFingerprint: String? = null,
    val backend: HostBackend = HostBackend.LEGACY,
    val backendPinned: Boolean = false,
    val bridgeRelayHostId: String? = null,
    val bridgeMachine: String? = null,
) {
    val isBridged: Boolean get() = bridgeMachine != null && bridgeRelayHostId != null
    val allowsBackendProbe: Boolean get() = !backendPinned
}

fun bridgedHostId(machine: String): String = "bridge:$machine"

data class HostDraft(
    val id: String? = null,
    val label: String = "",
    val hostname: String = "",
    val port: String = "22",
    val username: String = "",
    val passphrase: String = "",
    val backend: HostBackend = HostBackend.LEGACY,
)

