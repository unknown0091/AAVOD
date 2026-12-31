package ar.com.psg.video

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeInsetsTest {
    private val full = listOf(0, 0, 1280, 720)

    @Test
    fun `insets are what the car covers on each side`() {
        assertEquals(listOf(120, 100, 96, 0), safeInsets(full, listOf(120, 100, 1184, 720)))
    }

    @Test
    fun `insets count from the page when the page does not fill the screen`() {
        assertEquals(listOf(0, 80, 20, 0), safeInsets(listOf(500, 0, 1280, 720), listOf(400, 80, 1260, 720)))
    }

    @Test
    fun `nothing is reserved without data or when a template covers the screen`() {
        assertEquals(listOf(0, 0, 0, 0), safeInsets(full, null))
        assertEquals(listOf(0, 0, 0, 0), safeInsets(full, listOf(0, 0, 0, 0)))
        assertEquals(listOf(0, 0, 0, 0), safeInsets(full, listOf(700, 0, 1280, 720)))
    }

    @Test
    fun `the pages read the insets in css pixels`() {
        val js = safeInsetsJs(listOf(120, 100, 96, 0), 2f)
        for (v in listOf("'--in-l','60px'", "'--in-t','50px'", "'--in-r','48px'", "'--in-b','0px'")) assertTrue(v, js.contains(v))
        for (page in listOf("home.html", "iptv.html")) {
            val html = File("src/main/assets/$page").readText()
            for (side in "ltrb") assertTrue("$page $side", html.contains("var(--in-$side)"))
        }
    }
}
