package ar.com.psg.video

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

internal fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

// Control del auto desde el telefono. `full` = pantalla completa (se abre al tocar la barra chica); `onOpen` abre y `onClose` cierra.
internal class RemoteBar(
    ctx: Context,
    private val car: MediaController,
    private val full: Boolean = false,
    private val onOpen: () -> Unit = {},
    private val onClose: () -> Unit = {},
) : LinearLayout(ctx) {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val art = android.widget.ImageView(ctx).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        background = uiShape(UI_RAISED, dp(12).toFloat())
        clipToOutline = true
    }
    private val status = uiText(ctx, 13f, 700, UI_ACCENT, 1).apply { setText(R.string.video_sent) }
    private val title = uiText(ctx, if (full) 28f else 16f, if (full) 800 else 700)
    private val channel = uiText(ctx, 17f, 400, UI_MUTED, 2)
    private val position = uiText(ctx, 15f, 400, UI_MUTED, 1).apply { fontFeatureSettings = "tnum" }
    private val duration = uiText(ctx, 15f, 400, UI_MUTED, 1).apply { fontFeatureSettings = "tnum" }
    private val previous = button(R.drawable.ic_skip_previous, R.string.previous, 72) { car.transportControls.skipToPrevious() }
    private val next = button(R.drawable.ic_skip_next, R.string.next, 72) { car.transportControls.skipToNext() }
    private val playPause = uiIconButton(
        ctx, R.drawable.ic_play_arrow, R.string.play, if (full) 112 else 48, UI_ACCENT, UI_INK, if (full) 56 else 28,
    ) { if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play() }
    private val rewind = skipButton(R.drawable.ic_replay_10, R.string.rewind_10) { car.transportControls.sendCustomAction(REWIND, null) }
    private val forward = skipButton(R.drawable.ic_forward_10, R.string.forward_10) { car.transportControls.sendCustomAction(FORWARD, null) }
    private val controls = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        val space = { View(ctx).also { if (full) addView(it, LayoutParams(0, 1, 1f)) } }
        addView(previous)
        space()
        addView(playPause)
        space()
        addView(next)
    }
    private val skips = LinearLayout(ctx).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(rewind, LayoutParams(0, dp(64), 1f).apply { rightMargin = dp(12) })
        addView(forward, LayoutParams(0, dp(64), 1f))
    }
    private var dragging = false
    private val seek = android.widget.SeekBar(ctx).apply {
        progressDrawable = LaneDrawable(dp(if (full) 8 else 4))
        maxHeight = dp(if (full) 8 else 4)
        splitTrack = false
        background = null
        thumb = if (full) android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setSize(dp(22), dp(22))
            setColor(UI_ACCENT)
        } else null
        thumbOffset = 0
        contentDescription = ctx.getString(R.string.gesture_bar)
        setPadding(0, dp(if (full) 14 else 10), 0, dp(if (full) 14 else 10))
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) position.text = clock(p.toLong())
            }
            override fun onStartTrackingTouch(b: android.widget.SeekBar) { dragging = true }
            override fun onStopTrackingTouch(b: android.widget.SeekBar) {
                dragging = false
                car.transportControls.seekTo(b.progress * 1000L)
            }
        })
    }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(s: PlaybackState?) = update()
    }
    private var onHome = true

    fun setOnHome(home: Boolean) {
        if (home == onHome) return
        onHome = home
        update()
    }

    private var carOpen = carPlaying()
    private val tick = object : Runnable {
        override fun run() {
            if (carPlaying() != carOpen) update()
            updateTime()
            handler.postDelayed(this, 1000)
        }
    }

    init {
        orientation = VERTICAL
        if (full) buildFull() else buildCompact()
        car.registerCallback(callback, handler)
        update()
        handler.post(tick)
    }

    private fun buildCompact() {
        setBackgroundColor(UI_RAISED)
        setPadding(dp(16), dp(10), dp(8), dp(6))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(0, 0, dp(8), 0)
                addView(status)
                addView(title)
            }, LayoutParams(0, -2, 1f))
            addView(controls)
        })
        addView(seek, LayoutParams(-1, -2).apply { marginEnd = dp(8) })
    }

    private fun buildFull() {
        setBackgroundColor(UI_BG)
        isClickable = true
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(16), 0)
            addView(uiIconButton(context, R.drawable.ic_arrow_back, R.string.back, 48) { onClose() })
            addView(uiText(context, 20f, 800, lines = 1).apply {
                setText(R.string.video_sent)
                setPadding(dp(4), 0, 0, 0)
            })
        }, LayoutParams(-1, dp(68)))
        val metrics = resources.displayMetrics
        val artHeight = minOf((metrics.widthPixels - dp(40)) * 9 / 16, metrics.heightPixels * 2 / 5)
        addView(android.widget.ScrollView(context).apply {
            isFillViewport = true
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(28))
                addView(art, LayoutParams(-1, artHeight))
                addView(title, LayoutParams(-1, -2).apply { topMargin = dp(24) })
                addView(channel, LayoutParams(-1, -2).apply { topMargin = dp(4) })
                addView(View(context), LayoutParams(-1, 0, 1f))
                addView(seek, LayoutParams(-1, -2).apply { topMargin = dp(20) })
                addView(LinearLayout(context).apply {
                    addView(position)
                    addView(View(context), LayoutParams(0, 1, 1f))
                    addView(duration)
                })
                addView(controls, LayoutParams(-1, -2).apply { topMargin = dp(24) })
                addView(skips, LayoutParams(-1, -2).apply { topMargin = dp(28) })
            })
        }, LayoutParams(-1, 0, 1f))
    }

    fun release() {
        handler.removeCallbacks(tick)
        car.unregisterCallback(callback)
    }

    private fun button(icon: Int, label: Int, fullSize: Int, onClick: () -> Unit) =
        uiIconButton(context, icon, label, if (full) fullSize else 48, if (full) UI_SURFACE else 0, UI_FG, if (full) 36 else 28, onClick)

    private fun skipButton(icon: Int, label: Int, onClick: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        background = uiRipple(UI_SURFACE, dp(12).toFloat())
        addView(android.widget.ImageView(context).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(UI_FG)
        }, LayoutParams(dp(24), dp(24)))
        addView(uiText(context, 16f, 700, lines = 1).apply {
            setText(label)
            setPadding(dp(8), 0, 0, 0)
        })
        contentDescription = context.getString(label)
        setOnClickListener { onClick() }
    }

    private fun update() {
        val m = car.metadata
        val s = car.playbackState
        val pending = s?.state == PlaybackState.STATE_ERROR
        carOpen = carPlaying()
        if (full && m == null) {
            handler.post { onClose() }
            return
        }
        val notice = !pending && m == null && !carOpen && onHome
        if (!full) visibility = if (m != null || pending || notice) VISIBLE else GONE
        title.text = when {
            pending -> s?.errorMessage
            notice -> context.getString(R.string.phone_notice)
            else -> m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        }
        title.maxLines = if (pending) 4 else if (notice) 6 else if (full) 3 else 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        val control = !carOpen && !pending && m != null
        channel.text = when {
            pending || notice -> ""
            control -> context.getString(R.string.open_car_to_control)
            else -> m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        }
        status.setText(if (control) R.string.open_car_to_control else R.string.video_sent)
        art.setImageBitmap(if (pending || notice) null else m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
        val message = if (pending || notice) GONE else VISIBLE
        for (v in listOf(art, status, controls, skips, seek, position, duration)) v.visibility = message
        val isPlaying = s?.state == PlaybackState.STATE_PLAYING
        playPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        playPause.contentDescription = context.getString(if (isPlaying) R.string.pause else R.string.play)
        val d = (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000
        seek.max = d.toInt()
        seek.isEnabled = d > 0 && carOpen
        for (v in listOf(previous, playPause, next, rewind, forward)) v.isEnabled = carOpen
        controls.alpha = if (carOpen) 1f else 0.4f
        skips.alpha = controls.alpha
        if (!full) {
            if (message == VISIBLE) setOnClickListener { onOpen() } else {
                setOnClickListener(null)
                isClickable = false
            }
        }
        duration.text = clock(d)
        updateTime()
    }

    private fun updateTime() {
        val s = car.playbackState ?: return
        if (dragging || s.position < 0) return
        val elapsed = if (s.state == PlaybackState.STATE_PLAYING) android.os.SystemClock.elapsedRealtime() - s.lastPositionUpdateTime else 0
        val max = seek.max.toLong()
        val seconds = ((s.position + elapsed * s.playbackSpeed).toLong() / 1000).let { if (max > 0) it.coerceAtMost(max) else it }
        seek.progress = seconds.toInt()
        position.text = clock(seconds)
    }
}
