package ar.com.psg.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsProxyTest {
    private val base = "http://tv.example/live/master.m3u8?token=1"

    @Test
    fun `playlists and segments go through the app with absolute addresses`() {
        val text = "#EXTM3U\n#EXTINF:6,\nseg1.ts\n#EXTINF:6,\n/abs/seg2.ts?a=1&b=2\n#EXTINF:6,\nhttps://cdn.example/seg3.ts\n"
        assertEquals(
            "#EXTM3U\n#EXTINF:6,\n${hlsProxied("http://tv.example/live/seg1.ts")}\n#EXTINF:6,\n" +
                "${hlsProxied("http://tv.example/abs/seg2.ts?a=1&b=2")}\n#EXTINF:6,\n${hlsProxied("https://cdn.example/seg3.ts")}\n",
            rewriteManifest(text, base),
        )
    }

    @Test
    fun `keys and alternate tracks are rewritten and DRM addresses are kept`() {
        assertEquals(
            "#EXT-X-KEY:METHOD=AES-128,URI=\"${hlsProxied("http://tv.example/live/k.key")}\",IV=0x1",
            rewriteManifest("#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\",IV=0x1", base),
        )
        val drm = "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://abc\""
        assertEquals(drm, rewriteManifest(drm, base))
    }

    @Test
    fun `windows line ends do not leak into addresses`() {
        assertEquals("#EXTM3U\n${hlsProxied("http://tv.example/live/a.ts")}\n", rewriteManifest("#EXTM3U\r\na.ts\r\n", base))
    }

    @Test
    fun `only the IPTV page can use it`() {
        assertTrue(hlsAllowed(IPTV_URL))
        assertTrue(hlsAllowed("$IPTV_URL#new"))
        for (u in listOf("", HOME_URL, "https://www.youtube.com/", "https://evil.example/assets/iptv.html")) assertFalse(u, hlsAllowed(u))
    }

    @Test
    fun `only web addresses are fetched`() {
        assertTrue(isWebUrl("http://a.example/x"))
        for (u in listOf("file:///data/x", "content://x", "rtmp://a/x", "jar:http://a!/x")) assertFalse(u, isWebUrl(u))
    }
}
