package com.antiprocrast.moveblock.ui.screens

import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antiprocrast.moveblock.data.AppSettings
import com.antiprocrast.moveblock.data.GuardedActionType
import com.antiprocrast.moveblock.data.InstalledAppInfo
import com.antiprocrast.moveblock.data.InstalledAppsRepository
import com.antiprocrast.moveblock.data.PendingAction
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.data.StrictModeType
import com.antiprocrast.moveblock.data.UnlockMode
import com.antiprocrast.moveblock.permissions.PermissionsSnapshot
import com.antiprocrast.moveblock.service.AppMonitorService
import com.antiprocrast.moveblock.ui.LockActivity
import com.antiprocrast.moveblock.ui.theme.MbAccentBlue
import com.antiprocrast.moveblock.ui.theme.MbBackground
import com.antiprocrast.moveblock.ui.theme.MbPrimary
import com.antiprocrast.moveblock.ui.theme.MbPrimaryDark
import com.antiprocrast.moveblock.ui.theme.MbSurface
import com.antiprocrast.moveblock.ui.theme.MbSurfaceVariant
import com.antiprocrast.moveblock.ui.theme.MbTextSecondary
import com.antiprocrast.moveblock.ui.theme.MbWarning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val COOLDOWN_DELAY_MINUTES = 15
private val DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM в HH:mm")
private val FREEZE_HOUR_OPTIONS = listOf(2, 4, 8, 24)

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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isServiceRunning by AppMonitorService.isRunningFlow.collectAsStateWithLifecycle()

    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var reloadKey by remember { mutableStateOf(0) }

    // Живое время для отсчёта заморозки и паузы 15 минут
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Диалоги строгого режима
    var rulesDialogTargetMode by remember { mutableStateOf<StrictModeType?>(null) }
    var showFreezeBlockedDialog by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey) {
        isLoading = true
        apps = appsRepository.loadLaunchableApps()
        isLoading = false
    }

    // Автоматически снимаем «застрявший» строгий режим, если защита приложений выключена
    LaunchedEffect(settings.blockingEnabled, settings.strictMode, settings.pendingAction) {
        if (!settings.blockingEnabled &&
            (settings.strictMode != StrictModeType.OFF || settings.pendingAction != null)
        ) {
            settingsStore.resetStrictModeWhenProtectionOff()
        }
    }

    // Проверка и применение отложенного действия / истекшей заморозки
    LaunchedEffect(settings.blockingEnabled, settings.strictMode, settings.freezeUntilMillis, settings.pendingAction) {
        if (!settings.blockingEnabled) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            nowMillis = now

            if (settings.strictMode == StrictModeType.FREEZE && settings.freezeUntilMillis <= now) {
                settingsStore.clearExpiredFreeze()
            }

            if (settings.pendingAction != null && settings.pendingAction.executeAtMillis <= now) {
                val applied = settingsStore.applyPendingActionIfDue()
                if (applied != null) {
                    Toast.makeText(context, "Готово: $applied", Toast.LENGTH_LONG).show()
                }
            }

            val needFastTick = settings.isFreezeActive(now) || settings.pendingAction != null
            if (!needFastTick) break
            delay(1_000L)
        }
    }

    val effectiveStrict = if (settings.blockingEnabled) {
        settings.effectiveStrictMode(nowMillis)
    } else {
        StrictModeType.OFF
    }
    val isFreezeActive = settings.blockingEnabled && settings.isFreezeActive(nowMillis)

    // Единая точка проверки всех ослабляющих действий
    fun requestGuardedAction(
        action: PendingAction,
        onAllowedImmediately: suspend () -> Unit
    ) {
        if (!settings.blockingEnabled) {
            scope.launch { onAllowedImmediately() }
            return
        }
        when (settings.effectiveStrictMode(System.currentTimeMillis())) {
            StrictModeType.OFF -> {
                scope.launch { onAllowedImmediately() }
            }

            StrictModeType.FREEZE -> {
                showFreezeBlockedDialog = true
            }

            StrictModeType.CHALLENGE -> {
                LockActivity.launchForConfirm(context, action)
            }

            StrictModeType.COOLDOWN -> {
                scope.launch {
                    settingsStore.schedulePendingAction(action, COOLDOWN_DELAY_MINUTES)
                    Toast.makeText(
                        context,
                        "Запрос принят. Сработает через $COOLDOWN_DELAY_MINUTES мин",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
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

    val activeUnlocksCount = settings.unlockedUntilMap.count { it.value > nowMillis }

    val serviceStatusText = when {
        settings.blockingEnabled && isServiceRunning -> "работает"
        settings.blockingEnabled && !isServiceRunning -> "запускается..."
        !settings.blockingEnabled && isServiceRunning -> "останавливается..."
        else -> "остановлен"
    }

    // Диалог правил перед включением любого из 3 строгих режимов
    val targetDialogMode = rulesDialogTargetMode
    if (targetDialogMode != null) {
        StrictModeRulesDialog(
            mode = targetDialogMode,
            currentUnlockDesc = "${settings.targetFor(settings.unlockMode)} ${settings.unlockMode.unit} (${settings.unlockMode.shortTitle.lowercase()})",
            nowMillis = nowMillis,
            onDismiss = { rulesDialogTargetMode = null },
            onAccept = { freezeHours ->
                rulesDialogTargetMode = null
                scope.launch {
                    when (targetDialogMode) {
                        StrictModeType.CHALLENGE -> settingsStore.enableStrictChallenge()
                        StrictModeType.COOLDOWN -> settingsStore.enableStrictCooldown()
                        StrictModeType.FREEZE -> settingsStore.enableStrictFreeze(freezeHours)
                        StrictModeType.OFF -> Unit
                    }
                    Toast.makeText(
                        context,
                        "Включён режим: ${targetDialogMode.title}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }

    // Информационное окно при попытке ослабить во время заморозки
    if (showFreezeBlockedDialog) {
        val endText = formatDateTime(settings.freezeUntilMillis)
        val remText = formatDuration(settings.remainingFreezeSeconds(nowMillis))
        AlertDialog(
            onDismissRequest = { showFreezeBlockedDialog = false },
            containerColor = MbSurface,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.AcUnit,
                    contentDescription = null,
                    tint = MbAccentBlue
                )
            },
            title = { Text("Настройки заморожены", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Сейчас ослабить правила, снизить цель, сменить задание или выключить защиту нельзя.\n\n" +
                        "Заморозка закончится: $endText (осталось $remText).\n\n" +
                        "Добавить новые приложения или сделать цель выше всё равно можно.",
                    color = MbTextSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { showFreezeBlockedDialog = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MbPrimary,
                        contentColor = Color(0xFF052E1C)
                    )
                ) {
                    Text("Понятно", fontWeight = FontWeight.Bold)
                }
            }
        )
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
                                if (enabled) {
                                    if (!permissions.requiredForBlockingGranted) {
                                        onOpenPermissions()
                                    } else {
                                        scope.launch { settingsStore.setBlockingEnabled(true) }
                                    }
                                } else {
                                    val action = PendingAction(
                                        type = GuardedActionType.DISABLE_BLOCKING,
                                        description = "Выключить защиту приложений"
                                    )
                                    requestGuardedAction(action) {
                                        settingsStore.setBlockingEnabled(false)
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

        // Карточка строгого режима (защита настроек от самого себя)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MbSurface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = when (effectiveStrict) {
                                StrictModeType.FREEZE -> Icons.Rounded.AcUnit
                                StrictModeType.COOLDOWN -> Icons.Rounded.HourglassTop
                                StrictModeType.CHALLENGE -> Icons.Rounded.Security
                                StrictModeType.OFF -> Icons.Rounded.Security
                            },
                            contentDescription = null,
                            tint = when (effectiveStrict) {
                                StrictModeType.FREEZE -> MbAccentBlue
                                StrictModeType.COOLDOWN -> MbWarning
                                StrictModeType.CHALLENGE -> MbPrimary
                                StrictModeType.OFF -> MbTextSecondary
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Защита настроек",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = effectiveStrict.title,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when (effectiveStrict) {
                                StrictModeType.FREEZE -> MbAccentBlue
                                StrictModeType.COOLDOWN -> MbWarning
                                StrictModeType.CHALLENGE -> MbPrimary
                                StrictModeType.OFF -> MbTextSecondary
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when {
                            !settings.blockingEnabled -> "Включи защиту приложений выше, чтобы активировать защиту настроек."
                            effectiveStrict == StrictModeType.OFF -> "Сейчас любые правила можно менять сразу."
                            effectiveStrict == StrictModeType.CHALLENGE -> "Чтобы сделать проще, сначала выполни текущее задание."
                            effectiveStrict == StrictModeType.FREEZE -> "Настройки закрыты до конца таймера. Усложнять всё ещё можно."
                            else -> "Любое послабление сработает через $COOLDOWN_DELAY_MINUTES минут."
                        },
                        fontSize = 12.sp,
                        color = MbTextSecondary
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StrictModeType.entries.forEach { mode ->
                            val selected = effectiveStrict == mode
                            val accentColor = when (mode) {
                                StrictModeType.FREEZE -> MbAccentBlue
                                StrictModeType.COOLDOWN -> MbWarning
                                StrictModeType.CHALLENGE -> MbPrimary
                                StrictModeType.OFF -> MbTextSecondary
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) accentColor.copy(alpha = 0.2f) else Color.Transparent,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (selected) accentColor else MbTextSecondary.copy(
                                        alpha = if (settings.blockingEnabled) 0.4f else 0.2f
                                    )
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (mode == effectiveStrict) return@clickable
                                        when {
                                            !settings.blockingEnabled -> {
                                                Toast.makeText(
                                                    context,
                                                    "Сначала включи защиту приложений",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }

                                            isFreezeActive -> showFreezeBlockedDialog = true

                                            mode == StrictModeType.FREEZE -> {
                                                rulesDialogTargetMode = StrictModeType.FREEZE
                                            }

                                            effectiveStrict == StrictModeType.OFF -> {
                                                rulesDialogTargetMode = mode
                                            }

                                            mode == StrictModeType.OFF -> {
                                                val action = PendingAction(
                                                    type = GuardedActionType.DISABLE_STRICT_MODE,
                                                    description = "Выключить защиту настроек"
                                                )
                                                requestGuardedAction(action) {
                                                    settingsStore.applyGuardedAction(action)
                                                }
                                            }

                                            else -> {
                                                val action = PendingAction(
                                                    type = GuardedActionType.CHANGE_STRICT_MODE,
                                                    strValue = mode.name,
                                                    description = "Сменить защиту на «${mode.title}»"
                                                )
                                                requestGuardedAction(action) {
                                                    settingsStore.applyGuardedAction(action)
                                                }
                                            }
                                        }
                                    }
                            ) {
                                Text(
                                    text = mode.shortTitle,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        selected -> accentColor
                                        settings.blockingEnabled -> MbTextSecondary
                                        else -> MbTextSecondary.copy(alpha = 0.5f)
                                    },
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }

                    // Баннер активной заморозки
                    if (isFreezeActive) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val endText = formatDateTime(settings.freezeUntilMillis)
                        val remText = formatDuration(settings.remainingFreezeSeconds(nowMillis))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x2638BDF8))
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AcUnit,
                                contentDescription = null,
                                tint = MbAccentBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "До $endText • осталось $remText",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MbAccentBlue
                            )
                        }
                    }

                    // Баннер активного ожидания (режим «Пауза 15 минут»)
                    val pending = if (settings.blockingEnabled) settings.pendingAction else null
                    if (pending != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val remSec = settings.remainingPendingSeconds(nowMillis)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x26F59E0B))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "В очереди: ${pending.description}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MbWarning
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Сработает через ${formatDuration(remSec)}",
                                    fontSize = 12.sp,
                                    color = MbTextSecondary
                                )
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            settingsStore.cancelPendingAction()
                                            Toast.makeText(
                                                context,
                                                "Отменено — всё осталось как было",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "Передумал",
                                        color = MbPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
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
                                    .clickable {
                                        if (settings.unlockMode == mode) return@clickable
                                        val action = PendingAction(
                                            type = GuardedActionType.SET_UNLOCK_MODE,
                                            strValue = mode.name,
                                            description = "Сменить задание на «${mode.shortTitle}»"
                                        )
                                        requestGuardedAction(action) {
                                            settingsStore.setUnlockMode(mode)
                                        }
                                    }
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
                            if (next == currentTarget) return@StepperSettingRow
                            val type = when (currentMode) {
                                UnlockMode.STEPS -> GuardedActionType.SET_TARGET_STEPS
                                UnlockMode.SQUATS -> GuardedActionType.SET_TARGET_SQUATS
                                UnlockMode.PUSHUPS -> GuardedActionType.SET_TARGET_PUSHUPS
                            }
                            val action = PendingAction(
                                type = type,
                                intValue = next,
                                description = "Снизить цель до $next ${currentMode.unit}"
                            )
                            requestGuardedAction(action) {
                                settingsStore.applyGuardedAction(action)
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
                            val next = (settings.unlockDurationMinutes + 5).coerceAtMost(120)
                            if (next == settings.unlockDurationMinutes) return@StepperSettingRow
                            val action = PendingAction(
                                type = GuardedActionType.SET_UNLOCK_DURATION,
                                intValue = next,
                                description = "Увеличить доступ до $next мин"
                            )
                            requestGuardedAction(action) {
                                settingsStore.setUnlockDurationMinutes(next)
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
                val remainingSec = settings.remainingUnlockSeconds(app.packageName, nowMillis)
                AppListRow(
                    app = app,
                    checked = isBlocked,
                    remainingUnlockSeconds = remainingSec,
                    onToggle = { nextChecked ->
                        if (nextChecked) {
                            scope.launch {
                                settingsStore.setBlockedPackage(app.packageName, true)
                            }
                        } else {
                            val action = PendingAction(
                                type = GuardedActionType.UNBLOCK_APP,
                                strValue = app.packageName,
                                description = "Убрать «${app.label}» из блокировки"
                            )
                            requestGuardedAction(action) {
                                settingsStore.setBlockedPackage(app.packageName, false)
                            }
                        }
                    }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun StrictModeRulesDialog(
    mode: StrictModeType,
    currentUnlockDesc: String,
    nowMillis: Long,
    onDismiss: () -> Unit,
    onAccept: (freezeHours: Int) -> Unit
) {
    var accepted by remember(mode) { mutableStateOf(false) }
    var selectedHours by remember(mode) { mutableStateOf(4) }

    val freezeEndText = formatDateTime(nowMillis + selectedHours * 3_600_000L)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MbSurface,
        title = {
            Text(
                text = "Правила режима «${mode.title}»",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (mode) {
                    StrictModeType.CHALLENGE -> {
                        RuleSectionText(
                            heading = "Как это работает:",
                            body = "Хочешь ослабить правила — сначала выполни текущее задание: $currentUnlockDesc. Сделал — изменение сразу сохранится."
                        )
                        RuleSectionText(
                            heading = "Что можно менять сразу:",
                            body = "• Включать защиту\n• Добавлять новые приложения в список\n• Повышать цель (например, с 100 до 150 шагов)\n• Уменьшать время доступа после задания"
                        )
                        RuleSectionText(
                            heading = "Что потребует задания:",
                            body = "• Выключить защиту или снять галочку с приложения\n• Снизить цель или сменить тип задания\n• Увеличить время доступа\n• Выключить или сменить этот режим"
                        )
                    }

                    StrictModeType.FREEZE -> {
                        Text(
                            text = "На сколько заморозить настройки?",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FREEZE_HOUR_OPTIONS.forEach { hrs ->
                                val isSel = selectedHours == hrs
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isSel) MbAccentBlue.copy(alpha = 0.2f) else MbBackground,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSel) MbAccentBlue else MbTextSecondary.copy(alpha = 0.4f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedHours = hrs }
                                ) {
                                    Text(
                                        text = "${hrs} ч",
                                        fontSize = 13.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSel) MbAccentBlue else MbTextSecondary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        RuleSectionText(
                            heading = "Как это работает:",
                            body = "До $freezeEndText ослабить настройки нельзя вообще — ни за шаги, ни за приседания. Когда время выйдет, режим сам станет обычным."
                        )
                        RuleSectionText(
                            heading = "Важно перед включением:",
                            body = "Досрочно отменить заморозку не получится. Убедись, что выбрал правильную цель и нужное задание (сейчас: $currentUnlockDesc)."
                        )
                        RuleSectionText(
                            heading = "Что всё равно можно:",
                            body = "Добавлять новые приложения в блокировку и делать цель выше."
                        )
                    }

                    StrictModeType.COOLDOWN -> {
                        RuleSectionText(
                            heading = "Как это работает:",
                            body = "Если попросишь ослабить правила, изменение не сработает сразу — оно подождёт $COOLDOWN_DELAY_MINUTES минут. Пока таймер идёт, всё работает строго, а запрос можно отменить кнопкой «Передумал»."
                        )
                        RuleSectionText(
                            heading = "Что можно менять сразу:",
                            body = "• Включать защиту\n• Добавлять новые приложения в список\n• Повышать цель\n• Уменьшать время доступа"
                        )
                        RuleSectionText(
                            heading = "Что пойдёт через паузу $COOLDOWN_DELAY_MINUTES мин:",
                            body = "• Выключение защиты или снятие галочки с приложения\n• Снижение цели или смена задания\n• Увеличение времени доступа\n• Выключение или смена этого режима"
                        )
                    }

                    StrictModeType.OFF -> Unit
                }

                HorizontalDivider(color = MbSurfaceVariant)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MbBackground)
                        .clickable { accepted = !accepted }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Checkbox(
                        checked = accepted,
                        onCheckedChange = { accepted = it }
                    )
                    Text(
                        text = "Я прочитал правила и принимаю их",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = MbTextSecondary)
            }
        },
        confirmButton = {
            Button(
                onClick = { onAccept(selectedHours) },
                enabled = accepted,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MbPrimary,
                    contentColor = Color(0xFF052E1C),
                    disabledContainerColor = MbSurfaceVariant,
                    disabledContentColor = MbTextSecondary
                )
            ) {
                Text("Принять и включить", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun RuleSectionText(
    heading: String,
    body: String
) {
    Column {
        Text(
            text = heading,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = body,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = MbTextSecondary
        )
    }
}

private fun formatDateTime(epochMillis: Long): String {
    return runCatching {
        LocalDateTime.ofInstant(
            Instant.ofEpochMilli(epochMillis),
            ZoneId.systemDefault()
        ).format(DATE_TIME_FORMATTER)
    }.getOrDefault("")
}

private fun formatDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val mins = (safe % 3600L) / 60L
    val secs = safe % 60L
    return when {
        hours > 0L -> "${hours}ч ${mins}м"
        mins > 0L -> "${mins}м ${secs.toString().padStart(2, '0')}с"
        else -> "${secs}с"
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
