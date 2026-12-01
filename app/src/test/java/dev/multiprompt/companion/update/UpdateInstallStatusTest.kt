package dev.multiprompt.companion.update

import android.app.Application
import android.content.Context
import android.content.pm.PackageInstaller
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateInstallStatusTest {
    private val release = UpdateRelease(
        versionCode = 1_002L,
        versionName = "0.1.2",
        apkUrl = "https://example.test/app.apk",
        sha256 = "a".repeat(64),
        sizeBytes = 1024L,
        notes = "Fix updater\nSecond line",
    )

    private fun context(): Context {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        return context
    }

    private fun manager(downloads: AtomicInteger = AtomicInteger()): UpdateManager = UpdateManager(
        context(),
        Dispatchers.Unconfined,
        { downloads.incrementAndGet(); error("the test never reaches the network") },
    )

    private fun setState(manager: UpdateManager, state: UpdateState) {
        val flow = ReflectionHelpers.getField<kotlinx.coroutines.flow.MutableStateFlow<UpdateState>>(manager, "_state")
        flow.value = state
    }

    @Test
    fun permissionRequiredCountsAsBusy() {
        assertTrue(ForegroundUpdateCheck.isBusy(UpdateState.PermissionRequired(release)))
    }

    @Test
    fun failureLeavesInstallingInsteadOfStayingStuck() {
        val manager = manager()
        setState(manager, UpdateState.Installing(release))
        UpdateInstallStatus.apply(
            manager,
            UpdateInstallStatus.Report(release, PackageInstaller.STATUS_FAILURE, "Package installer failed"),
        )
        assertEquals(UpdateState.Failed("Package installer failed", release), manager.state.value)
    }

    @Test
    fun abortedInstallReturnsToAvailable() {
        val manager = manager()
        setState(manager, UpdateState.Installing(release))
        UpdateInstallStatus.apply(
            manager,
            UpdateInstallStatus.Report(release, PackageInstaller.STATUS_FAILURE_ABORTED, "Install aborted by user"),
        )
        assertEquals(UpdateState.Available(release), manager.state.value)
    }

    @Test
    fun everyTerminalFailureStatusResetsOutOfInstalling() {
        val statuses = listOf(
            PackageInstaller.STATUS_FAILURE,
            PackageInstaller.STATUS_FAILURE_BLOCKED,
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
            PackageInstaller.STATUS_FAILURE_INVALID,
            PackageInstaller.STATUS_FAILURE_STORAGE,
        )
        statuses.forEach { status ->
            val manager = manager()
            setState(manager, UpdateState.Installing(release))
            UpdateInstallStatus.apply(manager, UpdateInstallStatus.Report(release, status, null))
            assertTrue("status $status", manager.state.value is UpdateState.Failed)
        }
    }

    @Test
    fun successAndUserActionKeepInstalling() {
        val manager = manager()
        setState(manager, UpdateState.Installing(release))
        UpdateInstallStatus.apply(manager, UpdateInstallStatus.Report(release, PackageInstaller.STATUS_SUCCESS, null))
        assertEquals(UpdateState.Installing(release), manager.state.value)
        UpdateInstallStatus.apply(
            manager,
            UpdateInstallStatus.Report(release, PackageInstaller.STATUS_PENDING_USER_ACTION, null),
        )
        assertEquals(UpdateState.Installing(release), manager.state.value)
    }

    @Test
    fun retryAfterAnAbortedInstallStartsAFreshDownload() {
        val downloads = AtomicInteger()
        val manager = manager(downloads)
        setState(manager, UpdateState.Installing(release))
        UpdateInstallStatus.apply(
            manager,
            UpdateInstallStatus.Report(release, PackageInstaller.STATUS_FAILURE_ABORTED, "aborted"),
        )
        manager.install(release)
        assertEquals(1, downloads.get())
    }

    @Test
    fun releaseRoundTripsThroughTheInstallCallback() {
        assertEquals(release, UpdateInstallStatus.decode(UpdateInstallStatus.encode(release)))
    }

    @Test
    fun missingOrBrokenReleaseExtraIsIgnored() {
        assertNull(UpdateInstallStatus.decode(null))
        assertNull(UpdateInstallStatus.decode(""))
        assertNull(UpdateInstallStatus.decode("not-enough-fields"))
        val manager = manager()
        setState(manager, UpdateState.Installing(release))
        UpdateInstallStatus.apply(manager, UpdateInstallStatus.Report(null, PackageInstaller.STATUS_FAILURE, "boom"))
        assertEquals(UpdateState.Installing(release), manager.state.value)
    }

    @Test
    fun oneTapStartsOneDownload() {
        val downloads = AtomicInteger()
        val manager = manager(downloads)
        manager.install(release)
        assertEquals(1, downloads.get())
        assertTrue(manager.state.value is UpdateState.Failed)
    }

    @Test
    fun secondTapWhileADownloadIsInFlightIsIgnored() {
        val downloads = AtomicInteger()
        val manager = manager(downloads)
        val guard = ReflectionHelpers.getField<AtomicBoolean>(manager, "installInFlight")
        guard.set(true)
        manager.install(release)
        assertEquals(0, downloads.get())
        assertEquals(UpdateState.Idle, manager.state.value)
    }

    @Test
    fun deniedInstallPermissionNeverStartsADownload() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        val downloads = AtomicInteger()
        val manager = UpdateManager(
            context,
            Dispatchers.Unconfined,
            { downloads.incrementAndGet(); error("the test never reaches the network") },
        )
        manager.install(release)
        assertEquals(UpdateState.PermissionRequired(release), manager.state.value)
        assertEquals(0, downloads.get())
    }

    @Test
    fun finishedInstallReleasesTheGuard() {
        val downloads = AtomicInteger()
        val manager = manager(downloads)
        manager.install(release)
        val guard = ReflectionHelpers.getField<AtomicBoolean>(manager, "installInFlight")
        assertFalse(guard.get())
        manager.install(release)
        assertEquals(2, downloads.get())
    }
}
