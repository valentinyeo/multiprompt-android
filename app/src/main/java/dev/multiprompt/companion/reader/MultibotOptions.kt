package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession

object MultibotOptions {
    const val DEFAULT_PERMISSION_LABEL = "Default"
    const val FULL_ACCESS = "full_access"
    private const val HOST_FALLBACK_PERMISSION = "auto"

    data class Capabilities(val model: Boolean, val effort: Boolean, val maxEffort: Boolean, val permission: Boolean)

    data class ModelChoice(val label: String, val id: String, val isDefault: Boolean = false)

    data class Choice<T>(val label: String, val value: T?)
    private val FULL = Capabilities(model = true, effort = true, maxEffort = true, permission = true)

    fun capabilities(agent: String): Capabilities = when (agent) {
        "claude", "codex", "antigravity", "pi" -> FULL
        "cursor" -> Capabilities(model = false, effort = false, maxEffort = false, permission = true)
        "shell" -> Capabilities(model = false, effort = false, maxEffort = false, permission = false)
        else -> Capabilities(model = false, effort = false, maxEffort = false, permission = false)
    }

    fun carryOptionsTo(
        targetAgent: String,
        current: MultibotSessionOptions,
        harnesses: List<MultibotHarnessChoice> = emptyList(),
        targetModel: String? = null,
        models: List<MultibotModelChoice> = emptyList(),
    ): Pair<MultibotSessionOptions, List<String>> {
        val caps = capabilities(targetAgent)
        var carried = current
        val dropped = mutableListOf<String>()
        if (!caps.model) {
            carried = carried.copy(model = null)
        } else {
            val offered = modelChoices(targetAgent, harnesses, models).map { it.id }
            val target = wireModel(targetModel)
            val picked = wireModel(carried.model)
            val next = when {
                target != null && (offered.isEmpty() || target in offered) -> target
                picked != null && picked in offered -> picked
                else -> null
            }
            carried = carried.copy(model = next)
        }
        if (!caps.effort || (!caps.maxEffort && carried.effort == "max")) {
            if (carried.effort != null) dropped.add("Effort")
            carried = carried.copy(effort = null)
        }
        if (!caps.permission) {
            if (carried.permission != null && carried.permission != FULL_ACCESS) dropped.add("Permission")
            carried = carried.copy(permission = null)
        }
        return carried to dropped
    }

    fun wireModel(model: String?): String? = model?.takeUnless { it.any(Char::isWhitespace) }

    fun fullAccessDisabled(session: TmuxSession?): Boolean =
        session != null && session.multibotAgent == "claude" && session.multibotFullAccessDisabled

    fun effectivePermission(options: MultibotSessionOptions, fullAccessDisabled: Boolean, hostPermission: String?): String? =
        if (fullAccessDisabled && (options.permission == null || options.permission == FULL_ACCESS)) {
            hostPermission?.takeUnless { it == FULL_ACCESS } ?: HOST_FALLBACK_PERMISSION
        } else {
            options.permission
        }

    fun fullAccessDisabledHint(effectivePermission: String?): String {
        val label = composerPermissionChoices.firstOrNull { it.value == effectivePermission }?.label ?: "Auto"
        return "Full access is disabled on this host. Using $label."
    }

    fun sendable(options: MultibotSessionOptions, session: TmuxSession?): MultibotSessionOptions? = options.copy(
        model = wireModel(options.model),
        permission = options.permission.takeUnless { it == FULL_ACCESS && fullAccessDisabled(session) },
    ).takeUnless { it.isEmpty }

    fun modelChoices(
        agent: String,
        harnesses: List<MultibotHarnessChoice> = emptyList(),
        models: List<MultibotModelChoice> = emptyList(),
    ): List<ModelChoice> {
        val live = models.filter { it.agent == agent && it.id.isNotBlank() }.distinctBy { it.id }
        if (live.isNotEmpty()) return live.map { ModelChoice(it.label.ifBlank { it.id }, it.id, it.isDefault) }
        return builtInModelChoices(agent, harnesses)
    }

    fun effectiveModel(
        agent: String,
        options: MultibotSessionOptions,
        sessionModel: String?,
        models: List<ModelChoice>,
    ): String? {
        options.model?.let { return it }
        if (!sessionModel.isNullOrBlank()) {
            models.firstOrNull { it.id.equals(sessionModel, ignoreCase = true) }?.let { return it.id }
            val lower = sessionModel.lowercase()
            builtInModelChoices(agent, emptyList())
                .firstOrNull { lower.contains(it.id) || lower.contains(it.label.lowercase()) }
                ?.let { return it.id }
            return sessionModel
        }
        return models.firstOrNull { it.isDefault }?.id
    }

    private fun builtInModelChoices(agent: String, harnesses: List<MultibotHarnessChoice>): List<ModelChoice> = when (agent) {
        "claude" -> listOf(
            ModelChoice("Opus", "opus"),
            ModelChoice("Sonnet", "sonnet"),
            ModelChoice("Fable", "fable"),
            ModelChoice("Haiku", "haiku"),
        )
        "codex" -> listOf(
            ModelChoice("GPT-6.1 Sol", "gpt-6.1-sol"),
            ModelChoice("GPT-5.4", "gpt-5.4"),
            ModelChoice("Codex", "gpt-5.3-codex"),
        )
        "antigravity" -> listOf(
            ModelChoice("Gemini 4 Neon", "gemini-4-neon"),
            ModelChoice("Gemini 4 Carbon", "gemini-4-carbon"),
            ModelChoice("Gemini 4 Argon", "gemini-4-argon"),
            ModelChoice("Gemini 4 Hydrogen", "gemini-4-hydrogen"),
            ModelChoice("Gemini 3.8 Flash", "gemini-3.8-flash"),
            ModelChoice("Opus 5.5", "claude-opus-5-5"),
            ModelChoice("Sonnet 5.5", "claude-sonnet-5-5"),
            ModelChoice("Orchestrator", "gemini-pro-orchestrator-neon"),
            ModelChoice("GPT-OSS 120B", "gpt-oss-120b-medium"),
        )
        "pi" -> harnesses
            .filter { it.agent == "pi" && it.model != null }
            .map { ModelChoice(it.label, requireNotNull(it.model)) }
            .distinctBy { it.id }
        else -> emptyList()
    }

    val effortChoices: List<Choice<String>> = listOf(
        Choice("Low", "low"),
        Choice("Medium", "medium"),
        Choice("High", "high"),
        Choice("Max", "max"),
    )

    val permissionChoices: List<Choice<String>> = listOf(
        Choice(DEFAULT_PERMISSION_LABEL, null),
        Choice("Ask", "ask"),
        Choice("Auto", "auto"),
        Choice("Full access", FULL_ACCESS),
    )

    fun agentLabel(agent: String): String = when (agent) {
        "claude" -> "Claude"
        "codex" -> "Codex"
        "antigravity" -> "Antigravity"
        "pi" -> "Pi"
        "cursor" -> "Cursor"
        "shell" -> "Shell"
        else -> agent
    }

    val composerPermissionChoices: List<Choice<String>> = listOf(
        Choice("Ask", "ask"),
        Choice("Auto", "auto"),
        Choice("Full access", FULL_ACCESS),
    )

    val defaultHarnesses = listOf(
        MultibotHarnessChoice("claude", null, "Claude"),
        MultibotHarnessChoice("codex", null, "Codex"),
        MultibotHarnessChoice("antigravity", null, "Antigravity"),
        MultibotHarnessChoice("pi", null, "Pi"),
        MultibotHarnessChoice("cursor", null, "Cursor"),
    )

    fun toggleModel(options: MultibotSessionOptions, id: String): MultibotSessionOptions =
        options.copy(model = if (options.model == id) null else id)

    fun toggleEffort(options: MultibotSessionOptions, value: String?): MultibotSessionOptions =
        options.copy(effort = if (value == null || options.effort == value) null else value)

    fun togglePermission(options: MultibotSessionOptions, value: String?): MultibotSessionOptions =
        options.copy(permission = if (value == null || options.permission == value) null else value)

    fun effortLabel(options: MultibotSessionOptions, session: MultibotSessionSummary? = null): String =
        options.effort ?: session?.effort ?: "Medium"

    fun modelLabel(
        agent: String,
        options: MultibotSessionOptions,
        session: MultibotSessionSummary? = null,
        harnesses: List<MultibotHarnessChoice> = emptyList(),
        models: List<MultibotModelChoice> = emptyList(),
    ): String {
        options.model?.let { return modelLabel(agent, it, harnesses, models) }
        session?.model?.takeIf { it.isNotBlank() }?.let { return modelLabel(agent, it, harnesses, models) }
        return modelChoices(agent, harnesses, models).firstOrNull { it.isDefault }?.label ?: "System default"
    }

    private fun modelLabel(agent: String, id: String, harnesses: List<MultibotHarnessChoice>, models: List<MultibotModelChoice>): String =
        modelChoices(agent, harnesses, models).firstOrNull { it.id == id }?.label ?: id

    fun permissionLabel(options: MultibotSessionOptions): String =
        permissionChoices.firstOrNull { it.value == options.permission }?.label ?: DEFAULT_PERMISSION_LABEL
}
