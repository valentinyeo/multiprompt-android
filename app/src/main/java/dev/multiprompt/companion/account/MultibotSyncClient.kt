package dev.multiprompt.companion.account

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

interface MultibotSyncTransport {
    fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply
}

data class MultibotSyncReply(val status: Int, val body: ByteArray?, val contentType: String?) {
    fun text(): String = body?.toString(Charsets.UTF_8).orEmpty()
}

sealed interface SyncCall<out T> {
    data class Ok<T>(val value: T) : SyncCall<T>
    data object NotDeployed : SyncCall<Nothing>
    data object Unauthorized : SyncCall<Nothing>
    data object Rejected : SyncCall<Nothing>
    data class Unavailable(val reason: String) : SyncCall<Nothing>

    companion object {
        fun <T> valueOrNull(call: SyncCall<T>): T? = (call as? Ok<T>)?.value
    }
}

class MultibotSyncTokens(
    val accessToken: () -> String,
    val invalidate: () -> Unit,
)

class MultibotSyncClient(
    private val transport: MultibotSyncTransport,
    private val origin: String,
    private val tokens: MultibotSyncTokens,
) {
    private val base: String = origin.trimEnd('/')

    fun pull(): SyncCall<SyncSnapshot> = call("GET", SYNC_PATH, null, null) { reply ->
        if (reply.status != 200) return@call status(reply.status, "snapshot")
        val body = reply.body ?: return@call SyncCall.Unavailable("empty snapshot")
        parse(body)
    }

    fun push(snapshot: SyncSnapshot): SyncCall<SyncSnapshot> {
        val pushed = put(snapshot)
        if (pushed != SyncCall.Rejected) return pushed
        return snapshot.withoutMoveClocks()?.let(::put) ?: pushed
    }

    private fun put(snapshot: SyncSnapshot): SyncCall<SyncSnapshot> {
        val body = snapshot.encoded()
        if (body.size > MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES) return SyncCall.Rejected
        return call("PUT", SYNC_PATH, body, null) { reply ->
            if (reply.status != 200) return@call status(reply.status, "snapshot")
            val encoded = reply.body ?: return@call SyncCall.Unavailable("empty snapshot")
            parse(encoded)
        }
    }

    fun downloadFavicon(hash: String): SyncCall<ByteArray> {
        if (!isFaviconHash(hash)) return SyncCall.Rejected
        return call("GET", faviconPath(hash), null, null) { reply ->
            if (reply.status != 200) return@call status(reply.status, "icon")
            val bytes = reply.body ?: return@call SyncCall.Unavailable("empty icon")
            if (bytes.size > MULTIBOT_SYNC_MAX_FAVICON_BYTES) SyncCall.Rejected else SyncCall.Ok(bytes)
        }
    }

    fun uploadFavicon(hash: String, png: ByteArray): SyncCall<Unit> {
        if (!isFaviconHash(hash) || !MultibotFaviconStore.verify(hash, png)) return SyncCall.Rejected
        return call("PUT", faviconPath(hash), null, png) { reply ->
            if (reply.status == 204 || reply.status == 200) SyncCall.Ok(Unit) else status(reply.status, "icon")
        }
    }

    private fun <T> call(
        method: String,
        path: String,
        json: ByteArray?,
        png: ByteArray?,
        read: (MultibotSyncReply) -> SyncCall<T>,
    ): SyncCall<T> {
        val url = base + path
        return try {
            var reply = transport.send(method, url, tokens.accessToken(), json, png)
            if (reply.status == 401) {
                tokens.invalidate()
                reply = transport.send(method, url, tokens.accessToken(), json, png)
            }
            read(reply)
        } catch (required: AccountSignInRequired) {
            SyncCall.Unauthorized
        } catch (offline: IOException) {
            SyncCall.Unavailable(offline.message ?: "offline")
        } catch (failed: Exception) {
            SyncCall.Unavailable(failed.message ?: "request failed")
        }
    }

    private fun parse(bytes: ByteArray): SyncCall<SyncSnapshot> = try {
        SyncCall.Ok(SyncSnapshot.parse(bytes))
    } catch (_: Exception) {
        SyncCall.Unavailable("corrupt snapshot")
    }

    private fun <T> status(code: Int, what: String): SyncCall<T> = when (code) {
        401, 403 -> SyncCall.Unauthorized
        404 -> SyncCall.NotDeployed
        400, 413, 422 -> SyncCall.Rejected
        else -> SyncCall.Unavailable("$what request failed ($code)")
    }

    companion object {
        const val SYNC_PATH = "/v1/multibot/sync"

        fun faviconPath(hash: String): String = "/v1/multibot/favicons/$hash"
    }
}

class MultibotSyncHttp(
    private val client: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS).build(),
) : MultibotSyncTransport {
    override fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply {
        val body = when {
            json != null -> json.toRequestBody("application/json".toMediaType())
            png != null -> png.toRequestBody("image/png".toMediaType())
            else -> null
        }
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .header("Accept", if (png != null) "image/png, application/json" else "application/json")
            .method(method, body)
            .build()
        return client.newCall(request).execute().use { reply ->
            val source = reply.body.source()
            if (source.request(MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES + 1L)) throw IOException("Multibot sync response too large")
            MultibotSyncReply(reply.code, source.readByteArray(), reply.header("Content-Type"))
        }
    }
}
