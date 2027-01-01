package app.openfilebot.vr.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class QueueNavigationTest {
    @Test
    fun currentItemNavigation() {
        assertEquals(0, lineUpAnchor(-1, true))
        assertEquals(0, lineUpAnchor(1, false))
        assertEquals(40, lineUpAnchor(43, true))
        assertEquals(44, lineUpAnchor(44, true))
        assertEquals(41, lineUpAnchor(43, false))
    }
}
