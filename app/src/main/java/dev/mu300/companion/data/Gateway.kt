package dev.mu300.companion.data

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** A refusal from the panel's backend ({"ok":0,"error":...}); [busy] when the modem or radio is in use. */
class ActionException(message: String, val busy: Boolean) : Exception(message)

data class WifiConfig(
    val section: String,
    val ssid: String,
    val key: String,
    val encryption: String?,
    /** The radio's uci section, its band and country; null where the configuration does not name them. */
    val radio: String? = null,
    val band: WifiBand? = null,
    val country: String? = null,
    /** The options the radio's section has now (one that is not there cannot be deleted). */
    val radioOptions: Set<String> = emptySet(),
    /** A Wi-Fi client runs on the same radio: its network decides the channel, so the band is not the app's to change. */
    val shared: Boolean = false,
)

/**
 * The MU300 control panel's backend (rpcd objects mu300dash and mu300rates) plus the uci bits the app edits.
 * Method names and parameters are those of openwrt/luci-app-mu300 (rpcd/mu300dash, acl.d/luci-app-mu300.json).
 */
class Gateway(val creds: Credentials, private val client: UbusClient) {

    suspend fun login() = client.login()

    suspend fun status(): Status = Parser.status(client.call("mu300dash", "status"))

    suspend fun netdev(): Map<String, Pair<Long, Long>> =
        Parser.netdev(client.call("mu300rates", "netdev").optString("data"))

    /** Two counter reads [gapMs] apart, for a background snapshot (the widget). */
    suspend fun rateOnce(device: String?, gapMs: Long = 1500): Pair<Double, Double>? {
        val dev = device ?: return null
        val m = RateMeter()
        val a = netdev()[dev] ?: return null
        m.sample(a.first, a.second, System.currentTimeMillis())
        delay(gapMs)
        val b = netdev()[dev] ?: return null
        return m.sample(b.first, b.second, System.currentTimeMillis())
    }

    /** mu300dash act: radio|wifi on/off, data up/down, roaming on/off, modem-reset, reboot, poweroff. */
    suspend fun act(op: String, arg: String? = null): JSONObject =
        checked(client.call("mu300dash", "act", JSONObject().put("op", op).apply { arg?.let { put("arg", it) } }))

    suspend fun get(method: String): JSONObject = client.call("mu300dash", method)

    suspend fun set(method: String, params: JSONObject): JSONObject = checked(client.call("mu300dash", method, params))

    /** The modem's network mode and EN-DC from the backend's cache; [fresh] reads the modem (up to 12 s). */
    suspend fun lockGet(fresh: Boolean = false): LockState =
        Cooling.lock(client.call("mu300dash", "lock_get", JSONObject().put("fresh", if (fresh) "1" else "0")))

    /**
     * Changes the network mode (kind "mode": a radio stack restart, about 30 s without cellular), EN-DC (kind
     * "endc", on|off), a band lock ("nr" or "lte": "78,41", empty for automatic) or a cell lock ("cell":
     * "nr:627264,101", off-nr, off-lte), the last two with the same restart, as upstream's Locks page does: lock_set, then lock_job until the apply has ended, then lock_get
     * until the reading shows it. A refusal of lock_set itself (SIM2, dual-SIM switching, busy) is thrown as an
     * [ActionException]. [before] is the reading shown before the change: a new mode counts only in a newer reading
     * (the device's clock on both sides, never the phone's).
     */
    suspend fun changeLock(
        kind: String,
        value: String,
        before: LockState?,
        onQueued: () -> Unit = {},
        pause: suspend (Long) -> Unit = { delay(it) },
    ): LockOutcome {
        val start = Cooling.start(set("lock_set", JSONObject().put("kind", kind).put("val", value)))
        if (start.queued) onQueued()
        start.job?.let { id ->
            var tries = 0
            while (true) {
                pause(if (tries == 0) 1500 else 2500)
                // a lost reply (Wi-Fi hiccup) is asked again; only the job's own error ends it
                val j = quiet { Cooling.job(client.call("mu300dash", "lock_job", JSONObject().put("id", id))) }
                if (j?.done == true) break
                if (j?.failed == true) return LockOutcome.Failed(j.error ?: "Lock change failed", quiet { lockGet() })
                if (++tries >= Cooling.JOB_TRIES) return LockOutcome.Unconfirmed(quiet { lockGet() })
            }
        }
        var last: LockState? = null
        repeat(Cooling.READBACK_TRIES) { i ->
            if (i > 0 || start.job == null) pause(if (i == 0) 1500 else 2500)
            val l = quiet { lockGet() }
            if (l != null && l.known) {
                last = l
                if (Cooling.shows(kind, value, l, before?.ts)) return LockOutcome.Confirmed(l)
            }
        }
        return LockOutcome.Unconfirmed(last)
    }

    /**
     * Every lock back to automatic with one radio restart (kind "reset"). It has no job: the backend verifies it and
     * reports in lock_get's "reset", where a result is new when it ended after the one from before.
     */
    suspend fun resetLocks(pause: suspend (Long) -> Unit = { delay(it) }): LockOutcome {
        val prevEnd = lockGet().reset?.end ?: 0
        set("lock_set", JSONObject().put("kind", "reset").put("val", "auto"))
        var last: LockState? = null
        repeat(Cooling.RESET_TRIES) { i ->
            pause(if (i == 0) 1500 else 2500)
            val l = quiet { lockGet() } ?: return@repeat
            if (l.known) last = l
            val r = l.reset?.takeIf { it.end > prevEnd && it.state != "running" } ?: return@repeat
            if (r.state != "ok") return LockOutcome.Failed(r.error ?: "Reset failed", last)
            // only a reading taken since the reset began shows the cleared locks
            if (l.known && (l.ts ?: 0) >= r.ts) return LockOutcome.Confirmed(l)
        }
        return LockOutcome.Unconfirmed(last)
    }

    /**
     * Whether the backend locks NR bands and cells on SIM2 (upstream PR 460; LTE, the mode and the reset stay refused
     * there). No reading says so, so it is asked for a band no modem has: a backend that takes SIM2 refuses the band,
     * an older one refuses SIM2, and neither writes anything. Only to be asked while SIM2 is in use.
     */
    suspend fun locksNrOnSim2(): Boolean {
        // without a reading the backend has no capabilities to refuse the band by
        if (!lockGet().known) return false
        return try {
            set("lock_set", JSONObject().put("kind", "nr").put("val", "999"))
            false
        } catch (e: ActionException) {
            e.message == "None of these bands is supported by this modem"
        }
    }

    /** The SIM in use and the dual-SIM switch (mu300dash sim_get); null where the device has no SIM choice. */
    suspend fun simGet(): SimState? = Sim.state(client.call("mu300dash", "sim_get"))

    /**
     * mu300dash sim_set: op default (next boot), hot (live switching on/off; channels open at the next boot) or
     * switch (now, run detached on the device: answers {"ok":1,"started":1}). A refusal is an [ActionException].
     */
    suspend fun simSet(op: String, value: String): JSONObject =
        set("sim_set", JSONObject().put("op", op).put("value", value))

    /**
     * A live switch to SIM [n], followed until it has ended (the backend bounds it to 300 s); [onReading] sees each
     * reading on the way. The answer is the last reading; null when none came back in time.
     */
    suspend fun switchSim(
        n: Int,
        onReading: (SimState) -> Unit = {},
        pause: suspend (Long) -> Unit = { delay(it) },
    ): SimState? {
        simSet("switch", n.toString())
        var last: SimState? = null
        repeat(Sim.POLL_TRIES) {
            pause(Sim.POLL_MS)
            // the gateway's own LAN stays up, but a reply can still be lost: ask again
            val s = quiet { simGet() } ?: return@repeat
            last = s
            onReading(s)
            if (Sim.settled(s)) return s
        }
        return last
    }

    suspend fun wifiConfig(): WifiConfig? {
        val values = client.call("uci", "get", JSONObject().put("config", "wireless")).optJSONObject("values")
            ?: return null
        val aps = values.keys().asSequence().toList()
            .mapNotNull { n -> values.optJSONObject(n)?.let { n to it } }
            .filter { it.second.optString(".type") == "wifi-iface" && it.second.optString("mode") == "ap" }
        // the access point as the platform picks it (opt/mu300/lib/hotspot-ap.sh): unisoc_modem.main.wifi_iface when
        // set, else the ap on the Wi-Fi device, else the only ap; never a client (sta) section
        val um = runCatching {
            client.call("uci", "get", JSONObject().put("config", "unisoc_modem").put("section", "main"))
                .optJSONObject("values")
        }.getOrNull()
        val pinned = um?.str("wifi_iface")
        val device = um?.str("wifi_device") ?: "wlan0"
        val sec = when {
            pinned != null -> aps.firstOrNull { it.first == pinned }
            else -> aps.firstOrNull { it.second.optString("ifname") == device } ?: aps.singleOrNull()
        } ?: return null
        val radio = sec.second.str("device")
        val dev = radio?.let { values.optJSONObject(it) }?.takeIf { it.optString(".type") == "wifi-device" }
        val shared = values.keys().asSequence().mapNotNull { values.optJSONObject(it) }.any {
            it.optString(".type") == "wifi-iface" && it.str("device") == radio && it.optString("mode") == "sta" &&
                it.optString("disabled") != "1"
        }
        return WifiConfig(
            radio = radio.takeIf { dev != null },
            band = WifiBand.of(dev?.str("band") ?: dev?.str("hwmode")),
            country = dev?.str("country"),
            radioOptions = dev?.keys()?.asSequence()?.filterNot { it.startsWith(".") }?.toSet().orEmpty(),
            shared = shared,
            section = sec.first,
            ssid = sec.second.optString("ssid"),
            key = sec.second.optString("key"),
            encryption = sec.second.str("encryption"),
        )
    }

    /** Changes the hotspot's name and password; netifd reloads Wi-Fi after the commit. */
    suspend fun setWifi(section: String, ssid: String, key: String) {
        val values = JSONObject().put("ssid", ssid)
        if (key.isNotEmpty()) values.put("key", key)
        try {
            client.call("uci", "set", JSONObject().put("config", "wireless").put("section", section).put("values", values))
            client.call("uci", "commit", JSONObject().put("config", "wireless"))
        } catch (e: Exception) {
            // staged changes left in the session would make the platform refuse the hotspot switch ("unsaved changes")
            runCatching { client.call("uci", "revert", JSONObject().put("config", "wireless")) }
            throw e
        }
        // committed: a failed reload is reported (the settings apply at the next Wi-Fi restart)
        client.call("network", "reload")
    }

    /**
     * Moves the hotspot to [change] (WifiChannels.change). The access point restarts, so on a phone that is its client
     * the reload's answer can get lost with the connection: after the commit only a refusal counts as a failure.
     */
    suspend fun setWifiRadio(w: WifiConfig, change: RadioChange) {
        val radio = w.radio ?: throw UbusException("The hotspot's radio is not in the wireless configuration")
        val gone = change.delete.filter { it in w.radioOptions }
        fun at() = JSONObject().put("config", "wireless").put("section", radio)
        try {
            client.call("uci", "set", at().put("values", JSONObject(change.set)))
            if (gone.isNotEmpty()) client.call("uci", "delete", at().put("options", JSONArray(gone)))
            client.call("uci", "commit", JSONObject().put("config", "wireless"))
        } catch (e: Exception) {
            runCatching { client.call("uci", "revert", JSONObject().put("config", "wireless")) }
            throw e
        }
        try {
            client.call("network", "reload")
        } catch (e: UbusException) {
            throw e
        } catch (e: IOException) {
            // the connection went with the access point
        }
    }

    companion object {
        fun baseUrl(c: Credentials) = (if (c.https) "https://" else "http://") + hostPart(c.host)

        // an IPv6 literal gets brackets; "host:port" stays as it is
        private fun hostPart(h: String) = if (h.count { it == ':' } > 1 && !h.startsWith("[")) "[$h]" else h

        /** A gateway for [creds]; [onPin] receives the certificate fingerprint on a first HTTPS login. */
        fun open(context: Context?, creds: Credentials, onPin: (String) -> Unit = {}, timeoutSec: Long = 20): Gateway {
            val http = HttpFactory.client(context, creds.host, creds.https, creds.pin, onPin, timeoutSec)
            return Gateway(creds, UbusClient(baseUrl(creds), http, creds.username, creds.password))
        }

        fun checked(o: JSONObject): JSONObject {
            if (o.has("ok") && o.optInt("ok", 1) == 0) {
                throw ActionException(o.str("error") ?: "Refused", o.optInt("busy") == 1)
            }
            return o
        }
    }
}
