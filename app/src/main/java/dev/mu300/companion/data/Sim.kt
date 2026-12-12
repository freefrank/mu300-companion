package dev.mu300.companion.data

import org.json.JSONObject

/*
 * The SIM card in use and the dual-SIM switch, as upstream's Cellular > Dual SIM page has them: mu300dash sim_get
 * (mu300-sim status --json) and sim_set {op: default|hot|switch, value}. On a U30 Air the status comes from
 * mu300-sim-u30 (numbers for hot/available/busy), on an F50 or V50 from mu300-sim itself (booleans, no live switch).
 */

/**
 * [active] and [default] are SIM numbers (1 or 2), null when unknown. [available] is the backend's "a live switch can
 * start now": hot switching on, both channel groups opened at boot, nothing running. [busy] is a switch (or another
 * SIM change) in progress. [result] is the last switch's ending (idle, switching, switched, rolled_back, no_data,
 * no_data_kept, failed, reboot_required, restarting). [fallback] is why the last boot went back to SIM1, if it did.
 */
data class SimState(
    val active: Int?,
    val default: Int?,
    val hot: Boolean,
    val available: Boolean,
    val busy: Boolean,
    val phase: String,
    val result: String,
    val fallback: String?,
    val bootCheckLeft: Int?,
    val liveSwitch: Boolean,
) {
    /** A live switch to SIM [n] can start now (the panel's own condition for its button). */
    fun canSwitchTo(n: Int) = liveSwitch && hot && available && !busy && active != null && active != n
}

object Sim {
    val RESULTS = setOf(
        "idle", "switching", "switched", "rolled_back", "no_data", "no_data_kept", "failed", "reboot_required", "restarting",
    )

    /** sim_get's answer; null where the device has no SIM choice (a refusal, or no boot selection). */
    fun state(o: JSONObject): SimState? {
        if (o.optInt("ok", 0) != 1) return null
        val caps = o.optJSONObject("capabilities")
        if (caps != null && !caps.optBoolean("boot_selection", false)) return null
        return SimState(
            active = o.int("active")?.takeIf { it == 1 || it == 2 },
            default = o.int("default")?.takeIf { it == 1 || it == 2 },
            hot = flag(o, "hot"),
            available = flag(o, "available"),
            busy = flag(o, "busy"),
            phase = o.str("phase") ?: "idle",
            result = o.str("result")?.takeIf { it in RESULTS } ?: "idle",
            fallback = o.str("fallback"),
            bootCheckLeft = if (o.str("boot_check") == "waiting") o.int("boot_check_left") ?: 0 else null,
            liveSwitch = caps?.optBoolean("live_switch", false) ?: (o.optInt("supported") == 1),
        )
    }

    /** A switch has ended: nothing holds SIM control and the result is no longer "switching". */
    fun settled(s: SimState) = !s.busy && s.phase == "idle" && s.result != "switching"

    // mu300-sim-u30 prints 0/1, mu300-sim true/false
    private fun flag(o: JSONObject, k: String): Boolean = when (val v = o.opt(k)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v == "1" || v == "true"
        else -> false
    }

    const val POLL_MS = 2_000L
    const val POLL_TRIES = 165 // x 2 s: past the backend's own 300 s deadline
}
