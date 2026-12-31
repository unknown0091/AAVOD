package ar.com.psg.video

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlin.concurrent.thread

// Licencia: 24 horas gratis desde la primera vez que se abre la app; despues hace falta una clave de Dodo Payments.
// El servidor (autodashos.com/api/pro/stream-*, pro-worker/auto.js) activa la clave, la ata a este telefono y devuelve un token firmado
// que se comprueba aqui sin internet. Tambien recuerda cuando empezaron las 24 horas, para que reinstalar no de otras.
internal const val PRICE = "$6.99"
internal const val BUY_URL = "https://autodashos.com/buy-aa-stream"
internal const val TRIAL_MS = 24 * 3_600_000L
internal const val RECHECK_MS = 7 * 24 * 3_600_000L

private const val TOKEN_HEAD = "AA-STREAM-1"
private const val SERVER_KEY =
    "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAsogGlwFsbTt+4SRAk+d4vRcTdoTmDPNvoyf9cIhGvQto1m4zY2wS" +
        "hwcbY4v3iVDUec24Bi2n7QAfM744q7gJNi9cTTBql9pb56FfD8ZJdFBn7A42jhbxNJ97Sv79hhnwD/iLPWKxQdkVM5kfk+5J" +
        "QGNo0QUH2QWe6YLkiWBKi0+Yhqn8IU46vvCqFn+k98gWu4uoaYklEDiBCkSUMjNm4tOZOAWhv92EZ53QRZKJ5S0vhmIs/IAp" +
        "cKw5txUg9sn/FbfIMzgCIOJeBCLujGoVZyoa75C85vG5E0EbGEi1qNyOhKt+bZ8hbX2V4Wrox0l7C4QAKqnyA6Ejb5pHe2z7" +
        "8QIDAQAB"

private val serverKey: PublicKey by lazy { publicKey(SERVER_KEY) }

internal fun publicKey(base64: String): PublicKey =
    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64)))

// El email de la compra si el token es una licencia valida para este telefono; si no, null.
internal fun tokenEmail(token: String?, device: String, key: PublicKey = serverKey): String? {
    val p = token?.trim()?.split('|') ?: return null
    if (p.size != 5 || p[0] != TOKEN_HEAD || p[2] != device) return null
    return runCatching {
        val s = Signature.getInstance("SHA256withRSA")
        s.initVerify(key)
        s.update(p.take(4).joinToString("|").toByteArray())
        p[1].takeIf { s.verify(Base64.getDecoder().decode(p[4])) }
    }.getOrNull()
}

// La clave tal como la escribio Dodo, sin los espacios que se cuelan al copiar; null si no puede ser una clave.
internal fun normalizeKey(raw: String): String? =
    raw.filterNot { it.isWhitespace() }.takeIf { k -> k.length in 8..200 && k.all { it in '!'..'~' } }

internal fun deviceId(seed: String): String {
    val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    val hash = MessageDigest.getInstance("SHA-256").digest("aa-stream-id|$seed".toByteArray())
    return (0 until 8).map { alphabet[hash[it].toInt() and 31] }.joinToString("")
}

// Prueba gratis. Las claves llevan el id del telefono: una copia de seguridad restaurada en otro telefono no le gasta la prueba.
// "seen" es la hora mas tardia vista: atrasar el reloj no alarga la prueba.
internal class Trial(private val prefs: SharedPreferences, private val device: String) {
    private val start get() = prefs.getLong("trial $device", 0L)
    private val seen get() = prefs.getLong("seen $device", 0L)

    fun begin(now: Long) {
        if (start == 0L) set(now, 0L)
    }

    fun set(now: Long, usedMs: Long) =
        prefs.edit().putLong("trial $device", now - usedMs).putLong("seen $device", now).apply()

    fun left(now: Long): Long {
        if (start == 0L) return TRIAL_MS
        if (now > seen + 60_000) prefs.edit().putLong("seen $device", now).apply()
        return (TRIAL_MS - (maxOf(now, seen) - start)).coerceIn(0L, TRIAL_MS)
    }
}

// Respuestas del servidor que quitan la licencia al volver a comprobarla (reembolso, o clave liberada para otro telefono).
internal fun revokes(error: String) = error in setOf("inactive", "released", "other_device")

internal object License {
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    private var checked: Pair<String, String?>? = null

    // La pantalla del telefono que este abierta; la del auto se avisa por carLink.
    var onChanged: (() -> Unit)? = null

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences("license", Context.MODE_PRIVATE)

    @android.annotation.SuppressLint("HardwareIds")
    @Synchronized
    fun device(ctx: Context): String {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        if (id.length >= 8 && id.any { it != '0' }) return deviceId(id)
        val p = store(ctx)
        return deviceId(p.getString("seed", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("seed", it).commit() })
    }

    fun shownDevice(ctx: Context) = device(ctx).let { it.take(4) + "-" + it.drop(4) }

    @Synchronized
    fun email(ctx: Context): String? {
        val token = store(ctx).getString("token", null) ?: return null
        checked?.let { if (it.first == token) return it.second }
        return tokenEmail(token, device(ctx)).also { checked = token to it }
    }

    fun trialLeft(ctx: Context) = Trial(store(ctx), device(ctx)).left(System.currentTimeMillis())

    fun locked(ctx: Context) = email(ctx) == null && trialLeft(ctx) == 0L

    private fun changed() = ui.post {
        carLink?.licenseChanged()
        onChanged?.invoke()
    }

    // Al abrir la app o la pantalla del auto. Sin internet no cambia nada y se reintenta la proxima vez.
    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        val p = store(app)
        val now = System.currentTimeMillis()
        if (email(app) == null) {
            Trial(p, device(app)).begin(now)
            thread {
                val r = runCatching { post("stream-trial", JSONObject().put("device_id", device(app))) }.getOrNull()
                if (r?.optBoolean("ok") != true) return@thread
                Trial(p, device(app)).set(System.currentTimeMillis(), r.optLong("used_ms"))
                changed()
            }
            return
        }
        val key = p.getString("key", null) ?: return
        if (now - p.getLong("checkedAt", 0L) in 0 until RECHECK_MS) return
        thread {
            val r = runCatching { post("stream-activate", request(app, key).put("check", true)) }.getOrNull() ?: return@thread
            if (r.optBoolean("ok")) p.edit().putLong("checkedAt", System.currentTimeMillis()).apply()
            else if (revokes(r.optString("error"))) {
                p.edit().remove("token").remove("key").apply()
                changed()
            }
        }
    }

    private fun request(ctx: Context, key: String) = JSONObject().put("license_key", key).put("device_id", device(ctx))

    // Llama a done en el hilo principal con null si quedo activada o con el codigo del error.
    fun activate(ctx: Context, key: String, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        thread {
            val error = try {
                val r = post("stream-activate", request(app, key))
                val token = r.optString("token")
                when {
                    !r.optBoolean("ok") -> r.optString("error", "server")
                    tokenEmail(token, device(app)) == null -> "server"
                    else -> {
                        store(app).edit().putString("token", token).putString("key", key)
                            .putLong("checkedAt", System.currentTimeMillis()).commit()
                        changed()
                        null
                    }
                }
            } catch (e: java.io.IOException) {
                "network"
            } catch (e: Exception) {
                "server"
            }
            ui.post { done(error) }
        }
    }

    private fun post(path: String, body: JSONObject): JSONObject = runCatching { request(path, body) }
        .onFailure { android.util.Log.w("AAVODlicense", "$path: $it") }.getOrThrow()

    private fun request(path: String, body: JSONObject): JSONObject {
        val c = URL("${BuildConfig.LICENSE_API}/$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val stream = if (c.responseCode < 400) c.inputStream else c.errorStream
            return JSONObject(stream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }
}

internal fun hoursLeft(ms: Long) = ((ms + 3_599_999) / 3_600_000).toInt()

internal fun licenseError(code: String) = when (code) {
    "bad_key", "not_found" -> R.string.license_error_key
    "other_product" -> R.string.license_error_product
    "inactive" -> R.string.license_error_inactive
    "other_device" -> R.string.license_error_phone
    "rate_limit" -> R.string.license_error_wait
    "network" -> R.string.license_error_network
    else -> R.string.license_error_server
}
