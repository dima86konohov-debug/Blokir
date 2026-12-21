package com.antiprocrast.moveblock.ui.screens

import android.Manifest
import android.graphics.drawable.Drawable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antiprocrast.moveblock.data.UnlockMode
import com.antiprocrast.moveblock.exercise.CameraExerciseView
import com.antiprocrast.moveblock.exercise.PoseFeedback
import com.antiprocrast.moveblock.exercise.StepCounterManager
import com.antiprocrast.moveblock.permissions.PermissionHelper
import com.antiprocrast.moveblock.ui.theme.MbAccentBlue
import com.antiprocrast.moveblock.ui.theme.MbBackground
import com.antiprocrast.moveblock.ui.theme.MbPrimary
import com.antiprocrast.moveblock.ui.theme.MbSurface
import com.antiprocrast.moveblock.ui.theme.MbTextSecondary
import com.antiprocrast.moveblock.ui.theme.MbWarning

@Composable
fun LockExerciseScreen(
    blockedAppLabel: String,
    blockedAppIcon: Drawable? = null,
    initialMode: UnlockMode,
    targetForMode: (UnlockMode) -> Int,
    unlockDurationMinutes: Int,
    isTestMode: Boolean,
    onUnlocked: (UnlockMode) -> Unit,
    onGoHome: () -> Unit
) {
    val context = LocalContext.current
    var activeMode by remember(initialMode) { mutableStateOf(initialMode) }
    val target = targetForMode(activeMode)
    var unlockedTriggered by remember(activeMode, target) { mutableStateOf(false) }

    var hasCameraPermission by remember {
        mutableStateOf(PermissionHelper.hasCameraPermission(context))
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val appIconBitmap = remember(blockedAppIcon) {
        runCatching {
            blockedAppIcon?.toBitmap(width = 96, height = 96)?.asImageBitmap()
        }.getOrNull()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MbBackground)
            .safeDrawingPadding()
    ) {
        if (unlockedTriggered) {
            UnlockedSuccessOverlay(
                appLabel = blockedAppLabel,
                durationMinutes = unlockDurationMinutes,
                isTestMode = isTestMode
            )
            return@Box
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Заголовок экрана блокировки
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MbSurface)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                if (appIconBitmap != null && !isTestMode) {
                    Image(
                        bitmap = appIconBitmap,
                        contentDescription = blockedAppLabel,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x26F59E0B))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = MbWarning,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTestMode) "Тестовый режим задания" else "Приложение заблокировано",
                        fontSize = 12.sp,
                        color = MbWarning,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = blockedAppLabel,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!isTestMode && appIconBitmap != null) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MbWarning.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Контент выбранного упражнения
            when (activeMode) {
                UnlockMode.STEPS -> {
                    StepsUnlockContent(
                        targetSteps = target,
                        unlockDurationMinutes = unlockDurationMinutes,
                        onCompleted = {
                            if (!unlockedTriggered) {
                                unlockedTriggered = true
                                onUnlocked(activeMode)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                UnlockMode.SQUATS, UnlockMode.PUSHUPS -> {
                    if (!hasCameraPermission) {
                        MissingCameraPermissionContent(
                            mode = activeMode,
                            onRequestCamera = {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            onSwitchToSteps = {
                                activeMode = UnlockMode.STEPS
                            },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        CameraUnlockContent(
                            mode = activeMode,
                            targetReps = target,
                            unlockDurationMinutes = unlockDurationMinutes,
                            onCompleted = {
                                if (!unlockedTriggered) {
                                    unlockedTriggered = true
                                    onUnlocked(activeMode)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onGoHome,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Home,
                    contentDescription = null,
                    tint = MbPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isTestMode) "Закрыть тест" else "Выйти на рабочий стол",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun StepsUnlockContent(
    targetSteps: Int,
    unlockDurationMinutes: Int,
    onCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val stepManager = remember { StepCounterManager(context) }
    val stepState by stepManager.state.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        stepManager.start()
        onDispose { stepManager.stop() }
    }

    LaunchedEffect(stepState.steps, targetSteps) {
        if (stepState.steps >= targetSteps && targetSteps > 0) {
            onCompleted()
        }
    }

    val progress = (stepState.steps.toFloat() / targetSteps.coerceAtLeast(1).toFloat())
        .coerceIn(0f, 1f)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.DirectionsWalk,
            contentDescription = null,
            tint = MbPrimary,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Пройди $targetSteps шагов",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Доступ откроется на $unlockDurationMinutes мин",
            fontSize = 13.sp,
            color = MbTextSecondary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(210.dp)
        ) {
            CircularProgressIndicator(
                progress = { progress },
                color = MbPrimary,
                trackColor = MbSurface,
                strokeWidth = 14.dp,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                modifier = Modifier.fillMaxSize()
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "${stepState.steps}",
                    fontSize = 54.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MbPrimary
                )
                Text(
                    text = "из $targetSteps",
                    fontSize = 18.sp,
                    color = MbTextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = stepState.sensorModeLabel,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (stepState.sensorAvailable) MbAccentBlue else Color(0xFFF87171),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MbSurface)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        TextButton(
            onClick = { stepManager.reset() },
            colors = ButtonDefaults.textButtonColors(
                contentColor = MbTextSecondary
            )
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Сбросить счётчик",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun CameraUnlockContent(
    mode: UnlockMode,
    targetReps: Int,
    unlockDurationMinutes: Int,
    onCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    var feedback by remember(mode, targetReps) {
        mutableStateOf(
            PoseFeedback(
                reps = 0,
                target = targetReps,
                phaseText = if (mode == UnlockMode.SQUATS) {
                    "Встаньте так, чтобы были видны бёдра, колени и лодыжки"
                } else {
                    "Поставьте телефон на пол под углом — видны плечи, локти и кисти"
                }
            )
        )
    }

    LaunchedEffect(feedback.completed) {
        if (feedback.completed) {
            onCompleted()
        }
    }

    val progress = (feedback.reps.toFloat() / targetReps.coerceAtLeast(1).toFloat())
        .coerceIn(0f, 1f)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CameraExerciseView(
            mode = mode,
            targetReps = targetReps,
            feedback = feedback,
            onFeedback = { updated -> feedback = updated },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
        )

        Spacer(modifier = Modifier.height(12.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = MbSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = mode.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Доступ на $unlockDurationMinutes мин",
                            fontSize = 12.sp,
                            color = MbTextSecondary
                        )
                    }
                    Text(
                        text = "${feedback.reps} / $targetReps",
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MbPrimary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    color = MbPrimary,
                    trackColor = MbBackground,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = feedback.phaseText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (feedback.bodyInFrame) MbAccentBlue else MbWarning,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun MissingCameraPermissionContent(
    mode: UnlockMode,
    onRequestCamera: () -> Unit,
    onSwitchToSteps: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.PhotoCamera,
            contentDescription = null,
            tint = MbWarning,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Для режима «${mode.shortTitle}» нужен доступ к камере",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(18.dp))
        Button(
            onClick = onRequestCamera,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MbPrimary,
                contentColor = Color(0xFF052E1C)
            )
        ) {
            Text("Разрешить камеру", fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onSwitchToSteps,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Выполнить шагомер вместо камеры")
        }
    }
}

@Composable
private fun UnlockedSuccessOverlay(
    appLabel: String,
    durationMinutes: Int,
    isTestMode: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MbPrimary,
                modifier = Modifier.size(88.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Отлично! Задание выполнено",
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isTestMode) {
                    "Тест успешно пройден!"
                } else {
                    "Доступ к «$appLabel» открыт на $durationMinutes мин"
                },
                fontSize = 15.sp,
                color = MbPrimary,
                textAlign = TextAlign.Center
            )
        }
    }
}
