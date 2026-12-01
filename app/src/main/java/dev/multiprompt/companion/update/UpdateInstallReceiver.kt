package dev.multiprompt.companion.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast
import dev.multiprompt.companion.MultipromptApplication

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val report = UpdateInstallStatus.Report(
            release = UpdateInstallStatus.decode(intent.getStringExtra(EXTRA_RELEASE)),
            status = status,
            message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
        )
        UpdateInstallStatus.apply(manager(context), report)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmation != null) {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirmation)
                } else {
                    show(context, "Android requires confirmation, but no installer screen was provided")
                }
            }

            PackageInstaller.STATUS_SUCCESS -> show(context, "${context.getString(dev.multiprompt.companion.R.string.app_name)} updated")
            else -> {
                val message = report.message ?: "Installer status $status"
                Log.e(TAG, message)
                if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    show(context, "Update cancelled")
                } else {
                    show(context, "Update failed: $message")
                }
            }
        }
    }

    private fun manager(context: Context): UpdateManager? =
        (context.applicationContext as? MultipromptApplication)?.updateManager

    private fun show(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "dev.multiprompt.companion.INSTALL_STATUS"
        const val EXTRA_RELEASE = "dev.multiprompt.companion.INSTALL_RELEASE"
        private const val TAG = "MultipromptInstaller"
    }
}
