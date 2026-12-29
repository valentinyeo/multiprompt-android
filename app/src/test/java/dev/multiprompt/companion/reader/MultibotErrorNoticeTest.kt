package dev.multiprompt.companion.reader

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotErrorNoticeTest {
    private class Transport(private val daemonVersion: String) : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        private val requests = Channel<JSONObject>(64)

        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"$daemonVersion","hostname":"test","pid":1}""")
            }
        }

        suspend fun emit(line: String) {
            stdout.send((line + "\n").toByteArray())
        }

        suspend fun reject(code: String, message: String) {
            emit(JSONObject().put("event", "error").put("code", code).put("message", message).toString())
        }

        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }

        override suspend fun exitDescription(): String = "exit 0"

        override suspend fun close() {
            stdout.close()
            stderr.close()
        }
    }

    private fun connection(label: String, transport: Transport) =
        MultibotConnection("id-$label", { transport }, 5_000, hostLabel = label, appVersion = "0.9.1")

    private fun unknown(variant: String) =
        "Invalid request JSON: unknown variant `$variant`, expected one of `hello`, `ping` at line 1 column 29"

    private fun notice(version: String?, code: String, message: String) =
        formatDaemonErrorNotice("contabo", version, "0.9.1", code, message)

    @Test
    fun unknownRequestBecomesOnePlainEnglishLine() {
        for (raw in listOf(unknown("set_session_proactive"), unknown("set_session_proactive").removePrefix("Invalid request JSON: "))) {
            assertEquals(
                "Proactive mode needs a newer contabo hub (running v0.1.834, app is v0.9.1). Update or restart the server hub, then retry.",
                notice("0.1.834", "bad_request", raw),
            )
            for (version in listOf(null, "", " ")) {
                assertEquals(
                    "Proactive mode needs a newer contabo hub. Update or restart the server hub, then retry.",
                    notice(version, "bad_request", raw),
                )
            }
        }
    }

    @Test
    fun everyKnownRequestNamesItsFeatureAndFutureOnesStayGeneric() {
        val labels = mapOf(
            "set_session_proactive" to "Proactive mode",
            "voice_turn" to "Voice mode",
            "rewind_session" to "Rewind",
            "host_helper" to "Local Helper",
            "switch_harness" to "Switch harness",
            "fork_session" to "Fork chat",
            "force_send_queued_prompt" to "Prompt queue controls",
            "cancel_queued_prompt" to "Prompt queue controls",
            "get_usage_limits" to "Usage limits",
            "set_agent_usage_limits_visible" to "Usage limits",
            "teleport" to "This feature",
        )
        for ((variant, label) in labels) {
            assertEquals(
                "$label needs a newer contabo hub. Update or restart the server hub, then retry.",
                notice(null, "bad_request", unknown(variant)),
            )
        }
    }

    @Test
    fun otherErrorsGetNoNoticeAndKeepTheirMessage() {
        for ((code, message) in listOf(
            "bad_request" to "missing field `session_id`",
            "bad_request" to "unknown variant `cut off",
            "send_failed" to "unknown variant `voice_turn`",
            "send_failed" to "delivery failed",
        )) {
            assertNull(notice("0.1.834", code, message))
            assertEquals(message, MultibotProtocol.DaemonError(code, message).userMessage())
        }
    }

    @Test
    fun eachHostReportsItsOwnVersionAndKeepsTheRawError(): Unit = runBlocking {
        val hosts = listOf("contabo" to "0.1.834", "hetzner" to "0.1.700").map { (label, version) ->
            val transport = Transport(version)
            Triple(label to version, transport, connection(label, transport))
        }
        try {
            for ((_, transport, connection) in hosts) {
                val listing = async { connection.listHarnesses() }
                transport.next("list_harnesses")
                transport.emit("""{"event":"harnesses","choices":[]}""")
                listing.await()
            }
            for ((host, transport, connection) in hosts) {
                val (label, version) = host
                assertEquals(version, connection.daemonVersion)
                val rejected = async { runCatching { connection.listHarnesses() } }
                transport.next("list_harnesses")
                transport.reject("bad_request", unknown("switch_harness"))
                val failure = rejected.await().exceptionOrNull() as MultibotProtocol.DaemonError
                assertEquals("bad_request", failure.code)
                assertEquals(unknown("switch_harness"), failure.message)
                assertEquals(
                    "Switch harness needs a newer $label hub (running v$version, app is v0.9.1). Update or restart the server hub, then retry.",
                    failure.userMessage(),
                )
            }
            hosts.first().third.disconnect()
            assertNull(hosts.first().third.daemonVersion)
            assertEquals("0.1.700", hosts.last().third.daemonVersion)
        } finally {
            hosts.forEach { it.third.close() }
        }
    }

    @Test
    fun rejectedVoiceTurnFailsAtOnceWithoutFailingAnotherRequest(): Unit = runBlocking {
        val transport = Transport("0.1.834")
        val connection = connection("contabo", transport)
        try {
            val voice = async { runCatching { connection.voiceTurn("voice-1", "s1", "hello", 30_000) } }
            transport.next("voice_turn")
            val harnesses = async { connection.listHarnesses() }
            transport.next("list_harnesses")
            transport.reject("bad_request", unknown("voice_turn"))
            val failure = withTimeout(5_000) { voice.await().exceptionOrNull() }
            assertEquals(
                "Voice mode needs a newer contabo hub (running v0.1.834, app is v0.9.1). Update or restart the server hub, then retry.",
                failure?.hubVersionNotice(),
            )
            assertFalse(harnesses.isCompleted)
            transport.emit("""{"event":"harnesses","choices":[]}""")
            assertEquals(emptyList<MultibotHarnessChoice>(), withTimeout(5_000) { harnesses.await() })
        } finally {
            connection.close()
        }
    }

    @Test
    fun rejectedUsageLimitsFailAloneAndKeepTheLinkOpen(): Unit = runBlocking {
        val transport = Transport("0.1.834")
        val connection = connection("contabo", transport)
        try {
            assertTrue(runCatching { connection.requestUsageLimits() }.exceptionOrNull() is MultibotDisconnected)
            val first = async { connection.listHarnesses() }
            transport.next("list_harnesses")
            transport.emit("""{"event":"harnesses","choices":[]}""")
            first.await()
            val link = connection.activeLink.value
            val usage = async { runCatching { connection.requestUsageLimits(refresh = true) } }
            assertTrue(transport.next("get_usage_limits").getBoolean("refresh"))
            connection.setAgentUsageLimitsVisible(true)
            assertTrue(transport.next("set_agent_usage_limits_visible").getBoolean("enabled"))
            val harnesses = async { connection.listHarnesses() }
            transport.next("list_harnesses")
            transport.reject("bad_request", unknown("set_agent_usage_limits_visible"))
            transport.reject("bad_request", unknown("get_usage_limits"))
            assertEquals(
                "Usage limits needs a newer contabo hub (running v0.1.834, app is v0.9.1). Update or restart the server hub, then retry.",
                withTimeout(5_000) { usage.await().exceptionOrNull() }?.hubVersionNotice(),
            )
            assertFalse(harnesses.isCompleted)
            transport.emit("""{"event":"harnesses","choices":[]}""")
            assertEquals(emptyList<MultibotHarnessChoice>(), withTimeout(5_000) { harnesses.await() })
            assertEquals(link, connection.activeLink.value)
        } finally {
            connection.close()
        }
    }

    @Test fun stageSecretsIsNamedInTheUpdateNotice() {
        assertEquals("Secret handoff", featureLabelForRequestVariant("stage_secrets"))
    }
}
