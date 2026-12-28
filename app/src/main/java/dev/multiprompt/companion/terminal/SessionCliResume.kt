package dev.multiprompt.companion.terminal

import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.ReaderState

internal const val CLI_BUSY_NOTICE = "Wait for the active turn to finish before opening this session in the CLI."

private const val MAX_RESUME_ID_CHARS = 128
private const val EXEC_LOGIN_SHELL = "exec \"\${SHELL:-/bin/sh}\" -l"

class SessionCliResume private constructor(
    val program: String,
    val resumeArg: String,
    val sessionId: String,
) {
    fun argv(): List<String> = listOf(program, resumeArg, sessionId)

    companion object {
        fun of(agent: String, sessionId: String?): SessionCliResume? {
            val (program, resumeArg) = when (agent) {
                "claude" -> "claude" to "--resume"
                "codex" -> "codex" to "resume"
                "antigravity" -> "agy" to "--conversation"
                else -> return null
            }
            if (sessionId == null || !isSafeId(sessionId)) return null
            return SessionCliResume(program, resumeArg, sessionId)
        }

        fun forSession(session: TmuxSession): SessionCliResume? =
            if (session.isMultibot) of(session.multibotAgent, session.multibotNativeSessionId) else null

        private fun isSafeId(id: String): Boolean =
            id.isNotEmpty() && id.length <= MAX_RESUME_ID_CHARS && !id.startsWith('-') &&
                id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}

internal fun posixShellQuote(path: String): String? =
    if (path.isEmpty() || path.any(Char::isISOControl)) null else "'" + path.replace("'", "'\\''") + "'"

private fun cdPrefix(cwd: String?): String =
    cwd?.trim()?.let(::posixShellQuote)?.let { "cd -- $it 2>/dev/null; " }.orEmpty()

internal fun buildRemoteCliResumeCommand(resume: SessionCliResume, cwd: String?): String =
    "export PATH=\"\$HOME/.local/bin:\$HOME/.npm-global/bin:\$PATH\"; ${cdPrefix(cwd)}${resume.argv().joinToString(" ")}; $EXEC_LOGIN_SHELL"

internal fun cliBusyNotice(session: TmuxSession, reader: ReaderState?): String? {
    val busy = session.multibotWorking || session.multibotWaitingForPermission ||
        reader != null && (reader.working || reader.sending || reader.queued.isNotEmpty())
    return if (busy) CLI_BUSY_NOTICE else null
}
