package ar.com.psg.video

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

// Canales IPTV que el WebView no deja reproducir directo: enlaces http:// (contenido mixto) y sitios sin CORS (Pluto TV).
// iptv.html los pide como /hls?u=<url> en el mismo origen que la pagina; aca se bajan y las listas m3u8 se reescriben para que
// las variantes, claves y segmentos pasen por el mismo camino.
internal const val HLS_PATH = "/hls"
private const val MAX_REDIRECTS = 6
private const val MAX_MANIFEST = 4_000_000
private const val HLS_TAG = "AAVODhls"

private val URI_ATTR = Regex("""URI="([^"]+)"""")

internal fun isWebUrl(url: String) = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

internal fun hlsProxied(url: String) = "$HLS_PATH?u=" + URLEncoder.encode(url, "UTF-8")

// Solo la pagina IPTV de la app puede usarlo: si no, cualquier sitio abierto en el WebView leeria otros sitios o la red local.
internal fun hlsAllowed(pageUrl: String) = pageUrl.startsWith(IPTV_URL)

internal fun rewriteManifest(text: String, base: String): String {
    fun wrap(ref: String): String {
        val abs = runCatching { URL(URL(base), ref.trim()).toString() }.getOrNull()
        return if (abs != null && isWebUrl(abs)) hlsProxied(abs) else ref
    }
    return text.lines().joinToString("\n") { line ->
        when {
            line.isBlank() -> line
            line.startsWith("#") -> URI_ATTR.replace(line) { m -> "URI=\"" + wrap(m.groupValues[1]) + "\"" }
            else -> wrap(line)
        }
    }
}

private fun connect(start: String, userAgent: String?): HttpURLConnection {
    var url = start
    repeat(MAX_REDIRECTS) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 15_000
        // HttpURLConnection no sigue solo los saltos entre http y https.
        c.instanceFollowRedirects = false
        userAgent?.let { ua -> c.setRequestProperty("User-Agent", ua) }
        val next = if (c.responseCode in 300..399) c.getHeaderField("Location") else null
        if (next == null) return c
        c.disconnect()
        url = URI(url).resolve(next.replace(" ", "%20")).toString()
        if (!isWebUrl(url)) throw java.io.IOException("redirect scheme")
    }
    throw java.io.IOException("too many redirects")
}

private class ClosingStream(private val c: HttpURLConnection, input: InputStream) : java.io.FilterInputStream(input) {
    override fun close() {
        runCatching { super.close() }
        c.disconnect()
    }
}

private fun failure(status: Int) = WebResourceResponse(
    "text/plain", "utf-8", status, "Stream error", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)),
)

// No reenvia Range: el WebView recorta por su cuenta la respuesta completa.
internal fun hlsResponse(request: WebResourceRequest): WebResourceResponse {
    val target = request.url.getQueryParameter("u")?.takeIf(::isWebUrl) ?: return failure(400)
    return runCatching {
        val ua = request.requestHeaders.entries.find { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val c = connect(target, ua)
        val status = c.responseCode
        if (status !in 200..299) {
            c.disconnect()
            android.util.Log.d(HLS_TAG, "status=$status host=${c.url.host}")
            return failure(if (status in 400..599) status else 502)
        }
        val input = java.io.BufferedInputStream(c.inputStream, 64 * 1024)
        input.mark(16)
        val head = ByteArray(10)
        var n = 0
        while (n < head.size) {
            val r = input.read(head, n, head.size - n)
            if (r < 0) break
            n += r
        }
        input.reset()
        val headers = mapOf("Cache-Control" to "no-store")
        // Algunas listas empiezan con BOM.
        if (!String(head, 0, n, Charsets.UTF_8).trimStart('\uFEFF').startsWith("#EXTM3U")) {
            val type = c.contentType?.substringBefore(';')?.trim()?.ifEmpty { null } ?: "application/octet-stream"
            return WebResourceResponse(type, null, 200, "OK", headers, ClosingStream(c, input))
        }
        val out = java.io.ByteArrayOutputStream()
        ClosingStream(c, input).use { s ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val r = s.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
                if (out.size() > MAX_MANIFEST) return failure(502)
            }
        }
        val body = rewriteManifest(out.toString("UTF-8").trimStart('\uFEFF'), c.url.toString()).toByteArray()
        WebResourceResponse("application/vnd.apple.mpegurl", "utf-8", 200, "OK", headers, ByteArrayInputStream(body))
    }.getOrElse {
        android.util.Log.d(HLS_TAG, "failed ${it.javaClass.simpleName}")
        failure(504)
    }
}
