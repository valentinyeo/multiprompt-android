package dev.multiprompt.companion.account

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

class MultibotSyncStore(private val dir: File) {

    fun hasJournal(account: String): Boolean = fileFor(account).isFile

    fun load(account: String): SyncSnapshot? {
        val file = fileFor(account)
        if (!file.isFile) return null
        return runCatching { SyncSnapshot.parse(file.readBytes()) }.getOrNull()
    }

    fun save(account: String, snapshot: SyncSnapshot) {
        val body = snapshot.encoded()
        if (body.size > MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES) throw SyncContractException("Snapshot is larger than 4 MiB")
        writer.submit<Unit> {
            if (!dir.isDirectory && !dir.mkdirs()) return@submit
            val target = fileFor(account)
            val partial = File(dir, "${target.name}.part")
            partial.writeBytes(body)
            if (!partial.renameTo(target)) {
                target.delete()
                partial.renameTo(target)
            }
        }.get()
    }

    fun clear(account: String) {
        runCatching { fileFor(account).delete() }
    }

    private fun fileFor(account: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(account.toByteArray(Charsets.UTF_8))
        return File(dir, digest.joinToString("") { "%02x".format(it) } + ".json")
    }

    private companion object {
        val writer = Executors.newSingleThreadExecutor { task ->
            Thread(task, "multibot-sync-writes").apply { isDaemon = true }
        }
    }
}
