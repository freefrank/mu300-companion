package dev.mu300.companion

import dev.mu300.companion.data.AuthException
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.UbusClient
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** A fake rpcd behind uhttpd: session.login, sessions that expire, and mu300dash. */
class UbusClientTest {
    private lateinit var server: MockWebServer
    private val sessions = mutableSetOf<String>()
    private var logins = 0
    private var withUbus = true
    private val calls = mutableListOf<String>()
    private var isPanel = true
    private var portal = false
    private var proxy403 = false
    private var passwordSeen = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                if (path == UbusClient.PANEL_FINGERPRINT) {
                    // a captive portal answers 200 to every path, with its own page
                    return if (isPanel) MockResponse().setBody("'use strict';\n'require view';\n'require uci';\n'require mu300.common as M';\n")
                    else MockResponse().setResponseCode(if (portal) 200 else 404).setBody("<html>Hotel Wi-Fi login</html>")
                }
                if (proxy403) return MockResponse().setResponseCode(403)
                if (path == "/cgi-bin/luci/" && request.method == "POST") {
                    val form = request.body.readUtf8()
                    if (!form.contains("luci_password=secret")) return MockResponse().setResponseCode(403)
                    val sid = "c".repeat(32)
                    sessions += sid
                    logins++
                    return MockResponse().setResponseCode(302)
                        .addHeader("Set-Cookie", "sysauth_http=$sid; path=/cgi-bin/luci/; HttpOnly")
                        .addHeader("Location", "/cgi-bin/luci/")
                }
                val ubusPath = if (withUbus) "/ubus" else "/cgi-bin/luci/admin/ubus"
                if (path != ubusPath) return MockResponse().setResponseCode(404)
                val req = JSONObject(request.body.readUtf8())
                val p = req.getJSONArray("params")
                var sid = p.getString(0)
                if (!withUbus) {
                    // LuCI's endpoint takes the session from the cookie
                    sid = request.getHeader("Cookie")?.substringAfter("sysauth_http=") ?: ""
                }
                val obj = p.getString(1)
                val method = p.getString(2)
                val args = p.getJSONObject(3)
                calls += "$obj.$method"
                fun result(vararg r: Any) =
                    MockResponse().setBody(JSONObject().put("jsonrpc", "2.0").put("id", req.get("id")).put("result", JSONArray(r.toList())).toString())
                if (obj == "session" && method == "login") {
                    passwordSeen = true
                    return if (args.optString("password") == "secret") {
                        val s = "%032d".format(++logins)
                        sessions += s
                        result(0, JSONObject().put("ubus_rpc_session", s).put("timeout", 300))
                    } else result(6)
                }
                if (sid !in sessions) {
                    return MockResponse().setBody("""{"jsonrpc":"2.0","id":1,"error":{"code":-32002,"message":"Access denied"}}""")
                }
                return when ("$obj.$method") {
                    "mu300dash.act" -> result(0, JSONObject().put("ok", 0).put("busy", 1).put("error", "The radio is busy"))
                    "mu300rates.netdev" -> result(0, JSONObject().put("data", "sipa_eth0: 100 1 0 0 0 0 0 0 50 1 0 0 0 0 0 0\n"))
                    "mu300dash.missing" -> result(3)
                    else -> result(0, JSONObject().put("ok", 1))
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun client(pw: String = "secret") =
        UbusClient(server.url("/").toString().trimEnd('/'), OkHttpClient(), "root", pw)

    @Test
    fun logsInOnFirstCallAndReadsTheResult() = runTest {
        val c = client()
        val r = c.call("mu300dash", "cpu_get")
        assertEquals(1, r.getInt("ok"))
        assertEquals(listOf("session.login", "mu300dash.cpu_get"), calls)
    }

    @Test
    fun logsInAgainWhenTheSessionExpired() = runTest {
        val c = client()
        c.call("mu300dash", "cpu_get")
        sessions.clear() // rpcd dropped it (timeout, reboot)
        c.call("mu300dash", "cpu_get")
        assertEquals(2, logins)
        assertEquals(listOf("session.login", "mu300dash.cpu_get", "mu300dash.cpu_get", "session.login", "mu300dash.cpu_get"), calls)
    }

    @Test
    fun wrongPassword() = runTest {
        try {
            client("nope").login()
            fail()
        } catch (e: AuthException) {
            assertEquals(UbusClient.WRONG_PASSWORD, e.message)
        }
    }

    @Test
    fun fallsBackToLuciLoginWithoutTheUbusEndpoint() = runTest {
        withUbus = false
        val c = client()
        val r = c.call("mu300dash", "cpu_get")
        assertEquals(1, r.getInt("ok"))
        assertEquals(1, logins)
    }

    @Test
    fun refusalsBecomeActionExceptions() = runTest {
        val gw = Gateway(
            dev.mu300.companion.data.Credentials("x", false, "root", "secret", null),
            client(),
        )
        try {
            gw.act("radio", "off")
            fail()
        } catch (e: dev.mu300.companion.data.ActionException) {
            assertTrue(e.busy)
            assertEquals("The radio is busy", e.message)
        }
        assertEquals(100L to 50L, gw.netdev()["sipa_eth0"])
    }

    @Test
    fun noPasswordGoesToABoxThatIsNotThePanel() = runTest {
        isPanel = false
        try {
            client().login()
            fail()
        } catch (e: dev.mu300.companion.data.NotPanelException) {
            assertTrue(!passwordSeen)
        }
    }

    @Test
    fun noPasswordGoesToACaptivePortal() = runTest {
        isPanel = false
        portal = true
        try {
            client().login()
            fail()
        } catch (e: dev.mu300.companion.data.NotPanelException) {
            assertTrue(!passwordSeen)
        }
    }

    @Test
    fun aForbiddenProxyIsNotAWrongPassword() = runTest {
        proxy403 = true
        try {
            client().login()
            fail()
        } catch (e: AuthException) {
            assertTrue(e.message != UbusClient.WRONG_PASSWORD)
        }
    }

    @Test(expected = dev.mu300.companion.data.NotFoundException::class)
    fun unknownMethod() = runTest {
        client().call("mu300dash", "missing")
    }
}
