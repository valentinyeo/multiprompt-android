package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import kotlin.math.pow
import kotlin.math.roundToLong

const val FREQUENT_SPLIT_ID = "\u0000frequent"

const val FREQUENT_HALF_LIFE_MS = 24 * 60 * 60 * 1000L
const val FREQUENT_HUMAN_INPUT_WEIGHT = 4.0
const val FREQUENT_VISIT_WEIGHT = 1.0
const val FREQUENT_VISIT_BUCKET_MS = 60 * 1000L
const val INPUT_WINDOW = 48 * 60 * 60 * 1000L
const val LOOK_WINDOW = 12 * 60 * 60 * 1000L
const val FREQUENT_HABIT_WINDOW_MS = 14 * 24 * 60 * 60 * 1000L
const val FREQUENT_HABIT_MIN_VISITS = 3
const val DWELL = 10_000L
const val MAX_VISITS = 8
const val FREQUENT_MAX_VISITS = 128

fun mergeVisits(vararg values: List<Long>?): List<Long>? =
    if (values.all { it == null }) null else values.filterNotNull().flatten().distinct().sorted().takeLast(MAX_VISITS)

fun mergeFrequentVisits(vararg values: List<Long>?): List<Long> =
    values.filterNotNull().flatten().distinct().sorted().takeLast(FREQUENT_MAX_VISITS)

fun effectiveHumanInputMs(tabInputMs: Long?, syncedInputMs: Long?, summaryLastHumanInputMs: Long?): Long? =
    listOfNotNull(tabInputMs, syncedInputMs, summaryLastHumanInputMs).maxOrNull()

fun frequentDecayWeight(tsMs: Long, nowMs: Long): Double {
    if (tsMs < nowMs - FREQUENT_HABIT_WINDOW_MS) return 0.0
    val ageMs = (nowMs - tsMs).coerceAtLeast(0L)
    return 0.5.pow(ageMs.toDouble() / FREQUENT_HALF_LIFE_MS.toDouble())
}

fun frequentScore(visits: List<Long>, effectiveInputMs: Long?, nowMs: Long): Long {
    val cutoff = nowMs - FREQUENT_HABIT_WINDOW_MS
    val seenBuckets = HashSet<Long>()
    var raw = 0.0
    visits.filter { it >= cutoff }.sorted().asReversed().forEach { visit ->
        if (seenBuckets.add(Math.floorDiv(visit, FREQUENT_VISIT_BUCKET_MS))) {
            raw += FREQUENT_VISIT_WEIGHT * frequentDecayWeight(visit, nowMs)
        }
    }
    if (effectiveInputMs != null && effectiveInputMs >= cutoff) {
        raw += FREQUENT_HUMAN_INPUT_WEIGHT * frequentDecayWeight(effectiveInputMs, nowMs)
    }
    return (raw * 1000.0).roundToLong().coerceAtLeast(0L)
}

fun qualifiesForFrequent(visits: List<Long>, effectiveInputMs: Long?, nowMs: Long): Boolean {
    if (effectiveInputMs != null && effectiveInputMs >= nowMs - INPUT_WINDOW) return true
    if (visits.any { it >= nowMs - LOOK_WINDOW }) return true
    val habitCutoff = nowMs - FREQUENT_HABIT_WINDOW_MS
    val buckets = visits.filter { it >= habitCutoff }.map { Math.floorDiv(it, FREQUENT_VISIT_BUCKET_MS) }.distinct()
    return buckets.size >= FREQUENT_HABIT_MIN_VISITS
}

fun frequentOrderKey(visits: List<Long>, effectiveInputMs: Long?): Long =
    maxOf(effectiveInputMs ?: 0L, visits.maxOrNull() ?: 0L)

fun frequentSessions(
    sessions: List<TmuxSession>,
    layout: AccountLayout?,
    mapping: Map<Int, HostProfile>,
    now: Long,
    syncedActivity: Map<String, SyncFrequentActivity> = emptyMap(),
): List<TmuxSession> = sessions.mapNotNull { session ->
    val tab = layout?.let { AccountHostMap.tabFor(session, it, mapping) }
    val synced = syncedActivity[SessionReadStore.key(session.hostId, session.name)]
    val input = effectiveHumanInputMs(tab?.input, synced?.lastInputMs, session.multibotLastHumanInputMs)
    val visits = mergeFrequentVisits(tab?.visits, synced?.visits)
    if (qualifiesForFrequent(visits, input, now)) {
        Triple(session, frequentScore(visits, input, now), frequentOrderKey(visits, input))
    } else null
}.sortedWith(compareByDescending<Triple<TmuxSession, Long, Long>> { it.second }.thenByDescending { it.third })
    .map { it.first }

class UsedStampThrottle(initial: AccountLayout? = null) {
    private val known = mutableMapOf<String, Long>()
    private val knownInput = mutableMapOf<String, Long>()

    init { initial?.let(::observe) }

    fun observe(layout: AccountLayout) {
        layout.tabs.forEach { tab ->
            tab.used?.let { known[tab.identity] = maxOf(known[tab.identity] ?: 0, it) }
            tab.input?.let { knownInput[tab.identity] = maxOf(knownInput[tab.identity] ?: 0, it) }
        }
    }

    fun shouldPush(pending: PendingLayout): Boolean {
        val withoutStamps = pending.edited.copy(tabs = pending.edited.tabs.map { tab ->
            tab.copy(used = pending.base.tabs.firstOrNull { it.identity == tab.identity }?.used,
                input = pending.base.tabs.firstOrNull { it.identity == tab.identity }?.input)
        })
        return !pending.base.sameContent(withoutStamps) || pending.edited.tabs.any { tab ->
            val input = tab.input ?: return@any false
            val previous = knownInput[tab.identity]
            previous == null || input > previous && input - previous > 60_000L
        } || pending.edited.tabs.any { tab ->
            val used = tab.used ?: return@any false
            val previous = known[tab.identity]
            used != 0L && (previous == null || used > previous && used - previous > 10 * 60 * 1000L)
        }
    }
}
