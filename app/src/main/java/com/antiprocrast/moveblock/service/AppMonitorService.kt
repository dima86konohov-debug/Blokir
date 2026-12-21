package com.antiprocrast.moveblock.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.antiprocrast.moveblock.R
import com.antiprocrast.moveblock.data.AppSettings
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.logging.AppLogger
import com.antiprocrast.moveblock.permissions.PermissionHelper
import com.antiprocrast.moveblock.ui.LockActivity
import com.antiprocrast.moveblock.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AppMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settingsStore: SettingsDataStore
    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var powerManager: PowerManager

    private var monitorJob: Job? = null
    private var settingsJob: Job? = null

    @Volatile
    private var currentSettings: AppSettings = AppSettings()

    @Volatile
    private var isScreenInteractive: Boolean = true

    @Volatile
    private var lastKnownForegroundPkg: String? = null

    @Volatile
    private var explicitStop: Boolean = false

    private var lastEventTimestamp: Long = 0L
    private var lastLoggedForegroundPkg: String? = null
    private var lastLaunchLockTimestamp: Long = 0L
    private var lastUnlockLogTimestamp: Long = 0L
    private var launcherPackages: Set<String> = emptySet()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    AppLogger.d(TAG, "Экран выключен — переход в экономный режим")
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    AppLogger.d(TAG, "Экран включен — активный мониторинг")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        settingsStore = SettingsDataStore(this)
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        isScreenInteractive = powerManager.isInteractive
        lastEventTimestamp = 0L
        explicitStop = false
        launcherPackages = resolveLauncherPackages()

        createNotificationChannel()
        val promoted = promoteToForeground(isActiveMonitoring = true)
        if (!promoted) {
            setRunningState(false)
            return
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setRunningState(true)
        ServiceWatchdog.schedulePeriodic(this)
        AppLogger.i(TAG, "AppMonitorService создан (launcher=$launcherPackages)")

        observeSettings()
        startMonitoringLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            explicitStop = true
            AppLogger.i(TAG, "Получена команда ACTION_STOP — остановка сервиса")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        explicitStop = false
        val promoted = promoteToForeground(isActiveMonitoring = currentSettings.blockingEnabled)
        if (promoted) {
            setRunningState(true)
            ServiceWatchdog.schedulePeriodic(this)
            AppLogger.i(
                TAG,
                "AppMonitorService активен (enabled=${currentSettings.blockingEnabled}, " +
                    "заблокировано=${currentSettings.blockedPackages.size})"
            )
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!explicitStop && currentSettings.blockingEnabled) {
            AppLogger.i(TAG, "Приложение смахнуто из недавних — запуск перезапуска через сторож")
            ServiceWatchdog.scheduleImmediateRestart(this)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val shouldRestart = !explicitStop && currentSettings.blockingEnabled
        setRunningState(false)
        monitorJob?.cancel()
        settingsJob?.cancel()
        serviceScope.cancel()
        runCatching { unregisterReceiver(screenReceiver) }
        if (shouldRestart) {
            AppLogger.w(TAG, "AppMonitorService уничтожен системой — ставлю быстрый перезапуск")
            ServiceWatchdog.scheduleImmediateRestart(this)
        } else {
            ServiceWatchdog.cancelAll(this)
            AppLogger.i(TAG, "AppMonitorService остановлен штатно")
        }
        super.onDestroy()
    }

    private fun observeSettings() {
        settingsJob?.cancel()
        settingsJob = serviceScope.launch {
            settingsStore.settingsFlow.collect { updated ->
                val wasEnabled = currentSettings.blockingEnabled
                val prevBlocked = currentSettings.blockedPackages
                currentSettings = updated

                if (wasEnabled != updated.blockingEnabled) {
                    updateNotification(updated.blockingEnabled)
                    if (!updated.blockingEnabled) {
                        ServiceWatchdog.cancelAll(this@AppMonitorService)
                    } else {
                        ServiceWatchdog.schedulePeriodic(this@AppMonitorService)
                    }
                    AppLogger.i(
                        TAG,
                        "Статус защиты изменён: ${if (updated.blockingEnabled) "ВКЛ" else "ВЫКЛ"}"
                    )
                }
                if (prevBlocked != updated.blockedPackages) {
                    AppLogger.i(
                        TAG,
                        "Список блокировки обновлён (${updated.blockedPackages.size}): ${updated.blockedPackages}"
                    )
                }
            }
        }
    }

    private fun startMonitoringLoop() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var lastCleanupTime = 0L
            while (isActive) {
                try {
                    val now = System.currentTimeMillis()
                    val settings = currentSettings

                    // Автоматически выполняем отложенные изменения «Пауза 15 мин» и снимаем истекшую заморозку прямо в фоне
                    val pending = settings.pendingAction
                    if (pending != null && pending.executeAtMillis <= now) {
                        settingsStore.applyPendingActionIfDue()
                    }
                    if (settings.strictMode.name == "FREEZE" && settings.freezeUntilMillis <= now) {
                        settingsStore.clearExpiredFreeze()
                    }

                    if (!isScreenInteractive || !settings.blockingEnabled) {
                        delay(IDLE_POLL_INTERVAL_MS)
                        continue
                    }

                    if (!PermissionHelper.hasUsageStatsPermission(this@AppMonitorService)) {
                        AppLogger.w(TAG, "Нет разрешения PACKAGE_USAGE_STATS — ожидание")
                        delay(3_000L)
                        continue
                    }

                    if (now - lastCleanupTime > 60_000L) {
                        settingsStore.clearExpiredUnlocks()
                        lastCleanupTime = now
                    }

                    val foregroundPkg = detectForegroundPackage(now)
                    if (foregroundPkg != null) {
                        if (foregroundPkg != lastLoggedForegroundPkg) {
                            lastLoggedForegroundPkg = foregroundPkg
                            AppLogger.d(TAG, "Активное приложение: $foregroundPkg")
                        }
                        checkAndBlockIfNeeded(foregroundPkg, settings, now)
                    }
                } catch (e: Exception) {
                    AppLogger.e(TAG, "Ошибка в цикле мониторинга", e)
                    delay(2_000L)
                }

                delay(ACTIVE_POLL_INTERVAL_MS)
            }
        }
    }

    private fun detectForegroundPackage(now: Long): String? {
        val windowStart = if (lastEventTimestamp > 0L) {
            (lastEventTimestamp - EVENT_LOOKBACK_MS).coerceAtLeast(now - MAX_LOOKBACK_MS)
        } else {
            now - INITIAL_LOOKBACK_MS
        }

        val events = runCatching {
            usageStatsManager.queryEvents(windowStart, now)
        }.onFailure { err ->
            AppLogger.e(TAG, "Ошибка queryEvents()", err)
        }.getOrNull()

        if (events != null) {
            val event = UsageEvents.Event()
            var newestTimestamp = lastEventTimestamp
            var newestPkg: String? = null

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                } else {
                    @Suppress("DEPRECATION")
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                }

                if (isForegroundEvent && !event.packageName.isNullOrBlank()) {
                    if (event.timeStamp > newestTimestamp) {
                        newestTimestamp = event.timeStamp
                        newestPkg = event.packageName
                    }
                }
            }

            if (newestPkg != null) {
                lastEventTimestamp = newestTimestamp
                lastKnownForegroundPkg = newestPkg
            }
        }

        if (lastKnownForegroundPkg == null) {
            val stats = runCatching {
                usageStatsManager.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    now - 120_000L,
                    now
                )
            }.getOrNull()

            lastKnownForegroundPkg = stats
                ?.filter { !it.packageName.isNullOrBlank() }
                ?.maxByOrNull { it.lastTimeUsed }
                ?.packageName
        }

        return lastKnownForegroundPkg
    }

    private fun checkAndBlockIfNeeded(
        pkg: String,
        settings: AppSettings,
        now: Long
    ) {
        if (pkg == packageName || pkg == "com.android.systemui" || pkg in launcherPackages) {
            return
        }

        if (pkg !in settings.blockedPackages) {
            return
        }

        if (settings.isCurrentlyUnlocked(pkg, now)) {
            if (now - lastUnlockLogTimestamp > 15_000L) {
                lastUnlockLogTimestamp = now
                val remSec = settings.remainingUnlockSeconds(pkg, now)
                AppLogger.d(
                    TAG,
                    "'$pkg' временно разблокировано (осталось ${remSec / 60}м ${remSec % 60}с)"
                )
            }
            return
        }

        if (LockActivity.isVisible && LockActivity.currentBlockedPackage == pkg) {
            return
        }

        if (now - lastLaunchLockTimestamp < LOCK_COOLDOWN_MS) {
            return
        }

        lastLaunchLockTimestamp = now
        AppLogger.i(TAG, "Блокировка запуска приложения: $pkg (режим=${settings.unlockMode.name})")

        val lockIntent = Intent(this, LockActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
            putExtra(EXTRA_BLOCKED_PACKAGE, pkg)
        }

        runCatching {
            startActivity(lockIntent)
        }.onFailure { err ->
            AppLogger.e(TAG, "Не удалось запустить LockActivity для $pkg", err)
        }
    }

    private fun resolveLauncherPackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val infos = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrDefault(emptyList())

        return infos.mapNotNull { it.activityInfo?.packageName }.toSet()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            getString(R.string.notif_channel_id),
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(isActiveMonitoring: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = if (isActiveMonitoring) {
            getString(R.string.notif_text)
        } else {
            getString(R.string.notif_text_paused)
        }

        return NotificationCompat.Builder(this, getString(R.string.notif_channel_id))
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification(isActiveMonitoring: Boolean) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(isActiveMonitoring))
        }
    }

    private fun promoteToForeground(isActiveMonitoring: Boolean): Boolean {
        val notification = buildNotification(isActiveMonitoring)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        }.onFailure { err ->
            AppLogger.e(TAG, "Не удалось перевести сервис в Foreground", err)
            stopSelf()
        }.getOrDefault(false)
    }

    private fun stopForegroundAndSelf() {
        explicitStop = true
        setRunningState(false)
        ServiceWatchdog.cancelAll(this)
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    companion object {
        private const val TAG = "AppMonitorService"
        private const val NOTIFICATION_ID = 1001
        private const val ACTIVE_POLL_INTERVAL_MS = 700L
        private const val IDLE_POLL_INTERVAL_MS = 2_500L
        private const val LOCK_COOLDOWN_MS = 1_500L
        private const val EVENT_LOOKBACK_MS = 5_000L
        private const val INITIAL_LOOKBACK_MS = 20_000L
        private const val MAX_LOOKBACK_MS = 120_000L

        const val ACTION_START = "com.antiprocrast.moveblock.action.START"
        const val ACTION_STOP = "com.antiprocrast.moveblock.action.STOP"
        const val EXTRA_BLOCKED_PACKAGE = "extra_blocked_package"

        private val _isRunningFlow = MutableStateFlow(false)
        val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

        @Volatile
        var isRunning: Boolean = false
            private set

        private fun setRunningState(running: Boolean) {
            isRunning = running
            _isRunningFlow.value = running
        }

        fun start(context: Context) {
            val intent = Intent(context, AppMonitorService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                AppLogger.e(TAG, "Не удалось вызвать startForegroundService", err)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AppMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.stopService(intent)
            }.onFailure { err ->
                AppLogger.e(TAG, "Не удалось остановить сервис", err)
            }
        }
    }
}
