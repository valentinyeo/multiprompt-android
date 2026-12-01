package dev.multiprompt.companion.reader

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoFaviconCacheTest {
    private fun tempDir(): java.io.File =
        java.nio.file.Files.createTempDirectory("repo-favicons").toFile().also { it.deleteOnExit() }

    @Test fun verifiesHashExtensionAndSize() {
        val bytes = "favicon-bytes".toByteArray()
        val hash = RepoFaviconCache.sha256(bytes)
        assertTrue(RepoFaviconCache.isHash(hash))
        assertTrue(RepoFaviconCache.verify(hash, "png", bytes))
        assertTrue(RepoFaviconCache.verify(hash, "svg", bytes))
        assertTrue(RepoFaviconCache.verify(hash, "ico", bytes))
        assertFalse(RepoFaviconCache.verify(hash.uppercase(), "png", bytes))
        assertFalse(RepoFaviconCache.verify(hash.dropLast(1), "png", bytes))
        assertFalse(RepoFaviconCache.verify("a".repeat(64), "png", bytes))
        assertFalse(RepoFaviconCache.verify(hash, "gif", bytes))
        assertFalse(RepoFaviconCache.verify(hash, "", bytes))
        assertFalse(RepoFaviconCache.verify(hash, "png", ByteArray(0)))
        val tooBig = ByteArray(RepoFaviconCache.MAX_BYTES + 1) { 7 }
        assertFalse(RepoFaviconCache.verify(RepoFaviconCache.sha256(tooBig), "png", tooBig))
        val atCap = ByteArray(RepoFaviconCache.MAX_BYTES) { 7 }
        assertTrue(RepoFaviconCache.verify(RepoFaviconCache.sha256(atCap), "png", atCap))
    }

    @Test fun rejectsImportWhenHashOrExtensionIsWrong() {
        val cache = RepoFaviconCache(tempDir())
        val bytes = byteArrayOf(1, 2, 3, 4)
        val hash = RepoFaviconCache.sha256(bytes)
        assertNull(cache.store(hash.uppercase(), "png", bytes))
        assertNull(cache.store(hash, "gif", bytes))
        assertNull(cache.store("a".repeat(64), "png", bytes))
        assertNull(cache.store(hash, "png", ByteArray(RepoFaviconCache.MAX_BYTES + 1)))
        assertNull(cache.path(hash))
        assertNull(cache.path("not-a-hash"))
    }

    @Test fun extractsEmbeddedPngFrameFromIco() {
        val frame = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 9, 9, 9)
        val extracted = RepoFaviconCache.icoPngFrame(icoDirectory(listOf(frame)))
        assertArrayEquals(frame, extracted)
        assertNull(RepoFaviconCache.icoPngFrame(byteArrayOf(0, 0, 1, 0, 1, 0)))
        assertNull(RepoFaviconCache.icoPngFrame(ByteArray(0)))
        assertNull(RepoFaviconCache.icoPngFrame(byteArrayOf(0, 0, 1, 0, 4, 0, 1)))
    }

    @Test fun picksTheLargestPngFrameAndSkipsTruncatedEntries() {
        val small = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1)
        val large = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 2, 2, 2, 2, 2)
        val bmpFrame = byteArrayOf(40, 0, 0, 0, 16, 0, 0, 0)
        val ico = icoDirectory(listOf(small, bmpFrame, large))
        assertArrayEquals(large, RepoFaviconCache.icoPngFrame(ico))
        val truncated = ico.copyOf(ico.size - large.size - 1)
        assertArrayEquals(small, RepoFaviconCache.icoPngFrame(truncated))
    }

    private fun icoDirectory(frames: List<ByteArray>): ByteArray {
        val header = 6 + frames.size * 16
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 1, 0, frames.size.toByte(), 0))
        var offset = header
        frames.forEach { frame ->
            out.write(byteArrayOf(16, 16, 0, 0, 1, 0, 32, 0))
            out.write(le32(frame.size))
            out.write(le32(offset))
            offset += frame.size
        }
        frames.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun le32(value: Int): ByteArray =
        byteArrayOf((value and 0xff).toByte(), ((value shr 8) and 0xff).toByte(), ((value shr 16) and 0xff).toByte(), ((value shr 24) and 0xff).toByte())
}
