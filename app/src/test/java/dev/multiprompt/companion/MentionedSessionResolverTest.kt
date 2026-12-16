package dev.multiprompt.companion

import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MentionedSessionResolverTest {
    private val alpha = HostProfile(id = "h1", label = "Alpha", hostname = "alpha.example", username = "u")
    private val beta = HostProfile(id = "h2", label = "Beta", hostname = "beta.example", username = "u")
    private val product = TmuxSession(
        "h1", "live-product-5511", 1, 0, 0,
        accountName = "HT Product Lead",
        multibotSessionId = "mb-product",
    )
    private val flags = TmuxSession(
        "h2", "live-flags-7722", 1, 0, 0,
        accountName = "HT Flags Lead",
        multibotSessionId = "flags-session",
    )
    private val sessions = listOf(product, flags)
    private val hosts = listOf(alpha, beta)

    @Test fun resolvesBySessionName() {
        assertEquals(product, resolveMentionedSession("live-product-5511", sessions, hosts))
    }

    @Test fun resolvesByDirectMultibotSessionId() {
        assertEquals(flags, resolveMentionedSession("flags-session", sessions, hosts))
    }

    @Test fun resolvesByHostLabelAndSessionId() {
        assertEquals(flags, resolveMentionedSession("Beta:flags-session", sessions, hosts))
    }

    @Test fun resolvesByHostLabelAndNameIgnoringCase() {
        assertEquals(flags, resolveMentionedSession("beta:live-flags-7722", sessions, hosts))
    }

    @Test fun resolvesByIdWhenHostPrefixDoesNotMatch() {
        assertEquals(flags, resolveMentionedSession("Other:flags-session", sessions, hosts))
    }

    @Test fun resolvesByDisplayName() {
        assertEquals(product, resolveMentionedSession("HT Product Lead", sessions, hosts))
    }

    @Test fun unknownTargetReturnsNull() {
        assertNull(resolveMentionedSession("Missing Chat", sessions, hosts))
    }
}
