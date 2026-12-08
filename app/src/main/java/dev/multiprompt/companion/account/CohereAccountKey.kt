package dev.multiprompt.companion.account

import dev.multiprompt.companion.dictation.CohereKey
import org.json.JSONObject

class CohereAccountKey(private val http: AccountHttp, private val auth: AccountAuth) {
    fun fetch(): String? {
        if (!auth.hasSession()) return null
        var reply = http.request("GET", PATH, auth.accessToken(clearRejectedSession = false), null)
        if (reply.status == 401) {
            auth.invalidateAccess()
            reply = http.request("GET", PATH, auth.accessToken(clearRejectedSession = false), null)
        }
        if (reply.status != 200) return null
        val raw = reply.json.opt("key") as? String ?: return null
        return CohereKey.normalize(raw)
    }

    fun save(key: String): Boolean {
        val normalized = CohereKey.normalize(key) ?: return false
        if (!auth.hasSession()) return false
        val body = JSONObject().put("key", normalized)
        var reply = http.request("PUT", PATH, auth.accessToken(clearRejectedSession = false), body)
        if (reply.status == 401) {
            auth.invalidateAccess()
            reply = http.request("PUT", PATH, auth.accessToken(clearRejectedSession = false), body)
        }
        return reply.status in 200..299
    }

    companion object {
        const val PATH = "/v1/secrets/cohere"
    }
}
