package com.antiprocrast.moveblock.exercise

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.antiprocrast.moveblock.logging.AppLogger
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean

class PoseAnalyzer(
    private val repCounter: ExerciseRepCounter,
    private val mirrorHorizontally: Boolean,
    private val onFeedback: (PoseFeedback) -> Unit
) : ImageAnalysis.Analyzer {

    private val options = PoseDetectorOptions.Builder()
        .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
        .build()

    private val detector: PoseDetector = PoseDetection.getClient(options)
    private val isProcessing = AtomicBoolean(false)
    private val isClosed = AtomicBoolean(false)

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (isClosed.get()) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        if (!isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val uprightWidth = if (rotationDegrees == 90 || rotationDegrees == 270) {
            imageProxy.height
        } else {
            imageProxy.width
        }
        val uprightHeight = if (rotationDegrees == 90 || rotationDegrees == 270) {
            imageProxy.width
        } else {
            imageProxy.height
        }

        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)

        detector.process(inputImage)
            .addOnSuccessListener { pose ->
                if (!isClosed.get()) {
                    val feedback = repCounter.processPose(
                        pose = pose,
                        imageWidth = uprightWidth,
                        imageHeight = uprightHeight,
                        mirrorHorizontally = mirrorHorizontally
                    )
                    onFeedback(feedback)
                }
            }
            .addOnFailureListener { err ->
                AppLogger.w("PoseAnalyzer", "Ошибка анализа кадра ML Kit", err)
            }
            .addOnCompleteListener {
                isProcessing.set(false)
                imageProxy.close()
            }
    }

    fun close() {
        if (isClosed.compareAndSet(false, true)) {
            runCatching { detector.close() }
        }
    }
}
