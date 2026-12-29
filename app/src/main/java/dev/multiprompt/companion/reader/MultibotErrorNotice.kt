package dev.multiprompt.companion.reader

internal const val VOICE_TURN_VARIANT = "voice_turn"
internal const val STAGE_SECRETS_VARIANT = "stage_secrets"
internal const val GET_USAGE_LIMITS_VARIANT = "get_usage_limits"
internal const val SET_AGENT_USAGE_LIMITS_VARIANT = "set_agent_usage_limits_visible"
private const val REJECTED_REQUEST_CODE = "bad_request"
private const val UNKNOWN_VARIANT_MARK = "unknown variant `"

internal fun extractUnknownRequestVariant(message: String): String? {
    val rest = message.substringAfter(UNKNOWN_VARIANT_MARK, "")
    return if ('`' in rest) rest.substringBefore('`') else null
}

internal fun rejectedRequestVariant(code: String, message: String): String? =
    if (code == REJECTED_REQUEST_CODE) extractUnknownRequestVariant(message) else null

internal fun featureLabelForRequestVariant(variant: String): String = when (variant) {
    "set_session_proactive" -> "Proactive mode"
    VOICE_TURN_VARIANT -> "Voice mode"
    STAGE_SECRETS_VARIANT -> "Secret handoff"
    GET_USAGE_LIMITS_VARIANT, SET_AGENT_USAGE_LIMITS_VARIANT -> "Usage limits"
    "rewind_session" -> "Rewind"
    "host_helper" -> "Local Helper"
    "switch_harness" -> "Switch harness"
    "fork_session" -> "Fork chat"
    "force_send_queued_prompt", "cancel_queued_prompt" -> "Prompt queue controls"
    else -> "This feature"
}

internal fun formatDaemonErrorNotice(
    hostLabel: String,
    daemonVersion: String?,
    appVersion: String,
    code: String,
    message: String,
): String? {
    val variant = rejectedRequestVariant(code, message) ?: return null
    val feature = featureLabelForRequestVariant(variant)
    val running = daemonVersion?.trim().orEmpty()
    val versions = if (running.isEmpty()) "" else " (running v$running, app is v$appVersion)"
    return "$feature needs a newer $hostLabel hub$versions. Update or restart the server hub, then retry."
}

internal fun Throwable.hubVersionNotice(): String? = (this as? MultibotProtocol.DaemonError)?.notice

internal fun Throwable.userMessage(): String? = hubVersionNotice() ?: message
