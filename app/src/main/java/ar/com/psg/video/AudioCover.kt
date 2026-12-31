package ar.com.psg.video

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

internal class AudioCover(ctx: Context) {
    private val title = uiText(ctx, 40f, 800, lines = 2)
    private val lane = LaneDrawable((8 * ctx.resources.displayMetrics.density).toInt())
    private val position = uiText(ctx, 20f, lines = 1).apply { fontFeatureSettings = "tnum" }
    private val duration = uiText(ctx, 20f, lines = 1).apply { fontFeatureSettings = "tnum" }
    private var endPanel = false
    private var length = 0
    private val time = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.INVISIBLE
        addView(View(ctx).apply { background = lane }, LinearLayout.LayoutParams(-1, dp(8)))
        addView(LinearLayout(ctx).apply {
            setPadding(0, dp(10), 0, 0)
            addView(position)
            addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(duration)
        })
    }

    val view: FrameLayout = FrameLayout(ctx).apply {
        setBackgroundColor(UI_BG)
        visibility = View.GONE
        isClickable = true
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(24))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                addView(android.widget.ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_headphones)
                    imageTintList = android.content.res.ColorStateList.valueOf(UI_ACCENT)
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                addView(uiText(ctx, 20f, color = UI_MUTED).apply { setText(R.string.audio_only_moving) },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(time, LinearLayout.LayoutParams(-1, -2))
        }, FrameLayout.LayoutParams(-1, -1))
    }

    val shown get() = view.visibility == View.VISIBLE

    fun update(on: Boolean, titleText: String) {
        view.visibility = if (on) View.VISIBLE else View.GONE
        title.text = titleText
    }

    // Duracion 0 (vivo o sin datos): sin linea de tiempo.
    fun time(seconds: Int, total: Int) {
        length = total
        if (total > 0) {
            lane.level = (seconds.toLong() * 10_000 / total).toInt().coerceIn(0, 10_000)
            position.text = clock(seconds.toLong())
            duration.text = clock(total.toLong())
        }
        showTime()
    }

    // El aviso de fin de video se apoya abajo: mientras esta, la linea de tiempo le deja el lugar.
    fun endPanelUp(up: Boolean) {
        endPanel = up
        showTime()
    }

    private fun showTime() {
        time.visibility = if (length > 0 && !endPanel) View.VISIBLE else View.INVISIBLE
    }
}
