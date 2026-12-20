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

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        AppLogger.init(context)
        AppLogger.i("BootReceiver", "Получено событие: $action")

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsDataStore(context).settingsFlow.first()
                val perms = PermissionHelper.snapshot(context)
                if (settings.blockingEnabled && perms.requiredForBlockingGranted) {
                    AppLogger.i("BootReceiver", "Перезапуск AppMonitorService после $action")
                    AppMonitorService.start(context)
                } else {
                    AppLogger.d(
                        "BootReceiver",
                        "Автозапуск пропущен (enabled=${settings.blockingEnabled}, permsOk=${perms.requiredForBlockingGranted})"
                    )
                }
            } catch (e: Exception) {
                AppLogger.e("BootReceiver", "Ошибка автозапуска сервиса", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
