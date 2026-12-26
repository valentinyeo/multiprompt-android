package dev.multiprompt.companion.data

import dev.multiprompt.companion.model.BoardPulse
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SessionCacheStoreTest {
    private class FakeBacking : SessionCacheBacking {
        val values = mutableMapOf<String, String>()
        var reads = 0
        var writes = 0

        override fun read(key: String): String? {
            reads++
            return values[key]
        }

        override fun write(key: String, value: String) {
            writes++
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private class Counting {
        var decodes = 0
        val decode: (String, String) -> List<TmuxSession> = { hostId, raw ->
            decodes++
            SessionCacheCodec.decode(hostId, raw)
        }
        var encodes = 0
        val encode: (List<TmuxSession>) -> String = { sessions ->
            encodes++
            SessionCacheCodec.encode(sessions)
        }
    }

    private fun session(name: String, preview: String = "hello") = TmuxSession(
        hostId = "h1",
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 100,
        preview = preview,
        replyAtEpochSeconds = 7,
        replyWaiting = true,
        accountName = "desk",
        workspaceName = "work",
        workspaceColor = 5,
    )

    private fun seeded(backing: FakeBacking, vararg sessions: TmuxSession) {
        backing.values["host::h1"] = SessionCacheCodec.encode(sessions.toList())
    }

    @Test
    fun hostPermissionPolicyRoundTripsAndDefaultsWhenMissing() {
        val enforced = session("a").copy(
            multibotSessionId = "s1", multibotAgent = "claude",
            multibotEffectivePermission = "ask", multibotFullAccessDisabled = true,
        )
        val decoded = SessionCacheCodec.decode("h1", SessionCacheCodec.encode(listOf(enforced, session("b")))).associateBy { it.name }
        assertEquals("ask", decoded.getValue("a").multibotEffectivePermission)
        assertTrue(decoded.getValue("a").multibotFullAccessDisabled)
        assertNull(decoded.getValue("b").multibotEffectivePermission)
        assertFalse(decoded.getValue("b").multibotFullAccessDisabled)

        val legacy = SessionCacheCodec.decode("h1", """[{"name":"old","multibotSessionId":"s9","multibotAgent":"claude"}]""").single()
        assertNull(legacy.multibotEffectivePermission)
        assertFalse(legacy.multibotFullAccessDisabled)
    }

    @Test
    fun tenLoadsDecodeTheSavedListOnce() {
        val backing = FakeBacking()
        seeded(backing, session("a"), session("b"))
        val counting = Counting()
        val store = SessionCacheStore(backing, counting.decode)

        repeat(10) { assertEquals(listOf("a", "b"), store.load("h1").map { it.name }) }

        assertEquals(1, counting.decodes)
        assertEquals(1, backing.reads)
    }

    @Test
    fun coldStartShowsTheSavedList() {
        val backing = FakeBacking()
        seeded(backing, session("a"))

        val loaded = SessionCacheStore(backing).load("h1")

        assertEquals(listOf("a"), loaded.map { it.name })
        assertEquals("hello", loaded.single().preview)
        assertEquals("h1", loaded.single().hostId)
    }

    @Test
    fun serverHumanInputRoundTripsAndDefaultsWhenMissing() {
        val typed = session("a").copy(multibotSessionId = "s1", multibotLastHumanInputMs = 1_700_000_000_123L)
        val decoded = SessionCacheCodec.decode("h1", SessionCacheCodec.encode(listOf(typed, session("b")))).associateBy { it.name }
        assertEquals(1_700_000_000_123L, decoded.getValue("a").multibotLastHumanInputMs)
        assertNull(decoded.getValue("b").multibotLastHumanInputMs)

        val backing = FakeBacking()
        SessionCacheStore(backing).save("h1", listOf(typed))
        assertEquals(1_700_000_000_123L, SessionCacheStore(backing).load("h1").single().multibotLastHumanInputMs)

        val legacy = SessionCacheCodec.decode("h1", """[{"name":"old","multibotSessionId":"s9","multibotAgent":"claude"}]""").single()
        assertNull(legacy.multibotLastHumanInputMs)
    }

    @Test
    fun coldStartRestoresTheRepoFaviconHash() {
        val backing = FakeBacking()
        val hash = "c".repeat(64)
        seeded(backing, session("a").copy(multibotSessionId = "s1", multibotRepoFaviconHash = hash))

        val loaded = SessionCacheStore(backing).load("h1")

        assertEquals(hash, loaded.single().multibotRepoFaviconHash)
        assertEquals(hash, SessionCacheCodec.decode("h1", backing.values.getValue("host::h1")).single().multibotRepoFaviconHash)
    }

    @Test
    fun boardPulseRoundTripsAndDefaultsWhenMissing() {
        val pulse = BoardPulse(
            board = "14063", updatedAtMs = 1_700_000_000_000L, open = 4, todo = 1, doing = 2,
            review = 1, other = 0, done1h = 2, done3h = 6, done12h = 9,
            loopArmed = true, loopName = "MBRU loop", loopEvery = "5m",
        )
        val decoded = SessionCacheCodec.decode(
            "h1",
            SessionCacheCodec.encode(listOf(session("a").copy(multibotSessionId = "s1", multibotBoardPulse = pulse), session("b"))),
        ).associateBy { it.name }
        assertEquals(pulse, decoded.getValue("a").multibotBoardPulse)
        assertNull(decoded.getValue("b").multibotBoardPulse)

        val backing = FakeBacking()
        SessionCacheStore(backing).save("h1", listOf(session("a").copy(multibotSessionId = "s1", multibotBoardPulse = pulse)))
        assertEquals(pulse, SessionCacheStore(backing).load("h1").single().multibotBoardPulse)

        val legacy = SessionCacheCodec.decode("h1", """[{"name":"old","multibotSessionId":"s9","multibotAgent":"claude"}]""").single()
        assertNull(legacy.multibotBoardPulse)
    }

    @Test
    fun proactiveRoundTripsAndDefaultsWhenMissing() {
        val proactive = MultibotProactiveConfig(true, 30, "Watch CI", 1L, 2L)
        val decoded = SessionCacheCodec.decode(
            "h1",
            SessionCacheCodec.encode(listOf(session("a").copy(multibotSessionId = "s1", multibotProactive = proactive), session("b"))),
        ).associateBy { it.name }
        assertEquals(proactive, decoded.getValue("a").multibotProactive)
        assertNull(decoded.getValue("b").multibotProactive)
    }

    @Test
    fun missingHostLoadsEmptyOnceWithoutDecoding() {
        val backing = FakeBacking()
        val counting = Counting()
        val store = SessionCacheStore(backing, counting.decode)

        repeat(3) { assertTrue(store.load("h1").isEmpty()) }

        assertEquals(0, counting.decodes)
        assertEquals(1, backing.reads)
    }

    @Test
    fun equalWriteIsSkipped() {
        val backing = FakeBacking()
        seeded(backing, session("a"))
        val store = SessionCacheStore(backing)
        store.load("h1")

        store.save("h1", listOf(session("a")))
        store.save("h1", listOf(session("a")))

        assertEquals(0, backing.writes)
    }

    @Test
    fun equalWriteBeforeAnyLoadIsSkipped() {
        val backing = FakeBacking()
        seeded(backing, session("a"))

        SessionCacheStore(backing).save("h1", listOf(session("a")))

        assertEquals(0, backing.writes)
    }

    @Test
    fun unchangedWriteSkipsTheEncodingToo() {
        val backing = FakeBacking()
        seeded(backing, session("a"), session("b"))
        val counting = Counting()
        val store = SessionCacheStore(backing, counting.decode, counting.encode)

        repeat(5) { store.save("h1", listOf(session("a"), session("b"))) }

        assertEquals(0, backing.writes)
        assertEquals(1, counting.encodes)
    }

    @Test
    fun changedWriteIsPersistedAndVisibleWithoutDecoding() {
        val backing = FakeBacking()
        seeded(backing, session("a"))
        val counting = Counting()
        val store = SessionCacheStore(backing, counting.decode)
        store.load("h1")

        store.save("h1", listOf(session("a", preview = "newer"), session("b")))
        val loaded = store.load("h1")

        assertEquals(1, backing.writes)
        assertEquals(listOf("a", "b"), loaded.map { it.name })
        assertEquals("newer", loaded.first().preview)
        assertEquals(1, counting.decodes)
        assertEquals(loaded, SessionCacheStore(backing).load("h1"))
    }

    @Test
    fun savedThenLoadedMatchesWhatAColdStartReads() {
        val backing = FakeBacking()
        val store = SessionCacheStore(backing)

        store.save("h1", listOf(session("a"), session("b", preview = "line\nwith \"quotes\"")))

        assertEquals(store.load("h1"), SessionCacheStore(backing).load("h1"))
    }

    @Test
    fun saveThenRepeatedRefreshesWriteOnce() {
        val backing = FakeBacking()
        val store = SessionCacheStore(backing)
        val list = listOf(session("a"))

        repeat(10) {
            store.load("h1")
            store.save("h1", list)
        }

        assertEquals(1, backing.writes)
    }

    @Test
    fun coldStartKeepsMultibotUpdateMillis() {
        val backing = FakeBacking()
        val store = SessionCacheStore(backing)
        val chat = session("a").copy(multibotSessionId = "a", multibotUpdatedAtMs = 1_700_000_000_123L)

        store.save("h1", listOf(chat))

        assertEquals(1_700_000_000_123L, SessionCacheStore(backing).load("h1").single().multibotUpdatedAtMs)
    }

    @Test
    fun removedHostLoadsEmptyAndStaysRemoved() {
        val backing = FakeBacking()
        seeded(backing, session("a"))
        val store = SessionCacheStore(backing)
        store.load("h1")

        store.removeHost("h1")

        assertTrue(store.load("h1").isEmpty())
        assertTrue(SessionCacheStore(backing).load("h1").isEmpty())
    }

    @Test
    fun hostsAreCachedSeparately() {
        val backing = FakeBacking()
        val store = SessionCacheStore(backing)

        store.save("h1", listOf(session("a")))
        store.save("h2", listOf(session("b")))

        assertEquals(listOf("a"), store.load("h1").map { it.name })
        assertEquals(listOf("b"), store.load("h2").map { it.name })
        assertEquals("h2", store.load("h2").single().hostId)
    }

    @Test
    fun concurrentReadsDecodeOnce() {
        val backing = FakeBacking()
        seeded(backing, session("a"))
        val counting = Counting()
        val store = SessionCacheStore(backing, counting.decode)
        val pool = Executors.newFixedThreadPool(8)

        val results = (1..32).map { pool.submit<List<TmuxSession>> { store.load("h1") } }.map { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()

        assertTrue(results.all { it.map { s -> s.name } == listOf("a") })
        assertEquals(1, counting.decodes)
    }
}
