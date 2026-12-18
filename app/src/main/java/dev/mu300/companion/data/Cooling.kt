package dev.mu300.companion.data

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/*
 * What the Cooling card reads and changes. Shapes follow openwrt/luci-app-mu300: rpcd/mu300dash m_lock_get /
 * m_lock_set / m_lock_job, unisoc-modem/lock (do_get, emit_state, job_write), unisoc-modem/power get and
 * mu300-cpu status --json.
 */

/**
 * The network mode and EN-DC as the modem's last reading has them (mu300dash lock_get). [mode] is
 * auto|auto152|4g|sa|nsa; [endc] is null when the modem gave no reading. Without a reading, [busy] says one is
 * running in the background (after a reboot) and [error] why there is none.
 */
data class LockState(
    val mode: String?,
    val endc: Boolean?,
    val ts: Long?,
    val busy: Boolean,
    val error: String?,
    /** The bands that can be locked, and the locked ones (empty: automatic). */
    val nrBands: List<Int> = emptyList(),
    val lteBands: List<Int> = emptyList(),
    val nrLocked: List<Int> = emptyList(),
    val lteLocked: List<Int> = emptyList(),
    val cells: List<LockedCell> = emptyList(),
    /** How the last "everything back to automatic" went. */
    val reset: LockReset? = null,
) {
    val known: Boolean get() = mode != null

    fun bands(rat: Rat) = if (rat == Rat.NR) nrBands else lteBands

    fun locked(rat: Rat) = if (rat == Rat.NR) nrLocked else lteLocked

    /** The locked cells whose band is not among [bands]: with both locks the modem finds no cell of that RAT. */
    fun cellsOutside(rat: Rat, bands: Collection<Int>): List<LockedCell> =
        if (bands.isEmpty()) emptyList() else cells.filter { c -> c.rat == rat && c.band?.let { it !in bands } == true }
}

/** lock_get's "reset" (reset_result): running, ok, failed or interrupted; [ts] its start and [end] its last word. */
data class LockReset(val state: String, val ts: Long, val end: Long, val error: String?)

/** lock_set's answer: the job to follow (lock_job), and whether another change still holds the radio. */
data class LockStart(val job: String?, val queued: Boolean)

/** lock_job: queued, running, done or error, with the reason of an error. */
data class LockJob(val state: String, val error: String?) {
    val done: Boolean get() = state == "done"
    val failed: Boolean get() = state == "error"
}

/** CPU0's low latency (its idle states off): costs power, so the card offers to turn it off. */
data class LowLatency(val supported: Boolean, val on: Boolean)

/** How a lock change ended. [state] is the last reading, for the chips. */
sealed interface LockOutcome {
    val state: LockState?

    data class Confirmed(override val state: LockState) : LockOutcome
    data class Failed(val reason: String, override val state: LockState?) : LockOutcome
    /** The job did not end, or the reading did not show the change, in the time upstream's page waits. */
    data class Unconfirmed(override val state: LockState?) : LockOutcome
}

object Cooling {
    val MODES = listOf("auto", "auto152", "4g", "sa", "nsa")

    /** thermal-guard's alarm (SoC 85 °C, battery 50 °C) and where the card starts to warn. */
    const val SOC_HOT = 85.0
    const val SOC_WARN = 75.0
    const val BATTERY_HOT = 50.0
    const val BATTERY_WARN = 45.0

    /** How close a reading is to thermal-guard's alarm. */
    enum class Level { OK, WARN, HOT }

    /** The level of a chip reading (SoC, CPU, modem, board, hottest): thermal-guard alarms on any zone at 85 °C. */
    fun chipLevel(c: Double?): Level = level(c, SOC_WARN, SOC_HOT)

    fun batteryLevel(c: Double?): Level = level(c, BATTERY_WARN, BATTERY_HOT)

    private fun level(c: Double?, warn: Double, hot: Double) = when {
        c == null -> Level.OK
        c >= hot -> Level.HOT
        c >= warn -> Level.WARN
        else -> Level.OK
    }

    private val JOB_ID = Regex("[A-Za-z0-9]{10}")

    fun lock(o: JSONObject): LockState {
        // a refusal of the call itself (ok:0); a reading never carries ok
        if (o.has("ok") && o.optInt("ok", 1) == 0) {
            return LockState(null, null, null, o.optInt("busy") == 1, o.str("error") ?: "Refused")
        }
        val reset = o.optJSONObject("reset")?.let { r ->
            r.str("state")?.let { LockReset(it, r.long("ts") ?: 0, r.long("end") ?: 0, r.str("error")) }
        }
        val mode = o.optJSONObject("mode")?.str("label")
        if (mode == null) {
            // {"busy":1,"error":...}, {"auto_apply":..,"error":"Lock cache unavailable"}, {"error":"Lock read failed"}
            return LockState(null, null, null, o.optInt("busy") == 1, o.str("error") ?: "No lock reading", reset = reset)
        }
        // upstream's page: only "1" is on; an empty reading is unknown
        val endc = o.str("endc")?.let { it == "1" }
        val caps = o.optJSONObject("caps")
        val nr = Bands.lockable(Rat.NR, caps?.str("nr"))
        val lteNow = o.optJSONObject("lte")
        val lte = Bands.wholeLte(lteNow?.str("raw")) ?: Bands.lockable(Rat.LTE, caps?.str("lte"))
        return LockState(
            mode, endc, o.long("ts"), busy = false, error = null,
            nrBands = nr,
            lteBands = lte,
            nrLocked = Bands.locked(o.optJSONObject("nr")?.str("locked"), nr),
            lteLocked = Bands.locked(lteNow?.str("locked"), lte),
            cells = o.optJSONArray("cells").strings().mapNotNull { Bands.lockedCell(it) },
            reset = reset,
        )
    }

    fun start(o: JSONObject) = LockStart(
        job = o.str("job")?.takeIf { JOB_ID.matches(it) },
        queued = o.optInt("queued") == 1,
    )

    /** queued and running carry ok:0 too: the state says how it goes, ok alone means nothing here. */
    fun job(o: JSONObject): LockJob {
        val state = o.str("state") ?: return LockJob("error", o.str("error") ?: "Lock change failed")
        return LockJob(state, o.str("error"))
    }

    /** power_get's battery temperature, which power_supply gives in tenths of a degree; null without a battery. */
    fun batteryTemp(power: JSONObject?): Double? = power?.optJSONObject("battery")?.dbl("temp")?.div(10.0)

    fun hasBattery(power: JSONObject?): Boolean = power?.optJSONObject("battery") != null

    fun lowLatency(cpu: JSONObject?): LowLatency? = cpu?.optJSONObject("lowlatency")?.let {
        LowLatency(supported = it.optInt("supported") == 1, on = it.optInt("saved") == 1 || it.optInt("active") == 1)
    }

    /** The power profile whose knobs are in force: power_get's profile, plugged when it names none of the three. */
    fun activeProfile(power: JSONObject?): String =
        power?.str("profile")?.takeIf { it == "plugged" || it == "battery" || it == "saver" } ?: "plugged"

    fun wifiIdle(power: JSONObject?): Int? =
        power?.optJSONObject("conf")?.optJSONObject(activeProfile(power))?.int("WIFI_IDLE")

    fun chargeLimit(power: JSONObject?): Int? = power?.optJSONObject("conf")?.int("CHARGE_TO")

    /** Whether [l] shows the change to [value]: EN-DC by its value, the others only in a reading newer than [beforeTs]. */
    fun shows(kind: String, value: String, l: LockState, beforeTs: Long?): Boolean {
        if (kind == "endc") return l.endc == (value == "on")
        if (beforeTs != null && (l.ts ?: 0) <= beforeTs) return false
        return when (kind) {
            "mode" -> l.mode == value
            "nr", "lte" -> {
                val rat = if (kind == "nr") Rat.NR else Rat.LTE
                // the backend leaves out what the modem cannot lock, and every band locked is no lock
                val want = value.split(',').mapNotNull { it.toIntOrNull() }.filter { it in l.bands(rat) }.toSet()
                l.locked(rat).toSet() == (if (want.size == l.bands(rat).size) emptySet() else want)
            }
            "cell" -> when (value) {
                "off" -> l.cells.isEmpty()
                "off-nr" -> l.cells.none { it.rat == Rat.NR }
                "off-lte" -> l.cells.none { it.rat == Rat.LTE }
                else -> l.cells.any { it.key == value }
            }
            else -> true
        }
    }

    const val JOB_TRIES = 170      // x 2.5 s: the backend's own limit is 420 s
    const val READBACK_TRIES = 40  // x 2.5 s, as upstream's page
    const val RESET_TRIES = 60     // x 2.5 s, as upstream's page
}

/** [block], with a failure as null; cancellation still cancels. */
internal suspend fun <T> quiet(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}
