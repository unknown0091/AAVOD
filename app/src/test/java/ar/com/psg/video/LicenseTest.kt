package ar.com.psg.video

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseTest {
    private val h = 3_600_000L
    private val t0 = 1_800_000_000_000L

    @Test
    fun `the free trial lasts 24 hours from the first start`() {
        val t = Trial(MemoryPrefs(), "A")
        assertEquals(24 * h, t.left(t0))
        t.begin(t0)
        assertEquals(1 * h, t.left(t0 + 23 * h))
        t.begin(t0 + 23 * h)
        assertEquals(0L, t.left(t0 + 24 * h))
    }

    @Test
    fun `turning the clock back does not give more time`() {
        val t = Trial(MemoryPrefs(), "A")
        t.begin(t0)
        assertEquals(0L, t.left(t0 + 30 * h))
        assertEquals(0L, t.left(t0 + 1 * h))
        assertEquals(0L, t.left(t0 - 100 * h))
    }

    @Test
    fun `the server decides how much was used, also after a reinstall or a wrong clock`() {
        val t = Trial(MemoryPrefs(), "A")
        t.begin(t0)
        t.set(t0, 25 * h)
        assertEquals(0L, t.left(t0))
        t.set(t0 - 500 * h, 2 * h)
        assertEquals(22 * h, t.left(t0 - 500 * h))
    }

    @Test
    fun `a backup restored on another phone does not use up its trial`() {
        val prefs = MemoryPrefs()
        Trial(prefs, "A").begin(t0)
        assertEquals(24 * h, Trial(prefs, "B").left(t0 + 48 * h))
    }

    @Test
    fun `a token counts only when signed, for this app and for this phone`() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun token(data: String) = data + "|" + Base64.getEncoder().encodeToString(
            Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(data.toByteArray()); sign() })
        val good = token("AA-STREAM-1|a@b.c|ABCD1234|2026-12-31")
        assertEquals("a@b.c", tokenEmail(good, "ABCD1234", pair.public))
        assertNull(tokenEmail(good, "OTHER123", pair.public))
        assertNull(tokenEmail(good, "ABCD1234"))
        assertNull(tokenEmail(good.replace("a@b.c", "x@b.c"), "ABCD1234", pair.public))
        assertNull(tokenEmail(token("AUTODASH-AUTO-1|a@b.c|ABCD1234|2026-12-31"), "ABCD1234", pair.public))
        assertNull(tokenEmail(null, "ABCD1234"))
    }

    @Test
    fun `keys, phone ids and errors`() {
        assertEquals("PRO-ab12-CD34", normalizeKey(" PRO-ab12 -CD34\n"))
        assertNull(normalizeKey("short"))
        assertTrue(Regex("[0-9A-HJKMNP-TV-Z]{8}").matches(deviceId("abcdef0123456789")))
        assertEquals(24, hoursLeft(TRIAL_MS))
        assertEquals(1, hoursLeft(1L))
        assertTrue(revokes("inactive") && revokes("released") && revokes("other_device"))
        assertFalse(revokes("server") || revokes("network") || revokes("not_configured"))
    }
}
