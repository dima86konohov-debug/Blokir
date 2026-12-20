package com.antiprocrast.moveblock.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.antiprocrast.moveblock.permissions.PermissionHelper
import com.antiprocrast.moveblock.permissions.PermissionsSnapshot
import com.antiprocrast.moveblock.ui.theme.MbPrimary
import com.antiprocrast.moveblock.ui.theme.MbSurface
import com.antiprocrast.moveblock.ui.theme.MbTextSecondary
import com.antiprocrast.moveblock.ui.theme.MbWarning

@Composable
fun PermissionsScreen(
    onSnapshotChanged: (PermissionsSnapshot) -> Unit,
    onContinueToApps: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var snapshot by remember { mutableStateOf(PermissionHelper.snapshot(context)) }

    fun refresh() {
        val updated = PermissionHelper.snapshot(context)
        snapshot = updated
        onSnapshotChanged(updated)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refresh()
        if (!granted) {
            PermissionHelper.openAppDetailsSettings(context)
        }
    }

    val activityLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refresh()
        if (!granted) {
            PermissionHelper.openAppDetailsSettings(context)
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refresh()
        if (!granted) {
            PermissionHelper.openAppDetailsSettings(context)
        }
    }

    val grantedCount = listOf(
        snapshot.usageStatsGranted,
        snapshot.overlayGranted,
        snapshot.cameraGranted,
        snapshot.activityRecognitionGranted,
        snapshot.notificationsGranted,
        snapshot.ignoringBatteryOptimizations
    ).count { it }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MbSurface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Настройка разрешений",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Чтобы блокировщик надёжно работал в фоне и распознавал упражнения, выдай указанные ниже доступы.",
                        fontSize = 14.sp,
                        color = MbTextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Выдано: $grantedCount из 6",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (grantedCount == 6) MbPrimary else MbWarning
                    )
                }
            }
        }

        item {
            PermissionCard(
                icon = Icons.Rounded.QueryStats,
                title = "1. Статистика использования",
                description = "Обязательно. Позволяет определять, какое приложение открыто сейчас.",
                granted = snapshot.usageStatsGranted,
                required = true,
                onGrantClick = { PermissionHelper.openUsageStatsSettings(context) }
            )
        }

        item {
            PermissionCard(
                icon = Icons.Rounded.Layers,
                title = "2. Поверх других окон",
                description = "Обязательно. Нужно для мгновенного показа экрана блокировки поверх выбранных программ.",
                granted = snapshot.overlayGranted,
                required = true,
                onGrantClick = { PermissionHelper.openOverlaySettings(context) }
            )
        }

        item {
            PermissionCard(
                icon = Icons.Rounded.PhotoCamera,
                title = "3. Камера",
                description = "Нужна для режимов «Приседания» и «Отжимания» с ML Kit Pose Detection.",
                granted = snapshot.cameraGranted,
                required = false,
                onGrantClick = { cameraLauncher.launch(Manifest.permission.CAMERA) }
            )
        }

        item {
            PermissionCard(
                icon = Icons.Rounded.DirectionsWalk,
                title = "4. Физическая активность",
                description = "Нужна для аппаратного шагомера на Android 10 и выше.",
                granted = snapshot.activityRecognitionGranted,
                required = false,
                onGrantClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        activityLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    } else {
                        refresh()
                    }
                }
            )
        }

        item {
            PermissionCard(
                icon = Icons.Rounded.Notifications,
                title = "5. Уведомления",
                description = "Нужны на Android 13+, чтобы отображать постоянное уведомление фонового сервиса.",
                granted = snapshot.notificationsGranted,
                required = false,
                onGrantClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        refresh()
                    }
                }
            )
        }

        item {
            PermissionCard(
                icon = Icons.Rounded.BatteryChargingFull,
                title = "6. Без оптимизации батареи",
                description = "Рекомендуется, чтобы система не выгружала сервис отслеживания в фоне.",
                granted = snapshot.ignoringBatteryOptimizations,
                required = false,
                onGrantClick = { PermissionHelper.openBatteryOptimizationSettings(context) }
            )
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onContinueToApps,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (snapshot.requiredForBlockingGranted) MbPrimary else MbWarning,
                    contentColor = Color(0xFF052E1C)
                )
            ) {
                Text(
                    text = if (snapshot.requiredForBlockingGranted) {
                        "Перейти к выбору приложений"
                    } else {
                        "Открыть список приложений (не все доступы)"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PermissionCard(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    required: Boolean,
    onGrantClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MbSurface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (granted) MbPrimary else if (required) MbWarning else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = description,
                        fontSize = 13.sp,
                        color = MbTextSecondary
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (granted) MbPrimary else MbWarning,
                    modifier = Modifier.size(24.dp)
                )
            }

            if (!granted) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onGrantClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Выдать разрешение", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
