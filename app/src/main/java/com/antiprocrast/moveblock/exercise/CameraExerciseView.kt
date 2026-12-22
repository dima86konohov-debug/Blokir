package com.antiprocrast.moveblock.exercise

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.antiprocrast.moveblock.data.UnlockMode
import com.antiprocrast.moveblock.logging.AppLogger
import java.util.concurrent.Executors

@Composable
fun CameraExerciseView(
    mode: UnlockMode,
    targetReps: Int,
    feedback: PoseFeedback,
    onFeedback: (PoseFeedback) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraError by remember { mutableStateOf<String?>(null) }

    // Не даём экрану гаснуть и блокироваться, пока пользователь делает приседания или отжимания
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = previous
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val repCounter = remember(mode, targetReps) { ExerciseRepCounter(mode, targetReps) }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    DisposableEffect(lifecycleOwner, mode, targetReps) {
        var boundProvider: ProcessCameraProvider? = null
        var activeAnalyzer: PoseAnalyzer? = null

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                try {
                    val cameraProvider = cameraProviderFuture.get()
                    boundProvider = cameraProvider

                    val selector = selectPreferredCamera(cameraProvider)
                    val isFront = selector == CameraSelector.DEFAULT_FRONT_CAMERA

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }

                    val analyzer = PoseAnalyzer(
                        repCounter = repCounter,
                        mirrorHorizontally = isFront,
                        onFeedback = { updated ->
                            mainExecutor.execute { onFeedback(updated) }
                        }
                    )
                    activeAnalyzer = analyzer

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(analyzerExecutor, analyzer) }

                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        imageAnalysis
                    )

                    cameraError = null
                    AppLogger.i(
                        "CameraExerciseView",
                        "Камера привязана (front=$isFront, mode=${mode.name}, target=$targetReps)"
                    )
                } catch (e: Exception) {
                    val msg = "Ошибка запуска камеры: ${e.localizedMessage ?: e.javaClass.simpleName}"
                    cameraError = msg
                    AppLogger.e("CameraExerciseView", msg, e)
                }
            },
            mainExecutor
        )

        onDispose {
            runCatching { boundProvider?.unbindAll() }
            runCatching { activeAnalyzer?.close() }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { analyzerExecutor.shutdown() }
        }
    }

    Box(modifier = modifier.background(Color(0xFF0F172A))) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        // Отрисовка скелета поверх превью камеры с учётом FILL_CENTER
        val snapshot = feedback.poseSnapshot
        if (snapshot != null && cameraError == null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val imgW = snapshot.imageWidth.toFloat()
                val imgH = snapshot.imageHeight.toFloat()
                if (imgW <= 0f || imgH <= 0f) return@Canvas

                val viewAspect = size.width / size.height
                val imageAspect = imgW / imgH
                val scale: Float
                val offsetX: Float
                val offsetY: Float
                if (imageAspect > viewAspect) {
                    scale = size.height / imgH
                    offsetX = (size.width - imgW * scale) / 2f
                    offsetY = 0f
                } else {
                    scale = size.width / imgW
                    offsetX = 0f
                    offsetY = (size.height - imgH * scale) / 2f
                }

                fun mapPoint(p: PosePoint): Offset {
                    return Offset(
                        x = p.x * imgW * scale + offsetX,
                        y = p.y * imgH * scale + offsetY
                    )
                }

                val lineColor = if (feedback.bodyInFrame) {
                    if (feedback.isDownPhase) Color(0xFF38BDF8) else Color(0xFF10B981)
                } else {
                    Color(0xFFF59E0B)
                }

                for ((startId, endId) in snapshot.connections) {
                    val startPt = snapshot.points[startId] ?: continue
                    val endPt = snapshot.points[endId] ?: continue
                    drawLine(
                        color = lineColor.copy(alpha = 0.85f),
                        start = mapPoint(startPt),
                        end = mapPoint(endPt),
                        strokeWidth = 7f,
                        cap = StrokeCap.Round
                    )
                }

                for ((id, point) in snapshot.points) {
                    val isKeyJoint = id in snapshot.activeJointIds
                    drawCircle(
                        color = if (isKeyJoint) Color(0xFFFFFFFF) else lineColor,
                        radius = if (isKeyJoint) 11f else 7f,
                        center = mapPoint(point)
                    )
                    if (isKeyJoint) {
                        drawCircle(
                            color = lineColor,
                            radius = 6f,
                            center = mapPoint(point)
                        )
                    }
                }
            }
        }

        val err = cameraError
        if (err != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC0F172A))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = err,
                    color = Color(0xFFF87171),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            val badgeBg = if (feedback.bodyInFrame) Color(0xCC065F46) else Color(0xCC92400E)
            val badgeText = if (feedback.bodyInFrame) {
                val anglePart = feedback.currentAngle?.let { " • ${it.toInt()}°" } ?: ""
                "Тело в кадре$anglePart"
            } else {
                "Встаньте в кадр"
            }

            Text(
                text = badgeText,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(badgeBg, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
    }
}

private fun selectPreferredCamera(cameraProvider: ProcessCameraProvider): CameraSelector {
    return when {
        cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
            CameraSelector.DEFAULT_FRONT_CAMERA
        cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
            CameraSelector.DEFAULT_BACK_CAMERA
        else -> throw IllegalStateException("Камера на устройстве не обнаружена")
    }
}
