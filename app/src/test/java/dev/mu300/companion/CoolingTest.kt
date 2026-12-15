package dev.mu300.companion

import dev.mu300.companion.data.ActionException
import dev.mu300.companion.data.Cooling
import dev.mu300.companion.data.Credentials
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.LockOutcome
import dev.mu300.companion.data.LockState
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The Cooling card's parsing, against the printf formats of unisoc-modem/lock (do_get, emit_state, job_write),
 * rpcd/mu300dash (m_lock_get, m_lock_set), unisoc-modem/power and mu300-cpu; and the lock change flow against a
 * fake rpcd whose lock job runs through queued and running.
 */
class CoolingTest {

    // emit_state: {"auto_apply":N, then the cache written by do_get without its opening brace
    private fun reading(mode: String, endc: String, ts: Long) = JSONObject(
        """{"auto_apply":1,"ts":$ts,"mode":{"label":"$mode","work":"134","gran":"1","m1":"134","prim":"0"},"endc":"$endc",
           "lte":{"locked":"","raw":"0,0,0,0,0"},"nr":{"locked":"","raw":"0,0,0,0"},"cell":"","cells":[],
           "caps":{"nr":"1,5,6,8,28,41,78","lte":"1,3,5,8,34,38,39,40,41"}}""",
    )

    @Test
    fun lockReading() {
        val l = Cooling.lock(reading("nsa", "1", 1764300000))
        assertTrue(l.known)
        assertEquals("nsa", l.mode)
        assertEquals(true, l.endc)
        assertEquals(1764300000L, l.ts)
        assertNull(l.error)
        assertEquals(false, Cooling.lock(reading("4g", "0", 1)).endc)
        // only "1" is on, as on upstream's page; an empty reading is unknown
        assertEquals(false, Cooling.lock(reading("auto", "2", 1)).endc)
        assertNull(Cooling.lock(reading("auto", "", 1)).endc)
    }

    @Test
    fun lockWithoutReading() {
        val busy = Cooling.lock(JSONObject("""{"busy":1,"error":"Reading the locks from the modem; try again in a few seconds"}"""))
        assertFalse(busy.known)
        assertTrue(busy.busy)
        val noCache = Cooling.lock(JSONObject("""{"auto_apply":0,"error":"Lock cache unavailable"}"""))
        assertFalse(noCache.known)
        assertFalse(noCache.busy)
        assertEquals("Lock cache unavailable", noCache.error)
        assertEquals("Lock read failed", Cooling.lock(JSONObject("""{"error":"Lock read failed"}""")).error)
        val refused = Cooling.lock(JSONObject("""{"ok":0,"error":"The fresh parameter must be 0 or 1"}"""))
        assertFalse(refused.known)
        assertEquals("The fresh parameter must be 0 or 1", refused.error)
    }

    @Test
    fun lockStart() {
        val s = Cooling.start(JSONObject("""{"ok":1,"started":1,"queued":1,"op":"lock mode=4g","job":"aB3dE5gH9k"}"""))
        assertEquals("aB3dE5gH9k", s.job)
        assertTrue(s.queued)
        // reset and auto_apply have no job; a malformed id is not followed
        assertNull(Cooling.start(JSONObject("""{"ok":1,"started":1,"queued":0,"op":"lock reset=auto"}""")).job)
        assertNull(Cooling.start(JSONObject("""{"ok":1,"started":1,"queued":0,"job":"../x"}""")).job)
    }

    @Test
    fun lockJob() {
        // job_write writes ok 0 for queued and running: the state decides
        val q = Cooling.job(JSONObject("""{"id":"aB3dE5gH9k","state":"queued","ok":0,"kind":"mode","error":null}"""))
        assertEquals("queued", q.state)
        assertFalse(q.done || q.failed)
        assertNull(q.error)
        val r = Cooling.job(JSONObject("""{"id":"aB3dE5gH9k","state":"running","ok":0,"kind":"mode","error":null}"""))
        assertFalse(r.done || r.failed)
        assertTrue(Cooling.job(JSONObject("""{"id":"aB3dE5gH9k","state":"done","ok":1,"kind":"mode","error":null}""")).done)
        val e = Cooling.job(JSONObject("""{"id":"aB3dE5gH9k","state":"error","ok":0,"kind":"mode","error":"The modem refused a write"}"""))
        assertTrue(e.failed)
        assertEquals("The modem refused a write", e.error)
        // an unknown job, and m_lock_job's own refusal (no state)
        assertTrue(Cooling.job(JSONObject("""{"ok":0,"state":"error","error":"The result of this lock change is no longer known"}""")).failed)
        val bad = Cooling.job(JSONObject("""{"ok":0,"error":"Invalid job id"}"""))
        assertTrue(bad.failed)
        assertEquals("Invalid job id", bad.error)
    }

    @Test
    fun powerAndCpu() {
        val power = JSONObject(
            """{"state":"active","reason":"","profile":"plugged","why":"auto: on the charger","supply":"usb",
               "battery":{"capacity":82,"status":"charging","mv":4120,"ma":512,"temp":472},
               "charger":{"status":"charging","online":1,"usb_type":"SDP","input_ma":500},"charge_off":"","idle_since_s":null,
               "conf":{"PROFILE":"auto","SAVER_BELOW":20,"CHARGE_TO":100,"POWER_ON_CHARGER":0,"RESUME_AT":null,"CHARGE_PAUSE":0,"FULL_ONCE":0,
               "plugged":{"WIFI_IDLE":0,"RADIO_IDLE":"keep","LEDS_IDLE":"on","CPU":"full"},
               "battery":{"WIFI_IDLE":10,"RADIO_IDLE":"off","LEDS_IDLE":"off","CPU":"full"},
               "saver":{"WIFI_IDLE":5,"RADIO_IDLE":"off","LEDS_IDLE":"off","CPU":"eco"}},"ignored":[]}""",
        )
        assertEquals(47.2, Cooling.batteryTemp(power)!!, 0.001)
        assertTrue(Cooling.hasBattery(power))
        assertEquals(100, Cooling.chargeLimit(power))
        assertEquals("plugged", Cooling.activeProfile(power))
        assertEquals(0, Cooling.wifiIdle(power))
        // the F50: no battery
        val f50 = JSONObject("""{"profile":"plugged","battery":null,"conf":{"CHARGE_TO":100,"plugged":{"WIFI_IDLE":0}}}""")
        assertNull(Cooling.batteryTemp(f50))
        assertFalse(Cooling.hasBattery(f50))
        val cpu = JSONObject(
            """{"ok":1,"profile":"balanced","profiles":["saving","balanced","performance"],"throttling":0,"thermal":[],
               "cores":[],"cores_off":"","lowlatency":{"saved":1,"active":1,"mixed":0,"supported":1},"policies":[]}""",
        )
        assertEquals(true, Cooling.lowLatency(cpu)?.on)
        assertEquals(true, Cooling.lowLatency(cpu)?.supported)
        assertNull(Cooling.lowLatency(JSONObject("""{"ok":1,"profile":"saving"}""")))
    }

    @Test
    fun temperatureLevels() {
        assertEquals(Cooling.Level.OK, Cooling.chipLevel(null))
        assertEquals(Cooling.Level.OK, Cooling.chipLevel(74.9))
        assertEquals(Cooling.Level.WARN, Cooling.chipLevel(75.0))
        assertEquals(Cooling.Level.HOT, Cooling.chipLevel(85.0))
        assertEquals(Cooling.Level.OK, Cooling.batteryLevel(44.9))
        assertEquals(Cooling.Level.WARN, Cooling.batteryLevel(47.2))
        assertEquals(Cooling.Level.HOT, Cooling.batteryLevel(50.0))
    }

    @Test
    fun showsTheChange() {
        val before = 100L
        assertTrue(Cooling.shows("mode", "4g", LockState("4g", true, 101, false, null), before))
        // the old reading, still in the cache: not yet
        assertFalse(Cooling.shows("mode", "4g", LockState("4g", true, 100, false, null), before))
        assertFalse(Cooling.shows("mode", "4g", LockState("nsa", true, 105, false, null), before))
        assertTrue(Cooling.shows("endc", "off", LockState("nsa", false, 100, false, null), before))
        assertFalse(Cooling.shows("endc", "off", LockState("nsa", true, 100, false, null), before))
    }

    // ------------------------------------------------------------ the flow against a fake rpcd

    private lateinit var server: MockWebServer
    private val calls = mutableListOf<String>()
    private var jobStates = ArrayDeque<String>()
    private var jobError: String? = null
    private var setReply = JSONObject("""{"ok":1,"started":1,"queued":0,"op":"lock mode=4g","job":"aB3dE5gH9k"}""")
    private var mode = "nsa"
    private var endc = "1"
    private var ts = 1000L
    private var newReadingAfterJob = true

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
                val obj = p.getString(1)
                val method = p.getString(2)
                val args = p.getJSONObject(3)
                fun result(vararg r: Any) =
                    MockResponse().setBody(JSONObject().put("jsonrpc", "2.0").put("id", req.get("id")).put("result", JSONArray(r.toList())).toString())
                if (obj == "session") return result(0, JSONObject().put("ubus_rpc_session", "s".repeat(32)))
                calls += method
                return when (method) {
                    "lock_set" -> {
                        if (setReply.optInt("ok") == 1) {
                            val v = args.getString("val")
                            if (args.getString("kind") == "mode") pendingMode = v else pendingEndc = if (v == "on") "1" else "0"
                        }
                        result(0, setReply)
                    }
                    "lock_job" -> {
                        val st = if (jobStates.size > 1) jobStates.removeFirst() else jobStates.first()
                        if (st == "done" && newReadingAfterJob) {
                            pendingMode?.let { mode = it; ts++ }
                            pendingEndc?.let { endc = it }
                            pendingMode = null
                            pendingEndc = null
                        }
                        result(0, JSONObject().put("id", args.getString("id")).put("state", st)
                            .put("ok", if (st == "done") 1 else 0).put("kind", "mode").put("error", jobError ?: JSONObject.NULL))
                    }
                    "lock_get" -> result(0, reading(mode, endc, ts))
                    else -> result(0, JSONObject().put("ok", 1))
                }
            }
        }
        server.start()
    }

    private var pendingMode: String? = null
    private var pendingEndc: String? = null

    @After
    fun tearDown() = server.shutdown()

    private fun gateway(): Gateway {
        val c = Credentials(server.hostName + ":" + server.port, false, "root", "secret", null)
        return Gateway(c, UbusClient(server.url("/").toString().trimEnd('/'), OkHttpClient(), "root", "secret"))
    }

    private val noWait: suspend (Long) -> Unit = {}

    @Test
    fun modeChangeFollowsTheJobThenTheReading() = runTest {
        jobStates = ArrayDeque(listOf("queued", "running", "running", "done"))
        setReply = JSONObject("""{"ok":1,"started":1,"queued":1,"op":"lock mode=4g","job":"aB3dE5gH9k"}""")
        var queued = false
        val gw = gateway()
        val before = gw.lockGet()
        val out = gw.changeLock("mode", "4g", before, onQueued = { queued = true }, pause = noWait)
        assertTrue(out is LockOutcome.Confirmed)
        assertEquals("4g", out.state?.mode)
        assertTrue(queued)
        assertEquals(listOf("lock_get", "lock_set", "lock_job", "lock_job", "lock_job", "lock_job", "lock_get"), calls)
    }

    @Test
    fun jobErrorIsReported() = runTest {
        jobStates = ArrayDeque(listOf("running", "error"))
        jobError = "The modem refused a write"
        val gw = gateway()
        val out = gw.changeLock("mode", "sa", gw.lockGet(), pause = noWait)
        assertTrue(out is LockOutcome.Failed)
        assertEquals("The modem refused a write", (out as LockOutcome.Failed).reason)
        // the chips go back to what the modem has
        assertEquals("nsa", out.state?.mode)
    }

    @Test
    fun refusalIsThrown() = runTest {
        setReply = JSONObject("""{"ok":0,"error":"Band, mode and cell locks are not supported for SIM2 yet"}""")
        try {
            gateway().changeLock("mode", "4g", null, pause = noWait)
            fail("a refused lock_set must throw")
        } catch (e: ActionException) {
            assertEquals("Band, mode and cell locks are not supported for SIM2 yet", e.message)
        }
        assertEquals(listOf("lock_set"), calls)
    }

    @Test
    fun endcIsConfirmedByItsValue() = runTest {
        jobStates = ArrayDeque(listOf("running", "done"))
        setReply = JSONObject("""{"ok":1,"started":1,"queued":0,"op":"lock endc=off","job":"aB3dE5gH9k"}""")
        val gw = gateway()
        val out = gw.changeLock("endc", "off", gw.lockGet(), pause = noWait)
        assertTrue(out is LockOutcome.Confirmed)
        assertEquals(false, out.state?.endc)
    }

    @Test
    fun oldReadingIsNotTakenForTheChange() = runTest {
        // the job ends but the cache keeps the old reading: never confirmed from it
        jobStates = ArrayDeque(listOf("done"))
        newReadingAfterJob = false
        mode = "4g" // the same label, but not newer than the reading before
        val gw = gateway()
        val out = gw.changeLock("mode", "4g", gw.lockGet(), pause = noWait)
        assertTrue(out is LockOutcome.Unconfirmed)
        assertEquals(1 + 1 + 1 + Cooling.READBACK_TRIES, calls.size)
    }
}
