package dev.mu300.companion.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address

/**
 * Finds the gateway without asking: the default-route gateway of each local network (Wi-Fi, USB, Ethernet), then
 * the addresses the MU300 project gives its boards (F50 192.168.77.1, U30 Air .78.1, V50 .79.1). Each candidate is
 * fingerprinted by a static file only the MU300 control panel serves, so no password is sent to a stranger.
 */
object GatewayDiscovery {

    enum class Kind { MU300_PANEL, OPENWRT, OTHER }

    data class Candidate(val host: String, val fromNetwork: Boolean, val network: Network?)

    data class Found(val host: String, val kind: Kind, val https: Boolean, val fromNetwork: Boolean)

    val KNOWN = listOf("192.168.77.1", "192.168.78.1", "192.168.79.1")

    const val FINGERPRINT = "/luci-static/resources/view/mu300/home.js"

    @SuppressLint("MissingPermission")
    fun candidates(context: Context, saved: String?): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            @Suppress("DEPRECATION")
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                val local = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)
                if (!local) continue
                val lp = cm.getLinkProperties(n) ?: continue
                lp.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway as? Inet4Address }
                    .forEach { gw ->
                        val h = gw.hostAddress ?: return@forEach
                        if (h != "0.0.0.0") out.putIfAbsent(h, Candidate(h, true, n))
                    }
            }
        }
        saved?.takeIf { it.isNotBlank() }?.let {
            out.putIfAbsent(it, Candidate(it, false, HttpFactory.networkFor(context, it)))
        }
        KNOWN.forEach { out.putIfAbsent(it, Candidate(it, false, HttpFactory.networkFor(context, it))) }
        return out.values.toList()
    }

    /** Probes every candidate at once; returns those that answered, the MU300 panel first. */
    suspend fun probe(candidates: List<Candidate>): List<Found> = coroutineScope {
        candidates.map { c -> async { probeOne(c) } }.awaitAll().filterNotNull()
            .sortedWith(compareBy<Found> { it.kind.ordinal }.thenBy { if (it.fromNetwork) 0 else 1 })
    }

    suspend fun discover(context: Context, saved: String?): List<Found> = probe(candidates(context, saved))

    private suspend fun probeOne(c: Candidate): Found? = withContext(Dispatchers.IO) {
        val client = HttpFactory.probeClient(c.network)
        // uhttpd may redirect http to https (redirect_https): OkHttp follows it and the final URL tells
        val panel = get(client, "http://${c.host}$FINGERPRINT")
        if (panel != null && panel.first == 200) {
            return@withContext Found(c.host, Kind.MU300_PANEL, panel.second, c.fromNetwork)
        }
        if (panel == null) {
            // nothing on port 80: maybe https only
            val s = get(client, "https://${c.host}$FINGERPRINT") ?: return@withContext null
            if (s.first == 200) return@withContext Found(c.host, Kind.MU300_PANEL, true, c.fromNetwork)
        }
        val https = panel?.second ?: true
        val scheme = if (https) "https" else "http"
        val ubus = try {
            val body = """{"jsonrpc":"2.0","id":1,"method":"call","params":["${UbusClient.ANON}","session","access",{}]}"""
            client.newCall(
                Request.Builder().url("$scheme://${c.host}/ubus")
                    .post(body.toRequestBody("application/json".toMediaType())).build()
            ).execute().use { it.code == 200 && it.body?.string()?.contains("\"jsonrpc\"") == true }
        } catch (e: Exception) {
            false
        }
        Found(c.host, if (ubus) Kind.OPENWRT else Kind.OTHER, https, c.fromNetwork)
    }

    /** (status code, ended on https) or null when nothing answered. */
    private fun get(client: OkHttpClient, url: String): Pair<Int, Boolean>? = try {
        client.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
            r.code to r.request.url.isHttps
        }
    } catch (e: Exception) {
        null
    }
}
