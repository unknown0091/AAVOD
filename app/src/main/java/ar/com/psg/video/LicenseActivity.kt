package ar.com.psg.video

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

// Comprar y activar. Se abre desde Ajustes, y sola al terminar las 24 horas gratis: entonces LoginActivity se cierra y atras sale de la app.
class LicenseActivity : Activity() {
    private var typed = ""
    private var busy = false
    private var wasLocked = false
    private var message: Pair<String, Int>? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        typed = savedInstanceState?.getString("key").orEmpty()
        wasLocked = License.locked(this)
        show()
    }

    // El servidor puede decir que la prueba no habia terminado (reloj del telefono mal puesto): se vuelve a la app.
    override fun onResume() {
        super.onResume()
        License.onChanged = { if (wasLocked && License.email(this) == null && !License.locked(this)) openApp() }
        License.sync(this)
    }

    override fun onPause() {
        super.onPause()
        License.onChanged = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("key", typed)
    }

    private fun show() {
        val email = License.email(this)
        val locked = License.locked(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }
        fun add(v: View, top: Int, height: Int = -2) = column.addView(v, LinearLayout.LayoutParams(-1, height).apply { topMargin = dp(top) })
        fun text(s: String, size: Float, weight: Int, color: Int, top: Int) = add(uiText(this, size, weight, color).apply {
            text = s
            setLineSpacing(0f, 1.15f)
        }, top)
        fun button(label: String, bg: Int, fg: Int, top: Int, click: () -> Unit) = add(uiText(this, 18f, 800, fg).apply {
            text = label
            gravity = Gravity.CENTER
            background = uiRipple(bg, dp(12).toFloat())
            minHeight = dp(60)
            isEnabled = !busy
            alpha = if (busy) 0.5f else 1f
            setOnClickListener { click() }
        }, top)

        column.addView(android.widget.ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(dp(72), dp(72)))
        if (email != null) {
            text(getString(R.string.license_active), 32f, 800, UI_FG, 20)
            text(getString(R.string.license_active_text, email), 18f, 400, UI_FG, 12)
            button(getString(R.string.notif_open_title), UI_ACCENT, UI_INK, 28) { openApp() }
        } else {
            text(getString(if (locked) R.string.license_over else R.string.license_title), 32f, 800, UI_FG, 20)
            if (!locked) text(getString(R.string.license_trial, hoursLeft(License.trialLeft(this))), 18f, 700, UI_ACCENT, 12)
            text(getString(R.string.license_text, PRICE), 18f, 400, UI_FG, 12)
            button(getString(R.string.license_buy, PRICE), UI_ACCENT, UI_INK, 24) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BUY_URL))) }
            }
            text(getString(R.string.license_key), 18f, 700, UI_FG, 36)
            text(getString(R.string.license_key_hint), 16f, 400, UI_MUTED, 4)
            val field = EditText(this).apply {
                setText(typed)
                hint = getString(R.string.license_key)
                contentDescription = hint
                typeface = uiFont(600)
                textSize = 18f
                setTextColor(UI_FG)
                setHintTextColor(UI_MUTED)
                background = uiShape(UI_SURFACE, dp(12).toFloat()).apply { setStroke(dp(2), UI_LINE) }
                setPadding(dp(16), 0, dp(16), 0)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                    android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                isEnabled = !busy
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable) { typed = s.toString() }
                })
                setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_DONE).also { if (it) submit() } }
            }
            add(field, 12, dp(60))
            message?.let { (s, color) -> text(s, 16f, 600, color, 12) }
            button(getString(R.string.license_activate), UI_RAISED, UI_FG, 12) { submit() }
        }
        text(getString(R.string.license_phone, License.shownDevice(this)), 14f, 400, UI_MUTED, 28)

        setContentView(android.widget.ScrollView(this).apply {
            setBackgroundColor(UI_BG)
            isFillViewport = true
            addView(column)
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val b = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                        androidx.core.view.WindowInsetsCompat.Type.ime(),
                )
                v.setPadding(b.left, b.top, b.right, b.bottom)
                androidx.core.view.WindowInsetsCompat.CONSUMED
            }
        })
    }

    private fun submit() {
        if (busy) return
        val key = normalizeKey(typed)
        if (key == null) {
            message = getString(licenseError("bad_key")) to ERROR
            return show()
        }
        busy = true
        message = getString(R.string.license_working) to UI_MUTED
        show()
        License.activate(this, key) { error ->
            busy = false
            message = error?.let { getString(licenseError(it)) to ERROR }
            if (!isDestroyed) show()
        }
    }

    private fun openApp() {
        startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    private companion object {
        const val ERROR = 0xFFFF9C8F.toInt()
    }
}
