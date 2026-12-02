package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotPermissionPolicyTest {
    private fun session(agent: String = "claude", disabled: Boolean = true, host: String? = null) = TmuxSession(
        hostId = "h", name = "s1", windows = 1, attachedClients = 0, lastActivityEpochSeconds = 0,
        multibotSessionId = "s1", multibotAgent = agent,
        multibotEffectivePermission = host, multibotFullAccessDisabled = disabled,
    )

    @Test fun fullAccessIsDisabledOnlyForClaudeOnAnEnforcingHost() {
        assertTrue(MultibotOptions.fullAccessDisabled(session()))
        assertFalse(MultibotOptions.fullAccessDisabled(session(disabled = false)))
        assertFalse(MultibotOptions.fullAccessDisabled(session(agent = "codex")))
        assertFalse(MultibotOptions.fullAccessDisabled(null))
    }

    @Test fun anEnforcingHostFallsBackToItsOwnModeOrAuto() {
        val none = MultibotSessionOptions()
        val full = MultibotSessionOptions(permission = "full_access")
        assertEquals("auto", MultibotOptions.effectivePermission(none, true, null))
        assertEquals("auto", MultibotOptions.effectivePermission(full, true, "full_access"))
        assertEquals("ask", MultibotOptions.effectivePermission(none, true, "ask"))
        assertEquals("ask", MultibotOptions.effectivePermission(full, true, "ask"))
        assertEquals("ask", MultibotOptions.effectivePermission(MultibotSessionOptions(permission = "ask"), true, "auto"))
        assertEquals("auto", MultibotOptions.effectivePermission(MultibotSessionOptions(permission = "auto"), true, "ask"))
        assertEquals("Full access is disabled on this host. Using Auto.", MultibotOptions.fullAccessDisabledHint("auto"))
        assertEquals("Full access is disabled on this host. Using Ask.", MultibotOptions.fullAccessDisabledHint("ask"))
    }

    @Test fun anOpenHostKeepsTheExactUserChoice() {
        assertNull(MultibotOptions.effectivePermission(MultibotSessionOptions(), false, "ask"))
        listOf("ask", "auto", "full_access").forEach {
            assertEquals(it, MultibotOptions.effectivePermission(MultibotSessionOptions(permission = it), false, "auto"))
        }
    }

    @Test fun fullAccessIsNeverSentToAnEnforcingHost() {
        val full = MultibotSessionOptions(effort = "high", permission = "full_access")
        assertEquals(MultibotSessionOptions(effort = "high"), MultibotOptions.sendable(full, session()))
        assertNull(MultibotOptions.sendable(MultibotSessionOptions(permission = "full_access"), session()))
        assertEquals(full, MultibotOptions.sendable(full, session(disabled = false)))
        assertEquals(full, MultibotOptions.sendable(full, session(agent = "codex")))
        assertEquals(MultibotSessionOptions(permission = "ask"), MultibotOptions.sendable(MultibotSessionOptions(permission = "ask"), session()))
        assertNull(MultibotOptions.sendable(MultibotSessionOptions(), session()))
        assertEquals(MultibotSessionOptions(effort = "low"), MultibotOptions.sendable(MultibotSessionOptions(model = "Sonnet 4.5", effort = "low"), session()))
        assertEquals(MultibotSessionOptions(model = "sonnet"), MultibotOptions.sendable(MultibotSessionOptions(model = "sonnet"), session()))
    }
}
