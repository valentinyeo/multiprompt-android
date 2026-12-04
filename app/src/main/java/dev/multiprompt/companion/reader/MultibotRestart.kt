package dev.multiprompt.companion.reader

object MultibotRestart {
    const val UNAVAILABLE = "Open an agent chat before restarting the session"
    const val BUSY = "Wait for the current turn before restarting."

    fun supported(multibot: Boolean, agent: String): Boolean =
        multibot && agent.isNotBlank() && agent != "shell"

    fun refused(multibot: Boolean, agent: String, working: Boolean): String? = when {
        !supported(multibot, agent) -> UNAVAILABLE
        working -> BUSY
        else -> null
    }

    fun target(agent: String, composerModel: String?): MultibotHarnessChoice = MultibotHarnessChoice(
        agent = agent,
        model = MultibotOptions.wireModel(composerModel)?.takeIf { MultibotOptions.capabilities(agent).model },
        label = MultibotOptions.agentLabel(agent),
    )
}
