package dev.multiprompt.companion.model

object ProjectDirs {
    fun folderName(path: String): String =
        if (isWindows(path)) path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
        else path.trimEnd('/').substringAfterLast('/').ifBlank { path.trimEnd('/') }

    private fun isWindows(path: String): Boolean = path.length > 2 && path[0].isLetter() && path[1] == ':'

    fun parentOf(path: String): String {
        val trimmed = path.trimEnd('/')
        if (trimmed.isBlank() || trimmed == "/") return "/"
        return trimmed.substringBeforeLast('/', "").ifBlank { "/" }
    }

    fun listing(paths: List<String>): RemoteListing {
        val cleaned = paths
            .map { it.trim() }
            .filter { it.isNotBlank() && it.startsWith("/") }
            .distinct()
        val root = when {
            cleaned.size == 1 -> parentOf(cleaned.single())
            else -> commonRoot(cleaned)
        }
        val leaves = cleaned.filterNot { it.trimEnd('/') == root }.map { path ->
            val parent = parentOf(path)
            RemoteDirectory(
                name = if (parent == root) folderName(path) else path.removePrefix(root.trimEnd('/') + "/"),
                isRepo = true,
            )
        }
        return RemoteListing(root = root, directories = leaves.sortedBy { it.name.lowercase() })
    }

    fun browse(paths: List<String>, path: String): RemoteListing {
        val root = path.trimEnd('/').ifBlank { "/" }
        val prefix = if (root == "/") "/" else "$root/"
        val cleaned = paths.map { it.trim() }.filter { it.startsWith("/") }.distinct()
        val direct = cleaned.filter { parentOf(it) == root }.map(::folderName).filter { it.isNotBlank() }.toSet()
        val nested = cleaned.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .filter { it.isNotBlank() }
        val directories = (direct + nested).distinct()
            .sortedBy { it.lowercase() }
            .map { RemoteDirectory(name = it, isRepo = it in direct) }
        return RemoteListing(root = root, directories = directories)
    }

    private fun commonRoot(paths: List<String>): String {
        if (paths.isEmpty()) return "/"
        val split = paths.map { it.trimEnd('/').split('/').filter(String::isNotEmpty) }
        val shortest = split.minOf { it.size }
        var shared = 0
        while (shared < shortest && split.all { it[shared] == split.first()[shared] }) shared++
        if (shared == 0) return "/"
        return split.first().take(shared).joinToString("/", prefix = "/")
    }
}
