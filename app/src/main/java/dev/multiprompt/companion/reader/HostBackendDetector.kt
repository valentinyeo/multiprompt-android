package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

object HostBackendDetector {
    fun shouldProbe(host: HostProfile, probedHostIds: Set<String>): Boolean =
        host.backend == HostBackend.LEGACY && host.allowsBackendProbe && host.id !in probedHostIds

    fun upgraded(host: HostProfile, probe: ProbeResult): HostProfile? =
        if (probe is ProbeResult.Available) host.copy(backend = HostBackend.MULTIBOT) else null

    sealed interface ProbeResult {
        data class Available(val sessions: List<TmuxSession>) : ProbeResult
        data object Unavailable : ProbeResult
    }

    suspend fun probe(host: HostProfile, read: suspend (HostProfile) -> List<TmuxSession>): ProbeResult =
        try {
            ProbeResult.Available(read(host))
        } catch (cancelled: CancellationException) {
            if (cancelled is TimeoutCancellationException) ProbeResult.Unavailable else throw cancelled
        } catch (failure: Exception) {
            ProbeResult.Unavailable
        }
}
