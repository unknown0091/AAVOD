package ar.com.psg.video

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.media.session.MediaController
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import java.net.URL
import org.json.JSONObject
import kotlin.concurrent.thread

private const val RELEASES_API = "https://autodashos.com/aa-stream.json"

internal fun isNewer(tag: String, current: String): Boolean {
    fun parts(v: String) = v.trim().trimStart('v', 'V').split('.').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val a = parts(tag)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

internal fun bannerShown(signedIn: Boolean, closedWhileSignedOut: Boolean) = !signedIn && !closedWhileSignedOut
internal fun takeGestureHint(prefs: SharedPreferences, onWatch: Boolean, visible: Boolean, shownThisSession: Boolean): Boolean {
    if (!onWatch || !visible || shownThisSession) return false
    val shown = prefs.getInt("gestureHints", if (prefs.getBoolean("gestureHintShown", false)) 1 else 0)
    if (shown >= GESTURE_HINT_SESSIONS) return false
    prefs.edit().putInt("gestureHints", shown + 1).apply()
    return true
}

internal fun safetyPending(prefs: SharedPreferences) = !prefs.getBoolean("safetyAccepted", false)
internal fun acceptSafety(prefs: SharedPreferences) = prefs.edit().putBoolean("safetyAccepted", true).apply()

internal fun logCookies(who: String, url: String?) {
    val u = url ?: return
    if (!u.contains("netflix.com")) return
    val pairs = CookieManager.getInstance().getCookie("https://www.netflix.com").orEmpty()
        .split("; ").filter { it.isNotBlank() }
    val names = pairs.map { it.substringBefore('=') }
    val session = pairs.filter { it.startsWith("NetflixId=") || it.startsWith("SecureNetflixId=") }
        .map { "${it.substringBefore('=')}:len=${it.substringAfter('=').length}:h=${it.substringAfter('=').hashCode()}" }
    android.util.Log.d("AAVODcookies", "$who url=${u.take(80)} netflix cookies=${names.size} session=$session $names")
}

// Diagnostico DRM (tag AAVODdrm): nivel Widevine que ve la app via MediaDrm. Ver comentario de Netflix en Offline.kt.
internal fun logDrmInfo() {
    val drm = runCatching { android.media.MediaDrm(java.util.UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")) }
        .onFailure { android.util.Log.d("AAVODdrm", "MediaDrm Widevine no disponible: $it") }.getOrNull() ?: return
    val props = listOf("securityLevel", "maxSecurityLevel", "vendor", "version", "description", "hdcpLevel", "maxHdcpLevel",
        "numberOfOpenSessions", "maxNumberOfSessions", "systemId")
    android.util.Log.d("AAVODdrm", "native " + props.joinToString(" ") { p ->
        "$p=" + runCatching { drm.getPropertyString(p) }.getOrDefault("?")
    })
    drm.close()
}

// Diagnostico DRM: que robustez de Widevine acepta el WebView (HW_SECURE_ALL = L1 ... SW_SECURE_CRYPTO = L3). Sale por consola (chromium).
private const val DRM_EME_JS =
    "(async()=>{const r=[];for(const rb of ['HW_SECURE_ALL','HW_SECURE_DECODE','HW_SECURE_CRYPTO','SW_SECURE_DECODE','SW_SECURE_CRYPTO']){" +
        "try{await navigator.requestMediaKeySystemAccess('com.widevine.alpha',[{initDataTypes:['cenc'],videoCapabilities:" +
        "[{contentType:'video/mp4; codecs=\"avc1.42E01E\"',robustness:rb}],audioCapabilities:" +
        "[{contentType:'audio/mp4; codecs=\"mp4a.40.2\"',robustness:'SW_SECURE_CRYPTO'}]}]);r.push(rb+'=OK')}catch(e){r.push(rb+'=NO')}}" +
        "console.log('AAVOD drm eme '+r.join(' '))})()"

internal fun bannerClosed(prefs: SharedPreferences) = prefs.getBoolean("bannerClosed", false)
internal fun closeBanner(prefs: SharedPreferences) = prefs.edit().putBoolean("bannerClosed", true).apply()

internal fun signInChanged(prefs: SharedPreferences, signedIn: Boolean): Boolean {
    val was = prefs.getBoolean("signedIn", signedIn)
    val edit = prefs.edit().putBoolean("signedIn", signedIn)
    if (was != signedIn) edit.putBoolean("bannerClosed", false)
    edit.apply()
    return !was && signedIn
}

private const val SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=" +
    "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3D%252F"

internal const val EXTRA_TAB = "tab"

class LoginActivity : Activity() {
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        locationAnswered()

    // UA por defecto del WebView. Con el UA de escritorio inventado Google rechaza el login (2026-12-17, verificado: con el UA propio
    // funciona), asi que solo accounts.google.com lo usa. El resto (Disney, etc.) sigue con desktopUa: quitar "Mobile" al UA propio
    // no alcanza, Disney pidio la app (HIPOTESIS: por el token Android).
    private var phoneBaseUa: String? = null

    private fun uaFor(url: String?): String = if (isCarSignIn(url)) phoneBaseUa.orEmpty() else desktopUa(phoneBaseUa)

    private fun loadWithUa(view: WebView, url: String) {
        val ua = uaFor(url)
        if (view.settings.userAgentString != ua) view.settings.userAgentString = ua
        view.loadUrl(url)
    }

    private var client: OfflineRetry? = null
    private var web: WebView? = null
    private var bar: RemoteBar? = null
    private var remote: RemoteBar? = null
    private var root: FrameLayout? = null
    private var page: View? = null
    private var safety: View? = null
    private var banner: View? = null
    private var installBanner: View? = null
    private val car by lazy { MediaController(this, mediaSession(this).sessionToken) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logDrmInfo()
        val offline = offlineView(this)
        val barBox = FrameLayout(this)
        val tabs = NavBar(this, onBack = { backIptvFirst { web?.takeIf { it.canGoBack() }?.goBack() } }, onPick = ::pick)
        tabs.select(Tab.HOME)
        val retrying = object : OfflineRetry(this, offline) {
            override fun onLoaded(view: WebView) {
                CookieManager.getInstance().flush()
                logCookies("phone", view.url)
                if (view.url?.contains("netflix.com") == true) {
                    view.evaluateJavascript(DRM_EME_JS, null)
                    view.postDelayed({ view.evaluateJavascript(DRM_EME_JS.replace("drm eme", "drm eme+4s"), null) }, 4000)
                }
                checkSignIn()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (request.isForMainFrame && request.url.scheme == "https" && view.settings.userAgentString != uaFor(target)) {
                    loadWithUa(view, target)
                    return true
                }
                return super.shouldOverrideUrlLoading(view, request)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                barBox.visibility = if (isCarSignIn(url)) View.GONE else View.VISIBLE
                val home = url == null || url.startsWith(HOME_URL)
                bar?.setOnHome(home)
                tabs.select(if (home) Tab.HOME else if (url!!.startsWith(IPTV_URL)) Tab.LIVE else null)
            }
        }.also { client = it }
        bar = RemoteBar(this, car, onOpen = ::openRemote).also { barBox.addView(it) }
        val page = FrameLayout(this).apply {
            addView(WebView(context).also { web = it }.apply {
                setBackgroundColor(UI_BG)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                phoneBaseUa = settings.userAgentString
                settings.userAgentString = desktopUa(phoneBaseUa)
                // TODO: Netflix. Estas 3 lineas (client hints de escritorio y sin X-Requested-With) se probaron y NO cambiaron nada:
                //  ni el error M7121-1957-205064 ni el cierre de sesion. Se dejan comentadas por si se retoma la prueba
                //  (mismas 3 lineas que en PlayerScreen.kt).
                //  Lo verificado: en /browse la pagina intenta reproducir sola, el DRM del WebView falla (ERROR_DRM_RESOURCE_BUSY)
                //  y Netflix cierra la sesion (ver el bloqueo en Offline.kt). El telefono ES Widevine L1 (MediaDrm), y el nivel de
                //  robustez del WebView NO explica el fallo. Bloquear solo fuera de /watch/ ya se probo: sigue M7702-1003.
                //  Resumen vigente y pendientes (otro telefono, Android Auto): docs/NETFLIX-DRM.md
                // EXPERIMENTO (2026-12-17): el login de Google/YouTube pasó a dar "no puedes acceder, el navegador o la app podría no ser segura"
                //  sin cambios de código en esa zona. HIPOTESIS (no verificada): Google detecta el WebView por X-Requested-With y por
                //  userAgentData (mobile=true, Android WebView) que contradice al UA de escritorio. Si no ayuda, volver a comentar estas líneas.
                //  (experimento revertido: no cambió nada con UA de escritorio, la prueba ahora es solo el UA)
                // applyDesktopHints(settings)
                // if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                //     androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                // }
                settings.mediaPlaybackRequiresUserGesture = true
                webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onPermissionRequest(request: android.webkit.PermissionRequest) = grantProtectedMedia(request)
                }
                addJavascriptInterface(IptvBridge(this@LoginActivity), "iptv")
                webViewClient = retrying
                // Sonda de solo lectura (assets/net_probe.js): registra configs EME, createSession y respuestas de reproduccion en /watch.
                // Solo con modo desarrollador (se evalua al abrir la app) y solo en netflix.com. Salida: logcat "AAVOD net ...".
                if (developerMode(this@LoginActivity) &&
                    androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
                ) {
                    val probe = assets.open("net_probe.js").bufferedReader().use { it.readText() }
                    androidx.webkit.WebViewCompat.addDocumentStartJavaScript(this, probe, setOf("https://www.netflix.com"))
                }
                loadUrl(HOME_URL)
            })
            addView(offline)
        }
        val column = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(installBanner().also { installBanner = it })
            addView(signInBanner().also { banner = it })
            addView(page, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
            addView(barBox)
            addView(tabs)
        }
        setContentView(FrameLayout(this).also { root = it }.apply {
            setBackgroundColor(UI_BG)
            addView(column.also { this@LoginActivity.page = it }, FrameLayout.LayoutParams(-1, -1))
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                        androidx.core.view.WindowInsetsCompat.Type.displayCutout()
                )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                androidx.core.view.WindowInsetsCompat.CONSUMED
            }
        })
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
        checkSignIn()
        if (safetyPending(prefs(this))) showSafety()
        if (savedInstanceState == null) {
            License.sync(this)
            checkUpdate()
            if (flag(this, "audioWhileMoving")) requestLocation()
        }
    }

    private val licenseTick = Runnable { checkLicense() }

    // Al terminar la prueba gratis esta pantalla se cierra y queda la de activar.
    private fun checkLicense(): Boolean {
        root?.removeCallbacks(licenseTick)
        if (isFinishing) return true
        if (License.locked(this)) {
            startActivity(Intent(this, LicenseActivity::class.java))
            finish()
            return true
        }
        if (License.email(this) == null) root?.postDelayed(licenseTick, License.trialLeft(this) + 1000)
        return false
    }

    override fun onResume() {
        super.onResume()
        License.onChanged = { checkLicense() }
        if (checkLicense()) return
        installBanner?.let { old ->
            val parent = old.parent as? android.view.ViewGroup ?: return@let
            val at = parent.indexOfChild(old)
            parent.removeView(old)
            parent.addView(installBanner().also { installBanner = it }, at)
        }
        web?.let { client?.applyDeveloperHome(it) }
        checkSignIn()
        askNavAccess()
    }

    private fun installBanner() = android.widget.LinearLayout(this).apply {
        val dp = resources.displayMetrics.density
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(UI_RAISED)
        setPadding((12 * dp).toInt(), (8 * dp).toInt(), 0, (8 * dp).toInt())
        val white = android.content.res.ColorStateList.valueOf(UI_FG)
        val (title, text) = installTextsNow()
        addView(android.widget.ImageView(context).apply {
            setImageResource(R.drawable.ic_flag)
            imageTintList = white
        })
        addView(android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((12 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            addView(android.widget.TextView(context).apply {
                setText(title)
                setTextColor(UI_FG)
                typeface = uiFont(700)
            })
            addView(android.widget.TextView(context).apply {
                setText(text)
                setTextColor(UI_MUTED)
            })
            if (canSelfReinstallNow()) addView(android.widget.Button(context).apply {
                setText(R.string.install_enable)
                setOnClickListener { enableForCar(this) }
                isAllCaps = false
                typeface = uiFont(700)
            }, android.widget.LinearLayout.LayoutParams(-2, -2))
        }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        addView(android.widget.ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = white
            contentDescription = getString(R.string.install_ignore)
            setBackgroundResource(obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).run {
                getResourceId(0, 0).also { recycle() }
            })
            minimumWidth = (48 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            setOnClickListener {
                prefs(this@LoginActivity).edit().putLong("installIgnoredAt", installedAt()).apply()
                checkSignIn()
            }
        })
    }

    private fun enableForCar(button: View) {
        button.isEnabled = false
        thread {
            val apk = runCatching { copyOwnApk() }
            runOnUiThread {
                button.isEnabled = true
                if (isFinishing || isDestroyed) return@runOnUiThread
                apk.mapCatching { openReinstall(it) }.onFailure {
                    android.util.Log.w("AAVODinstall", "self reinstall failed", it)
                    android.widget.Toast.makeText(this, R.string.install_enable_failed, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun signInBanner() = android.widget.LinearLayout(this).apply {
        val dp = resources.displayMetrics.density
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(UI_RAISED)
        setPadding((12 * dp).toInt(), (4 * dp).toInt(), 0, (4 * dp).toInt())
        val white = android.content.res.ColorStateList.valueOf(UI_FG)
        addView(android.widget.ImageView(context).apply {
            setImageResource(R.drawable.ic_account_circle)
            imageTintList = white
        })
        addView(android.widget.TextView(context).apply {
            setText(R.string.banner_text)
            setTextColor(UI_FG)
            setPadding((12 * dp).toInt(), 0, (8 * dp).toInt(), 0)
        }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        addView(android.widget.Button(context, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.banner_signin)
            isAllCaps = false
            typeface = uiFont(700)
            setTextColor(UI_ACCENT)
            setOnClickListener { web?.let { loadWithUa(it, SIGN_IN_URL) } }
        })
        addView(android.widget.ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = white
            contentDescription = getString(R.string.close)
            setBackgroundResource(obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).run {
                getResourceId(0, 0).also { recycle() }
            })
            minimumWidth = (48 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            setOnClickListener {
                closeBanner(prefs(this@LoginActivity))
                checkSignIn()
            }
        })
    }

    private fun checkSignIn() {
        val signedIn = true
        val p = prefs(this)
        if (signInChanged(p, signedIn)) {
            CookieManager.getInstance().flush()
            android.widget.Toast.makeText(this, R.string.signed_in_toast, android.widget.Toast.LENGTH_LONG).show()
            carLink?.reload()
        }
        val install = installWarningNow()
        installBanner?.visibility = if (install) View.VISIBLE else View.GONE
        banner?.visibility = if (!install && bannerShown(signedIn, bannerClosed(p))) View.VISIBLE else View.GONE
        // Se pide una sola vez al abrir la app (las alertas para abrir la app en el auto la necesitan); luego se puede activar desde Ajustes.
        if (android.os.Build.VERSION.SDK_INT >= 33 && !p.getBoolean("notifAsked", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            p.edit().putBoolean("notifAsked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    // Aviso de seguridad a pantalla completa: tapa la app hasta aceptarlo (atras sale de la app).
    private fun showSafety() {
        val root = root ?: return
        root.addView(android.widget.ScrollView(this).apply {
            setBackgroundColor(UI_BG)
            isFillViewport = true
            isClickable = true
            addView(android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(24), dp(56), dp(24), dp(28))
                addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.sign_warning) },
                    android.widget.LinearLayout.LayoutParams(dp(160), dp(160)))
                fun line(text: Int, size: Float, weight: Int, color: Int, top: Int) = addView(
                    uiText(context, size, weight, color).apply {
                        setText(text)
                        setLineSpacing(0f, 1.15f)
                    },
                    android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) },
                )
                line(R.string.safety_title, 40f, 800, UI_FG, 28)
                line(R.string.safety_text, 18f, 400, UI_FG, 12)
                line(R.string.phone_notice, 16f, 400, UI_MUTED, 16)
                addView(View(context), android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
                addView(uiText(context, 18f, 800, UI_INK).apply {
                    setText(R.string.safety_accept)
                    gravity = android.view.Gravity.CENTER
                    background = uiRipple(UI_ACCENT, dp(12).toFloat())
                    minHeight = dp(60)
                    accessibilityDelegate = object : View.AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.className = android.widget.Button::class.java.name
                        }
                    }
                    setOnClickListener {
                        acceptSafety(prefs(this@LoginActivity))
                        closeSafety()
                    }
                }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
            })
        }.also { safety = it }, FrameLayout.LayoutParams(-1, -1))
        page?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun closeSafety() {
        safety?.let { root?.removeView(it) }
        safety = null
        page?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        askNavAccess()
    }

    private var navDialog: android.app.AlertDialog? = null

    private fun askNavAccess() {
        val p = prefs(this)
        if (safety != null || navDialog != null || !navAskPending(p, navAccess())) return
        navDialog = android.app.AlertDialog.Builder(this)
            .setTitle(R.string.flag_nav_overlay)
            .setMessage(getString(R.string.summary_nav_overlay) + ".\n\n" + getString(R.string.nav_access_ask))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                setFlag(p, "navOverlay", true)
                openNavAccess()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener {
                p.edit().putBoolean("navAsked", true).apply()
                navDialog = null
            }
            .show()
    }

    private fun openRemote() {
        if (remote != null) return
        remote = RemoteBar(this, car, full = true, onClose = ::closeRemote).also { root?.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        page?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun closeRemote() {
        val r = remote ?: return
        remote = null
        r.release()
        root?.removeView(r)
        page?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private fun checkUpdate() = thread {
        val release = runCatching {
            JSONObject(URL(RELEASES_API).openStream().bufferedReader().use { it.readText() })
        }.getOrNull() ?: return@thread
        val tag = release.optString("tag_name")
        val page = release.optString("html_url").takeIf { it.startsWith("https://autodashos.com/") } ?: return@thread
        val current = packageManager.getPackageInfo(packageName, 0).versionName ?: return@thread
        if (!isNewer(tag, current) || prefs(this).getString("skippedUpdate", null) == tag) return@thread
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.update_title, tag))
                .setMessage(R.string.update_message)
                .setPositiveButton(R.string.update_download) { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                .setNegativeButton(R.string.update_skip) { _, _ -> prefs(this).edit().putString("skippedUpdate", tag).apply() }
                .show()
        }
    }

    override fun onDestroy() {
        remote?.release()
        bar?.release()
        client?.release()
        web?.destroy()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        License.onChanged = null
        root?.removeCallbacks(licenseTick)
        CookieManager.getInstance().flush()
        carLink?.reload()
    }

    private fun pick(tab: Tab) {
        when (tab) {
            Tab.HOME -> web?.loadUrl(HOME_URL)
            // "#new": abre la lista sin retomar el ultimo canal (ver el final de iptv.html).
            // Si ya esta en la lista, cierra el video o el selector abierto.
            Tab.LIVE -> web?.let {
                if (it.url?.startsWith(IPTV_URL) != true) loadWithUa(it, "$IPTV_URL#new")
                else it.evaluateJavascript("(typeof iptvBack==='function')&&iptvBack()", null)
            }
            Tab.SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    // La barra inferior de Ajustes vuelve a esta pantalla con la pestana elegida.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_TAB)?.let { name -> Tab.entries.find { it.name == name } }?.let(::pick)
    }

    private var lastBackAt = 0L

    // En la pantalla IPTV, atras cierra primero el video o el selector (iptvBack); si no habia nada abierto, ejecuta `otherwise`.
    private fun backIptvFirst(otherwise: () -> Unit) {
        val w = web
        val url = w?.url.orEmpty()
        val fn = when {
            url.contains("/assets/iptv.html") -> "iptvBack"
            url.contains("/assets/radio.html") -> "__lsBack"
            else -> return otherwise()
        }
        w!!.evaluateJavascript("(typeof $fn==='function')&&$fn()") { if (it != "true") otherwise() }
    }

    private fun handleBack() = when {
        safety != null -> finish()
        remote != null -> closeRemote()
        else -> backIptvFirst { handleBackDefault() }
    }

    private fun handleBackDefault() {
        val w = web
        val url = w?.url.orEmpty()
        if (w != null && !url.startsWith(HOME_URL)) {
            if (w.canGoBack()) w.goBack() else w.loadUrl(HOME_URL)
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastBackAt < 2000) finish()
        else {
            lastBackAt = now
            android.widget.Toast.makeText(this, R.string.press_back_again, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = handleBack()
}
