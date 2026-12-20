package com.antiprocrast.moveblock.exercise

import com.antiprocrast.moveblock.data.UnlockMode
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark

data class PosePoint(
    val x: Float, // Нормализовано [0..1] с учётом зеркалирования фронтальной камеры
    val y: Float
)

data class PoseSnapshot(
    val imageWidth: Int,
    val imageHeight: Int,
    val points: Map<Int, PosePoint>,
    val connections: List<Pair<Int, Int>>,
    val activeJointIds: Set<Int>
)

data class PoseFeedback(
    val reps: Int = 0,
    val target: Int = 10,
    val bodyInFrame: Boolean = false,
    val currentAngle: Float? = null,
    val phaseText: String = "Встаньте в кадр полностью",
    val isDownPhase: Boolean = false,
    val poseSnapshot: PoseSnapshot? = null,
    val completed: Boolean = false
)

class ExerciseRepCounter(
    private val mode: UnlockMode,
    private val targetReps: Int
) {
    private val angleSmoother = AngleSmoother(alpha = 0.38)
    private var reps = 0
    private var isDown = false
    private var lastRepTimestampMs = 0L

    fun reset() {
        angleSmoother.reset()
        reps = 0
        isDown = false
        lastRepTimestampMs = 0L
    }

    fun processPose(
        pose: Pose,
        imageWidth: Int,
        imageHeight: Int,
        mirrorHorizontally: Boolean
    ): PoseFeedback {
        if (reps >= targetReps) {
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = true,
                currentAngle = null,
                phaseText = "Готово!",
                isDownPhase = false,
                poseSnapshot = buildSnapshot(pose, imageWidth, imageHeight, mirrorHorizontally),
                completed = true
            )
        }

        val rawAngle = when (mode) {
            UnlockMode.SQUATS -> extractSquatKneeAngle(pose)
            UnlockMode.PUSHUPS -> extractPushupElbowAngle(pose)
            UnlockMode.STEPS -> null
        }

        val snapshot = buildSnapshot(pose, imageWidth, imageHeight, mirrorHorizontally)

        if (rawAngle == null) {
            val hint = when (mode) {
                UnlockMode.SQUATS -> "Встаньте так, чтобы были видны бёдра, колени и лодыжки"
                UnlockMode.PUSHUPS -> "Поставьте телефон на пол сбоку/под углом — видны плечи, локти и кисти"
                UnlockMode.STEPS -> ""
            }
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = false,
                currentAngle = null,
                phaseText = hint,
                isDownPhase = isDown,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        val angle = angleSmoother.update(rawAngle)
        val downThreshold = when (mode) {
            UnlockMode.SQUATS -> SQUAT_DOWN_ANGLE
            UnlockMode.PUSHUPS -> PUSHUP_DOWN_ANGLE
            UnlockMode.STEPS -> 0.0
        }
        val upThreshold = when (mode) {
            UnlockMode.SQUATS -> SQUAT_UP_ANGLE
            UnlockMode.PUSHUPS -> PUSHUP_UP_ANGLE
            UnlockMode.STEPS -> 180.0
        }
        val minIntervalMs = when (mode) {
            UnlockMode.SQUATS -> SQUAT_MIN_INTERVAL_MS
            UnlockMode.PUSHUPS -> PUSHUP_MIN_INTERVAL_MS
            UnlockMode.STEPS -> 500L
        }

        val now = System.currentTimeMillis()
        var phaseText = if (isDown) {
            when (mode) {
                UnlockMode.SQUATS -> "Внизу! Поднимайтесь вверх"
                UnlockMode.PUSHUPS -> "Отлично! Выпрямляйте руки"
                UnlockMode.STEPS -> ""
            }
        } else {
            when (mode) {
                UnlockMode.SQUATS -> "Опуститесь ниже 100°"
                UnlockMode.PUSHUPS -> "Согните локти ниже 95°"
                UnlockMode.STEPS -> ""
            }
        }

        if (!isDown && angle <= downThreshold) {
            isDown = true
            phaseText = when (mode) {
                UnlockMode.SQUATS -> "Зафиксировано! Вставайте"
                UnlockMode.PUSHUPS -> "Зафиксировано! Выжимайте вверх"
                UnlockMode.STEPS -> ""
            }
        } else if (isDown && angle >= upThreshold) {
            if (now - lastRepTimestampMs >= minIntervalMs) {
                isDown = false
                lastRepTimestampMs = now
                reps += 1
                phaseText = if (reps >= targetReps) "Задание выполнено!" else "+1 повтор!"
            }
        }

        return PoseFeedback(
            reps = reps,
            target = targetReps,
            bodyInFrame = true,
            currentAngle = angle.toFloat(),
            phaseText = phaseText,
            isDownPhase = isDown,
            poseSnapshot = snapshot,
            completed = reps >= targetReps
        )
    }

    private fun extractSquatKneeAngle(pose: Pose): Double? {
        val leftHip = pose.getPoseLandmark(PoseLandmark.LEFT_HIP)
        val leftKnee = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE)
        val leftAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE)

        val rightHip = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP)
        val rightKnee = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE)
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE)

        val leftOk = PoseMath.isReliable(leftHip) &&
            PoseMath.isReliable(leftKnee) &&
            PoseMath.isReliable(leftAnkle)

        val rightOk = PoseMath.isReliable(rightHip) &&
            PoseMath.isReliable(rightKnee) &&
            PoseMath.isReliable(rightAnkle)

        return when {
            leftOk && rightOk -> {
                val leftAngle = PoseMath.calculateLandmarkAngle(leftHip!!, leftKnee!!, leftAnkle!!)
                val rightAngle = PoseMath.calculateLandmarkAngle(rightHip!!, rightKnee!!, rightAnkle!!)
                (leftAngle + rightAngle) / 2.0
            }
            leftOk -> PoseMath.calculateLandmarkAngle(leftHip!!, leftKnee!!, leftAnkle!!)
            rightOk -> PoseMath.calculateLandmarkAngle(rightHip!!, rightKnee!!, rightAnkle!!)
            else -> null
        }
    }

    private fun extractPushupElbowAngle(pose: Pose): Double? {
        val leftShoulder = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER)
        val leftElbow = pose.getPoseLandmark(PoseLandmark.LEFT_ELBOW)
        val leftWrist = pose.getPoseLandmark(PoseLandmark.LEFT_WRIST)

        val rightShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER)
        val rightElbow = pose.getPoseLandmark(PoseLandmark.RIGHT_ELBOW)
        val rightWrist = pose.getPoseLandmark(PoseLandmark.RIGHT_WRIST)

        val leftOk = PoseMath.isReliable(leftShoulder) &&
            PoseMath.isReliable(leftElbow) &&
            PoseMath.isReliable(leftWrist)

        val rightOk = PoseMath.isReliable(rightShoulder) &&
            PoseMath.isReliable(rightElbow) &&
            PoseMath.isReliable(rightWrist)

        return when {
            leftOk && rightOk -> {
                val leftAngle = PoseMath.calculateLandmarkAngle(leftShoulder!!, leftElbow!!, leftWrist!!)
                val rightAngle = PoseMath.calculateLandmarkAngle(rightShoulder!!, rightElbow!!, rightWrist!!)
                (leftAngle + rightAngle) / 2.0
            }
            leftOk -> PoseMath.calculateLandmarkAngle(leftShoulder!!, leftElbow!!, leftWrist!!)
            rightOk -> PoseMath.calculateLandmarkAngle(rightShoulder!!, rightElbow!!, rightWrist!!)
            else -> null
        }
    }

    private fun buildSnapshot(
        pose: Pose,
        imageWidth: Int,
        imageHeight: Int,
        mirrorHorizontally: Boolean
    ): PoseSnapshot? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        val points = mutableMapOf<Int, PosePoint>()
        for (landmark in pose.allPoseLandmarks) {
            if (landmark.inFrameLikelihood < 0.4f) continue
            var nx = (landmark.position.x / imageWidth.toFloat()).coerceIn(0f, 1f)
            val ny = (landmark.position.y / imageHeight.toFloat()).coerceIn(0f, 1f)
            if (mirrorHorizontally) nx = 1f - nx
            points[landmark.landmarkType] = PosePoint(nx, ny)
        }
        val activeIds = when (mode) {
            UnlockMode.SQUATS -> SQUAT_JOINT_IDS
            UnlockMode.PUSHUPS -> PUSHUP_JOINT_IDS
            UnlockMode.STEPS -> emptySet()
        }
        return PoseSnapshot(
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            points = points,
            connections = SKELETON_CONNECTIONS,
            activeJointIds = activeIds
        )
    }

    companion object {
        private const val SQUAT_DOWN_ANGLE = 100.0
        private const val SQUAT_UP_ANGLE = 155.0
        private const val SQUAT_MIN_INTERVAL_MS = 650L

        private const val PUSHUP_DOWN_ANGLE = 95.0
        private const val PUSHUP_UP_ANGLE = 155.0
        private const val PUSHUP_MIN_INTERVAL_MS = 550L

        private val SQUAT_JOINT_IDS = setOf(
            PoseLandmark.LEFT_HIP,
            PoseLandmark.LEFT_KNEE,
            PoseLandmark.LEFT_ANKLE,
            PoseLandmark.RIGHT_HIP,
            PoseLandmark.RIGHT_KNEE,
            PoseLandmark.RIGHT_ANKLE
        )

        private val PUSHUP_JOINT_IDS = setOf(
            PoseLandmark.LEFT_SHOULDER,
            PoseLandmark.LEFT_ELBOW,
            PoseLandmark.LEFT_WRIST,
            PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.RIGHT_ELBOW,
            PoseLandmark.RIGHT_WRIST
        )

        private val SKELETON_CONNECTIONS = listOf(
            PoseLandmark.LEFT_SHOULDER to PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_ELBOW,
            PoseLandmark.LEFT_ELBOW to PoseLandmark.LEFT_WRIST,
            PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_ELBOW,
            PoseLandmark.RIGHT_ELBOW to PoseLandmark.RIGHT_WRIST,
            PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_HIP,
            PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_HIP to PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_HIP to PoseLandmark.LEFT_KNEE,
            PoseLandmark.LEFT_KNEE to PoseLandmark.LEFT_ANKLE,
            PoseLandmark.RIGHT_HIP to PoseLandmark.RIGHT_KNEE,
            PoseLandmark.RIGHT_KNEE to PoseLandmark.RIGHT_ANKLE
        )
    }
}
