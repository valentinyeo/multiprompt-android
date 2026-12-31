package dev.multiprompt.companion.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.AccountHostMap
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.activeProactive
import dev.multiprompt.companion.splitPinnedKeys

const val IDLE_SESSION_CUTOFF_MS = 24L * 60L * 60L * 1_000L
internal const val SLEEPING_ROW_ALPHA = 0.65f

enum class SmartSection(val id: String, val label: String) {
    UNREAD("__smart_unread__", "Unread"),
    ACTIVE("__smart_active__", "Active"),
    PROACTIVE("__smart_proactive__", "Proactive"),
    IDLE("__smart_idle__", "Idle");

    val collapsedByDefault: Boolean get() = this == IDLE
    val groupKey: String get() = "smart:$id"

    companion object {
        fun fromId(id: String): SmartSection? = entries.firstOrNull { it.id == id }
    }
}

data class SmartSectionsConfig(
    val enabled: Boolean = false,
    val unread: Boolean = true,
    val proactive: Boolean = true,
    val idle: Boolean = true,
) {
    private val anySection: Boolean get() = unread || proactive || idle

    fun appliesTo(selectedWorkspaceId: String?, unreadOnly: Boolean, searching: Boolean): Boolean =
        enabled && anySection && selectedWorkspaceId == null && !unreadOnly && !searching

    fun shows(section: SmartSection): Boolean = enabled && when (section) {
        SmartSection.UNREAD -> unread
        SmartSection.ACTIVE -> true
        SmartSection.PROACTIVE -> proactive
        SmartSection.IDLE -> idle
    }

    fun sectionFor(unread: Boolean, proactive: Boolean, idleSleeping: Boolean): SmartSection = when {
        unread && shows(SmartSection.UNREAD) -> SmartSection.UNREAD
        proactive && shows(SmartSection.PROACTIVE) -> SmartSection.PROACTIVE
        idleSleeping && shows(SmartSection.IDLE) -> SmartSection.IDLE
        else -> SmartSection.ACTIVE
    }

    fun withEnabled(on: Boolean): SmartSectionsConfig =
        if (on && !anySection) SmartSectionsConfig(enabled = true) else copy(enabled = on)

    fun withSection(section: SmartSection, shown: Boolean): SmartSectionsConfig {
        if (section == SmartSection.ACTIVE || (!enabled && !shown)) return this
        val base = if (enabled) this else SmartSectionsConfig(enabled = true, unread = false, proactive = false, idle = false)
        val changed = when (section) {
            SmartSection.UNREAD -> base.copy(unread = shown)
            SmartSection.PROACTIVE -> base.copy(proactive = shown)
            SmartSection.IDLE -> base.copy(idle = shown)
            SmartSection.ACTIVE -> base
        }
        return changed.copy(enabled = changed.anySection)
    }
}

fun isSmartSectionCollapsed(stored: Map<String, Boolean>, section: SmartSection): Boolean =
    stored[section.id] ?: section.collapsedByDefault

fun collapsedSmartSectionKeys(stored: Map<String, Boolean>): Set<String> =
    SmartSection.entries.filter { isSmartSectionCollapsed(stored, it) }.mapTo(mutableSetOf()) { it.groupKey }

fun isSessionIdleSleeping(
    session: TmuxSession,
    unread: Boolean,
    nowMs: Long,
    lastUsedMs: Long = 0L,
    dueReminder: Boolean = false,
): Boolean {
    if (unread || dueReminder || session.multibotWorking || session.multibotSubworkers.isNotEmpty()) return false
    if (session.multibotWaitingForPermission || session.multibotBlockedReason != null) return false
    if (session.activeProactive() != null) return false
    val lastActivityMs = maxOf(
        InboxTimeline.sessionActivityMs(session),
        session.multibotLastHumanInputMs ?: 0L,
        lastUsedMs,
    )
    return lastActivityMs >= EARLIEST_ACTIVITY_EPOCH_SECONDS * 1_000L && nowMs - lastActivityMs >= IDLE_SESSION_CUTOFF_MS
}

internal fun sessionLastUsedMs(session: TmuxSession, state: AppUiState): Long {
    val key = SessionReadStore.key(session.hostId, session.name)
    val synced = state.syncedFrequentActivity[key]
    val tab = state.accountLayout?.let { AccountHostMap.tabFor(session, it, state.accountHosts) }
    return maxOf(
        (state.sessionInteractionEpochSeconds[key] ?: 0L) * 1_000L,
        maxOf(synced?.lastInputMs ?: 0L, synced?.visits?.maxOrNull() ?: 0L),
        tab?.used ?: 0L,
    )
}

internal fun idleSleepingKeys(sessions: List<TmuxSession>, state: AppUiState, nowMs: Long): Set<String> {
    val pinnedKeys = state.splitPinnedKeys().toSet()
    return sessions.filter { session ->
        val key = SessionReadStore.key(session.hostId, session.name)
        key !in pinnedKeys && isSessionIdleSleeping(
            session = session,
            unread = key in state.unreadSessionKeys,
            nowMs = nowMs,
            lastUsedMs = sessionLastUsedMs(session, state),
            dueReminder = key in state.reminderDueSessionKeys,
        )
    }.mapTo(mutableSetOf()) { SessionReadStore.key(it.hostId, it.name) }
}

internal fun capturePinnedSmartSection(
    state: AppUiState,
    session: TmuxSession,
    nowMs: Long,
): Pair<String, SmartSection>? {
    val config = state.smartSectionsConfig
    if (!config.appliesTo(state.selectedWorkspaceId, state.unreadOnly, searching = false)) return null
    val key = SessionReadStore.key(session.hostId, session.name)
    if (key in state.splitPinnedKeys()) return null
    val section = config.sectionFor(
        unread = key in state.unreadSessionKeys,
        proactive = session.activeProactive() != null,
        idleSleeping = key in idleSleepingKeys(listOf(session), state, nowMs),
    )
    val currentPinned = state.pinnedSmartSection
    if (section != SmartSection.UNREAD && currentPinned?.first == key) return currentPinned
    val holds = section in setOf(SmartSection.UNREAD, SmartSection.IDLE) &&
        !isSmartSectionCollapsed(state.smartSectionCollapsed, section)
    return if (holds) key to section else null
}

fun smartSectionGroups(
    sessions: List<TmuxSession>,
    config: SmartSectionsConfig,
    unreadKeys: Set<String>,
    nowMs: Long,
    pinned: List<TmuxSession> = emptyList(),
    atEnd: Boolean = false,
    activeSessionKey: String? = null,
    pinnedSmartSection: Pair<String, SmartSection>? = null,
    idleSleeping: (TmuxSession) -> Boolean = { session ->
        isSessionIdleSleeping(session, SessionReadStore.key(session.hostId, session.name) in unreadKeys, nowMs)
    },
): List<SessionGroup<TmuxSession>> {
    val bySection = sessions.groupBy { session ->
        val key = SessionReadStore.key(session.hostId, session.name)
        val naturalSection = config.sectionFor(
            unread = key in unreadKeys,
            proactive = session.activeProactive() != null,
            idleSleeping = idleSleeping(session),
        )
        pinnedSmartSection?.takeIf { (pinnedKey, section) ->
            key == pinnedKey && activeSessionKey == key &&
                naturalSection != SmartSection.UNREAD && config.shows(section)
        }?.second ?: naturalSection
    }
    val sections = SmartSection.entries.mapNotNull { section ->
        bySection[section]?.let { SessionGroup(section.label, it, smart = section) }
    }
    return SessionGroups.pinnedApart(if (atEnd) sections.asReversed() else sections, pinned, atEnd)
}

internal enum class SessionRowTitle { PRIMARY, SECONDARY, MUTED }

internal data class SessionRowTone(val title: SessionRowTitle, val contentAlpha: Float) {
    val titleColor: Color
        @Composable get() = when (title) {
            SessionRowTitle.PRIMARY -> Kit.Text
            SessionRowTitle.SECONDARY -> Kit.TextSecondary
            SessionRowTitle.MUTED -> Kit.TextMuted
        }
}

internal fun sessionRowTone(
    isSelected: Boolean,
    isIdleSleeping: Boolean,
    muted: Boolean,
    recede: Boolean,
): SessionRowTone = when {
    isIdleSleeping && !isSelected -> SessionRowTone(SessionRowTitle.MUTED, SLEEPING_ROW_ALPHA)
    muted -> SessionRowTone(SessionRowTitle.MUTED, 1f)
    recede -> SessionRowTone(SessionRowTitle.SECONDARY, 1f)
    else -> SessionRowTone(SessionRowTitle.PRIMARY, 1f)
}
