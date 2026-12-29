package dev.multiprompt.companion.reader

object ModelFamily {
    private const val ORCHESTRATOR = "orchestrator"
    private const val RELEASE_DATE_LENGTH = 6
    private val claudeFamilies = listOf("opus", "sonnet", "fable", "haiku")
    private val antigravityFamilies = listOf(ORCHESTRATOR, "neon", "carbon", "helium", "hydrogen")
    private val versionSeparator = Regex("[^A-Za-z0-9]+")

    fun modelFamily(agent: String, model: String): String? {
        val lower = model.trim().lowercase()
        return when (agent) {
            "claude" -> claudeFamily(lower)
            "antigravity" -> antigravityFamilies.firstOrNull { it in lower }
            else -> null
        }
    }

    private fun claudeFamily(lower: String): String? {
        val parts = lower.split('-', '.', ' ').filter { it.isNotEmpty() }
        val named = if (parts.firstOrNull() == "claude") parts.drop(1) else parts
        val (families, rest) = named.partition { it in claudeFamilies }
        return families.singleOrNull()?.takeIf { rest.all { part -> part.all { it in '0'..'9' } } }
    }

    fun stripAntigravityEffortSuffix(model: String): Pair<String, String?> {
        val raw = model.trim()
        val body = raw.removeSuffix(")")
        val at = body.lastIndexOfAny(charArrayOf('-', ' ', '('))
        if (at < 0) return raw to null
        val effort = when (body.substring(at + 1).lowercase()) {
            "low" -> "low"
            "medium" -> "medium"
            "high" -> "high"
            "xhigh" -> "max"
            else -> return raw to null
        }
        val base = body.substring(0, at).trimEnd('-', ' ', '(')
        return if (base.isEmpty()) raw to null else base to effort
    }

    fun isNewerModel(agent: String, candidate: String, current: String): Boolean {
        val family = modelFamily(agent, candidate) ?: return false
        return family == modelFamily(agent, current) && compareVersions(modelVersion(candidate), modelVersion(current)) > 0
    }

    fun upgradeModelId(agent: String, model: String, offered: Iterable<String>): String {
        val family = modelFamily(agent, model)
        val wanted = if (agent == "antigravity" && family != null) stripAntigravityEffortSuffix(model).first else model.trim()
        val exact = offered.firstOrNull { it.equals(wanted, ignoreCase = true) }
        if (family == null) return exact ?: model
        val newest = offered.filter { modelFamily(agent, it) == family }
            .maxWithOrNull { a, b -> compareVersions(modelVersion(a), modelVersion(b)) }
            ?: return exact ?: model
        val newestVersion = modelVersion(newest)
        val order = compareVersions(modelVersion(wanted), newestVersion)
        return when {
            order == 0 -> exact ?: if (family == ORCHESTRATOR) model else newest
            order > 0 && newestVersion.isNotEmpty() -> model
            else -> newest
        }
    }

    fun upgradeModelChoice(agent: String, model: String, available: List<MultibotModelChoice>): String =
        upgradeModelId(agent, model, available.filter { it.agent == agent }.map { it.id })

    private fun modelVersion(id: String): List<UInt> =
        id.split(versionSeparator).filter { it.length < RELEASE_DATE_LENGTH }.mapNotNull { it.toUIntOrNull() }

    private fun compareVersions(left: List<UInt>, right: List<UInt>): Int =
        left.zip(right).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a.compareTo(b) }
            ?: left.size.compareTo(right.size)
}
