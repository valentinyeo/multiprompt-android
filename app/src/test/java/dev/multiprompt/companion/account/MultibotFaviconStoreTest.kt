package dev.multiprompt.companion.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MultibotFaviconStoreTest {

    private fun png(payload: String = "icon"): ByteArray =
        byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10) + payload.toByteArray(Charsets.US_ASCII)

    private fun tempDir(): File = Files.createTempDirectory("multibot-favicons").toFile()

    @Test
    fun verifiesSignatureSizeAndHash() {
        val bytes = png()
        val hash = MultibotFaviconStore.sha256(bytes)
        assertEquals(64, hash.length)
        assertTrue(MultibotFaviconStore.verify(hash, bytes))
        assertFalse(MultibotFaviconStore.verify(hash.uppercase(), bytes))
        assertFalse(MultibotFaviconStore.verify("a".repeat(64), bytes))
        assertFalse(MultibotFaviconStore.verify(hash, ByteArray(0)))
        assertFalse(MultibotFaviconStore.verify(hash, "not a png".toByteArray()))
        val tooBig = png("x".repeat(MULTIBOT_SYNC_MAX_FAVICON_BYTES))
        assertFalse(MultibotFaviconStore.verify(MultibotFaviconStore.sha256(tooBig), tooBig))
    }

    @Test
    fun cachesVerifiedBytesOnDiskAndReusesThem() {
        val dir = tempDir()
        val store = MultibotFaviconStore(dir)
        val bytes = png()
        val hash = MultibotFaviconStore.sha256(bytes)
        assertNull(store.file(hash))
        assertTrue(store.store(hash, bytes))
        val file = store.file(hash)
        assertNotNull(file)
        assertTrue(file!!.readBytes().contentEquals(bytes))
        assertEquals(file.absolutePath, store.path(hash))
        assertFalse(File(dir, "$hash.png.part").exists())
        assertTrue(store.store(hash, bytes))
    }

    @Test
    fun refusesBytesThatDoNotMatchTheirName() {
        val dir = tempDir()
        val store = MultibotFaviconStore(dir)
        val bytes = png()
        assertFalse(store.store("a".repeat(64), bytes))
        assertNull(store.file("a".repeat(64)))
        assertNull(store.file("../escape"))
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun pathIsNullForUnsafeHashes() {
        val store = MultibotFaviconStore(tempDir())
        assertNull(store.path(".."))
        assertNull(store.path("A".repeat(64)))
    }
}
