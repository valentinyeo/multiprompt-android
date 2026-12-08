package dev.multiprompt.companion.dictation

import android.Manifest
import android.app.Application
import dev.multiprompt.companion.security.SecretStorage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CohereDictationTest {
    private val cohereKey = "cohere-test-key-aaaa-bbbb-cccc"

    @Test
    fun theProviderChoiceSurvivesARestart() {
        val fixture = Fixture()
        fixture.dictation.use { dictation ->
            assertEquals(VoiceProvider.DEEPGRAM, dictation.state.value.provider)
            dictation.setProvider(VoiceProvider.COHERE)
            assertEquals(VoiceProvider.COHERE, dictation.state.value.provider)
        }
        fixture.engine().use { restarted ->
            assertEquals(VoiceProvider.COHERE, restarted.state.value.provider)
            restarted.setProvider(VoiceProvider.DEEPGRAM)
        }
        fixture.engine().use { again -> assertEquals(VoiceProvider.DEEPGRAM, again.state.value.provider) }
    }

    @Test
    fun switchingEnginesKeepsBothKeys() {
        val fixture = Fixture()
        fixture.dictation.use { dictation ->
            assertTrue(dictation.saveApiKey("f".repeat(40)))
            assertTrue(dictation.saveCohereApiKey(cohereKey))
            assertEquals(cohereKey, fixture.secret(COHERE_SECRET))
            assertEquals("f".repeat(40), fixture.secret(DEEPGRAM_SECRET))
            assertTrue(dictation.state.value.deepgramConfigured)
            assertTrue(dictation.state.value.cohereConfigured)
            assertTrue(dictation.state.value.configured)

            dictation.setProvider(VoiceProvider.COHERE)
            assertTrue(dictation.state.value.configured)

            dictation.removeCohereApiKey()
            assertFalse(dictation.state.value.cohereConfigured)
            assertFalse(dictation.state.value.configured)
            assertTrue(dictation.state.value.deepgramConfigured)
            assertNotNull(fixture.secret(DEEPGRAM_SECRET))

            dictation.setProvider(VoiceProvider.DEEPGRAM)
            assertTrue(dictation.state.value.configured)
        }
    }

    @Test
    fun anUnconfiguredCohereEngineAsksForItsOwnKey() {
        val fixture = Fixture()
        fixture.dictation.use { dictation ->
            dictation.saveApiKey("f".repeat(40))
            dictation.setProvider(VoiceProvider.COHERE)
            assertFalse(dictation.state.value.configured)
            dictation.start("test-session")
            assertEquals(DictationStatus.IDLE, dictation.state.value.status)
            assertEquals("Add a Cohere API key in Settings -> Voice", dictation.state.value.error)
            assertEquals(0, fixture.mic.starts)
        }
    }

    @Test
    fun cohereListeningDrivesTheLevelAndReleasesTheMicrophone() {
        val fixture = Fixture()
        val uploads = mutableListOf<ByteArray>()
        fixture.engine { _, pcm ->
            synchronized(uploads) { uploads += pcm }
            Result.success("hello from cohere")
        }.use { engine ->
            engine.saveCohereApiKey("  \"$cohereKey\"  ")
            engine.setProvider(VoiceProvider.COHERE)
            engine.start("test-session")
            assertEquals(DictationStatus.LISTENING, engine.state.value.status)
            assertEquals(1, fixture.mic.starts)
            fixture.mic.feed(1, voiced = true)
            assertTrue(engine.level.value > 0.3f)
            fixture.mic.feed(1, voiced = false)
            engine.stop()
            assertEquals(1, fixture.mic.stops)
            assertEquals(1, fixture.mic.releases)
            assertEquals(0f, engine.level.value, 0f)
            awaitStatus(engine, DictationStatus.IDLE)
            assertEquals("hello from cohere", engine.state.value.transcript)
            assertNull(engine.state.value.error)
            assertEquals(6_400, uploads.single().size)
            assertEquals(0.2, fixture.usage.entries().values.single(), 0.01)
        }
    }

    @Test
    fun theWholeRecordingGoesUpOnceWithTheStoredKey() {
        val fixture = Fixture()
        val seen = mutableListOf<Pair<String, Int>>()
        fixture.engine { key, pcm ->
            synchronized(seen) { seen += key to pcm.size }
            Result.success("text")
        }.use { engine ->
            engine.saveCohereApiKey(cohereKey)
            engine.setProvider(VoiceProvider.COHERE)
            engine.start("test-session")
            assertEquals(DictationStatus.LISTENING, engine.state.value.status)
            fixture.mic.feed(3, voiced = true)
            engine.stop()
            awaitStatus(engine, DictationStatus.IDLE)
            assertEquals(listOf(cohereKey to 9_600), seen)
        }
    }

    @Test
    fun aFailedUploadSurfacesItsError() {
        val fixture = Fixture()
        fixture.engine { _, _ ->
            Result.failure(IllegalStateException("Cohere is rate limited. Try again shortly or switch back to Deepgram."))
        }.use { engine ->
            engine.saveCohereApiKey(cohereKey)
            engine.setProvider(VoiceProvider.COHERE)
            engine.start("test-session")
            fixture.mic.feed(2, voiced = true)
            engine.stop()
            awaitStatus(engine, DictationStatus.FAILED)
            assertEquals(
                "Cohere is rate limited. Try again shortly or switch back to Deepgram.",
                engine.state.value.error,
            )
            assertEquals(1, fixture.mic.releases)
        }
    }

    @Test
    fun aSilentCohereRecordingSkipsTheUpload() {
        val calls = mutableListOf<Int>()
        val fixture = Fixture()
        fixture.engine { _, _ -> synchronized(calls) { calls += 1 }; Result.success("never") }.use { engine ->
            engine.saveCohereApiKey(cohereKey)
            engine.setProvider(VoiceProvider.COHERE)
            engine.start("test-session")
            engine.stop()
            assertEquals(DictationStatus.IDLE, engine.state.value.status)
            assertEquals("", engine.state.value.transcript)
        }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun discardDropsAnUploadStillInFlight() {
        val fixture = Fixture()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        fixture.engine { _, _ ->
            started.countDown()
            release.await(10, TimeUnit.SECONDS)
            Result.success("late transcript")
        }.use { engine ->
            engine.saveCohereApiKey(cohereKey)
            engine.setProvider(VoiceProvider.COHERE)
            engine.start("test-session")
            fixture.mic.feed(2, voiced = true)
            engine.stop()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            engine.discard()
            assertEquals(DictationStatus.IDLE, engine.state.value.status)
            release.countDown()
            Thread.sleep(300)
            assertEquals("", engine.state.value.transcript)
            assertEquals(DictationStatus.IDLE, engine.state.value.status)
        }
    }

    @Test
    fun theAccountKeyFillsAnEmptyCohereSlotOnly() {
        val fixture = Fixture()
        fixture.dictation.use { dictation ->
            val account = "cohere-account-key-from-account"
            assertFalse(dictation.adoptCohereAccountKey("Bearer $account"))
            assertNull(fixture.secret(COHERE_SECRET))
            assertTrue(dictation.adoptCohereAccountKey(account))
            assertEquals(account, fixture.secret(COHERE_SECRET))
            assertTrue(dictation.state.value.cohereConfigured)
            assertTrue(dictation.saveCohereApiKey(cohereKey))
            assertFalse(dictation.adoptCohereAccountKey(account))
            assertEquals(cohereKey, fixture.secret(COHERE_SECRET))
        }
    }

    @Test
    fun theCohereKeyIsNeverCutDownToAHexKey() {
        val fixture = Fixture()
        val hex = "A1B2C3D4E5F6A7B8C9D0A1B2C3D4E5F6A7B8C9D0"
        fixture.dictation.use { dictation ->
            assertFalse(dictation.saveCohereApiKey("Bearer $cohereKey"))
            assertTrue(dictation.saveCohereApiKey(hex))
            assertEquals(hex, fixture.secret(COHERE_SECRET))
            assertEquals(40, fixture.secret(COHERE_SECRET)?.length)
            assertTrue(dictation.saveCohereApiKey(cohereKey))
            assertEquals(cohereKey, fixture.secret(COHERE_SECRET))
        }
    }

    @Test
    fun switchingEnginesMidRecordingDropsTheRecording() {
        val fixture = Fixture()
        fixture.dictation.use { dictation ->
            dictation.saveApiKey("f".repeat(40))
            dictation.start("test-session")
            assertEquals(DictationStatus.LISTENING, dictation.state.value.status)
            dictation.setProvider(VoiceProvider.COHERE)
            assertEquals(DictationStatus.IDLE, dictation.state.value.status)
            assertEquals(1, fixture.mic.stops)
            assertEquals(1, fixture.mic.releases)
            assertEquals("", dictation.state.value.transcript)
        }
    }

    private fun awaitStatus(dictation: DeepgramDictation, status: DictationStatus) {
        val deadline = System.currentTimeMillis() + 5_000
        while (dictation.state.value.status != status && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(status, dictation.state.value.status)
    }

    private class Fixture {
        val mic = FakeMic()
        val application = RuntimeEnvironment.getApplication()
        val usage = PreferencesDictationUsageStore(application)
        private val secrets = mutableMapOf<String, ByteArray>()
        private val storage = object : SecretStorage {
            override fun get(id: String): ByteArray? = secrets[id]
            override fun put(id: String, value: ByteArray) { secrets[id] = value }
            override fun remove(id: String?) { secrets.remove(id) }
        }

        init {
            shadowOf(application).grantPermissions(Manifest.permission.RECORD_AUDIO)
            application.getSharedPreferences("dictation_usage", 0).edit().clear().commit()
            application.getSharedPreferences("dictation_prefs", 0).edit().clear().commit()
        }

        val dictation: DeepgramDictation get() = engine()

        fun engine(transcriber: (suspend (String, ByteArray) -> Result<String>)? = null): DeepgramDictation =
            DeepgramDictation(
                application,
                storage,
                micFactory = { mic },
                usageLog = DictationUsageLog(usage),
                cohereTranscriber = transcriber,
            )

        fun secret(id: String): String? = secrets[id]?.toString(Charsets.UTF_8)
    }

    private class FakeMic : MicSource {
        private val input = LinkedBlockingQueue<() -> ByteArray?>()
        private val endOfInput = byteArrayOf()
        var starts = 0
        var stops = 0
        var releases = 0

        override fun start(): Boolean { starts++; return true }

        override fun read(buffer: ByteArray): Int {
            while (true) {
                val bytes = input.take().invoke()
                if (bytes == null) return 0
                if (bytes === endOfInput) return -1
                if (bytes.isEmpty()) return 0
                bytes.copyInto(buffer)
                return bytes.size
            }
        }

        override fun stop() {
            stops++
            input.offer { endOfInput }
        }

        override fun release() { releases++ }

        fun feed(chunks: Int, voiced: Boolean) {
            val bytes = ByteArray(3_200)
            if (voiced) {
                for (index in 640 until bytes.size step 2) {
                    bytes[index] = 0xD0.toByte()
                    bytes[index + 1] = 0x07
                }
            }
            repeat(chunks) { input.put { bytes } }
            val drained = CountDownLatch(1)
            input.put { drained.countDown(); null }
            assertTrue("Recorder drained input", drained.await(5, TimeUnit.SECONDS))
        }
    }

    private companion object {
        const val DEEPGRAM_SECRET = "deepgram_api_key"
        const val COHERE_SECRET = "cohere_api_key"
    }
}
