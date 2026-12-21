package com.antiprocrast.moveblock.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.logging.AppLogger
import com.antiprocrast.moveblock.permissions.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ServiceWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ServiceWatchdog.ACTION_WATCHDOG) return

        AppLogger.init(context)
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = SettingsDataStore(context)
                // Выполняем просроченное изменение «Пауза 15 мин», если срок уже вышел
                store.applyPendingActionIfDue()
                store.clearExpiredFreeze()

                val settings = store.settingsFlow.first()
                val perms = PermissionHelper.snapshot(context)

                if (settings.blockingEnabled && perms.requiredForBlockingGranted) {
                    if (!AppMonitorService.isRunning) {
                        AppLogger.i(TAG, "Сервис не работал — сторож перезапускает AppMonitorService")
                        AppMonitorService.start(context)
                    } else {
                        AppLogger.d(TAG, "Проверка сторожа: сервис работает штатно")
                    }
                    ServiceWatchdog.schedulePeriodic(context)
                } else {
                    AppLogger.d(TAG, "Проверка сторожа: защита выключена или нет разрешений — отмена")
                    ServiceWatchdog.cancelAll(context)
                }
            } catch (e: Exception) {
                AppLogger.e(TAG, "Ошибка в ServiceWatchdogReceiver", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ServiceWatchdogReceiver"
    }
}
