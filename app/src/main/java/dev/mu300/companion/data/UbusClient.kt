package dev.mu300.companion.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

open class UbusException(message: String, val code: Int? = null) : IOException(message)

/** The session was refused or has expired; a new login may fix it, a wrong password will not. */
class AuthException(message: String, code: Int? = null) : UbusException(message, code)

/** The address answers, but not with the MU300 control panel: no password is sent to it. */
class NotPanelException(message: String) : UbusException(message)

/** The endpoint answered, but the object or method is not there (not the MU300 control panel). */
class NotFoundException(message: String, code: Int? = null) : UbusException(message, code)

/**
 * A JSON-RPC client for OpenWrt's ubus over HTTP, as LuCI uses it.
 *
 * Login is rpcd's `session.login` on `/ubus` (uhttpd-mod-ubus). If that endpoint is missing the client falls back to
 * LuCI's form login: the `sysauth_http(s)` cookie value is an rpcd session id as well, and LuCI serves ubus at
 * `/cgi-bin/luci/admin/ubus`. Calls are serialised: the panel's backend is a shell script per call and the device
 * answers them one after the other anyway.
 */
class UbusClient(
    private val baseUrl: String,
    private val http: OkHttpClient,
    private val username: String,
    private val password: String,
    private val verifyPanel: Boolean = true,
) {
    private val mutex = Mutex()
    private var sid: String? = null
    private var endpoint = "/ubus"
    private var cookieName: String? = null
    private var nextId = 1

    val isLoggedIn: Boolean get() = sid != null

    suspend fun login() = mutex.withLock { loginLocked() }

    /** One ubus call; logs in first when needed and once more when the session expired. */
    suspend fun call(obj: String, method: String, params: JSONObject = JSONObject()): JSONObject =
        mutex.withLock {
            if (sid == null) loginLocked()
            try {
                rawCall(sid!!, obj, method, params)
            } catch (e: AuthException) {
                // 6: this session may not call that (an account without the ACL); a new session would not either
                if (e.code == 6) throw e
                sid = null
                loginLocked()
                rawCall(sid!!, obj, method, params)
            }
        }

    private suspend fun loginLocked() {
        if (verifyPanel) checkPanel()
        val p = JSONObject().put("username", username).put("password", password)
        try {
            endpoint = "/ubus"
            cookieName = null
            val r = rawCall(ANON, "session", "login", p)
            sid = r.optString("ubus_rpc_session").ifEmpty { null }
                ?: throw AuthException("The gateway gave no session")
        } catch (e: NotFoundException) {
            if (e.code != HTTP_NOT_FOUND) throw e
            luciLogin()
        } catch (e: AuthException) {
            // rpcd answers a refused session.login with UBUS_STATUS_PERMISSION_DENIED (6); anything else (an HTTP
            // 401/403 from a proxy, a captive portal) is not a verdict on the password
            if (e.code == 6) throw AuthException(WRONG_PASSWORD, 6)
            throw e
        }
    }

    /** The panel's own static file, before any password leaves the phone (the saved address may now be another box). */
    private suspend fun checkPanel() = withContext(Dispatchers.IO) {
        // the panel's own module line, not just any 200: a captive portal answers 200 for every path
        val ok = http.newCall(Request.Builder().url(baseUrl + PANEL_FINGERPRINT).get().build()).execute()
            .use { it.code == 200 && isPanelBody(it.body?.source()?.let { s -> s.request(8192); s.buffer.snapshot().utf8() }) }
        if (!ok) throw NotPanelException("$baseUrl is not the MU300 control panel")
    }

    /** LuCI's own form login, for an image without the /ubus endpoint. */
    private suspend fun luciLogin() = withContext(Dispatchers.IO) {
        val noRedirect = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val req = Request.Builder()
            .url("$baseUrl/cgi-bin/luci/")
            .post(FormBody.Builder().add("luci_username", username).add("luci_password", password).build())
            .build()
        noRedirect.newCall(req).execute().use { resp ->
            if (resp.code == 403) throw AuthException(WRONG_PASSWORD, 6)
            val cookie = resp.headers("Set-Cookie")
                .map { it.substringBefore(';') }
                .firstOrNull { it.startsWith("sysauth") && it.contains('=') }
                ?: throw UbusException("The gateway did not open a session (HTTP ${resp.code})")
            cookieName = cookie.substringBefore('=')
            sid = cookie.substringAfter('=')
            endpoint = "/cgi-bin/luci/admin/ubus"
        }
    }

    private suspend fun rawCall(session: String, obj: String, method: String, params: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", nextId++)
                .put("method", "call")
                .put("params", JSONArray().put(session).put(obj).put(method).put(params))
            val rb = Request.Builder()
                .url(baseUrl + endpoint)
                .post(body.toString().toRequestBody(JSON))
            cookieName?.let { rb.header("Cookie", "$it=$session") }
            http.newCall(rb.build()).execute().use { resp ->
                if (resp.code == HTTP_NOT_FOUND) throw NotFoundException("No ubus endpoint at $endpoint", HTTP_NOT_FOUND)
                if (resp.code == 401 || resp.code == 403) throw AuthException("Access denied")
                if (!resp.isSuccessful) throw UbusException("HTTP ${resp.code}")
                parseReply(resp.body?.string().orEmpty(), "$obj.$method")
            }
        }

    companion object {
        const val ANON = "00000000000000000000000000000000"
        const val WRONG_PASSWORD = "Wrong user name or password"
        const val PANEL_FINGERPRINT = "/luci-static/resources/view/mu300/home.js"
        private const val PANEL_MARKER = "require mu300.common"

        /** The start of the panel's home.js ('require mu300.common as M'). */
        fun isPanelBody(text: String?) = text != null && text.contains(PANEL_MARKER)
        private const val HTTP_NOT_FOUND = 404
        private val JSON = "application/json".toMediaType()

        // ubus status codes (libubus): 0 ok, 3 method not found, 4 not found, 6 permission denied, 7 timeout
        fun parseReply(text: String, what: String): JSONObject {
            val o = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw UbusException("$what: the gateway sent no JSON")
            }
            o.optJSONObject("error")?.let { err ->
                val code = err.optInt("code")
                val msg = err.optString("message", "error")
                // -32002 "Access denied": the session is gone or lacks the ACL
                if (code == -32002) throw AuthException(msg)
                if (code == -32000 || code == -32601) throw NotFoundException("$what: $msg", code)
                throw UbusException("$what: $msg", code)
            }
            val res = o.optJSONArray("result") ?: throw UbusException("$what: empty reply")
            return when (val code = res.optInt(0, -1)) {
                0 -> res.optJSONObject(1) ?: JSONObject()
                6 -> throw AuthException("$what: permission denied", 6)
                3, 4 -> throw NotFoundException("$what: not found", code)
                7 -> throw UbusException("$what: the gateway timed out", code)
                else -> throw UbusException("$what: ubus error $code", code)
            }
        }
    }
}
