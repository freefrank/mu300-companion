package dev.mu300.companion.data

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONObject

/** A refusal from the panel's backend ({"ok":0,"error":...}); [busy] when the modem or radio is in use. */
class ActionException(message: String, val busy: Boolean) : Exception(message)

data class WifiConfig(val section: String, val ssid: String, val key: String, val encryption: String?)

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
        return WifiConfig(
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
