package app.openfilebot.vr.handoff

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.Socket

/** Over a real socket, on this machine only. Port 0 lets the system choose, so runs never collide. */
class HandoffServerTest {

    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val server = HandoffServer(findAddress = { loopback }, preferredPort = 0)
    private val offer = PhoneOffer("Sign in", "Text", "wc:abc", "Go")

    @AfterEach
    fun tearDown() = server.close()

    private fun get(address: String, path: String): String {
        val (host, port) = address.substringBefore('/').split(':')
        return Socket(host, port.toInt()).use { socket ->
            socket.soTimeout = 3_000
            socket.getOutputStream().apply {
                write("GET $path HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray())
                flush()
            }
            socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }

    @Test
    fun `the address on screen opens the page`() {
        server.offer(offer)
        val address = server.address.value
        assertNotNull(address)
        val reply = get(address!!, "/" + address.substringAfter('/'))
        assertTrue(reply.startsWith("HTTP/1.1 200 OK"))
        assertTrue(reply.contains("Cache-Control: no-store"))
        assertTrue(reply.contains("href=\"wc:abc\""))
    }

    @Test
    fun `a new offer gets a new code and the old one stops`() {
        server.offer(offer)
        val first = server.address.value!!
        server.offer(offer.copy(link = "wc:second"))
        val second = server.address.value!!
        assertNotEquals(first, second)
        assertTrue(get(second, "/" + second.substringAfter('/')).contains("wc:second"))
        assertFalse(get(second, "/" + first.substringAfter('/')).contains("wc:"))
    }

    @Test
    fun `closing takes it off the network`() {
        server.offer(offer)
        val address = server.address.value!!
        server.close()
        assertNull(server.address.value)
        assertTrue(runCatching { get(address, "/") }.isFailure)
    }

    @Test
    fun `too many guesses take it off the network`() {
        server.offer(offer)
        val address = server.address.value!!
        repeat(HandoffDesk.MAX_WRONG) { runCatching { get(address, "/NOPE$it") } }
        val deadline = System.currentTimeMillis() + 3_000
        while (server.address.value != null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertNull(server.address.value)
    }

    @Test
    fun `no network, no page`() {
        val offline = HandoffServer(findAddress = { null })
        offline.offer(offer)
        assertNull(offline.address.value)
    }
}

class LanAddressTest {

    private fun at(network: String, vararg parts: Int) =
        LanAddress.Candidate(network, InetAddress.getByAddress(ByteArray(parts.size) { parts[it].toByte() }))

    @Test
    fun `wifi wins over anything else`() {
        val picked = LanAddress.pick(listOf(at("eth0", 10, 0, 0, 5), at("wlan0", 192, 168, 1, 20)))
        assertEquals("192.168.1.20", picked?.hostAddress)
    }

    @Test
    fun `strangers' addresses are never used`() {
        assertNull(LanAddress.pick(listOf(at("wlan0", 8, 8, 8, 8))))
        assertNull(LanAddress.pick(listOf(at("tun0", 10, 8, 0, 2))))
        assertNull(LanAddress.pick(emptyList()))
    }
}
