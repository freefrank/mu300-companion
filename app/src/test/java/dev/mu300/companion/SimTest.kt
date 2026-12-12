package dev.mu300.companion

import dev.mu300.companion.data.ActionException
import dev.mu300.companion.data.Credentials
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.Sim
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The SIM card's parsing, against the printf formats of mu300-sim-u30 status (U30 Air), mu300-sim status --json
 * (F50/V50) and rpcd/mu300dash m_sim_get / m_sim_set; and a live switch against a fake rpcd.
 */
class SimTest {

    // mu300-sim-u30 status, as its printf has it
    private fun u30(
        active: String = "1", default: String = "1", hot: Int = 1, available: Int = 1, busy: Int = 0,
        phase: String = "idle", result: String = "idle", fallback: String = "null", check: String = "null", left: String = "null",
    ) = JSONObject(
        """{"version":1,"ok":1,"supported":1,"slot1_supported":1,"active":$active,"default":$default,"hot":$hot,
           "available":$available,"busy":$busy,"phase":"$phase","result":"$result","error":null,"fallback":$fallback,
           "boot_check":$check,"boot_check_left":$left,"capabilities":{"boot_selection":true,"live_switch":true},
           "radio_ready":true,"registered":null,"wan_up":true}""",
    )

    @Test
    fun u30Status() {
        val s = Sim.state(u30())!!
        assertEquals(1, s.active)
        assertEquals(1, s.default)
        assertTrue(s.hot && s.available && !s.busy && s.liveSwitch)
        assertTrue(s.canSwitchTo(2))
        assertFalse("not to the card in use", s.canSwitchTo(1))
        assertTrue(Sim.settled(s))
    }

    @Test
    fun u30SwitchNotPossible() {
        // hot switching on but the channels not opened at this boot
        assertFalse(Sim.state(u30(available = 0))!!.canSwitchTo(2))
        // a switch running
        val running = Sim.state(u30(busy = 1, phase = "waiting_for_data", result = "switching"))!!
        assertFalse(running.canSwitchTo(2))
        assertFalse(Sim.settled(running))
        // a killed switch: the radio unknown
        val unknown = Sim.state(u30(active = "null", result = "reboot_required"))!!
        assertNull(unknown.active)
        assertFalse(unknown.canSwitchTo(2))
    }

    @Test
    fun u30FallbackAndBootCheck() {
        val fb = Sim.state(u30(fallback = "\"no-data\""))!!
        assertEquals("no-data", fb.fallback)
        assertNull(fb.bootCheckLeft)
        val waiting = Sim.state(u30(active = "2", default = "2", check = "\"waiting\"", left = "212"))!!
        assertEquals(212, waiting.bootCheckLeft)
        assertNull(Sim.state(u30(check = "\"confirmed\"", left = "0"))!!.bootCheckLeft)
    }

    @Test
    fun f50StatusHasNoLiveSwitch() {
        // mu300-sim status --json on an F50: booleans, boot selection only
        val s = Sim.state(JSONObject(
            """{"version":1,"ok":1,"active":1,"default":2,"slot1_supported":1,"hot":0,"available":false,"busy":false,
               "phase":"idle","result":"reboot_required","error":null,"capabilities":{"boot_selection":true,"live_switch":false},
               "radio_ready":null,"registered":null,"wan_up":null}""",
        ))!!
        assertFalse(s.liveSwitch)
        assertEquals(2, s.default)
        assertFalse(s.canSwitchTo(2))
    }

    @Test
    fun noSimChoice() {
        // a device without slot 1: no boot selection
        assertNull(Sim.state(JSONObject(
            """{"version":1,"ok":1,"active":1,"default":1,"slot1_supported":0,"hot":0,"available":false,"busy":false,
               "phase":"idle","result":"reboot_required","error":null,"capabilities":{"boot_selection":false,"live_switch":false}}""",
        )))
        // mu300-sim-u30 off a U30 Air, and the backend's own refusal
        assertNull(Sim.state(JSONObject("""{"ok":0,"supported":0,"error":"Dual SIM control is only for the U30 Air on OpenWrt"}""")))
        assertNull(Sim.state(JSONObject("""{"ok":0,"error":"SIM control unavailable"}""")))
    }

    // ------------------------------------------------------------ a live switch against a fake rpcd

    private lateinit var server: MockWebServer
    private val calls = mutableListOf<String>()
    private var setReply = JSONObject("""{"ok":1,"started":1}""")
    private var readings = ArrayDeque<JSONObject>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                if (path == UbusClient.PANEL_FINGERPRINT) return MockResponse().setBody("'require mu300.common as M';\n")
                if (path != "/ubus" || request.method != "POST") return MockResponse().setResponseCode(404)
                val req = JSONObject(request.body.readUtf8())
                val p = req.getJSONArray("params")
                fun result(vararg r: Any) =
                    MockResponse().setBody(JSONObject().put("jsonrpc", "2.0").put("id", req.get("id")).put("result", JSONArray(r.toList())).toString())
                if (p.getString(1) == "session") return result(0, JSONObject().put("ubus_rpc_session", "s".repeat(32)))
                val method = p.getString(2)
                val args = p.getJSONObject(3)
                calls += if (method == "sim_set") "sim_set ${args.getString("op")} ${args.getString("value")}" else method
                return when (method) {
                    "sim_set" -> result(0, setReply)
                    "sim_get" -> result(0, if (readings.size > 1) readings.removeFirst() else readings.first())
                    else -> result(0, JSONObject().put("ok", 1))
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun gateway(): Gateway {
        val c = Credentials(server.hostName + ":" + server.port, false, "root", "secret", null)
        return Gateway(c, UbusClient(server.url("/").toString().trimEnd('/'), OkHttpClient(), "root", "secret"))
    }

    private val noWait: suspend (Long) -> Unit = {}

    @Test
    fun switchIsFollowedUntilItEnds() = runTest {
        readings = ArrayDeque(listOf(
            u30(busy = 1, phase = "switching", result = "switching"),
            u30(active = "2", busy = 1, phase = "waiting_for_data", result = "switching"),
            u30(active = "2", default = "2", result = "switched"),
        ))
        val s = gateway().switchSim(2, pause = noWait)
        assertNotNull(s)
        assertEquals("switched", s!!.result)
        assertEquals(2, s.active)
        assertEquals(listOf("sim_set switch 2", "sim_get", "sim_get", "sim_get"), calls)
    }

    @Test
    fun rollbackIsReported() = runTest {
        readings = ArrayDeque(listOf(
            u30(active = "2", busy = 1, phase = "rolling_back", result = "switching"),
            u30(active = "1", result = "rolled_back"),
        ))
        val s = gateway().switchSim(2, pause = noWait)
        assertEquals("rolled_back", s?.result)
        assertEquals(1, s?.active)
    }

    @Test
    fun refusedSwitchThrows() = runTest {
        setReply = JSONObject("""{"ok":0,"error":"Enable hot switching; reboot if channels are unavailable or wait until idle"}""")
        readings = ArrayDeque(listOf(u30(available = 0)))
        try {
            gateway().switchSim(2, pause = noWait)
            fail("a refused switch must throw")
        } catch (e: ActionException) {
            assertTrue(e.message!!.startsWith("Enable hot switching"))
        }
        assertEquals(listOf("sim_set switch 2"), calls)
    }

    @Test
    fun aSwitchThatNeverEndsStopsPolling() = runTest {
        readings = ArrayDeque(listOf(u30(busy = 1, phase = "waiting_for_data", result = "switching")))
        val s = gateway().switchSim(2, pause = noWait)
        assertEquals("switching", s?.result)
        assertEquals(1 + Sim.POLL_TRIES, calls.size)
    }
}
