package com.antiprocrast.moveblock.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antiprocrast.moveblock.data.AppSettings
import com.antiprocrast.moveblock.data.InstalledAppInfo
import com.antiprocrast.moveblock.data.InstalledAppsRepository
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.data.UnlockMode
import com.antiprocrast.moveblock.permissions.PermissionsSnapshot
import com.antiprocrast.moveblock.service.AppMonitorService
import com.antiprocrast.moveblock.ui.theme.MbAccentBlue
import com.antiprocrast.moveblock.ui.theme.MbPrimary
import com.antiprocrast.moveblock.ui.theme.MbPrimaryDark
import com.antiprocrast.moveblock.ui.theme.MbSurface
import com.antiprocrast.moveblock.ui.theme.MbSurfaceVariant
import com.antiprocrast.moveblock.ui.theme.MbTextSecondary
import com.antiprocrast.moveblock.ui.theme.MbWarning
import kotlinx.coroutines.launch

@Composable
fun AppsScreen(
    settings: AppSettings,
    permissions: PermissionsSnapshot,
    settingsStore: SettingsDataStore,
    appsRepository: InstalledAppsRepository,
    onOpenPermissions: () -> Unit,
    onTestExercise: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val isServiceRunning by AppMonitorService.isRunningFlow.collectAsStateWithLifecycle()

    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(reloadKey) {
        isLoading = true
        apps = appsRepository.loadLaunchableApps()
        isLoading = false
    }

    val filteredApps = remember(apps, query, settings.blockedPackages) {
        val trimmed = query.trim().lowercase()
        val list = if (trimmed.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.label.lowercase().contains(trimmed) ||
                    it.packageName.lowercase().contains(trimmed)
            }
        }
        list.sortedWith(
            compareByDescending<InstalledAppInfo> { it.packageName in settings.blockedPackages }
                .thenBy { it.label.lowercase() }
        )
    }

    val now = System.currentTimeMillis()
    val activeUnlocksCount = settings.unlockedUntilMap.count { it.value > now }

    val serviceStatusText = when {
        settings.blockingEnabled && isServiceRunning -> "работает"
        settings.blockingEnabled && !isServiceRunning -> "запускается..."
        !settings.blockingEnabled && isServiceRunning -> "останавливается..."
        else -> "остановлен"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Карточка главного переключателя защиты
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MbSurface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = if (settings.blockingEnabled) MbPrimary else MbTextSecondary,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (settings.blockingEnabled) "Защита активна" else "Защита выключена",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Выбрано: ${settings.blockedPackages.size} • Сервис: $serviceStatusText",
                                fontSize = 12.sp,
                                color = if (settings.blockingEnabled && isServiceRunning) MbPrimary else MbTextSecondary
                            )
                        }
                        Switch(
                            checked = settings.blockingEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && !permissions.requiredForBlockingGranted) {
                                    onOpenPermissions()
                                } else {
                                    scope.launch {
                                        settingsStore.setBlockingEnabled(enabled)
                                    }
                                }
                            }
                        )
                    }

                    if (!permissions.requiredForBlockingGranted) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x33F59E0B))
                                .clickable { onOpenPermissions() }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MbWarning,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Не выданы обязательные разрешения. Нажми здесь, чтобы настроить.",
                                fontSize = 12.sp,
                                color = MbWarning
                            )
                        }
                    }

                    if (activeUnlocksCount > 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { scope.launch { settingsStore.clearAllUnlocks() } },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Сбросить временные разблокировки ($activeUnlocksCount)")
                        }
                    }
                }
            }
        }

        // Карточка выбора режима разблокировки и целей
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MbSurface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Условие разблокировки",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        UnlockMode.entries.forEach { mode ->
                            val selected = settings.unlockMode == mode
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MbPrimaryDark else Color.Transparent,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (selected) MbPrimary else MbTextSecondary.copy(alpha = 0.5f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { scope.launch { settingsStore.setUnlockMode(mode) } }
                            ) {
                                Text(
                                    text = mode.shortTitle,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color(0xFFD1FAE5) else MbTextSecondary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MbSurfaceVariant)
                    Spacer(modifier = Modifier.height(12.dp))

                    val currentMode = settings.unlockMode
                    val currentTarget = settings.targetFor(currentMode)
                    val targetLabel = "Цель (${currentMode.shortTitle.lowercase()})"

                    StepperSettingRow(
                        label = targetLabel,
                        valueText = "$currentTarget ${currentMode.unit}",
                        onDecrement = {
                            val next = (currentTarget - currentMode.stepSize)
                                .coerceAtLeast(currentMode.minTarget)
                            scope.launch {
                                when (currentMode) {
                                    UnlockMode.STEPS -> settingsStore.setTargetSteps(next)
                                    UnlockMode.SQUATS -> settingsStore.setTargetSquats(next)
                                    UnlockMode.PUSHUPS -> settingsStore.setTargetPushups(next)
                                }
                            }
                        },
                        onIncrement = {
                            val next = (currentTarget + currentMode.stepSize)
                                .coerceAtMost(currentMode.maxTarget)
                            scope.launch {
                                when (currentMode) {
                                    UnlockMode.STEPS -> settingsStore.setTargetSteps(next)
                                    UnlockMode.SQUATS -> settingsStore.setTargetSquats(next)
                                    UnlockMode.PUSHUPS -> settingsStore.setTargetPushups(next)
                                }
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    StepperSettingRow(
                        label = "Доступ после задания",
                        valueText = "${settings.unlockDurationMinutes} мин",
                        onDecrement = {
                            scope.launch {
                                settingsStore.setUnlockDurationMinutes(
                                    (settings.unlockDurationMinutes - 5).coerceAtLeast(1)
                                )
                            }
                        },
                        onIncrement = {
                            scope.launch {
                                settingsStore.setUnlockDurationMinutes(
                                    (settings.unlockDurationMinutes + 5).coerceAtMost(120)
                                )
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onTestExercise,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MbSurfaceVariant,
                            contentColor = MbAccentBlue
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Проверить задание",
                            maxLines = 1,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Поиск и заголовок списка
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Выбери приложения",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { reloadKey += 1 }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Обновить список",
                        tint = MbTextSecondary
                    )
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Поиск приложений", maxLines = 1) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (isLoading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MbPrimary)
                }
            }
        } else if (filteredApps.isEmpty()) {
            item {
                Text(
                    text = "Приложения не найдены",
                    color = MbTextSecondary,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            }
        } else {
            items(
                items = filteredApps,
                key = { it.packageName }
            ) { app ->
                val isBlocked = app.packageName in settings.blockedPackages
                val remainingSec = settings.remainingUnlockSeconds(app.packageName, now)
                AppListRow(
                    app = app,
                    checked = isBlocked,
                    remainingUnlockSeconds = remainingSec,
                    onToggle = { nextChecked ->
                        scope.launch {
                            settingsStore.setBlockedPackage(app.packageName, nextChecked)
                        }
                    }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun StepperSettingRow(
    label: String,
    valueText: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            color = MbTextSecondary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MbSurfaceVariant)
        ) {
            IconButton(
                onClick = onDecrement,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Уменьшить", tint = Color.White)
            }
            Text(
                text = valueText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MbPrimary,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            IconButton(
                onClick = onIncrement,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Увеличить", tint = Color.White)
            }
        }
    }
}

@Composable
private fun AppListRow(
    app: InstalledAppInfo,
    checked: Boolean,
    remainingUnlockSeconds: Long,
    onToggle: (Boolean) -> Unit
) {
    val iconBitmap = remember(app.packageName) {
        runCatching {
            app.icon?.toBitmap(width = 96, height = 96)?.asImageBitmap()
        }.getOrNull()
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (checked) Color(0xFF172E28) else MbSurface
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!checked) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = app.label,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MbSurfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MbTextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    fontSize = 11.sp,
                    color = MbTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (checked && remainingUnlockSeconds > 0L) {
                    val mins = (remainingUnlockSeconds / 60L)
                    val secs = (remainingUnlockSeconds % 60L)
                    Text(
                        text = "Доступ открыт ещё ${mins}м ${secs}с",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MbAccentBlue
                    )
                }
            }

            Checkbox(
                checked = checked,
                onCheckedChange = onToggle
            )
        }
    }
}
