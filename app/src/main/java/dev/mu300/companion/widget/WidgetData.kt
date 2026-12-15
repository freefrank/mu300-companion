package dev.mu300.companion.widget

import dev.mu300.companion.data.Fmt
import dev.mu300.companion.data.Status
import dev.mu300.companion.data.dbl
import dev.mu300.companion.data.int
import dev.mu300.companion.data.long
import dev.mu300.companion.data.str
import org.json.JSONObject

/** What the widget shows; kept as JSON in the widget's Glance state. */
data class WidgetData(
    val configured: Boolean = false,
    val online: Boolean = false,
    val name: String? = null,
    val down: Double? = null,
    val up: Double? = null,
    val today: Long? = null,
    val cycleUsed: Long? = null,
    val cap: Long? = null,
    val clients: Int? = null,
    /** The SoC's temperature; [temp] is the fallback (CPU or hottest zone) of an older snapshot or another board. */
    val soc: Double? = null,
    val temp: Double? = null,
    val rat: String? = null,
    val band: String? = null,
    val rsrp: Double? = null,
    val bars: Int = 0,
    val operator: String? = null,
    val battery: Int? = null,
    val charging: Boolean = false,
    val full: Boolean = false,
    val updatedAt: Long = 0,
    val error: String? = null,
    val refreshing: Boolean = false,
) {
    fun toJson(): String = JSONObject().apply {
        put("configured", configured); put("online", online)
        put("name", name); put("down", down); put("up", up)
        put("today", today); put("cycleUsed", cycleUsed); put("cap", cap)
        put("clients", clients); put("soc", soc); put("temp", temp); put("rat", rat); put("band", band)
        put("rsrp", rsrp); put("bars", bars); put("operator", operator)
        put("battery", battery); put("charging", charging); put("full", full)
        put("updatedAt", updatedAt); put("error", error); put("refreshing", refreshing)
    }.toString()

    companion object {
        fun fromJson(s: String?): WidgetData {
            if (s.isNullOrEmpty()) return WidgetData()
            return try {
                val o = JSONObject(s)
                WidgetData(
                    configured = o.optBoolean("configured"),
                    online = o.optBoolean("online"),
                    name = o.str("name"),
                    down = o.dbl("down"),
                    up = o.dbl("up"),
                    today = o.long("today"),
                    cycleUsed = o.long("cycleUsed"),
                    cap = o.long("cap"),
                    clients = o.int("clients"),
                    soc = o.dbl("soc"),
                    temp = o.dbl("temp"),
                    rat = o.str("rat"),
                    band = o.str("band"),
                    rsrp = o.dbl("rsrp"),
                    bars = o.optInt("bars"),
                    operator = o.str("operator"),
                    battery = o.int("battery"),
                    charging = o.optBoolean("charging"),
                    full = o.optBoolean("full"),
                    updatedAt = o.optLong("updatedAt"),
                    error = o.str("error"),
                    refreshing = o.optBoolean("refreshing"),
                )
            } catch (e: Exception) {
                WidgetData()
            }
        }

        fun from(s: Status, rates: Pair<Double, Double>?, now: Long = System.currentTimeMillis()) = WidgetData(
            configured = true,
            online = true,
            name = s.hostname ?: s.model,
            down = rates?.first,
            up = rates?.second,
            today = s.traffic?.today,
            cycleUsed = s.traffic?.used,
            cap = s.traffic?.cap?.takeIf { it > 0 },
            clients = s.wifi.clientCount,
            soc = s.temps.soc,
            temp = s.temps.hottest ?: s.temps.main,
            rat = s.cell?.let { Fmt.ratLabel(it) },
            band = s.cell?.let { Fmt.bandLabel(it) },
            rsrp = s.cell?.rsrp,
            bars = Fmt.bars(s.cell?.rsrp),
            operator = s.cell?.operator,
            battery = s.power?.takeIf { it.present }?.capacity,
            charging = s.power?.status?.lowercase() == "charging",
            full = s.power?.status?.lowercase() == "full",
            updatedAt = now,
        )
    }
}
