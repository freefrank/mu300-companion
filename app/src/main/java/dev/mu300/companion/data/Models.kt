package dev.mu300.companion.data

import org.json.JSONArray
import org.json.JSONObject

/*
 * The control panel's status snapshot (mu300dash status: {info, cell, sig, cell_age, sig_age, refreshing}).
 * Shapes follow openwrt/luci-app-mu300/root/usr/libexec/unisoc-modem/dashboard-info and .../cell. Nearly every field
 * can be null (no battery, no SIM, modem restarting), so everything is optional.
 */

data class Temps(val soc: Double?, val cpu: Double?, val modem: Double?, val board: Double?, val hottest: Double?) {
    val main: Double? get() = soc ?: cpu ?: hottest
}

data class Power(
    val present: Boolean,
    val capacity: Int?,
    val status: String?,
    val watts: Double?,
    val volt: Double?,
)

data class TrafficSummary(val level: String?, val today: Long?, val used: Long?, val cap: Long?, val warn: Int?)

data class Wan(
    val up: Boolean,
    val uptime: Long?,
    val proto: String?,
    val apn: String?,
    val ip4: String?,
    val ip6: String?,
    val dns: String?,
    val roamingAllowed: Boolean,
    val roamingHeld: Boolean,
)

data class Client(
    val mac: String,
    val host: String?,
    val ip: String?,
    val signal: Int?,
    val tx: String?,
    val rx: String?,
    val connected: String?,
)

data class Wifi(
    val up: Boolean,
    val ssid: String?,
    val channel: String?,
    val band: String?,
    val width: String?,
    val encryption: String?,
    val clients: List<Client>,
    val clientCount: Int,
)

data class Cell(
    val rat: String,          // "nr", "lte" or "cesq" (the source of the signal reading)
    val nsa: Boolean,         // LTE anchor with an NR leg
    val band: Int?,
    val arfcn: Long?,
    val pci: Int?,
    val rsrp: Double?,
    val rsrq: Double?,
    val sinr: Double?,
    val bandwidth: String?,
    val operator: String?,
    val plmn: String?,
    val radioOn: Boolean?,
    val registered: Boolean?,
)

data class Status(
    val ts: Long,
    val uptime: Long,
    val hostname: String?,
    val model: String?,
    val firmware: String?,
    val kernel: String?,
    val cpuCount: Int,
    val cpuTotal: Long,
    val cpuIdle: Long,
    val memTotalKb: Long?,
    val memAvailKb: Long?,
    val temps: Temps,
    val power: Power?,
    val dataDevice: String?,
    val mobileRx: Long?,
    val mobileTx: Long?,
    val traffic: TrafficSummary?,
    val wan: Wan,
    val wifi: Wifi,
    val lanLeases: Int?,
    val lanIp: String?,
    val modemAlive: Boolean,
    val dataPaused: Boolean,
    val simState: String?,
    val conns: Int?,
    val update: String?,
    val cell: Cell?,
    val cellAge: Int,
    val refreshing: Boolean,
    /** The serving cells and the neighbours, for the band and cell locks. */
    val radio: Radio? = null,
) {
    val memUsedPct: Int?
        get() {
            val t = memTotalKb ?: return null
            val a = memAvailKb ?: return null
            if (t <= 0) return null
            return (((t - a) * 100) / t).toInt()
        }
}

object Parser {

    fun status(root: JSONObject): Status {
        // a refusal of the whole call (the backend's runtime directory is not safe, an unknown method...)
        if (root.has("ok") && root.optInt("ok", 1) == 0) {
            throw ActionException(root.str("error") ?: "The status call was refused", root.optInt("busy") == 1)
        }
        if (!root.has("info")) throw UbusException("The status reply has no snapshot")
        val info = root.optJSONObject("info") ?: JSONObject()
        if (info.has("error") && !info.has("ts")) throw UbusException(info.optString("error"))
        val cpu = info.optJSONObject("cpu") ?: JSONObject()
        val mem = info.optJSONObject("mem") ?: JSONObject()
        val t = info.optJSONObject("temps") ?: JSONObject()
        val p = info.optJSONObject("power")
        val net = info.optJSONObject("net") ?: JSONObject()
        val mobile = net.optJSONObject("mobile") ?: net.optJSONObject("sipa_eth0")
        val tr = info.optJSONObject("traffic")
        val wan = info.optJSONObject("wan") ?: JSONObject()
        val roam = wan.optJSONObject("roaming") ?: JSONObject()
        val wifi = info.optJSONObject("wifi") ?: JSONObject()
        val lan = info.optJSONObject("lan") ?: JSONObject()
        val modem = info.optJSONObject("modem") ?: JSONObject()
        val clients = wifi.optJSONArray("clients").objects().map { c ->
            Client(
                mac = c.optString("mac"),
                host = c.str("host"),
                ip = c.str("ip"),
                signal = c.int("signal"),
                tx = c.str("tx"),
                rx = c.str("rx"),
                connected = c.str("conn"),
            )
        }
        return Status(
            ts = info.optLong("ts"),
            uptime = info.optLong("uptime"),
            hostname = info.str("host"),
            model = info.str("model"),
            firmware = info.str("fw"),
            kernel = info.str("kernel"),
            cpuCount = cpu.optInt("n"),
            cpuTotal = cpu.optLong("total"),
            cpuIdle = cpu.optLong("idle"),
            memTotalKb = mem.long("total_kb"),
            memAvailKb = mem.long("avail_kb"),
            temps = Temps(t.dbl("soc"), t.dbl("cpu"), t.dbl("modem"), t.dbl("board"), t.dbl("hottest")),
            power = p?.let {
                Power(
                    present = it.optInt("present") == 1,
                    capacity = it.int("capacity"),
                    status = it.str("status"),
                    watts = it.dbl("w"),
                    volt = it.dbl("volt"),
                )
            },
            dataDevice = info.str("data_device"),
            mobileRx = mobile?.long("rx"),
            mobileTx = mobile?.long("tx"),
            traffic = tr?.let {
                TrafficSummary(it.str("level"), it.long("today"), it.long("used"), it.long("cap"), it.int("warn"))
            },
            wan = Wan(
                up = wan.optInt("up") == 1,
                uptime = wan.long("uptime"),
                proto = wan.str("proto"),
                apn = wan.str("apn"),
                ip4 = wan.str("ip4"),
                ip6 = wan.str("ip6"),
                dns = wan.str("dns"),
                roamingAllowed = roam.optInt("allowed", 1) == 1,
                roamingHeld = roam.optInt("held") == 1,
            ),
            wifi = Wifi(
                up = wifi.optInt("up") == 1,
                ssid = wifi.str("ssid"),
                channel = wifi.str("channel"),
                band = wifi.str("band"),
                width = wifi.str("width"),
                encryption = wifi.str("enc"),
                clients = clients,
                clientCount = wifi.optInt("clients_n", clients.size),
            ),
            lanLeases = lan.int("leases"),
            lanIp = lan.str("ip"),
            modemAlive = modem.optInt("alive") == 1,
            dataPaused = modem.optInt("data_paused") == 1,
            simState = modem.str("sim_state"),
            conns = info.int("conns"),
            update = info.str("update"),
            cell = cell(root.optJSONObject("sig"), root.optJSONObject("cell")),
            cellAge = root.optInt("cell_age", -1),
            refreshing = root.optInt("refreshing") == 1,
            radio = Bands.radio(root.optJSONObject("sig"), root.optJSONObject("cell")),
        )
    }

    /** The serving cell: the fast tier (sig.json) when present, the operator from the full tier (cell.json). */
    fun cell(sig: JSONObject?, full: JSONObject?): Cell? {
        val src = sig?.takeIf { it.has("sig_src") } ?: full?.takeIf { it.has("sig_src") } ?: return null
        val rat = src.optString("sig_src", "cesq")
        val s = src.optJSONObject("sig") ?: JSONObject()
        val lte = src.optJSONObject("lte")
        val nr = src.optJSONObject("nr")
        val op = (full ?: src).optJSONObject("operator")
        val reg = src.optJSONObject("reg")
        val reg5 = src.optJSONObject("reg5g")
        val regd = listOfNotNull(reg, reg5).map { it.optInt("stat", -1) }
        return Cell(
            rat = rat,
            nsa = rat == "nr" && lte != null && nr != null,
            band = s.int("band"),
            arfcn = s.long("arfcn") ?: s.long("earfcn"),
            pci = s.int("pci"),
            rsrp = s.dbl("rsrp"),
            rsrq = s.dbl("rsrq"),
            sinr = s.dbl("sinr"),
            bandwidth = s.str("bw_mhz")?.let { "$it MHz" } ?: s.str("bw"),
            operator = op?.str("name"),
            plmn = op?.str("plmn"),
            radioOn = src.int("cfun")?.let { it == 1 },
            registered = if (regd.isEmpty()) null else regd.any { it == 1 || it == 5 },
        )
    }

    /** /proc/net/dev as text -> interface -> (rx bytes, tx bytes). */
    fun netdev(text: String): Map<String, Pair<Long, Long>> {
        val out = LinkedHashMap<String, Pair<Long, Long>>()
        for (line in text.lineSequence()) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            val name = line.substring(0, i).trim()
            if (name.isEmpty() || name.contains(' ') || name.contains('|')) continue
            val f = line.substring(i + 1).trim().split(Regex("\\s+"))
            if (f.size < 9) continue
            val rx = f[0].toLongOrNull() ?: continue
            val tx = f[8].toLongOrNull() ?: continue
            out[name] = rx to tx
        }
        return out
    }
}

/** A JSON object's string field, null for absent, JSON null or empty. */
fun JSONObject.str(k: String): String? =
    if (!has(k) || isNull(k)) null else optString(k).takeIf { it.isNotEmpty() && it != "null" }

fun JSONObject.long(k: String): Long? = if (!has(k) || isNull(k)) null else when (val v = opt(k)) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull() ?: v.toDoubleOrNull()?.toLong()
    else -> null
}

fun JSONObject.int(k: String): Int? = long(k)?.toInt()

fun JSONObject.dbl(k: String): Double? = if (!has(k) || isNull(k)) null else when (val v = opt(k)) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it)?.toString() }
