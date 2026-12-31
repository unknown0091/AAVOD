package ar.com.psg.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

// Aspecto de la app: senales de ruta de noche. Mismos valores que res/values/colors.xml y que las variables CSS de home.html e iptv.html.
internal const val UI_BG = 0xFF111417.toInt()
internal const val UI_SURFACE = 0xFF1C2126.toInt()
internal const val UI_RAISED = 0xFF2A3138.toInt()
internal const val UI_LINE = 0xFF3A424B.toInt()
internal const val UI_FG = 0xFFF4F6F7.toInt()
internal const val UI_MUTED = 0xFFAAB4BE.toInt()
internal const val UI_ACCENT = 0xFFFFC629.toInt()
internal const val UI_INK = 0xFF17140A.toInt()
private const val UI_DASH = 0xFF66717C.toInt()

internal fun Context.uiFont(weight: Int): Typeface =
    runCatching { Typeface.create(resources.getFont(R.font.overpass), weight, false) }
        .getOrDefault(if (weight >= 700) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)

internal fun uiText(ctx: Context, size: Float, weight: Int = 400, color: Int = UI_FG, lines: Int = Int.MAX_VALUE) = TextView(ctx).apply {
    textSize = size
    typeface = ctx.uiFont(weight)
    setTextColor(color)
    maxLines = lines
    if (lines != Int.MAX_VALUE) ellipsize = android.text.TextUtils.TruncateAt.END
}

internal fun uiShape(color: Int, radius: Float) = GradientDrawable().apply {
    cornerRadius = radius
    setColor(color)
}

// Fondo de color con la respuesta al toque recortada a la misma forma.
internal fun uiRipple(color: Int, radius: Float) = android.graphics.drawable.RippleDrawable(
    android.content.res.ColorStateList.valueOf(0x40FFFFFF), uiShape(color, radius), uiShape(-1, radius),
)

internal fun uiIconButton(ctx: Context, icon: Int, label: Int, sizeDp: Int, bg: Int = 0, fg: Int = UI_FG, iconDp: Int = 24, onClick: () -> Unit) =
    ImageButton(ctx).apply {
        setImageResource(icon)
        contentDescription = ctx.getString(label)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = dp((sizeDp - iconDp) / 2)
        setPadding(pad, pad, pad, pad)
        background = uiRipple(bg, dp(sizeDp) / 2f)
        imageTintList = android.content.res.ColorStateList.valueOf(fg)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        setOnClickListener { onClick() }
    }

// Progreso con forma de linea de carril: rayas grises y, encima, lo ya visto en amarillo continuo. El nivel (0..10000) es el avance.
internal class LaneDrawable(private val thickness: Int) : Drawable() {
    private val paint = Paint()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val top = b.exactCenterY() - thickness / 2f
        val done = b.left + b.width() * (level / 10_000f)
        paint.color = UI_DASH
        var x = b.left.toFloat()
        while (x < b.right) {
            val end = minOf(x + thickness * 3, b.right.toFloat())
            if (end > done) canvas.drawRect(maxOf(x, done), top, end, top + thickness, paint)
            x += thickness * 5
        }
        paint.color = UI_ACCENT
        if (level > 0) canvas.drawRect(b.left.toFloat(), top, done, top + thickness, paint)
    }

    override fun onLevelChange(level: Int): Boolean {
        invalidateSelf()
        return true
    }

    override fun getIntrinsicHeight() = thickness
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal enum class Tab { HOME, LIVE, SETTINGS }

// Barra inferior del telefono. "Volver" aparece solo mientras se navega un sitio.
internal class NavBar(ctx: Context, private val onBack: (() -> Unit)?, private val onPick: (Tab) -> Unit) : LinearLayout(ctx) {
    private val back = item(R.drawable.ic_arrow_back, R.string.back) { onBack?.invoke() }.apply { visibility = View.GONE }
    private val tabs = mapOf(
        Tab.HOME to item(R.drawable.ic_home, R.string.home_home) { onPick(Tab.HOME) },
        Tab.LIVE to item(R.drawable.ic_live_tv, R.string.live_tv) { onPick(Tab.LIVE) },
        Tab.SETTINGS to item(R.drawable.ic_settings, R.string.settings) { onPick(Tab.SETTINGS) },
    )

    init {
        orientation = VERTICAL
        setBackgroundColor(UI_BG)
        addView(View(ctx).apply { setBackgroundColor(UI_LINE) }, LayoutParams(-1, dp(1)))
        addView(LinearLayout(ctx).apply {
            addView(back, LayoutParams(0, -1, 1f))
            tabs.values.forEach { addView(it, LayoutParams(0, -1, 1f)) }
        }, LayoutParams(-1, dp(68)))
    }

    private fun item(icon: Int, label: Int, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        background = uiRipple(0, 0f)
        addView(ImageView(context).apply { setImageResource(icon) }, LayoutParams(dp(24), dp(24)))
        addView(uiText(context, 13f, 700, UI_MUTED, 1).apply {
            setText(label)
            setPadding(0, dp(4), 0, 0)
        }, LayoutParams(-2, -2))
        contentDescription = context.getString(label)
        isFocusable = true
        setOnClickListener { onClick() }
        paint(this, false)
    }

    private fun paint(item: LinearLayout, on: Boolean) {
        val c = if (on) UI_ACCENT else UI_MUTED
        (item.getChildAt(0) as ImageView).imageTintList = android.content.res.ColorStateList.valueOf(c)
        (item.getChildAt(1) as TextView).setTextColor(c)
        item.isSelected = on
    }

    fun select(tab: Tab?) {
        tabs.forEach { (t, v) -> paint(v, t == tab) }
        back.visibility = if (tab == null && onBack != null) View.VISIBLE else View.GONE
    }
}
