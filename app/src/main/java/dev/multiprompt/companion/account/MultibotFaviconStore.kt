package dev.multiprompt.companion.account

import java.io.File
import java.security.MessageDigest

class MultibotFaviconStore(private val dir: File) {

    fun file(hash: String): File? = if (!isFaviconHash(hash)) null
    else File(dir, "$hash.png").takeIf { it.isFile && it.length() in 1..MULTIBOT_SYNC_MAX_FAVICON_BYTES.toLong() }

    fun store(hash: String, bytes: ByteArray): Boolean {
        if (!verify(hash, bytes)) return false
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val target = File(dir, "$hash.png")
        if (target.isFile && target.length() == bytes.size.toLong()) return true
        val partial = File(dir, "$hash.png.part")
        return runCatching {
            partial.writeBytes(bytes)
            if (partial.renameTo(target)) return true
            target.delete()
            partial.renameTo(target)
        }.getOrDefault(false)
    }

    fun path(hash: String): String? = file(hash)?.absolutePath

    companion object {
        private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

        fun verify(hash: String, bytes: ByteArray): Boolean {
            if (!isFaviconHash(hash)) return false
            if (bytes.size < SIGNATURE.size + 1 || bytes.size > MULTIBOT_SYNC_MAX_FAVICON_BYTES) return false
            if (!bytes.copyOfRange(0, SIGNATURE.size).contentEquals(SIGNATURE)) return false
            return MessageDigest.isEqual(sha256(bytes).toByteArray(Charsets.US_ASCII), hash.toByteArray(Charsets.US_ASCII))
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
