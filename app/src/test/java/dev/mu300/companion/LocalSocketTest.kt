package dev.mu300.companion

import dev.mu300.companion.data.HttpFactory
import dev.mu300.companion.data.HttpFactory.Route
import dev.mu300.companion.data.LocalSocketFactory
import dev.mu300.companion.data.VpnInTheWayException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** Sockets to the gateway while a VPN refuses the binding to the Wi-Fi. */
class LocalSocketTest {
    private lateinit var server: MockWebServer

    /** Android's answer under a VPN that apps may not bypass. */
    private val refused = object : SocketFactory() {
        override fun createSocket(): Socket = throw SocketException("Binding socket to network 115 failed: EPERM (Operation not permitted)")
        override fun createSocket(h: String?, p: Int): Socket = createSocket()
        override fun createSocket(h: String?, p: Int, la: InetAddress?, lp: Int): Socket = createSocket()
        override fun createSocket(a: InetAddress?, p: Int): Socket = createSocket()
        override fun createSocket(a: InetAddress?, p: Int, la: InetAddress?, lp: Int): Socket = createSocket()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.enqueue(MockResponse().setBody("ok"))
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun get(from: String?): String? {
        val http = OkHttpClient.Builder().socketFactory(LocalSocketFactory(refused) { from?.let { setOf(InetAddress.getByName(it)) } }).build()
        return http.newCall(Request.Builder().url("http://127.0.0.1:${server.port}/").build()).execute().use { it.body?.string() }
    }

    @Test
    fun aRefusedBindingStillReachesTheGatewayOnItsNetwork() {
        assertEquals("ok", get("127.0.0.1"))
    }

    @Test
    fun nothingIsSentOverAnotherNetwork() {
        try {
            get("192.168.78.246")
            fail("sent over another network")
        } catch (e: ConnectException) {
            assertTrue(e.toString(), generateSequence<Throwable>(e) { it.cause }.any { it is VpnInTheWayException })
        }
        assertEquals(null, server.takeRequest(500, TimeUnit.MILLISECONDS))
    }

    @Test
    fun anyWayWillDoOnceTheCertificateIsKnown() {
        assertEquals("ok", get(null))
    }

    @Test
    fun onlyAVpnRouteToTheGatewaysOwnSubnetCounts() {
        fun ip(a: String) = HttpFactory.ipv4(a)!!
        val gateway = ip("192.168.78.1")
        val all = Route(ip("0.0.0.0"), 0)
        val subnet = Route(ip("192.168.78.0"), 24)
        assertTrue(HttpFactory.leadsTo(gateway, listOf(Route(ip("100.100.100.100"), 32), subnet)))
        assertTrue(HttpFactory.leadsTo(gateway, listOf(all, subnet)))
        // Clash and the like; a company's network; another subnet; the subnet left out of the VPN
        assertFalse(HttpFactory.leadsTo(gateway, listOf(all, Route(ip("172.19.0.0"), 30))))
        assertFalse(HttpFactory.leadsTo(gateway, listOf(Route(ip("192.168.0.0"), 16))))
        assertFalse(HttpFactory.leadsTo(gateway, listOf(Route(ip("192.168.1.0"), 24))))
        assertFalse(HttpFactory.leadsTo(gateway, listOf(all, subnet.copy(used = false))))
        assertFalse(HttpFactory.leadsTo(gateway, emptyList()))
    }
}
