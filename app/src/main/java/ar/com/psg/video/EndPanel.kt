package ar.com.psg.video

import android.content.Context
import android.view.View
import android.widget.FrameLayout

private const val END_BAR_DP = 320

internal class EndPanel(ctx: Context) {
    private var panel: View? = null
    private var text: android.widget.TextView? = null
    private var fill: View? = null

    val view: FrameLayout = FrameLayout(ctx).apply {
        visibility = View.GONE
        addView(android.widget.LinearLayout(ctx).also { panel = it }.apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(28), dp(20), dp(28), dp(24))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(PANEL_CORNER_DP).toFloat()
                setColor(UI_RAISED)
            }
            addView(android.widget.TextView(ctx).also { text = it }.apply {
                setTextColor(UI_FG)
                textSize = 28f
                maxLines = 2
                maxWidth = dp(420)
                typeface = ctx.uiFont(800)
            }, android.widget.LinearLayout.LayoutParams(-2, -2))
            addView(android.widget.TextView(ctx).apply {
                setText(R.string.going_home_tap)
                setTextColor(UI_MUTED)
                typeface = ctx.uiFont(400)
                textSize = 20f
                maxLines = 2
                maxWidth = dp(420)
                setPadding(0, dp(4), 0, dp(20))
            }, android.widget.LinearLayout.LayoutParams(-2, -2))
            addView(FrameLayout(ctx).apply {
                background = LaneDrawable(dp(PANEL_BAR_DP))
                addView(View(ctx).also { fill = it }.apply { setBackgroundColor(UI_ACCENT) }, FrameLayout.LayoutParams(-1, -1))
            }, android.widget.LinearLayout.LayoutParams(dp(END_BAR_DP), dp(PANEL_BAR_DP)))
        }, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
    }

    fun setText(s: String) {
        text?.text = s
    }

    fun show() {
        fill?.run {
            animate().cancel()
            pivotX = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) END_BAR_DP * resources.displayMetrics.density else 0f
            scaleX = 1f
            animate().scaleX(0f).setDuration(5000).setInterpolator(android.view.animation.LinearInterpolator()).start()
        }
        view.alpha = 0f
        view.visibility = View.VISIBLE
        view.animate().alpha(1f).setDuration(200).start()
    }

    fun hide() {
        fill?.animate()?.cancel()
        view.visibility = View.GONE
    }

    fun place(overCover: Boolean) {
        val panel = panel ?: return
        panel.layoutParams = FrameLayout.LayoutParams(-2, -2,
            if (overCover) android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.CENTER).apply {
            if (overCover) bottomMargin = (8 * panel.resources.displayMetrics.density).toInt()
        }
    }
}
