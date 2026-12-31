package dev.multiprompt.companion.account

const val PROACTIVE_WORKSPACE_ID = "__proactive__"
const val PROACTIVE_SPLIT_SETTING = "proactive"

internal const val STARRED_WORKSPACE_ID = "__starred__"

val VIEW_SPLIT_IDS: Set<String?> = setOf(FAVORITES_SPLIT_ID, FREQUENT_SPLIT_ID, PROACTIVE_WORKSPACE_ID)

internal fun splitOrderWithProactive(order: List<String>): List<String> {
    if (order.isEmpty() || PROACTIVE_WORKSPACE_ID in order) return order
    val starred = order.indexOf(STARRED_WORKSPACE_ID)
    return order.toMutableList().apply { add(if (starred < 0) size else starred + 1, PROACTIVE_WORKSPACE_ID) }
}
