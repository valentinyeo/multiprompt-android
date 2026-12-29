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
            val source = when {
                target != null && (offered.isEmpty() || offeredModel(targetAgent, target, offered) != null) -> target
                picked != null && offeredModel(targetAgent, picked, offered) != null -> picked
                else -> null
            }
            val next = source?.let { offeredModel(targetAgent, it, offered) ?: it }
            val strippedEffort = source
                ?.takeIf { targetAgent == "antigravity" && it != next }
                ?.let { ModelFamily.stripAntigravityEffortSuffix(it).second }
            carried = carried.copy(model = next, effort = carried.effort ?: strippedEffort)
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
        val offered = models.map { it.id }
        options.model?.let { return ModelFamily.upgradeModelId(agent, it, offered) }
        if (!sessionModel.isNullOrBlank()) {
            offeredModel(agent, sessionModel, offered)?.let { return it }
            val lower = sessionModel.lowercase()
            builtInModelChoices(agent, emptyList())
                .firstOrNull { lower.contains(it.id) || lower.contains(it.label.lowercase()) }
                ?.let { return it.id }
            return sessionModel
        }
        return models.firstOrNull { it.isDefault }?.id
    }

    private fun offeredModel(agent: String, model: String, offered: List<String>): String? {
        val newest = ModelFamily.upgradeModelId(agent, model, offered)
        val family = ModelFamily.modelFamily(agent, model)
        return newest.takeIf {
            newest in offered || (family != null && offered.any { ModelFamily.modelFamily(agent, it) == family })
        }
    }

    fun effectiveEffort(
        agent: String,
        options: MultibotSessionOptions,
        sessionModel: String?,
        sessionEffort: String?,
        models: List<ModelChoice>,
    ): String? {
        if (agent != "antigravity") return options.effort
        val model = effectiveModel(agent, options, sessionModel, models).orEmpty()
        return options.effort
            ?: sessionEffort?.takeIf { it.isNotBlank() }
            ?: options.model?.let { ModelFamily.stripAntigravityEffortSuffix(it).second }
            ?: sessionModel?.let { ModelFamily.stripAntigravityEffortSuffix(it).second }
            ?: if (model == "claude-opus-5-5" || ModelFamily.modelFamily(agent, model) in highEffortFamilies) "high" else "medium"
    }

    private val highEffortFamilies = setOf("neon", "helium", "hydrogen")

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
            ModelChoice("Gemini Helium", "gemini-helium"),
            ModelChoice("Gemini 4 Hydrogen", "gemini-4-hydrogen"),
            ModelChoice("Orchestrator", "gemini-pro-orchestrator-neon"),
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

    fun toggleModel(options: MultibotSessionOptions, id: String, activeModel: String? = options.model): MultibotSessionOptions =
        options.copy(model = if (options.model != null && id.equals(activeModel, ignoreCase = true)) null else id)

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

    private fun modelLabel(agent: String, id: String, harnesses: List<MultibotHarnessChoice>, models: List<MultibotModelChoice>): String {
        val choices = modelChoices(agent, harnesses, models)
        val newest = if (ModelFamily.modelFamily(agent, id) == null) id else ModelFamily.upgradeModelId(agent, id, choices.map { it.id })
        return choices.firstOrNull { it.id == newest }?.label ?: newest
    }

    fun permissionLabel(options: MultibotSessionOptions): String =
        permissionChoices.firstOrNull { it.value == options.permission }?.label ?: DEFAULT_PERMISSION_LABEL
}
