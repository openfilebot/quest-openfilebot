package app.openfilebot.vr.handoff

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PhonePageTest {

    @Test
    fun `text from outside cannot become markup`() {
        val page = PhonePage.html(
            PhoneOffer(
                heading = "<script>alert(1)</script>",
                explanation = "a & b",
                link = "ethereum:0xabc\"onclick=\"x",
                button = "Go",
                facts = listOf("Group" to "<img src=x>"),
            ),
        )
        assertFalse(page.contains("<script"))
        assertFalse(page.contains("<img"))
        assertFalse(page.contains("\"onclick="))
        assertTrue(page.contains("a &amp; b"))
    }

    @Test
    fun `the page fetches nothing`() {
        val page = PhonePage.html(PhoneOffer("Sign in", "Text", "wc:abc", "Go"))
        assertFalse(page.contains("src="))
        assertFalse(page.contains("url("))
        assertFalse(page.contains("<link"))
        // The SVG namespace is a name, not an address that is visited.
        assertEquals(1, Regex("https?://").findAll(page).count())
    }

    @Test
    fun `an address says who may open it`() {
        assertTrue(PhonePage.html(PhoneOffer("Sign in", "Text", "wc:abc", "Go")).contains("href=\"wc:abc\""))
    }
}

class QrMatrixTest {

    @Test
    fun `it is square, quiet at the edge and has its corners`() {
        val code = QrMatrix.of("wc:7f6e504bfad60b485450578e05678ed3e8e8c4751d3c6160be17160d63ec90f9@2")
        assertNotNull(code)
        val q = QrMatrix.QUIET_ZONE
        val last = code!!.size - 1
        for (i in 0..last) for (edge in 0 until q) {
            assertFalse(code[i, edge])
            assertFalse(code[edge, i])
            assertFalse(code[i, last - edge])
            assertFalse(code[last - edge, i])
        }
        // The outer ring of the three finder patterns is seven dark cells.
        for (i in 0 until 7) {
            assertTrue(code[q + i, q])
            assertTrue(code[last - q - i, q])
            assertTrue(code[q + i, last - q])
        }
        // 21 cells at least, and four more for each version.
        assertEquals(1, (code.size - 2 * q) % 4)
    }

    @Test
    fun `stretches cover exactly the dark cells`() {
        val code = QrMatrix.of("ethereum:0xabc@8453")!!
        val dark = (0 until code.size).sumOf { y -> (0 until code.size).count { x -> code[x, y] } }
        assertEquals(dark, code.runs.sumOf { it.length })
        assertTrue(code.runs.all { run -> (run.x until run.x + run.length).all { code[it, run.y] } })
    }

    @Test
    fun `the picture is one path on white`() {
        val svg = QrMatrix.of("hello")!!.toSvg("A \"code\"")
        assertTrue(svg.startsWith("<svg "))
        assertTrue(svg.contains("fill=\"#fff\""))
        assertTrue(svg.contains("aria-label=\"A &quot;code&quot;\""))
        assertEquals(1, Regex("<path ").findAll(svg).count())
    }

    @Test
    fun `nothing to say gives nothing`() {
        assertNull(QrMatrix.of(""))
        assertNull(QrMatrix.of("x".repeat(5_000)))
    }
}
