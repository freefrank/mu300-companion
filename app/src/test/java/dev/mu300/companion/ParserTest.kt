package dev.mu300.companion

import dev.mu300.companion.data.CpuMeter
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.data.Parser
import dev.mu300.companion.data.RateMeter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Samples follow the printf formats of unisoc-modem/dashboard-info and unisoc-modem/cell. */
class ParserTest {

    private val info = """
        {"ts":1764300000,"uptime":7260,"host":"mu300","model":"ZTE U30 Air","fw":"v2026.11.20","kernel":"6.18.4",
         "cpu":{"n":8,"total":100000,"idle":80000,"freqs":[614,1228]},
         "mem":{"total_kb":1400000,"avail_kb":700000},
         "storage":{"total_kb":1,"used_kb":1,"avail_kb":0},
         "temps":{"soc":46.5,"cpu":45.1,"modem":50.2,"board":39.0,"hottest":51.0},
         "power":{"present":1,"capacity":82,"status":"Charging","volt":4.12,"ua":512000,"w":2.11,"usb":1,"in_volt":5.01,"in_ua":900000,"in_w":4.5},
         "net":{"mobile":{"rx":123456789,"tx":2345678,"up":1},"sipa_eth0":{"rx":123456789,"tx":2345678,"up":1},"brlan":null,"wlan0":null,"usb0":null},
         "usblink":null,"data_device":"sipa_eth0","sim":null,
         "traffic":{"level":"ok","today":1073741824,"used":5368709120,"cap":21474836480,"warn":90,"clock":1},
         "wan":{"up":1,"uptime":3600,"proto":"dhcp","apn":"internet","ip4":"10.1.2.3","ip6":null,"dns":"8.8.8.8","roaming":{"allowed":1,"held":0}},
         "wifi":{"up":1,"ssid":"MU300","channel":"36","band":"5g","width":"80 MHz","country":"CN","enc":"psk2","hidden":null,"hostapd":1,
                 "clients":[{"mac":"aa:bb:cc:dd:ee:ff","host":"phone","ip":"192.168.78.100","signal":-48,"tx":"866.7 Mbit/s","rx":"780 Mbit/s","conn":"12 min"},
                            {"mac":"11:22:33:44:55:66","host":null,"ip":null,"signal":null,"tx":null,"rx":null,"conn":null}],"clients_n":2},
         "lan":{"leases":3,"ip":"192.168.78.1","list":[]},
         "modem":{"alive":1,"atd":1,"data_paused":0,"sim_state":"READY"},
         "capabilities":{"vpn":0,"dualboot":1,"bootlock":0},"update":null,"conns":42,
         "vpn":{"enabled":0,"engine":null,"up":0,"orphaned":0}}
    """.trimIndent()

    private val sig = """
        {"ts":1764300001,"cfun":1,"reg":{"stat":1,"tac":"1A2B","cid":"0123ABCD","act":13},"reg5g":null,"sig_src":"nr",
         "sig":{"band":78,"arfcn":627264,"pci":101,"rsrp":-88.0,"rsrq":-11.0,"sinr":14.5,"bw_mhz":100,"gnb":1,"cid":2,"ul_mcs":null,"dl_mcs":null,"ul_bler":null,"dl_bler":null},
         "lte":{"band":3,"earfcn":1650,"pci":7,"rsrp":-92,"rsrq":-10,"bw":"20","enb":1,"cid":2,"tac":"1A2B","ca":"","sinr":10,"dl_mcs":null,"ul_mcs":null,"dl_bler":null,"ul_bler":null},
         "nr":{"band":78,"arfcn":627264,"pci":101,"rsrp":-88.0,"rsrq":-11.0,"sinr":14.5,"bw_mhz":100,"gnb":1,"cid":2,"ul_mcs":null,"dl_mcs":null,"ul_bler":null,"dl_bler":null}}
    """.trimIndent()

    private val cell = """
        {"ts":1764299990,"cfun":1,"reg":{"stat":1,"tac":"1A2B","cid":"0123ABCD","act":13},"reg5g":null,
         "operator":{"name":"China Mobile","plmn":"46000","act":13},"sig_src":"lte","sig":{"band":3},"lte":null,"nr":null,
         "qos":null,"neigh":null,"ident":null,"msisdn":null,"msisdn_src":null}
    """.trimIndent()

    private fun status(sigJson: String? = sig, cellJson: String? = cell) = JSONObject(
        """{"info":$info,"cell":${cellJson ?: "null"},"sig":${sigJson ?: "null"},"cell_age":4,"sig_age":1,"refreshing":0}"""
    )

    @Test
    fun parsesTheDashboardSnapshot() {
        val s = Parser.status(status())
        assertEquals("ZTE U30 Air", s.model)
        assertEquals(46.5, s.temps.soc!!, 0.001)
        assertEquals(46.5, s.temps.main!!, 0.001)
        assertEquals(2, s.wifi.clientCount)
        assertEquals("phone", s.wifi.clients[0].host)
        assertNull(s.wifi.clients[1].host)
        assertEquals(1073741824L, s.traffic!!.today)
        assertEquals(21474836480L, s.traffic!!.cap)
        assertEquals("sipa_eth0", s.dataDevice)
        assertEquals(123456789L, s.mobileRx)
        assertTrue(s.wan.up)
        assertNull(s.wan.ip6)
        assertEquals(82, s.power!!.capacity)
        assertEquals(50, s.memUsedPct)
        assertEquals(42, s.conns)
    }

    @Test
    fun servingCellPrefersTheFastTierAndTakesTheOperatorFromTheFullOne() {
        val c = Parser.status(status()).cell!!
        assertEquals("nr", c.rat)
        assertTrue(c.nsa)
        assertEquals(78, c.band)
        assertEquals(-88.0, c.rsrp!!, 0.001)
        assertEquals("100 MHz", c.bandwidth)
        assertEquals("China Mobile", c.operator)
        assertEquals(true, c.registered)
        assertEquals("5G NSA", Fmt.ratLabel(c))
        assertEquals("n78", Fmt.bandLabel(c))
        assertEquals(3, Fmt.bars(c.rsrp))
    }

    @Test
    fun noRadioCacheYetMeansNoCell() {
        assertNull(Parser.status(status(null, null)).cell)
    }

    @Test
    fun nullBlocksDoNotBreakTheParser() {
        val bare = JSONObject(
            """{"info":{"ts":1,"uptime":2,"cpu":{"n":8,"total":1,"idle":1},"mem":{"total_kb":null,"avail_kb":null},
                "temps":{"soc":null,"cpu":null,"modem":null,"board":null,"hottest":40.0},"power":null,"net":{"mobile":null},
                "traffic":null,"wan":{"up":0},"wifi":{"up":0,"clients":[],"clients_n":0},"lan":{},"modem":{"alive":0}},
               "cell":{"ts":1,"error":"AT backend did not answer"},"sig":null,"cell_age":-1,"sig_age":-1,"refreshing":1}"""
        )
        val s = Parser.status(bare)
        assertNull(s.traffic)
        assertNull(s.power)
        assertNull(s.cell)
        assertNull(s.memUsedPct)
        assertEquals(40.0, s.temps.main!!, 0.001)
        assertFalse(s.wan.up)
        assertTrue(s.refreshing)
    }

    @Test
    fun parsesProcNetDev() {
        val text = """
            Inter-|   Receive                                                |  Transmit
             face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                lo:    1000      10    0    0    0     0          0         0     1000      10    0    0    0     0       0          0
            sipa_eth0: 987654321  700000    0    0    0     0          0         0 12345678   90000    0    0    0     0       0          0
            br-lan:12 1 0 0 0 0 0 0 34 1 0 0 0 0 0 0
        """.trimIndent()
        val m = Parser.netdev(text)
        assertEquals(987654321L to 12345678L, m["sipa_eth0"])
        assertEquals(12L to 34L, m["br-lan"])
        assertEquals(3, m.size)
    }

    @Test
    fun rateMeterUsesTheElapsedTimeAndSkipsCounterResets() {
        val r = RateMeter()
        assertNull(r.sample(1000, 100, 10_000))
        val (d, u) = r.sample(3000, 600, 12_000)!!
        assertEquals(1000.0, d, 0.001)
        assertEquals(250.0, u, 0.001)
        assertNull(r.sample(10, 10, 13_000)) // reset: counters went backwards
        assertEquals(990.0, r.sample(1000, 10, 14_000)!!.first, 0.001)
    }

    @Test
    fun cpuMeter() {
        val c = CpuMeter()
        assertNull(c.sample(1000, 900))
        assertEquals(75, c.sample(1400, 1000))
    }

    @Test
    fun formats() {
        assertEquals("1.00 GB", Fmt.bytes(1073741824))
        assertEquals("512 B", Fmt.bytes(512))
        assertEquals("1.50 MB/s", Fmt.rate(1572864.0))
        assertEquals("1.5" to "MB/s", Fmt.rateParts(1572864.0))
        assertEquals("766" to "B/s", Fmt.rateParts(766.0))
        assertEquals("129" to "MB/s", Fmt.rateParts(128.6 * 1048576))
        assertEquals("—" to "", Fmt.rateParts(null))
        assertEquals("2h 1m", Fmt.duration(7260))
        assertEquals("China Mobile", Fmt.operator("CHINA MOBILE"))
        assertEquals("Turkcell", Fmt.operator("Turkcell"))
    }
}
