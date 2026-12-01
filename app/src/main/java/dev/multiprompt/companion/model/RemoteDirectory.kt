package dev.multiprompt.companion.model

data class RemoteDirectory(
    val name: String,
    val isRepo: Boolean,
)

data class RemoteListing(
    val root: String,
    val directories: List<RemoteDirectory>,
)

data class RankedDirectory(
    val name: String,
    val isRepo: Boolean,
    val uses: Int,
)

object RemotePaths {

    fun join(parent: String, name: String): String = when {
        name.startsWith("/") -> name
        parent.isBlank() || parent == "/" -> "/$name"
        else -> "${parent.trimEnd('/')}/$name"
    }
}

object DirectoryRanking {

    fun rank(
        directories: List<RemoteDirectory>,
        usage: Map<String, Int>,
        query: String,
        root: String = "",
    ): List<RankedDirectory> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return directories
            .asSequence()
            .filter { dir -> words.all { dir.name.lowercase().contains(it) } }
            .map { dir ->
                val full = RemotePaths.join(root, dir.name)
                RankedDirectory(dir.name, dir.isRepo, usage[full] ?: usage[dir.name] ?: 0)
            }
            .sortedWith(
                compareBy<RankedDirectory> { if (startsWithAWord(it.name, words)) 0 else 1 }
                    .thenByDescending { it.uses }
                    .thenBy { it.name.lowercase() },
            )
            .toList()
    }

    private fun startsWithAWord(name: String, words: List<String>): Boolean {
        val lower = name.substringAfterLast('/').lowercase()
        return words.any { lower.startsWith(it) }
    }
}
