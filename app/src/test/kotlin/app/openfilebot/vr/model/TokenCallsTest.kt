package app.openfilebot.vr.model

import org.json.JSONArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigInteger

class TokenCallsTest {

    private fun word(value: Long) = value.toString(16).padStart(64, '0')
    private fun answer(id: Int, hex: String) = """{"jsonrpc":"2.0","id":$id,"result":"0x$hex"}"""

    /** `abi.encode(string)`: where it starts, how long it is, and the text padded to 32 bytes. */
    private fun text(value: String): String {
        val hex = value.toByteArray().joinToString("") { "%02x".format(it) }
        return word(32) + word(value.length.toLong()) + hex.padEnd(64, '0')
    }

    @Test
    fun `it asks three things about one token`() {
        val calls = JSONArray(TokenCalls.batch("0xToken", "0x1111111111111111111111111111111111111111"))
        assertEquals(3, calls.length())
        val first = calls.getJSONObject(0).getJSONArray("params").getJSONObject(0)
        assertEquals("0xToken", first.getString("to"))
        assertEquals("0x70a08231" + "0".repeat(24) + "1".repeat(40), first.getString("data"))
    }

    @Test
    fun `answers are matched by id, not by order`() {
        val reading = TokenCalls.parse("[${answer(2, text("NIGHT"))},${answer(0, word(250))},${answer(1, word(6))}]")
        assertEquals(TokenReading(BigInteger("250"), 6, "NIGHT"), reading)
    }

    @Test
    fun `a collection has no decimals`() {
        val reading = TokenCalls.parse("""[${answer(0, word(2))},{"id":1,"error":{"code":3,"message":"reverted"}},${answer(2, text("SEAT"))}]""")
        assertEquals(TokenReading(BigInteger("2"), null, "SEAT"), reading)
    }

    @Test
    fun `old tokens answer with bare bytes`() {
        val bare = "MKR".toByteArray().joinToString("") { "%02x".format(it) }.padEnd(64, '0')
        assertEquals("MKR", TokenCalls.parse("[${answer(2, bare)}]").symbol)
    }

    @Test
    fun `a token cannot put anything odd on a surface`() {
        assertEquals("ab", TokenCalls.parse("[${answer(2, text("a\n<b>"))}]").symbol)
        assertNull(TokenCalls.parse("[${answer(2, word(32) + "f".repeat(64) + "0".repeat(64))}]").symbol)
    }

    @Test
    fun `what is not an answer is a failure, not an empty wallet`() {
        assertThrows(IllegalStateException::class.java) { TokenCalls.parse("<html>busy</html>") }
        assertThrows(IllegalArgumentException::class.java) { TokenCalls.batch("0xToken", "vitalik.eth") }
        assertNull(TokenCalls.parse("[]").held)
    }
}
