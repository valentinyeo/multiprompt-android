package dev.multiprompt.companion.security

import dev.multiprompt.companion.ssh.TmuxCommands
import dev.multiprompt.companion.update.UpdateApkVerification
import dev.multiprompt.companion.update.UpdateRelease
import kotlinx.coroutines.runBlocking
import org.connectbot.sshlib.HostKeyVerifier
import org.connectbot.sshlib.KeyFingerprint
import org.connectbot.sshlib.PublicKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private val PACKAGE_NAME = "dev.multiprompt.companion"
private val CHECKSUM = "ab".repeat(32)
private val CERTIFICATE = "f".repeat(64)

class SecurityInvariantsTest {
    private val checksum = CHECKSUM
    private val certificate = CERTIFICATE

    private fun rejection(message: String, block: () -> Unit) {
        try {
            block()
            fail("Expected rejection: $message")
        } catch (error: IllegalArgumentException) {
            assertEquals(message, error.message)
        }
    }

    private fun validateMetadata(
        archivePackage: String? = PACKAGE_NAME,
        manifestVersion: Long = 1002,
        installedVersion: Long = 1001,
        archiveVersion: Long = 1002,
        installedSigners: Set<String> = setOf(CERTIFICATE),
        archiveSigners: Set<String> = setOf(CERTIFICATE),
    ) = UpdateApkVerification.validateMetadata(
        expectedPackage = PACKAGE_NAME,
        archivePackage = archivePackage,
        manifestVersion = manifestVersion,
        installedVersion = installedVersion,
        archiveVersion = archiveVersion,
        installedSigners = installedSigners,
        archiveSigners = archiveSigners,
    )

    private fun manifest(
        url: String = "https://example.com/app.apk",
        sha256: String = CHECKSUM,
        sizeBytes: Long = 42,
        versionCode: Long = 1002,
    ) = """{"schemaVersion":1,"versionCode":$versionCode,"versionName":"0.1.2","apkUrl":"$url","sha256":"$sha256","sizeBytes":$sizeBytes}"""

    private fun hostKeyVerifier(type: String?, fingerprint: String?, keys: List<String>): HostKeyVerifier {
        val verifier = Class.forName("dev.multiprompt.companion.ssh.SshRepository\$PinningHostKeyVerifier")
        return verifier.getDeclaredConstructor(String::class.java, String::class.java, List::class.java)
            .apply { isAccessible = true }
            .newInstance(type, fingerprint, keys) as HostKeyVerifier
    }

    @Test
    fun matchingChecksumPackageVersionAndSignersAreAccepted() {
        UpdateApkVerification.validateSha256(checksum, checksum)
        validateMetadata()
    }

    @Test
    fun badChecksumIsRejected() {
        for (actual in listOf(checksum.uppercase(), "", checksum.dropLast(1), checksum + "00")) {
            rejection("The APK checksum does not match the release manifest") {
                UpdateApkVerification.validateSha256(actual, checksum)
            }
        }
    }

    @Test
    fun wrongPackageIsRejected() {
        for (archivePackage in listOf("dev.multiprompt.other", null, "")) {
            rejection("The APK belongs to a different app") { validateMetadata(archivePackage = archivePackage) }
        }
    }

    @Test
    fun manifestVersionMismatchIsRejected() {
        rejection("The APK version does not match the manifest") {
            validateMetadata(manifestVersion = 1003, archiveVersion = 1002)
        }
    }

    @Test
    fun downgradeToTheInstalledVersionIsRejected() {
        rejection("The APK is not newer than this app") {
            validateMetadata(installedVersion = 1002, archiveVersion = 1002, manifestVersion = 1002)
        }
    }

    @Test
    fun downgradeBelowTheInstalledVersionIsRejected() {
        rejection("The APK is not newer than this app") {
            validateMetadata(installedVersion = 1003, archiveVersion = 1002, manifestVersion = 1002)
        }
    }

    @Test
    fun emptyInstalledSignersAreRejected() {
        rejection("The APK signing certificate does not match the installed app") {
            validateMetadata(installedSigners = emptySet())
        }
    }

    @Test
    fun mismatchedSigningCertificateIsRejected() {
        for (archiveSigners in listOf(emptySet(), setOf("0".repeat(64)), setOf(certificate, "0".repeat(64)))) {
            rejection("The APK signing certificate does not match the installed app") {
                validateMetadata(archiveSigners = archiveSigners)
            }
        }
    }

    @Test
    fun updateManifestRejectsInsecureTransport() {
        for (url in listOf("http://example.com/app.apk", "ftp://example.com/app.apk", "example.com/app.apk")) {
            rejection("Updates must use HTTPS") { UpdateRelease.parse(manifest(url = url)) }
        }
    }

    @Test
    fun updateManifestRejectsMalformedChecksum() {
        for (sha256 in listOf("", "ab".repeat(31), checksum + "ab", "zz".repeat(32), checksum.dropLast(1))) {
            rejection("Invalid APK checksum") { UpdateRelease.parse(manifest(sha256 = sha256)) }
        }
    }

    @Test
    fun updateManifestRejectsImpossibleSize() {
        for (sizeBytes in listOf(0L, -1L, UpdateRelease.MAX_APK_BYTES + 1)) {
            rejection("Invalid APK size") { UpdateRelease.parse(manifest(sizeBytes = sizeBytes)) }
        }
    }

    @Test
    fun updateManifestRejectsNonPositiveVersionCode() {
        for (versionCode in listOf(0L, -1L)) {
            rejection("Invalid version code") { UpdateRelease.parse(manifest(versionCode = versionCode)) }
        }
    }

    @Test
    fun unpinnedHostKeyVerifierRejectsUnknownHostKeys() = runBlocking {
        val unknown = PublicKey("ssh-ed25519", "unknown-host-key".toByteArray())
        assertFalse(hostKeyVerifier(null, null, emptyList()).verify(unknown))
    }

    @Test
    fun changedHostKeyFingerprintIsRejected() = runBlocking {
        val pinned = PublicKey("ssh-ed25519", "pinned-host-key".toByteArray())
        val changed = PublicKey("ssh-ed25519", "different-host-key".toByteArray())
        val verifier = hostKeyVerifier(pinned.type, KeyFingerprint.sha256(pinned.encoded), emptyList())
        assertTrue(verifier.verify(pinned))
        assertFalse(verifier.verify(changed))
    }

    @Test
    fun attachKeepsThePhoneOutOfTheTmuxSizeAndQuotesTheSession() {
        val command = TmuxCommands.attach("a'; reboot")
        assertTrue(command.contains("-f ignore-size"))
        assertTrue(command.endsWith("-t '=a'\"'\"'; reboot'"))
        assertFalse(command.contains("-t '=a'; reboot'"))
    }

    @Test
    fun attachTargetsOneExactSession() {
        assertEquals("exec tmux attach-session -f ignore-size -t '=main'", TmuxCommands.attach("main"))
    }
}
