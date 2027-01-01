package io.github.midvella.vixarecord.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.*
import android.view.WindowManager.LayoutParams
import android.widget.*
import io.github.midvella.vixarecord.R
import io.github.midvella.vixarecord.ui.Consent
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** A launcher button before capture, then countdown and controls owned by the service. */
class Overlay(private val app: Context, private val opacity: Int) {
    companion object {
        private var idle: WeakReference<Overlay>? = null
        /** Set by the visible studio so its button follows a launcher dismissed elsewhere. */
        var armedChanged: (() -> Unit)? = null
        val armed get() = idle?.get()?.view != null

        fun arm(context: Context, opacity: Int) {
            disarm()
            val overlay = Overlay(context.applicationContext, opacity).apply {
                attachBall()
                bubble?.apply {
                    text = "●"
                    contentDescription = app.getString(R.string.menu)
                }
            }
            // The attached view owns its listeners. Never keep a dismissed window alive.
            idle = WeakReference(overlay)
            if (armed) armedChanged?.invoke()
        }

        fun disarm() {
            val visible = armed
            idle?.get()?.close()
            idle = null
            if (visible) armedChanged?.invoke()
        }
    }
    private val wm = app.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var number: TextView? = null
    private var bubble: TextView? = null
    private var target: TextView? = null
    private var collapseMenu: (() -> Unit)? = null
    private var hidden = false
    private var reported = false
    private var state = Status()
    private fun dp(n: Int) = (app.resources.displayMetrics.density * n).roundToInt()
    private fun TextView.face(text: String, size: Float) = apply {
        this.text = text
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
    }
    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }

    private fun show(window: View, params: LayoutParams) {
        try {
            wm.addView(window, params)
            view = window
        } catch (_: RuntimeException) {
            close()
            if (!reported) Toast.makeText(app, R.string.overlay_denied, Toast.LENGTH_LONG).show()
            reported = true
        }
    }

    private fun params(w: Int, h: Int) = LayoutParams(w, h, LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_SECURE,
        PixelFormat.TRANSLUCENT)

    private fun closeMenu() {
        val collapse = collapseMenu ?: return
        collapseMenu = null
        collapse()
    }

    private fun hide() {
        if (state.phase == Phase.READY) return disarm()
        hidden = true
        close()
        Toast.makeText(app, R.string.hidden, Toast.LENGTH_LONG).show()
    }

    private fun screenshot() {
        // Keep our own secure window out of the picture.
        val window = view ?: return
        window.visibility = View.INVISIBLE
        window.postDelayed({ app.command(Command.SCREENSHOT) }, 150)
        window.postDelayed({ window.visibility = View.VISIBLE }, 900)
    }

    /** Expand the existing overlay in place, even when another app is in front. */
    @SuppressLint("RtlHardcoded")
    private fun openMenu(host: FrameLayout, at: LayoutParams, travelX: Int, travelY: Int) {
        if (collapseMenu != null || !host.isAttachedToWindow) return
        val ball = bubble ?: return
        val panel = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        fun entry(title: String, action: () -> Unit) = panel.addView(TextView(app).face(title, 16f).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            minWidth = dp(150)
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { closeMenu(); action() }
        }, LinearLayout.LayoutParams(-1, dp(48)))
        entry("✕  " + app.getString(R.string.close_menu)) {}
        if (state.phase == Phase.READY) entry(app.getString(R.string.start)) { start() }
        else {
            if (state.replaySeconds > 0)
                entry(app.getString(R.string.save_last, state.replaySeconds)) { app.command(Command.SAVE) }
            if (state.phase == Phase.LIVE) entry(app.getString(R.string.pause)) { app.command(Command.PAUSE) }
            else entry(app.getString(R.string.resume)) { app.command(Command.RESUME) }
            entry(app.getString(R.string.screenshot)) { screenshot() }
            entry(app.getString(R.string.stop)) { app.command(Command.STOP) }
        }
        entry(app.getString(R.string.hide)) { hide() }
        val menu = ScrollView(app).apply {
            background = shape(0xf21b1828.toInt(), 24)
            addView(panel, -1, -2)
        }
        val availableWidth = travelX + at.width
        val availableHeight = travelY + at.height
        fun atMost(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.AT_MOST)
        menu.measure(atMost(availableWidth), atMost(availableHeight))
        val expanded = params(menu.measuredWidth, menu.measuredHeight).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            flags = flags or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            val left = if (at.x > travelX / 2) at.x + at.width - menu.measuredWidth else at.x
            x = left.coerceIn(0, availableWidth - menu.measuredWidth)
            y = at.y.coerceAtMost(availableHeight - menu.measuredHeight)
        }
        collapseMenu = {
            host.removeView(menu)
            ball.visibility = View.VISIBLE
            if (host.isAttachedToWindow) runCatching { wm.updateViewLayout(host, at) }
                .onFailure { Log.w("VixaRecord", "Cannot restore floating control", it) }
        }
        try {
            ball.visibility = View.INVISIBLE
            host.addView(menu, -1, -1)
            wm.updateViewLayout(host, expanded)
        } catch (e: RuntimeException) {
            Log.w("VixaRecord", "Cannot expand floating control", e)
            closeMenu()
            Toast.makeText(app, R.string.overlay_denied, Toast.LENGTH_LONG).show()
        }
    }

    // Consent removes the launcher once it actually opens.
    private fun start() {
        runCatching {
            app.startActivity(Intent(app, Consent::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(app, R.string.open_error, Toast.LENGTH_LONG).show() }
    }

    /** Drop area for the launcher. It never takes touches, so the drag stays with the ball. */
    @SuppressLint("RtlHardcoded")
    private fun showTarget(size: Int, x: Int, y: Int) {
        if (target != null) return
        val mark = TextView(app).face("✕", 20f).apply { background = shape(0xee1b1828.toInt(), 32) }
        val layout = params(size, size).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            flags = flags or LayoutParams.FLAG_NOT_TOUCHABLE
            this.x = x
            this.y = y
        }
        if (runCatching { wm.addView(mark, layout) }.isSuccess) target = mark
    }

    private fun hideTarget() {
        target?.let { runCatching { wm.removeViewImmediate(it) } }
        target = null
    }

    fun render(next: Status) {
        if (next.phase != state.phase) closeMenu()
        state = next
        if (next.phase == Phase.COUNTDOWN) {
            if (number == null && !reported) {
                close()
                val panel = LinearLayout(app).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(10), dp(20), dp(20))
                    background = shape(0xee1b1828.toInt(), 30)
                    number = TextView(app).face(next.seconds.toString(), 62f)
                    addView(number, dp(168), dp(90))
                    addView(TextView(app).face(app.getString(R.string.skip), 16f).apply {
                        background = shape(0xff6741cc.toInt(), 20)
                        setOnClickListener { app.command(Command.SKIP) }
                    }, dp(168), dp(48))
                }
                show(panel, params(-2, -2).apply { gravity = Gravity.CENTER })
            }
            number?.text = "%d".format(next.seconds)
        } else if (next.active && opacity > 0 && !hidden) {
            if (bubble == null && !reported) {
                close()
                attachBall()
            }
            val replay = next.replaySeconds > 0
            bubble?.apply {
                text = when {
                    replay -> "↶${next.replaySeconds}"
                    next.phase == Phase.LIVE -> "●"
                    else -> "Ⅱ"
                }
                contentDescription = if (replay) app.getString(R.string.save_last, next.replaySeconds)
                    else app.getString(R.string.menu)
            }
        } else close()
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun attachBall() {
        val size = dp(50)
        val layout = params(size, size).apply {
            // Coordinates follow the physical pointer even in RTL locales.
            gravity = Gravity.TOP or Gravity.LEFT
            alpha = opacity / 100f
        }
        val prefs = app.getSharedPreferences("studio", Context.MODE_PRIVATE)
        var right = prefs.getBoolean("ballRight", true)
        var vertical = prefs.getFloat("ballY", .35f)
        var travelX = 0
        var travelY = 0
        fun move(x: Int, y: Int) {
            layout.x = x.coerceIn(0, travelX)
            layout.y = y.coerceIn(0, travelY)
            val window = view ?: return
            if (window.isAttachedToWindow) runCatching { wm.updateViewLayout(window, layout) }
        }
        fun dock() {
            val margin = minOf(dp(4), travelX / 2)
            move(if (right) travelX - margin else margin, (vertical * travelY).roundToInt())
        }
        fun resize() {
            closeMenu()
            val metrics = app.resources.displayMetrics
            var width = metrics.widthPixels
            var height = metrics.heightPixels
            if (Build.VERSION.SDK_INT >= 30) {
                val window = wm.maximumWindowMetrics
                val bars = window.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                width = window.bounds.width() - bars.left - bars.right
                height = window.bounds.height() - bars.top - bars.bottom
            }
            travelX = (width - size).coerceAtLeast(0)
            travelY = (height - size).coerceAtLeast(0)
            dock()
        }
        // The start button can be visible before a capture service exists.
        val host = object : FrameLayout(app) {
            override fun onConfigurationChanged(newConfig: Configuration) {
                super.onConfigurationChanged(newConfig)
                resize()
            }

            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    closeMenu()
                    return true
                }
                return super.dispatchTouchEvent(event)
            }
        }
        val ball = object : TextView(app) {
            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                super.onLayout(changed, left, top, right, bottom)
                // Docked at an edge, the ball would otherwise lose its drags to the back gesture.
                if (changed) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
            }
        }.face("", 17f)
        host.addView(ball, size, size)
        bubble = ball
        ball.background = shape(0xff6741cc.toInt(), 32).apply { setStroke(dp(2), Color.WHITE) }
        ball.setOnClickListener {
            // A replay is worth saving without a detour through the menu.
            if (state.replaySeconds > 0) app.command(Command.SAVE)
            else openMenu(host, layout, travelX, travelY)
        }
        ball.setOnLongClickListener {
            if (state.phase == Phase.READY) disarm()
            else openMenu(host, layout, travelX, travelY)
            true
        }
        var x = 0f
        var y = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val targetSize = dp(60)
        fun targetX() = (travelX + size - targetSize) / 2
        fun targetY() = travelY + size - targetSize - dp(32)
        fun overTarget(): Boolean {
            if (target == null) return false
            val dx = layout.x + size / 2 - targetX() - targetSize / 2
            val dy = layout.y + size / 2 - targetY() - targetSize / 2
            return dx * dx + dy * dy < targetSize * targetSize
        }
        val slop = ViewConfiguration.get(app).scaledTouchSlop
        // Allow a little finger movement when opening the menu on a docked ball.
        // Keep the stricter threshold for one-tap replay saves and the launcher.
        val dragSlop = if (state.active && state.replaySeconds == 0) maxOf(slop, size / 4) else slop
        ball.setOnTouchListener { v, event ->
            // A long press can expand this window before the finger lifts.
            if (collapseMenu != null) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = event.rawX
                    y = event.rawY
                    startX = layout.x
                    startY = layout.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - x
                    val dy = event.rawY - y
                    if (!dragging && dx * dx + dy * dy > dragSlop * dragSlop) {
                        dragging = true
                        v.cancelLongPress()
                        v.isPressed = false
                        if (state.phase == Phase.READY) showTarget(targetSize, targetX(), targetY())
                    }
                    if (dragging) {
                        move((startX + dx).roundToInt(), (startY + dy).roundToInt())
                        val drop = overTarget()
                        target?.background = shape(if (drop) 0xffff493f.toInt() else 0xee1b1828.toInt(), 32)
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            hideTarget()
                            if (drop) {
                                // Let this touch finish before its window goes away.
                                v.post { disarm() }
                                return@setOnTouchListener true
                            }
                            right = layout.x > travelX / 2
                            vertical = layout.y.toFloat() / travelY.coerceAtLeast(1)
                            prefs.edit().putBoolean("ballRight", right).putFloat("ballY", vertical).apply()
                            dock()
                        }
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    hideTarget()
                    dock()
                }
            }
            false
        }
        resize()
        show(host, layout)
    }

    fun close() {
        collapseMenu = null
        hideTarget()
        view?.let { runCatching { wm.removeViewImmediate(it) } }
        view = null
        bubble = null
        number = null
    }
}
