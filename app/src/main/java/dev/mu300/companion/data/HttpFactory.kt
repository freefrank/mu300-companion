package dev.mu300.companion.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import okhttp3.OkHttpClient
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import javax.net.SocketFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Builds the HTTP clients the app talks to the gateway with.
 *
 * Two things matter on a phone:
 *  * the gateway usually has no internet of its own at first, so Android may route requests to it over mobile data;
 *    the client is bound to the network whose subnet holds the gateway's address.
 *  * the device's HTTPS certificate is self-signed, one per device. HTTPS is trust-on-first-use: the certificate's
 *    SHA-256 is kept at the first login and any other certificate is refused afterwards.
 */
object HttpFactory {

    fun client(
        context: Context?,
        host: String,
        https: Boolean,
        pin: String?,
        onPin: (String) -> Unit = {},
        timeoutSec: Long = 20,
    ): OkHttpClient {
        val b = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec + 5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            // a redirect would carry a POST with the password to wherever it points (OkHttp re-sends bodies on 307/308)
            .followRedirects(false)
            .followSslRedirects(false)
        // resolved for every new connection: the phone may join, leave or rejoin the gateway's Wi-Fi at any time
        context?.let { ctx -> b.socketFactory(GatewaySocketFactory(ctx.applicationContext, hostOnly(host))) }
        if (https) {
            val tm = TofuTrustManager(pin, onPin)
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }
            b.sslSocketFactory(ssl.socketFactory, tm)
            // the certificate is pinned by its fingerprint; its name is whatever the device made up
            b.hostnameVerifier { _, _ -> true }
        }
        return b.build()
    }

    /** A short-timeout client for probing candidate addresses; no TLS checks, it only reads a public static file. */
    fun probeClient(sockets: SocketFactory?): OkHttpClient {
        val tm = TofuTrustManager(null) {}
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }
        val b = OkHttpClient.Builder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .sslSocketFactory(ssl.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
        sockets?.let { b.socketFactory(it) }
        return b.build()
    }

    /** Sockets that reach the gateway over [network] and no other, also while a VPN is on. */
    fun socketsOn(context: Context, network: Network): SocketFactory = LocalSocketFactory(network.socketFactory) {
        context.getSystemService(ConnectivityManager::class.java)?.getLinkProperties(network)
            ?.linkAddresses.orEmpty().map { it.address }.toSet()
    }

    /** A Wi-Fi, Ethernet or USB network, for a gateway behind another router on the phone's LAN. */
    @SuppressLint("MissingPermission")
    fun localNetwork(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) ||
                c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_USB)
        }
    }

    /** The network whose own address range holds [host] (an IPv4 literal), or null. */
    @SuppressLint("MissingPermission")
    fun networkFor(context: Context, host: String): Network? {
        val target = ipv4(host) ?: return null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        for (n in cm.allNetworks) {
            val lp = cm.getLinkProperties(n) ?: continue
            if (lp.linkAddresses.any { la ->
                    val a = la.address
                    a is Inet4Address && sameSubnet(a, target, la.prefixLength)
                }
            ) return n
        }
        return null
    }

    /** "192.168.77.1:8080" -> "192.168.77.1"; an IPv6 literal is left alone. */
    fun hostOnly(h: String): String = if (h.count { it == ':' } == 1) h.substringBefore(':') else h.removePrefix("[").removeSuffix("]")

    fun ipv4(host: String): Inet4Address? {
        if (!IPV4.matches(host)) return null
        return try {
            InetAddress.getByName(host) as? Inet4Address
        } catch (e: Exception) {
            null
        }
    }

    /** 10/8, 172.16/12, 192.168/16: an address that only means something on a local network. */
    fun isPrivate(a: Inet4Address): Boolean {
        val b0 = a.address[0].toInt() and 0xff
        val b1 = a.address[1].toInt() and 0xff
        return b0 == 10 || (b0 == 172 && b1 in 16..31) || (b0 == 192 && b1 == 168)
    }

    fun sameSubnet(a: Inet4Address, b: Inet4Address, prefix: Int): Boolean {
        if (prefix !in 1..32) return false
        val x = a.address.fold(0L) { acc, v -> (acc shl 8) or (v.toLong() and 0xff) }
        val y = b.address.fold(0L) { acc, v -> (acc shl 8) or (v.toLong() and 0xff) }
        val mask = (0xffffffffL shl (32 - prefix)) and 0xffffffffL
        return (x and mask) == (y and mask)
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }

    private val IPV4 = Regex("""^(25[0-5]|2[0-4]\d|1?\d?\d)(\.(25[0-5]|2[0-4]\d|1?\d?\d)){3}$""")
}

/**
 * Sockets on the network that holds the gateway, looked up at every connection: the network whose subnet holds it,
 * else (a gateway behind another router) any Wi-Fi, Ethernet or USB network. A private IPv4 gateway with neither fails
 * at once: it would otherwise go out over mobile data, with the password in it.
 */
class GatewaySocketFactory(private val context: Context, private val host: String) : SocketFactory() {
    private fun pick(): SocketFactory {
        HttpFactory.networkFor(context, host)?.let { return HttpFactory.socketsOn(context, it) }
        val ip = HttpFactory.ipv4(host)
        if (ip != null && HttpFactory.isPrivate(ip)) {
            // not on-link: maybe behind the router of the phone's Wi-Fi; never over mobile data
            HttpFactory.localNetwork(context)?.let { return HttpFactory.socketsOn(context, it) }
            throw ConnectException("No local network reaches $host")
        }
        return getDefault()
    }

    override fun createSocket(): Socket = pick().createSocket()
    override fun createSocket(h: String?, port: Int): Socket = pick().createSocket(h, port)
    override fun createSocket(h: String?, port: Int, la: InetAddress?, lp: Int): Socket = pick().createSocket(h, port, la, lp)
    override fun createSocket(a: InetAddress?, port: Int): Socket = pick().createSocket(a, port)
    override fun createSocket(a: InetAddress?, port: Int, la: InetAddress?, lp: Int): Socket =
        pick().createSocket(a, port, la, lp)
}

/**
 * [bound]'s sockets, or where they are refused, ones that must come out on one of [addresses]. While a VPN that apps may
 * not bypass is on (Tailscale), Android refuses to bind a socket to the Wi-Fi (EPERM), though the VPN itself leaves the
 * local network alone and an ordinary socket gets there.
 */
internal class LocalSocketFactory(
    private val bound: SocketFactory,
    private val addresses: () -> Set<InetAddress>,
) : SocketFactory() {
    override fun createSocket(): Socket = try {
        bound.createSocket()
    } catch (e: SocketException) {
        LocalSocket(addresses())
    }

    override fun createSocket(h: String?, port: Int): Socket = open(InetSocketAddress(h, port))
    override fun createSocket(h: String?, port: Int, la: InetAddress?, lp: Int): Socket =
        open(InetSocketAddress(h, port), InetSocketAddress(la, lp))
    override fun createSocket(a: InetAddress?, port: Int): Socket = open(InetSocketAddress(a, port))
    override fun createSocket(a: InetAddress?, port: Int, la: InetAddress?, lp: Int): Socket =
        open(InetSocketAddress(a, port), InetSocketAddress(la, lp))

    private fun open(to: SocketAddress, from: SocketAddress? = null): Socket = createSocket().apply {
        try {
            from?.let { bind(it) }
            connect(to)
        } catch (e: Exception) {
            close()
            throw e
        }
    }
}

/**
 * A socket closed right after it connects, before anything is sent, unless it left from one of [allowed]: a VPN that
 * takes all traffic, or mobile data, would otherwise get the password.
 */
internal class LocalSocket(private val allowed: Set<InetAddress>) : Socket() {
    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        super.connect(endpoint, timeout)
        if (localAddress !in allowed) {
            close()
            throw ConnectException("No local network reaches $endpoint")
        }
    }
}

/** Trust on first use: the first certificate seen is kept (and reported once); any other is refused after it. */
@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
class TofuTrustManager(
    expected: String?,
    private val onFirstSeen: (String) -> Unit,
) : X509TrustManager {
    @Volatile
    private var pinned: String? = expected

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Client certificates are not used")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("No certificate")
        val pin = HttpFactory.sha256(leaf.encoded)
        synchronized(this) {
            val p = pinned
            if (p == null) {
                pinned = pin
                onFirstSeen(pin)
            } else if (!pin.equals(p, ignoreCase = true)) {
                throw CertificateException(CERT_CHANGED)
            }
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        const val CERT_CHANGED = "The gateway's certificate changed"
    }
}
