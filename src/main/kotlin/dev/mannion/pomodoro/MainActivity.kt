package dev.mannion.pomodoro

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private data class Palette(val page: Int, val card: Int, val text: Int, val muted: Int, val line: Int,
        val focus: Int, val rest: Int, val onAccent: Int)

    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val palette by lazy {
        if (dark) Palette(0xFF191724.toInt(), 0xFF242135.toInt(), 0xFFF6F0FF.toInt(), 0xFFC7BDD9.toInt(),
            0xFF514966.toInt(), 0xFFC9ADFF.toInt(), 0xFF8DE0C1.toInt(), 0xFF1C102F.toInt())
        else Palette(0xFFF8F5FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF211638.toInt(), 0xFF615476.toInt(),
            0xFFE2D9F1.toInt(), 0xFF6333B5.toInt(), 0xFF006749.toInt(), 0xFFFFFFFF.toInt())
    }
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 200) }
    }
    private lateinit var ring: Ring
    private lateinit var phaseLabel: TextView
    private lateinit var timeLabel: TextView
    private lateinit var status: TextView
    private lateinit var progress: TextView
    private lateinit var counter: TextView
    private lateinit var start: Button
    private lateinit var reset: Button
    private lateinit var tune: Button
    private lateinit var alerts: Button
    private var lastAccent = 0
    private var shownText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TimerService.channels(this)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (!dark) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else mask, mask)
        }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = palette.page
            window.navigationBarColor = palette.page
        }
        val canvas = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(palette.page)
            clipToPadding = false
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val fit = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(fit.left, fit.top, fit.right, fit.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= 30) WindowInsets.CONSUMED else insets.consumeSystemWindowInsets()
            }
        }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 30) window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        else if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
        val frame = FrameLayout(this)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(19), dp(24), dp(22))
        }
        frame.addView(outer, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        canvas.addView(frame)
        setContentView(canvas)
        canvas.requestApplyInsets()

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(label("POMODORO", 13f, palette.text, bold = true).apply { letterSpacing = .15f })
        brand.addView(label("v${BuildConfig.VERSION_NAME}", 12f, palette.muted).apply { setPadding(0, dp(3), 0, 0) })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        tune = button("Settings", palette.card, palette.text, palette.line) { settings() }
        header.addView(tune, LinearLayout.LayoutParams(-2, -2))
        outer.addView(header)

        outer.addView(label("Make time to focus.", 28f, palette.text, bold = true).apply {
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }, row(top = 18))
        outer.addView(label("One block at a time.", 14f, palette.muted), row(top = 4))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = surface(palette.card, 30f, palette.line)
            setPadding(dp(14), dp(17), dp(14), dp(15))
        }
        val dial = FrameLayout(this)
        ring = Ring()
        dial.addView(ring, FrameLayout.LayoutParams(-1, -1))
        val middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        phaseLabel = label("Focus", 14f, palette.focus, bold = true).apply { gravity = Gravity.CENTER; letterSpacing = .06f }
        timeLabel = label("25:00", 51f, palette.text).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "'tnum'"
            setAutoSizeTextTypeUniformWithConfiguration(27, 56, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        status = label("Ready to start", 13f, palette.muted).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        middle.addView(phaseLabel)
        middle.addView(timeLabel, LinearLayout.LayoutParams(dp(172), dp(66)))
        middle.addView(status)
        dial.addView(middle, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val ringSize = (resources.displayMetrics.widthPixels - dp(100)).coerceIn(dp(156), dp(232))
        card.addView(dial, LinearLayout.LayoutParams(ringSize, ringSize))
        progress = label("", 14f, palette.muted).apply { gravity = Gravity.CENTER }
        card.addView(progress, row(top = 12))
        outer.addView(card, row(top = 19))

        start = button("Start focus", palette.focus, palette.onAccent) { toggle() }
        reset = button("Reset phase", palette.card, palette.text, palette.line) {
            val timer = TimerStore.settle(this)
            TimerStore.save(this, timer.reset())
            render()
        }
        outer.addView(start, row(top = 14))
        outer.addView(reset, row(top = 8))
        counter = label("", 15f, palette.text, bold = true).apply { gravity = Gravity.CENTER }
        outer.addView(counter, row(top = 16))
        alerts = button("Enable phase-end alerts", palette.page, palette.focus) { enableAlerts() }
        outer.addView(alerts, row(top = 5))
        render()
    }

    private fun row(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun label(string: String, size: Float, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = string; textSize = size; setTextColor(colour)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun surface(fill: Int, radius: Float, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = radius * resources.displayMetrics.density
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun pill(fill: Int, stroke: Int? = null) = RippleDrawable(
        ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x25000000), surface(fill, 19f, stroke), null)
    private fun button(string: String, fill: Int, ink: Int, stroke: Int? = null, action: () -> Unit) = Button(this).apply {
        text = string; setTextColor(ink); textSize = 15f; isAllCaps = false
        minimumHeight = dp(50); minHeight = dp(50)
        setPadding(dp(16), dp(10), dp(16), dp(10)); elevation = 0f; stateListAnimator = null
        background = pill(fill, stroke); setOnClickListener { action() }
    }

    private fun render() {
        val timer = TimerStore.settle(this)
        val left = timer.remaining(SystemClock.elapsedRealtime())
        val nextText = timerText(left)
        if (shownText != nextText) {
            timeLabel.text = nextText
            val seconds = secondsLeft(left)
            timeLabel.contentDescription = "${seconds / 60} minutes, ${seconds % 60} seconds remaining"
            shownText = nextText
        }
        val accent = if (timer.phase == Phase.FOCUS) palette.focus else palette.rest
        ring.drawProgress(left.toFloat() / timer.durations.millis(timer.phase), accent)
        if (accent != lastAccent) {
            phaseLabel.setTextColor(accent)
            start.background = pill(accent)
            lastAccent = accent
        }
        phaseLabel.replace(timer.phase.title)
        val fresh = left == timer.durations.millis(timer.phase)
        status.replace(when { timer.running -> "Running"; fresh -> "Ready to start"; else -> "Paused" })
        start.replace(when {
            timer.running -> "Pause"
            !fresh -> "Resume"
            timer.phase == Phase.FOCUS -> "Start focus"
            else -> "Start break"
        })
        progress.replace("${timer.cycle} of 4 focus sessions this round")
        counter.replace("${timer.total} focus ${if (timer.total == 1) "session" else "sessions"} completed")
        reset.isEnabled = timer.running || !fresh
        reset.alpha = if (reset.isEnabled) 1f else .54f
        tune.isEnabled = !timer.running
        tune.alpha = if (tune.isEnabled) 1f else .54f
        alerts.visibility = if (TimerStore.notificationsOn(this)) View.GONE else View.VISIBLE
    }

    private fun TextView.replace(next: String) { if (text.toString() != next) text = next }

    private fun toggle() {
        val timer = TimerStore.settle(this)
        val now = SystemClock.elapsedRealtime()
        if (timer.running) TimerStore.save(this, timer.pause(now))
        else {
            TimerStore.save(this, timer.start(now))
            try { startForegroundService(Intent(this, TimerService::class.java)) }
            catch (failure: IllegalStateException) {
                TimerStore.save(this, timer)
                Toast.makeText(this, "Could not start the timer. Try again while the app is open.", Toast.LENGTH_LONG).show()
            }
            val prefs = getSharedPreferences("pomodoro", MODE_PRIVATE)
            if (Build.VERSION.SDK_INT >= 33 && !TimerStore.notificationsOn(this) && !prefs.getBoolean("asked", false)) {
                prefs.edit().putBoolean("asked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 22)
            }
        }
        render()
    }

    private fun enableAlerts() {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun settings() {
        val current = TimerStore.settle(this).durations
        val theme = ContextThemeWrapper(this, if (dark) android.R.style.Theme_Material else android.R.style.Theme_Material_Light)
        val panel = LinearLayout(theme).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        panel.addView(TextView(theme).apply { text = "1 to 120 minutes per phase. Saving resets the current phase." })
        fun field(title: String, value: Int): EditText {
            val input = EditText(theme).apply {
                id = View.generateViewId()
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(3))
                isSingleLine = true
                setText(value.toString())
            }
            panel.addView(TextView(theme).apply { text = title; labelFor = input.id; setPadding(0, dp(10), 0, 0) })
            panel.addView(input)
            return input
        }
        val fields = listOf(field("Focus (minutes)", current.focus), field("Short break (minutes)", current.short),
            field("Long break (minutes)", current.long))
        val dialog = AlertDialog.Builder(theme).setTitle("Timer settings").setView(ScrollView(theme).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val values = fields.map { it.text.toString().toIntOrNull() ?: 0 }
            val invalid = values.indexOfFirst { it !in 1..120 }
            if (invalid >= 0) { fields[invalid].error = "Enter 1 to 120 minutes"; fields[invalid].requestFocus() }
            else {
                val timer = TimerStore.settle(this)
                val next = Durations(values[0], values[1], values[2])
                if (next != timer.durations) TimerStore.save(this, timer.configure(next))
                render(); dialog.dismiss()
            }
        }
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }

    private inner class Ring : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = dp(7).toFloat() }
        private val rect = RectF()
        private var remaining = -1f
        private var ink = 0
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        fun drawProgress(progress: Float, colour: Int) {
            if (progress == remaining && colour == ink) return
            remaining = progress; ink = colour; invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val inset = dp(9).toFloat()
            rect.set(inset, inset, width - inset, height - inset)
            paint.color = palette.line
            canvas.drawOval(rect, paint)
            paint.color = ink
            canvas.drawArc(rect, -90f, 360f * remaining.coerceIn(0f, 1f), false, paint)
        }
    }
}
