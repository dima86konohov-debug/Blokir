package com.antiprocrast.moveblock.permissions

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.antiprocrast.moveblock.logging.AppLogger

data class PermissionsSnapshot(
    val usageStatsGranted: Boolean,
    val overlayGranted: Boolean,
    val cameraGranted: Boolean,
    val activityRecognitionGranted: Boolean,
    val notificationsGranted: Boolean,
    val ignoringBatteryOptimizations: Boolean
) {
    val requiredForBlockingGranted: Boolean
        get() = usageStatsGranted && overlayGranted

    val allGranted: Boolean
        get() = usageStatsGranted &&
            overlayGranted &&
            cameraGranted &&
            activityRecognitionGranted &&
            notificationsGranted &&
            ignoringBatteryOptimizations
}

object PermissionHelper {

    fun snapshot(context: Context): PermissionsSnapshot = PermissionsSnapshot(
        usageStatsGranted = hasUsageStatsPermission(context),
        overlayGranted = hasOverlayPermission(context),
        cameraGranted = hasCameraPermission(context),
        activityRecognitionGranted = hasActivityRecognitionPermission(context),
        notificationsGranted = hasNotificationPermission(context),
        ignoringBatteryOptimizations = isIgnoringBatteryOptimizations(context)
    )

    fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun hasOverlayPermission(context: Context): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun hasCameraPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasActivityRecognitionPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openUsageStatsSettings(context: Context) {
        val primary = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, primary, fallback, "UsageStats")
    }

    fun openOverlaySettings(context: Context) {
        val primary = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, primary, fallback, "Overlay")
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val primary = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, primary, fallback, "BatteryOptimization")
    }

    fun openAppDetailsSettings(context: Context) {
        val primary = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, primary, null, "AppDetails")
    }

    private fun launchSafely(
        context: Context,
        primary: Intent,
        fallback: Intent?,
        label: String
    ) {
        runCatching {
            context.startActivity(primary)
        }.onFailure { err ->
            AppLogger.w("PermissionHelper", "Не удалось открыть $label напрямую, пробую fallback", err)
            if (fallback != null) {
                runCatching {
                    context.startActivity(fallback)
                }.onFailure { err2 ->
                    AppLogger.e("PermissionHelper", "Не удалось открыть настройки $label", err2)
                }
            }
        }
    }
}
