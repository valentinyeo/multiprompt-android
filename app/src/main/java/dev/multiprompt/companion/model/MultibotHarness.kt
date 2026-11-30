package dev.multiprompt.companion.model

object MultibotHarness {
    private val WIRE = mapOf(
        AgentHarness.CLAUDE to "claude",
        AgentHarness.CODEX to "codex",
        AgentHarness.PI to "pi",
        AgentHarness.CURSOR to "cursor",
        AgentHarness.ANTIGRAVITY to "antigravity",
        AgentHarness.SHELL to "shell",
    )

    private val OFFERED = listOf(
        AgentHarness.CLAUDE,
        AgentHarness.ANTIGRAVITY,
        AgentHarness.CODEX,
        AgentHarness.PI,
        AgentHarness.CURSOR,
        AgentHarness.SHELL,
    )

    fun wire(harness: AgentHarness): String? = WIRE[harness]

    fun choices(multibot: Boolean): List<AgentHarness> = if (multibot) OFFERED else AgentHarness.entries.filter { it != AgentHarness.ANTIGRAVITY }

    fun offered(harness: AgentHarness, multibot: Boolean): Boolean = choices(multibot).contains(harness)

    fun unsupported(harness: AgentHarness): String =
        "${harness.label} is not available on a Multibot host. Choose Claude, Antigravity, Codex, Pi, Cursor or Shell."
}
