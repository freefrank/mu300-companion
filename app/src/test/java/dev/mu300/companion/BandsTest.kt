package dev.mu300.companion

import dev.mu300.companion.data.BandSurvey
import dev.mu300.companion.data.Bands
import dev.mu300.companion.data.Cooling
import dev.mu300.companion.data.Credentials
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.LockOutcome
import dev.mu300.companion.data.Radio
import dev.mu300.companion.data.RadioCell
import dev.mu300.companion.data.Rat
import dev.mu300.companion.data.UbusClient
import dev.mu300.companion.data.WifiBand
import dev.mu300.companion.data.WifiChannels
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Band and cell locks, the recommendation and the hotspot's band, against unisoc-modem/lock, /cell and mu300-wifi-band. */
class BandsTest {

    // ------------------------------------------------------------ parsing

    private fun reading(
        ts: Long, nr: String = "1,5,8,28,41,78", lte: String = "", cells: String = "", extra: String = "",
        capsNr: String = "1,5,6,8,28,41,78",
    ) = JSONObject(
        """{"auto_apply":1$extra,"ts":$ts,"mode":{"label":"auto","work":"134","gran":"1","m1":"134","prim":"0"},"endc":"1",
           "lte":{"locked":"$lte","raw":""},"nr":{"locked":"$nr","raw":""},"cell":"","cells":[$cells],
           "caps":{"nr":"$capsNr","lte":"1,3,5,8,34,38,39,40,41"}}""",
    )

    @Test
    fun clearedNrLockReadsAsAutomatic() {
        // the modem reads a cleared NR lock back as every band it can carry: no n6, which the lock cannot hold
        val l = Cooling.lock(reading(1))
        assertEquals(listOf(1, 5, 8, 28, 41, 78), l.nrBands)
        assertEquals(emptyList<Int>(), l.nrLocked)
        assertEquals(emptyList<Int>(), l.lteLocked)
        assertEquals(listOf(41, 78), Cooling.lock(reading(1, nr = "41,78")).nrLocked)
        assertEquals(listOf(1, 3), Cooling.lock(reading(1, lte = "3,1")).lteLocked)
        // no capabilities in the reading: the platform's own fallbacks
        assertEquals(listOf(1, 5, 8, 28, 41, 78), Cooling.lock(reading(1, capsNr = "")).nrBands)
    }

    @Test
    fun lockedCells() {
        val l = Cooling.lock(reading(1, cells = "\"nr:627264,101\",\"lte:1650,211\",\"bad\""))
        assertEquals(listOf("nr:627264,101", "lte:1650,211"), l.cells.map { it.key })
        assertEquals(listOf(78, 3), l.cells.map { it.band })
        // a band lock without the locked cell's band is worth a warning; automatic never is
        assertEquals(1, l.cellsOutside(Rat.NR, listOf(41)).size)
        assertTrue(l.cellsOutside(Rat.NR, listOf(41, 78)).isEmpty())
        assertTrue(l.cellsOutside(Rat.NR, emptyList()).isEmpty())
    }

    @Test
    fun showsTheLock() {
        fun shows(kind: String, v: String, o: JSONObject) = Cooling.shows(kind, v, Cooling.lock(o), 100)
        assertTrue(shows("nr", "78,41", reading(101, nr = "41,78")))
        assertFalse(shows("nr", "78", reading(100, nr = "78")))
        assertFalse(shows("nr", "78", reading(101)))
        assertTrue(shows("nr", "", reading(101)))
        // what the modem cannot lock is left out by the backend
        assertTrue(shows("nr", "6,78", reading(101, nr = "78")))
        assertTrue(shows("lte", "1,3,5,8,34,38,39,40,41", reading(101)))
        assertTrue(shows("cell", "nr:627264,101", reading(101, cells = "\"lte:1650,211\",\"nr:627264,101\"")))
        assertFalse(shows("cell", "off-lte", reading(101, cells = "\"lte:1650,211\"")))
        assertTrue(shows("cell", "off-nr", reading(101, cells = "\"lte:1650,211\"")))
    }

    @Test
    fun radioReadings() {
        val sig = JSONObject(
            """{"ts":10,"sig_src":"nr","sig":{"band":78},
               "lte":{"band":3,"earfcn":1650,"pci":211,"rsrp":-95.0,"rsrq":-10.0,"bw":"20M","sinr":null},
               "nr":{"band":78,"arfcn":627264,"pci":101,"rsrp":-88.0,"rsrq":-11.0,"sinr":14.5,"bw_mhz":100}}""",
        )
        val full = JSONObject(
            """{"ts":8,"sig_src":"nr","neigh":[{"rat":"nr","band":78,"arfcn":627264,"pci":101,"rsrp":-89.0,"rsrq":-11.0,"sinr":14.0},
               {"rat":"nr","band":0,"arfcn":504990,"pci":7,"rsrp":-99.0,"rsrq":-12.0,"sinr":5.0},
               {"rat":"lte","band":1,"arfcn":300,"pci":5,"rsrp":-101.0,"rsrq":-13.0}]}""",
        )
        val r = Bands.radio(sig, full)!!
        // the serving cell is not listed again as its own neighbour; a band 0 is looked up from the channel
        assertEquals(listOf("nr:627264,101", "lte:1650,211", "nr:504990,7", "lte:300,5"), r.cells.map { it.key })
        assertEquals(listOf(78, 3, 41, 1), r.cells.map { it.band })
        assertTrue(r.nsa)
        assertNull(r.cells.last().sinr)
        // "neigh":null, and no reading at all
        assertEquals(2, Bands.radio(sig, JSONObject("""{"ts":8,"neigh":null}"""))!!.cells.size)
        assertNull(Bands.radio(JSONObject("""{"error":"AT backend did not answer"}"""), null))
    }

    // ------------------------------------------------------ recommendation

    private fun cell(rat: Rat, band: Int, rsrp: Double, serving: Boolean = false, sinr: Double? = 12.0, pci: Int = 1) =
        RadioCell(rat, band, band * 1000L, pci, rsrp, -10.0, sinr, serving)

    private val nr = listOf(1, 5, 8, 28, 41, 78)
    private val lte = listOf(1, 3, 5, 8, 34, 38, 39, 40, 41)

    @Test
    fun aUsableWideBandWinsOverAStrongNarrowOne() {
        val a = Bands.advise(Rat.NR, Radio(1, listOf(cell(Rat.NR, 28, -75.0, serving = true), cell(Rat.NR, 78, -98.0))), nr)
        assertEquals(listOf(78), a.pick)
        assertEquals(listOf(78, 28), a.bands.map { it.band })
        assertFalse(a.alreadyOn)
    }

    @Test
    fun aWeakWideBandDoesNot() {
        val a = Bands.advise(Rat.NR, Radio(1, listOf(cell(Rat.NR, 28, -85.0, serving = true), cell(Rat.NR, 78, -118.0, sinr = -2.0))), nr)
        assertEquals(listOf(28), a.pick)
        assertTrue(a.alreadyOn)
        // nothing usable: no lock
        assertTrue(Bands.advise(Rat.NR, Radio(1, listOf(cell(Rat.NR, 78, -118.0, sinr = -2.0))), nr).pick.isEmpty())
    }

    @Test
    fun theNsaAnchorStaysInTheLtePick() {
        val cells = listOf(
            cell(Rat.NR, 78, -90.0, serving = true), cell(Rat.LTE, 8, -90.0, serving = true, sinr = null),
            cell(Rat.LTE, 3, -92.0, sinr = null),
        )
        assertEquals(listOf(3, 8), Bands.advise(Rat.LTE, Radio(1, cells), lte).pick)
        // on LTE alone the narrow band is left out
        assertEquals(listOf(3), Bands.advise(Rat.LTE, Radio(1, cells.drop(1)), lte).pick)
        // a band the modem cannot lock is never offered
        assertTrue(Bands.advise(Rat.LTE, Radio(1, listOf(cell(Rat.LTE, 7, -80.0))), lte).bands.isEmpty())
    }

    @Test
    fun surveyAveragesAndForgets() {
        val s = BandSurvey()
        s.add(Radio(100, listOf(cell(Rat.NR, 78, -90.0, serving = true), cell(Rat.NR, 41, -100.0))))
        val r = s.add(Radio(105, listOf(cell(Rat.NR, 78, -94.0))))
        assertEquals(-92.0, r.cells.first { it.band == 78 }.rsrp!!, 0.001)
        assertFalse(r.cells.first { it.band == 78 }.serving)
        assertEquals(2, r.cells.size)
        // the same round again counts once
        assertEquals(-92.0, s.add(Radio(105, listOf(cell(Rat.NR, 78, -10.0)))).cells.first { it.band == 78 }.rsrp!!, 0.001)
        assertEquals(1, s.add(Radio(163, listOf(cell(Rat.NR, 78, -94.0)))).cells.size)
    }

    // -------------------------------------------------------- hotspot band

    @Test
    fun hotspotChannels() {
        // lib/wifi-channels.sh
        assertEquals(listOf(36, 40, 44, 48), WifiChannels.channels("tr"))
        assertEquals(9, WifiChannels.channels("CN").size)
        assertEquals(80, WifiChannels.width("CN", 36))
        assertEquals(80, WifiChannels.width("BD", 149))
        assertEquals(20, WifiChannels.width("CN", 165))
        val cn = WifiChannels.change(WifiBand.GHZ5, "CN")!!
        assertEquals(
            mapOf("band" to "5g", "channel" to "36", "htmode" to "VHT80", "channels" to "36 40 44 48 149 153 157 161 165", "acs_exclude_dfs" to "1"),
            cn.set,
        )
        assertEquals("149", WifiChannels.change(WifiBand.GHZ5, "BD")!!.set["channel"])
        assertEquals("36 40 44 48", WifiChannels.change(WifiBand.GHZ5, null)!!.set["channels"])
        assertNull(WifiChannels.change(WifiBand.GHZ5, "00"))
        val g = WifiChannels.change(WifiBand.GHZ24, "00")!!
        assertEquals(mapOf("band" to "2g", "channel" to "6", "htmode" to "HT20"), g.set)
        assertEquals(listOf("channels", "acs_exclude_dfs"), g.delete)
    }

    // ------------------------------------------------- flows, a fake rpcd

    private lateinit var server: MockWebServer
    private val calls = mutableListOf<Pair<String, JSONObject>>()
    private var lockReply: (Int) -> JSONObject = { reading(1) }
    private var wireless = JSONObject()
    private var dropReload = false
    private var setReply: String? = null

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            private var gets = 0
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == UbusClient.PANEL_FINGERPRINT) return MockResponse().setBody("'require mu300.common as M';\n")
                val req = JSONObject(request.body.readUtf8())
                val p = req.getJSONArray("params")
                val name = p.getString(1) + "." + p.getString(2)
                fun result(o: JSONObject) = MockResponse().setBody(
                    JSONObject().put("jsonrpc", "2.0").put("id", req.get("id")).put("result", JSONArray(listOf(0, o))).toString(),
                )
                if (name == "session.login") return result(JSONObject().put("ubus_rpc_session", "s".repeat(32)))
                val args = p.getJSONObject(3)
                calls += name to args
                return when (name) {
                    "mu300dash.lock_set" -> result(
                        setReply?.let { JSONObject(it) } ?: JSONObject("""{"ok":1,"started":1,"queued":0}""").apply { if (args.getString("kind") != "reset") put("job", "aB3dE5gH9k") },
                    )
                    "mu300dash.lock_job" -> result(JSONObject("""{"state":"done","ok":1,"error":null}"""))
                    "mu300dash.lock_get" -> result(lockReply(gets++))
                    "uci.get" -> if (args.getString("config") == "wireless") result(JSONObject().put("values", wireless)) else result(JSONObject())
                    "network.reload" -> if (dropReload) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) else result(JSONObject())
                    else -> result(JSONObject())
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
    fun bandLockIsConfirmedByTheReading() = runTest {
        // the first reading after the restart can still be the old one
        lockReply = { i -> if (i < 2) reading(10) else reading(11, nr = "41,78") }
        val gw = gateway()
        val out = gw.changeLock("nr", "41,78", gw.lockGet(), pause = noWait)
        assertTrue(out is LockOutcome.Confirmed)
        assertEquals(listOf(41, 78), out.state?.nrLocked)
        val set = calls.first { it.first == "mu300dash.lock_set" }.second
        assertEquals("nr", set.getString("kind"))
        assertEquals("41,78", set.getString("val"))
    }

    @Test
    fun automaticIsAnEmptyValue() = runTest {
        lockReply = { i -> if (i == 0) reading(10, lte = "3") else reading(11) }
        val gw = gateway()
        assertTrue(gw.changeLock("lte", "", gw.lockGet(), pause = noWait) is LockOutcome.Confirmed)
        assertEquals("", calls.first { it.first == "mu300dash.lock_set" }.second.getString("val"))
    }

    @Test
    fun aU30AirsWholeLteTableIsNoLock() {
        // read on a U30 Air with nothing locked
        val l = Cooling.lock(JSONObject("""{"auto_apply":1,"ts":1797530990,"mode":{"label":"auto","work":"134"},"endc":"1",
            "lte":{"locked":"34,39,40,41,1,3,5,8","raw":"0,450,0,149,0"},"nr":{"locked":"","raw":"0,0,0"},"cell":"","cells":[],
            "caps":{"nr":"1,5,6,8,28,41,78","lte":"1,2,3,4,5,7,8,12,17,20,28,34,38,39,40,41,42,43,66"}}"""))
        assertEquals(emptyList<Int>(), l.lteLocked)
        assertEquals(listOf(1, 3, 5, 8, 34, 39, 40, 41), l.lteBands)
        assertEquals(listOf(1, 5, 8, 28, 41, 78), l.nrBands)
    }

    @Test
    fun sim2LocksAreAskedForWithoutAWrite() = runTest {
        lockReply = { reading(40) }
        setReply = """{"ok":0,"error":"None of these bands is supported by this modem"}"""
        assertTrue(gateway().locksNrOnSim2())
        assertEquals("999", calls.first { it.first == "mu300dash.lock_set" }.second.getString("val"))
        setReply = """{"ok":0,"error":"Band, mode and cell locks are not supported for SIM2 yet"}"""
        assertFalse(gateway().locksNrOnSim2())
        // a backend from before it refused: it starts a job, whose helper refuses SIM2
        setReply = null
        assertFalse(gateway().locksNrOnSim2())
    }

    private fun reset(state: String, ts: Long, end: Long, error: String? = null) =
        ""","reset":{"state":"$state","ts":$ts,"end":$end,"pid":7${error?.let { ",\"error\":\"$it\"" } ?: ""}}"""

    @Test
    fun resetWaitsForItsOwnResult() = runTest {
        lockReply = { i ->
            when (i) {
                0 -> reading(40, lte = "3", extra = reset("ok", 20, 30))     // an earlier reset's
                1 -> reading(40, lte = "3", extra = reset("running", 50, 50))
                2 -> reading(40, lte = "3", extra = reset("ok", 50, 80))     // the old locks are still in the cache
                else -> reading(80, extra = reset("ok", 50, 80))
            }
        }
        val out = gateway().resetLocks(noWait)
        assertTrue(out is LockOutcome.Confirmed)
        assertEquals(emptyList<Int>(), out.state?.lteLocked)
        assertEquals(4, calls.count { it.first == "mu300dash.lock_get" })
    }

    @Test
    fun aFailedResetSaysWhy() = runTest {
        lockReply = { i -> if (i == 0) reading(40) else reading(40, extra = reset("failed", 50, 60, "The modem refused a write")) }
        val out = gateway().resetLocks(noWait)
        assertEquals("The modem refused a write", (out as LockOutcome.Failed).reason)
    }

    private fun wirelessConfig(sta: Boolean = false) = JSONObject(
        """{"radio1":{".type":"wifi-device",".name":"radio1","band":"5g","channel":"36","htmode":"VHT80","country":"CN","channels":"36 40"},
            "ap0":{".type":"wifi-iface","device":"radio1","mode":"ap","ifname":"wlan0","ssid":"U30","key":"secret123","encryption":"psk2"}
            ${if (sta) ""","up":{".type":"wifi-iface","device":"radio1","mode":"sta"}""" else ""}}""",
    )

    @Test
    fun hotspotBandChange() = runTest {
        wireless = wirelessConfig()
        dropReload = true // the phone is on the hotspot: the answer is lost with it
        val gw = gateway()
        val w = gw.wifiConfig()!!
        assertEquals("radio1", w.radio)
        assertEquals(WifiBand.GHZ5, w.band)
        assertFalse(w.shared)
        gw.setWifiRadio(w, WifiChannels.change(WifiBand.GHZ24, w.country)!!)
        val set = calls.first { it.first == "uci.set" }.second
        assertEquals("radio1", set.getString("section"))
        assertEquals("2g", set.getJSONObject("values").getString("band"))
        // only what is there is deleted: rpcd answers "not found" for the rest
        val del = calls.first { it.first == "uci.delete" }.second
        assertEquals("[\"channels\"]", del.getJSONArray("options").toString())
        assertEquals(listOf("uci.set", "uci.delete", "uci.commit"), calls.map { it.first }.filter { it.startsWith("uci.") && it != "uci.get" })
    }

    @Test
    fun aRadioSharedWithAWifiClient() = runTest {
        wireless = wirelessConfig(sta = true)
        assertTrue(gateway().wifiConfig()!!.shared)
    }
}
