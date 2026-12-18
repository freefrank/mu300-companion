package dev.mu300.companion

import dev.mu300.companion.data.LocalSocketFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun get(from: String): String? {
        val http = OkHttpClient.Builder().socketFactory(LocalSocketFactory(refused) { setOf(InetAddress.getByName(from)) }).build()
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
            assertTrue(e.message, e.message!!.contains("No local network") || e.cause?.message?.contains("No local network") == true)
        }
        assertEquals(null, server.takeRequest(500, TimeUnit.MILLISECONDS))
    }
}
