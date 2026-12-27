package app.openfilebot.vr.handoff

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom

class HandoffDeskTest {

    private val offer = PhoneOffer(
        heading = "Sign in",
        explanation = "Open this in your wallet.",
        link = "wc:abc@2?relay-protocol=irn&symKey=123",
        button = "Open my wallet",
    )
    private val desk = HandoffDesk("K7QP", offer)

    @Test
    fun `the right code gets the page, in either case`() {
        assertEquals(HandoffDesk.OK, desk.answer("GET /K7QP HTTP/1.1").status)
        assertEquals(HandoffDesk.OK, desk.answer("GET /k7qp/ HTTP/1.1").status)
        assertEquals(HandoffDesk.OK, desk.answer("GET /K7QP?from=camera HTTP/1.1").status)
        assertTrue(desk.answer("GET /K7QP HTTP/1.1").html.contains("symKey=123"))
    }

    @Test
    fun `a wrong code learns nothing`() {
        val answer = desk.answer("GET /AAAA HTTP/1.1")
        assertEquals(HandoffDesk.NOT_FOUND, answer.status)
        assertFalse(answer.html.contains("wc:"))
        assertFalse(answer.html.contains("K7QP"))
    }

    @Test
    fun `ten wrong codes end it, even for the right one`() {
        repeat(HandoffDesk.MAX_WRONG - 1) { desk.answer("GET /WRONG$it HTTP/1.1") }
        assertFalse(desk.closed)
        desk.answer("GET /ZZZZ HTTP/1.1")
        assertTrue(desk.closed)
        assertEquals(HandoffDesk.NOT_FOUND, desk.answer("GET /K7QP HTTP/1.1").status)
    }

    @Test
    fun `what browsers ask for by themselves is not a guess`() {
        repeat(20) {
            desk.answer("GET /favicon.ico HTTP/1.1")
            desk.answer("GET /apple-touch-icon-precomposed.png HTTP/1.1")
            desk.answer("GET / HTTP/1.1")
        }
        assertFalse(desk.closed)
    }

    @Test
    fun `only reading is possible`() {
        assertEquals(HandoffDesk.BAD_METHOD, desk.answer("POST /K7QP HTTP/1.1").status)
        assertEquals(HandoffDesk.BAD_METHOD, desk.answer("").status)
        assertEquals(HandoffDesk.BAD_METHOD, desk.answer("garbage").status)
    }

    @Test
    fun `codes avoid characters that are mistaken for others`() {
        val random = SecureRandom()
        repeat(500) {
            val code = HandoffDesk.newCode(random)
            assertEquals(HandoffDesk.CODE_LENGTH, code.length)
            assertTrue(code.none { it in "0158BILOS" }, code)
        }
    }
}
