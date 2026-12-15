package dev.multiprompt.companion.data

import dev.multiprompt.companion.model.TmuxSession

class InboxOrderFreeze private constructor(
    private val order: List<String>,
    private val activity: Map<String, Long>,
) {
    data class Display(val sessions: List<TmuxSession>, val pendingUpdatesCount: Int)

    fun display(latest: List<TmuxSession>, prependNew: Boolean = false): Display {
        if (order.isEmpty()) return Display(latest, 0)
        val byKey = latest.associateBy(::key)
        val changed = latest.filter { session ->
            val previous = activity[key(session)]
            previous == null || activity(session) > previous
        }.mapTo(mutableSetOf(), ::key)
        val unchangedOrder = order.filter { it in byKey && it !in changed }
        val latestUnchanged = latest.map(::key).filter { it in activity && it !in changed }
        unchangedOrder.forEachIndexed { index, key ->
            if (latestUnchanged[index] != key) changed += key
        }
        val retained = order.mapNotNull(byKey::get)
        val added = latest.filter { key(it) !in order }
        return Display(if (prependNew) added + retained else retained + added, changed.size)
    }

    fun includeNew(latest: List<TmuxSession>, prependNew: Boolean = false): InboxOrderFreeze {
        if (order.isEmpty() && latest.isNotEmpty()) return snapshot(latest)
        val added = latest.map(::key).filter { it !in order }
        return if (added.isEmpty()) this else InboxOrderFreeze(if (prependNew) added + order else order + added, activity)
    }

    fun refresh(latest: List<TmuxSession>): InboxOrderFreeze = snapshot(latest)

    companion object {
        fun snapshot(sessions: List<TmuxSession>): InboxOrderFreeze = InboxOrderFreeze(
            sessions.map(::key), sessions.associate { key(it) to activity(it) },
        )

        private fun key(session: TmuxSession): String = SessionReadStore.key(session.hostId, session.name)

        private fun activity(session: TmuxSession): Long = maxOf(
            session.lastActivityEpochSeconds * 1000,
            session.outputActivityEpochSeconds * 1000,
            session.multibotUpdatedAtMs,
            session.multibotLastAssistantMs ?: 0L,
            session.multibotLastHumanInputMs ?: 0L,
        )
    }
}
