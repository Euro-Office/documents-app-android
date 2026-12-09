package lib.toolkit.base.managers.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerColorsTest {

    @Test
    fun `a server's colour is read as an opaque colour`() {
        assertEquals(0xFF4A7A2C.toInt(), ServerColors.parse("#4A7A2C"))
        assertEquals(0xFF4A7A2C.toInt(), ServerColors.parse(" #4a7a2c "))
    }

    @Test
    fun `Nextcloud's default and what is not a colour change nothing`() {
        assertNull(ServerColors.parse("#0082c9"))
        assertNull(ServerColors.parse("#00679e"))
        assertNull(ServerColors.parse(null))
        assertNull(ServerColors.parse(""))
        assertNull(ServerColors.parse("#4A7A2C80"))
        assertNull(ServerColors.parse("green"))
    }
}
