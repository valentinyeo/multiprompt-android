package dev.multiprompt.companion.reader

const val SECRET_COMMAND_USAGE = "Use /secret NAME=value, or /secret NAME op://vault/item/field for 1Password."

private const val REDACTED = "<redacted>"
private const val MASK = "••••"
private const val MIN_SECRET_CHARS = 8
private const val MAX_SECRET_NAME_CHARS = 64
private const val MAX_OP_REF_BYTES = 512
private const val UNIQUE_BASE_CHARS = 60
private const val OP_SCHEME = "op://"

data class SecretInput(val name: String, val value: String? = null, val opRef: String? = null) {
    override fun toString(): String = "SecretInput(name=$name, value=${value?.let { REDACTED }}, opRef=$opRef)"
}

data class StagedSecretRef(val name: String, val path: String, val expiresAtMs: Long)

enum class DetectedSecretKind { RawKey, EnvAssignment, OnePasswordRef }

data class DetectedSecret(val name: String, val value: String, val kind: DetectedSecretKind) {
    fun maskedLabel(): String =
        if (kind == DetectedSecretKind.OnePasswordRef) "$name (1Password)" else "$name ${maskSecretValue(value)}"

    fun rawText(): String = if (kind == DetectedSecretKind.EnvAssignment) "$name=$value" else value

    fun toInput(): SecretInput =
        if (kind == DetectedSecretKind.OnePasswordRef) SecretInput(name, opRef = value) else SecretInput(name, value = value)

    override fun toString(): String = "DetectedSecret(name=$name, value=$REDACTED, kind=$kind)"
}

data class SecretPasteScan(val cleanedText: String, val secrets: List<DetectedSecret>)

sealed interface SecretSlashCommand {
    data class Stage(val secret: DetectedSecret) : SecretSlashCommand
    data object Invalid : SecretSlashCommand
}

private class KeyPattern(val prefix: String, val name: String, val minSuffix: Int)

private val KEY_PATTERNS = listOf(
    KeyPattern("sk-ant-", "ANTHROPIC_API_KEY", 20),
    KeyPattern("sk-proj-", "OPENAI_API_KEY", 20),
    KeyPattern("sk-or-", "OPENROUTER_API_KEY", 20),
    KeyPattern("sk-", "OPENAI_API_KEY", 21),
    KeyPattern("github_pat_", "GITHUB_TOKEN", 20),
    KeyPattern("ghp_", "GITHUB_TOKEN", 20),
    KeyPattern("gho_", "GITHUB_TOKEN", 20),
    KeyPattern("ghu_", "GITHUB_TOKEN", 20),
    KeyPattern("ghs_", "GITHUB_TOKEN", 20),
    KeyPattern("xoxb-", "SLACK_TOKEN", 10),
    KeyPattern("xoxp-", "SLACK_TOKEN", 10),
    KeyPattern("xoxa-", "SLACK_TOKEN", 10),
    KeyPattern("xapp-", "SLACK_TOKEN", 10),
    KeyPattern("AIza", "GOOGLE_API_KEY", 30),
    KeyPattern("AKIA", "AWS_ACCESS_KEY_ID", 16),
    KeyPattern("sk_live_", "STRIPE_SECRET_KEY", 16),
    KeyPattern("rk_live_", "STRIPE_RESTRICTED_KEY", 16),
    KeyPattern("whsec_", "STRIPE_WEBHOOK_SECRET", 16),
)

private val BENIGN_NAMES = setOf("NODE_ENV", "PORT", "HOST", "TZ", "LANG", "PWD", "HOME", "PATH", "SHELL", "USER")
private val SECRET_ENDINGS = listOf(
    "TOKEN", "SECRET", "PASSWORD", "PASSWD", "PASSPHRASE", "APIKEY", "CREDENTIAL", "CREDENTIALS",
)
private val SECRET_PARTS = setOf("KEY", "PAT", "PASS", "PWD", "AUTH", "DSN")
private val IDENTIFIER_PARTS = setOf("SHA", "HASH", "DIGEST", "CHECKSUM", "COMMIT", "ID", "UUID", "VERSION", "TAG")
private val PUBLIC_PARTS = setOf("PUBLIC", "PUBLISHABLE")
private val PLACEHOLDER_STARTS = listOf(
    "your_", "your-", "<", "example", "xxx", "changeme", "change_me", "change-me",
)
private val PLACEHOLDER_PARTS = listOf("your_", "your-", "_here", "-here", "...", "***", "•", "xxxxxx")
private val PLACEHOLDER_WORDS = setOf("undefined", "placeholder", "disabled")

private fun isAsciiDigit(c: Char) = c in '0'..'9'
private fun isAsciiLower(c: Char) = c in 'a'..'z'
private fun isAsciiUpper(c: Char) = c in 'A'..'Z'
private fun isAsciiAlphanumeric(c: Char) = isAsciiDigit(c) || isAsciiLower(c) || isAsciiUpper(c)
private fun isWordChar(c: Char) = isAsciiAlphanumeric(c) || c == '_' || c == '-'
private fun isAsciiBlank(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'
private fun asciiUpper(text: String): String =
    buildString(text.length) { text.forEach { append(if (isAsciiLower(it)) it - 32 else it) } }
private fun asciiLower(text: String): String =
    buildString(text.length) { text.forEach { append(if (isAsciiUpper(it)) it + 32 else it) } }

fun isValidSecretName(name: String): Boolean = name.length in 1..MAX_SECRET_NAME_CHARS && name.all(::isWordChar)

fun isValidOpRef(reference: String): Boolean {
    if (!reference.startsWith(OP_SCHEME) || reference.length > MAX_OP_REF_BYTES) return false
    val parts = reference.substring(OP_SCHEME.length).split('/')
    return parts.size in 3..4 && parts.all { part -> part.isNotEmpty() && part.all { isWordChar(it) || it == '.' } }
}

fun maskSecretValue(value: String): String {
    val count = value.codePointCount(0, value.length)
    if (count < MIN_SECRET_CHARS) return MASK
    return MASK + value.substring(value.offsetByCodePoints(value.length, -4))
}

fun stagedSecretPromptLine(reference: StagedSecretRef): String =
    "[Secret ${reference.name} stored privately at ${reference.path} (expires in 24h) — read from that file instead of printing it]"

fun parseSecretSlashCommand(text: String): SecretSlashCommand? {
    val trimmed = text.trim()
    if (!trimmed.startsWith("/secret")) return null
    val args = trimmed.removePrefix("/secret")
    val next = args.firstOrNull()
    if (next != null && (next.isLetterOrDigit() || next in "_-/:")) return null
    return parseSecretArgs(args.trim())?.let { SecretSlashCommand.Stage(it) } ?: SecretSlashCommand.Invalid
}

fun storableComposerDraft(text: String): String? {
    if (parseSecretSlashCommand(text) != null) return null
    val lines = text.split('\n')
    val safe = lines.filter { parseSecretSlashCommand(it) == null }
    return (if (safe.size == lines.size) text else safe.joinToString("\n")).takeIf { it.isNotBlank() }
}

private fun parseSecretArgs(raw: String): DetectedSecret? {
    if (isValidOpRef(raw)) return DetectedSecret(opRefName(raw), raw, DetectedSecretKind.OnePasswordRef)
    val args = if (raw.startsWith("export ")) raw.removePrefix("export ").trimStart() else raw
    val equals = args.indexOf('=')
    val assigned = if (equals >= 0) args.substring(0, equals).trimEnd() else ""
    if (equals >= 0 && isValidSecretName(assigned)) {
        val given = args.substring(equals + 1).trim()
        val spansLines = given.startsWith('"') || given.startsWith('\'') || given.startsWith("-----")
        if ('\n' in given && !spansLines) return null
        val value = unquote(given)
        return when {
            isValidOpRef(value) -> DetectedSecret(assigned, value, DetectedSecretKind.OnePasswordRef)
            value.isBlank() || value.startsWith(OP_SCHEME) -> null
            else -> DetectedSecret(assigned, value, DetectedSecretKind.EnvAssignment)
        }
    }
    val gap = args.indexOfFirst(Char::isWhitespace)
    if (gap < 0) return null
    val name = args.substring(0, gap)
    val reference = args.substring(gap + 1).trim()
    if (!isValidSecretName(name) || !isValidOpRef(reference)) return null
    return DetectedSecret(name, reference, DetectedSecretKind.OnePasswordRef)
}

fun detectPastedSecrets(text: String): SecretPasteScan {
    val secrets = mutableListOf<DetectedSecret>()
    val lines = mutableListOf<String>()
    for (line in text.split('\n')) {
        val hits = scanLine(line)
        if (hits.isEmpty()) {
            lines += line
            continue
        }
        val replaced = StringBuilder()
        val remainder = StringBuilder()
        var last = 0
        for (hit in hits) {
            val name = addUnique(secrets, hit.secret)
            replaced.append(line, last, hit.start).append(name)
            remainder.append(line, last, hit.start)
            last = hit.end
        }
        replaced.append(line, last, line.length)
        remainder.append(line, last, line.length)
        if (remainder.toString().trim().removePrefix("export").any(Char::isLetterOrDigit)) lines += replaced.toString()
    }
    if (secrets.isEmpty()) return SecretPasteScan(text, emptyList())
    val joined = lines.joinToString("\n")
    return SecretPasteScan(if (joined.isBlank()) "" else joined, secrets)
}

private class Hit(val start: Int, val end: Int, val secret: DetectedSecret)

private fun scanLine(line: String): List<Hit> {
    val hits = mutableListOf<Hit>()
    var at = 0
    while (at < line.length) {
        val previous = if (at == 0) null else line[at - 1]
        if (previous != null && isWordChar(previous)) {
            at++
            continue
        }
        if (previous == null || isAsciiBlank(previous) || previous in "\"'`(") {
            val assignment = assignmentAt(line, at)
            if (assignment != null) {
                val verdict = classify(assignment)
                if (verdict is Verdict.Secret) {
                    hits += Hit(at, assignment.end, DetectedSecret(assignment.name, assignment.value, verdict.kind))
                }
                if (verdict != Verdict.Unknown) {
                    at = assignment.end
                    continue
                }
            }
        }
        val known = if (startsLikeSecret(line, at)) knownSecret(line.substring(at)) else null
        if (known != null) {
            val end = at + known.length
            hits += Hit(at, end, DetectedSecret(known.name, line.substring(at, end), known.kind))
            at = end
            continue
        }
        at++
    }
    return hits
}

private class Assignment(val name: String, val value: String, val end: Int, val wholeLine: Boolean)

private fun assignmentAt(line: String, at: Int): Assignment? {
    var nameEnd = at
    while (nameEnd < line.length && (isAsciiAlphanumeric(line[nameEnd]) || line[nameEnd] == '_')) nameEnd++
    val name = line.substring(at, nameEnd)
    if (!isValidSecretName(name) || isAsciiDigit(name[0])) return null
    if (nameEnd >= line.length || line[nameEnd] != '=') return null
    val valueStart = nameEnd + 1
    val quote = line.getOrNull(valueStart)?.takeIf { it == '"' || it == '\'' }
    val closing = if (quote == null) -1 else line.indexOf(quote, valueStart + 1)
    val value: String
    val end: Int
    if (closing >= 0) {
        value = line.substring(valueStart + 1, closing)
        end = closing + 1
    } else {
        var wordEnd = valueStart
        while (wordEnd < line.length && !line[wordEnd].isWhitespace()) wordEnd++
        val word = line.substring(valueStart, wordEnd).trimEnd('"', '\'', '`', ',', ';')
        value = if ('(' in word) word else word.trimEnd(')')
        end = valueStart + value.length
    }
    val before = line.substring(0, at).trim()
    val wholeLine = (before.isEmpty() || before == "export") && line.substring(end).isBlank()
    return Assignment(name, value, end, wholeLine)
}

private sealed interface Verdict {
    data class Secret(val kind: DetectedSecretKind) : Verdict
    data object Benign : Verdict
    data object Unknown : Verdict
}

private fun classify(assignment: Assignment): Verdict {
    val name = assignment.name
    val value = assignment.value
    val secret = Verdict.Secret(DetectedSecretKind.EnvAssignment)
    val parts = name.split('_').map(::asciiUpper)
    if (isPublicName(name, parts) || isPlaceholder(value)) return Verdict.Benign
    val known = knownSecret(value)
    if (known != null && known.length == value.length) {
        return if (known.kind == DetectedSecretKind.OnePasswordRef) Verdict.Secret(known.kind) else secret
    }
    if (hasUrlPassword(value)) return secret
    if (isCodeOrPath(value)) return Verdict.Unknown
    val random = looksRandom(value)
    val envStyle = name.none(::isAsciiLower)
    val named = parts.any { part -> SECRET_ENDINGS.any { part.endsWith(it) } } ||
        (parts.size > 1 && parts.any { it in SECRET_PARTS })
    if (named && (envStyle || assignment.wholeLine || random)) return secret
    if (envStyle && random && parts.none { it in IDENTIFIER_PARTS }) return secret
    return Verdict.Unknown
}

private fun isPublicName(name: String, parts: List<String>): Boolean =
    name.startsWith("VITE_") || name in BENIGN_NAMES || parts.any { it in PUBLIC_PARTS }

private fun isPlaceholder(value: String): Boolean {
    if (value.codePointCount(0, value.length) < MIN_SECRET_CHARS) return true
    val lower = asciiLower(value)
    return value.all { isAsciiDigit(it) || it == '.' } ||
        value.all { it == value[0] } ||
        PLACEHOLDER_STARTS.any { lower.startsWith(it) } ||
        PLACEHOLDER_PARTS.any { it in lower } ||
        lower.endsWith("example") ||
        lower in PLACEHOLDER_WORDS
}

private fun hasUrlPassword(value: String): Boolean {
    val scheme = value.indexOf("://")
    if (scheme < 0) return false
    val authority = value.substring(scheme + 3).takeWhile { it != '/' && it != '?' && it != '#' }
    val host = authority.lastIndexOf('@')
    if (host < 0) return false
    val user = authority.substring(0, host)
    val colon = user.indexOf(':')
    if (colon < 0) return false
    val password = user.substring(colon + 1)
    return password.isNotEmpty() && password[0] !in "\$<{"
}

private fun isCodeOrPath(value: String): Boolean =
    value.firstOrNull()?.let { it in "\$<{%(~" } == true ||
        value.startsWith("./") ||
        value.startsWith("../") ||
        (value.startsWith('/') && longestRun(value) < 16) ||
        "://" in value ||
        ":\\" in value ||
        "process.env" in value ||
        "os.environ" in value ||
        "import.meta" in value ||
        ('(' in value && value.endsWith(')'))

private fun looksRandom(value: String): Boolean =
    value.length >= 20 &&
        value.all { isWordChar(it) || it == '+' || it == '=' } &&
        value.any(::isAsciiDigit) &&
        value.any(::isAsciiLower) &&
        value.any(::isAsciiUpper) &&
        longestRun(value) >= 16

private fun longestRun(value: String): Int {
    var longest = 0
    var run = 0
    for (c in value) {
        run = if (isAsciiAlphanumeric(c)) run + 1 else 0
        if (run > longest) longest = run
    }
    return longest
}

private fun startsLikeSecret(line: String, at: Int): Boolean =
    line.startsWith(OP_SCHEME, at) || line.startsWith("eyJ", at) || KEY_PATTERNS.any { line.startsWith(it.prefix, at) }

private class KnownSecret(val length: Int, val name: String, val kind: DetectedSecretKind)

private fun knownSecret(text: String): KnownSecret? {
    if (text.startsWith(OP_SCHEME)) {
        val reference = text.takeWhile { isWordChar(it) || it in ":/." }.trimEnd('.')
        if (!isValidOpRef(reference)) return null
        return KnownSecret(reference.length, opRefName(reference), DetectedSecretKind.OnePasswordRef)
    }
    jwtLength(text)?.let { return KnownSecret(it, "JWT_TOKEN", DetectedSecretKind.RawKey) }
    val pattern = KEY_PATTERNS.firstOrNull { text.startsWith(it.prefix) } ?: return null
    val token = text.takeWhile(::isWordChar)
    val suffix = token.substring(pattern.prefix.length)
    val hasLower = suffix.any(::isAsciiLower)
    val keyLike = suffix.any(::isAsciiDigit) || (pattern.prefix != "sk-" && suffix.any(::isAsciiUpper) && hasLower)
    val valid = suffix.length >= pattern.minSuffix &&
        keyLike &&
        !isPlaceholder(suffix) &&
        (pattern.prefix != "AKIA" || (suffix.length == 16 && !hasLower))
    return if (valid) KnownSecret(token.length, pattern.name, DetectedSecretKind.RawKey) else null
}

private fun jwtLength(text: String): Int? {
    if (!text.startsWith("eyJ")) return null
    var length = 0
    repeat(3) { index ->
        if (index > 0) {
            if (text.getOrNull(length) != '.') return null
            length++
        }
        val start = length
        while (length < text.length && isWordChar(text[length])) length++
        if (length - start < 10) return null
    }
    return length
}

private fun opRefName(reference: String): String =
    asciiUpper(reference.split('/').takeLast(2).joinToString("_"))
        .map { if (isAsciiAlphanumeric(it)) it else '_' }
        .take(MAX_SECRET_NAME_CHARS)
        .joinToString("")

private fun addUnique(secrets: MutableList<DetectedSecret>, found: DetectedSecret): String {
    val base = found.name.take(UNIQUE_BASE_CHARS)
    var name = found.name
    var number = 1
    while (true) {
        val existing = secrets.firstOrNull { it.name == name } ?: break
        if (existing.value == found.value) return name
        number++
        name = "${base}_$number"
    }
    secrets += found.copy(name = name)
    return name
}

private fun unquote(value: String): String {
    for (quote in charArrayOf('"', '\'')) {
        if (value.length >= 2 && value.first() == quote && value.last() == quote) return value.substring(1, value.length - 1)
    }
    return value
}
