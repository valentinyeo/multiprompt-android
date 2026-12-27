package dev.multiprompt.companion

import java.io.File
import dev.multiprompt.companion.reader.ChatHistoryCache
import android.app.Application
import dev.multiprompt.companion.data.HostStore
import dev.multiprompt.companion.data.PinnedChatStore
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.data.SessionCacheStore
import dev.multiprompt.companion.data.DissolvedSessionStore
import dev.multiprompt.companion.data.CrashReportStore
import dev.multiprompt.companion.data.SlashSkillUsageStore
import dev.multiprompt.companion.data.WorkspaceStore
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.security.SecretStore
import dev.multiprompt.companion.ssh.SshRepository
import dev.multiprompt.companion.account.AccountHttp
import dev.multiprompt.companion.account.AccountHttpClient
import dev.multiprompt.companion.account.MultibotSyncHttp
import dev.multiprompt.companion.account.MultibotSyncTransport
import dev.multiprompt.companion.account.DeviceApproval
import dev.multiprompt.companion.account.DeviceKeyClient
import dev.multiprompt.companion.account.DeviceKeyStore
import dev.multiprompt.companion.auth.SyncAuthManager
import dev.multiprompt.companion.update.UpdateManager
import dev.multiprompt.companion.upload.ScreencastUploader
import dev.multiprompt.companion.notify.ReplyNotifier
import dev.multiprompt.companion.update.UpdateNotifier
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

class MultipromptApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        Security.insertProviderAt(BouncyCastleProvider(), 1)
        crashReportStore.install()
        crashReportStore.scheduleExitCollection()
        UpdateNotifier.initialize(this)
        ReplyNotifier.initialize(this)
        if (BuildConfig.DEBUG) android.util.Log.i(STARTUP_TAG, "application-ready")
    }

    val hostStore by lazy { HostStore(this) }
    val pinnedChatStore by lazy { PinnedChatStore(this) }
    val sessionReadStore by lazy { SessionReadStore(this) }
    val sessionCacheStore by lazy { SessionCacheStore(this) }
    val dissolvedSessionStore by lazy { DissolvedSessionStore(this) }
    val crashReportStore by lazy { CrashReportStore(this) }
    val workspaceStore by lazy { WorkspaceStore(this) }
    val slashSkillUsageStore by lazy { SlashSkillUsageStore(this) }
    val secretStore by lazy { SecretStore(this) }
    val chatHistoryCache by lazy { ChatHistoryCache(File(filesDir, "chat-history")) }
    val messageJournal by lazy { dev.multiprompt.companion.reader.MessageJournal(getSharedPreferences("shared-message-journal", MODE_PRIVATE)) }
    val messageGate by lazy { dev.multiprompt.companion.reader.MessageGate() }
    val chatHistoryScript by lazy {
        val claude = assets.open("chat_connectors/claude.py").use { it.readBytes() }
        val codex = assets.open("chat_connectors/codex.py").use { it.readBytes() }
        val mpSend = assets.open("mp_send.py").use { it.readBytes() }
        val feedback = assets.open("multibot_feedback.py").use { it.readBytes() }
        val reader = assets.open("chat_history_reader.py").use { it.readBytes() }
        val encoder = android.util.Base64.NO_WRAP
        fun encode(bytes: ByteArray) = android.util.Base64.encodeToString(bytes, encoder)
        val prefix = "CONNECTOR_SOURCES = {'claude':'${encode(claude)}','codex':'${encode(codex)}'}\nMP_SEND_SOURCE = '${encode(mpSend)}'\nFEEDBACK_SOURCE = '${encode(feedback)}'\nMULTIBOT_APP_VERSION = 'android-${BuildConfig.VERSION_NAME}'\n"
        prefix.toByteArray(Charsets.UTF_8) + reader
    }
    fun multibotConnection(
        host: dev.multiprompt.companion.model.HostProfile,
        relayHost: dev.multiprompt.companion.model.HostProfile? = null,
    ) = dev.multiprompt.companion.reader.MultibotConnection(sshRepository, host, relayHost)

    val sshRepository by lazy { SshRepository(secretStore) }
    val deepgramDictation by lazy { DeepgramDictation(this, secretStore) }
    val updateManager by lazy { UpdateManager(this) }
    val screencastUploader by lazy { ScreencastUploader(this, secretStore, syncAuth::accountId, syncAuth::screencastKey) }
    val accountHttp: AccountHttp by lazy { AccountHttpClient() }
    val multibotSyncTransport: MultibotSyncTransport by lazy { MultibotSyncHttp() }
    val syncAuth by lazy { SyncAuthManager(this, accountHttp) }
    val deviceKeyStore by lazy { DeviceKeyStore(secretStore) }
    val deviceKeyClient by lazy { DeviceKeyClient(accountHttp, syncAuth::accessToken) }
    val deviceApproval by lazy { DeviceApproval(deviceKeyClient, sshRepository::runDeviceKeyCommand) }

    companion object {
        const val STARTUP_TAG = "MpaStartup"
    }
}
