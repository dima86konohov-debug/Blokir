package com.antiprocrast.moveblock.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.antiprocrast.moveblock.logging.AppLogger

object ServiceWatchdog {

    const val ACTION_WATCHDOG = "com.antiprocrast.moveblock.action.WATCHDOG"
    private const val TAG = "ServiceWatchdog"
    private const val REQUEST_PERIODIC = 2001
    private const val REQUEST_IMMEDIATE = 2002
    private const val PERIODIC_INTERVAL_MS = 15 * 60_000L
    private const val IMMEDIATE_RESTART_DELAY_MS = 1_500L

    fun schedulePeriodic(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAt = SystemClock.elapsedRealtime() + PERIODIC_INTERVAL_MS
        val pendingIntent = buildPendingIntent(context, REQUEST_PERIODIC)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                pendingIntent
            )
            AppLogger.d(TAG, "Сторож запланирован через 15 мин")
        }.onFailure { err ->
            AppLogger.w(TAG, "Не удалось запланировать сторож", err)
        }
    }

    fun scheduleImmediateRestart(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAt = SystemClock.elapsedRealtime() + IMMEDIATE_RESTART_DELAY_MS
        val pendingIntent = buildPendingIntent(context, REQUEST_IMMEDIATE)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                pendingIntent
            )
            AppLogger.i(TAG, "Запланирован быстрый перезапуск сервиса через 1.5 сек")
        }.onFailure { err ->
            AppLogger.w(TAG, "Не удалось запланировать перезапуск сервиса", err)
        }
    }

    fun cancelAll(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(buildPendingIntent(context, REQUEST_PERIODIC))
            alarmManager.cancel(buildPendingIntent(context, REQUEST_IMMEDIATE))
            AppLogger.d(TAG, "Сторож отменён")
        }
    }

    private fun buildPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, ServiceWatchdogReceiver::class.java).apply {
            action = ACTION_WATCHDOG
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
