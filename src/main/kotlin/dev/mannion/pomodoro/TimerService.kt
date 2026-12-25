package dev.mannion.pomodoro

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings

// The activity and service both run on the main thread in the same process.
internal object TimerStore {
    private var cached: Timer? = null
    private fun prefs(context: Context) = context.getSharedPreferences("pomodoro", Context.MODE_PRIVATE)
    private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun read(context: Context): Timer = cached ?: prefs(context).let { p ->
        val phase = Phase.entries.getOrElse(p.getInt("phase", 0)) { Phase.FOCUS }
        val durations = Durations(p.getInt("focus", 25), p.getInt("short", 5), p.getInt("long", 15))
        val saved = p.getLong("deadline", 0L)
        val sameBoot = boot(context).let { it >= 0 && it == p.getInt("boot", -1) }
        Timer(phase, p.getInt("total", 0), p.getInt("cycle", 0), durations,
            p.getLong("remaining", durations.millis(phase)), saved.takeIf { it > 0 && sameBoot })
            .also { cached = it }
    }

    fun save(context: Context, timer: Timer) {
        cached = timer
        prefs(context).edit().putInt("phase", timer.phase.ordinal).putInt("total", timer.total)
            .putInt("cycle", timer.cycle).putInt("focus", timer.durations.focus)
            .putInt("short", timer.durations.short).putInt("long", timer.durations.long)
            .putLong("remaining", timer.pausedMs).putLong("deadline", timer.deadlineMs ?: 0L)
            .putInt("boot", boot(context)).apply()
    }

    fun settle(context: Context): Timer {
        val old = read(context)
        val next = old.complete(SystemClock.elapsedRealtime())
        if (next !== old) {
            save(context, next)
            TimerService.alert(context, old.phase, next.phase)
        }
        return next
    }

    fun notificationsOn(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(TimerService.ALERTS)?.importance != NotificationManager.IMPORTANCE_NONE
    }
}

class TimerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private var lockedDeadline: Long? = null
    private val pulse = Runnable { update() }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels(this)
        val notification = ongoing(TimerStore.read(this))
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(ONGOING_ID, notification)
        if (intent?.action == PAUSE) {
            val timer = TimerStore.settle(this)
            if (timer.running) TimerStore.save(this, timer.pause(SystemClock.elapsedRealtime()))
        }
        return if (update()) START_STICKY else START_NOT_STICKY
    }

    private fun update(): Boolean {
        handler.removeCallbacks(pulse)
        val timer = TimerStore.settle(this)
        val deadline = timer.deadlineMs
        if (deadline == null) {
            releaseLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return false
        }
        val left = timer.remaining(SystemClock.elapsedRealtime())
        if (lockedDeadline != deadline) {
            releaseLock()
            // Handler callbacks use uptime, so keep the CPU awake only for this active phase.
            lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                "Pomodoro:ActiveCountdown").also { it.acquire(left + 10_000) }
            lockedDeadline = deadline
            getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(timer))
        }
        handler.postDelayed(pulse, left.coerceIn(1, 1_000))
        return true
    }

    private fun releaseLock() {
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        lockedDeadline = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(pulse)
        releaseLock()
        super.onDestroy()
    }

    private fun ongoing(timer: Timer): Notification {
        val pause = PendingIntent.getService(this, 1, Intent(this, TimerService::class.java).setAction(PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, ONGOING).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle("${timer.phase.title} timer").setContentText("Pomodoro is running")
            .setWhen(System.currentTimeMillis() + timer.remaining(SystemClock.elapsedRealtime()))
            .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setOngoing(true)
            .setCategory(Notification.CATEGORY_STOPWATCH).setContentIntent(open(this))
            .addAction(Notification.Action.Builder(R.drawable.ic_timer, "Pause", pause).build()).build()
    }

    companion object {
        private const val ONGOING = "active_timer"
        internal const val ALERTS = "phase_alerts"
        private const val PAUSE = "dev.mannion.pomodoro.PAUSE"
        private const val ONGOING_ID = 20
        private const val ALERT_ID = 21

        internal fun channels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(ONGOING, "Active timer", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(ALERTS, "Phase-end alerts", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "An alert when focus or a break finishes"; enableVibration(true) })
        }

        private fun open(context: Context): PendingIntent = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        internal fun alert(context: Context, finished: Phase, next: Phase) {
            channels(context)
            if (!TimerStore.notificationsOn(context)) return
            val title = if (finished == Phase.FOCUS) "Focus complete" else "Break complete"
            context.getSystemService(NotificationManager::class.java).notify(ALERT_ID,
                Notification.Builder(context, ALERTS).setSmallIcon(R.drawable.ic_timer).setContentTitle(title)
                    .setContentText("${next.title} is ready to start").setContentIntent(open(context))
                    .setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).build())
        }
    }
}
