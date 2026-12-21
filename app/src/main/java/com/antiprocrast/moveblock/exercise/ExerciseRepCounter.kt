package com.antiprocrast.moveblock.exercise

import com.antiprocrast.moveblock.data.UnlockMode
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.abs

data class PosePoint(
    val x: Float,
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
    private val angleSmoother = AngleSmoother(alpha = 0.42)
    private var reps = 0

    // Состояние цикла повторения
    private var armed = false
    private var isDown = false
    private var armFrames = 0
    private var downFrames = 0
    private var upFrames = 0
    private var lastRepTimestampMs = 0L
    private var downConfirmedTimestampMs = 0L

    // Калибровка высоты бёдер для строгого контроля приседаний
    private var standingHipY: Float? = null
    private var standingThighLen: Float? = null

    fun reset() {
        angleSmoother.reset()
        reps = 0
        armed = false
        isDown = false
        armFrames = 0
        downFrames = 0
        upFrames = 0
        lastRepTimestampMs = 0L
        downConfirmedTimestampMs = 0L
        standingHipY = null
        standingThighLen = null
    }

    fun processPose(
        pose: Pose,
        imageWidth: Int,
        imageHeight: Int,
        mirrorHorizontally: Boolean
    ): PoseFeedback {
        val snapshot = buildSnapshot(pose, imageWidth, imageHeight, mirrorHorizontally)

        if (reps >= targetReps) {
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = true,
                currentAngle = null,
                phaseText = "Готово!",
                isDownPhase = false,
                poseSnapshot = snapshot,
                completed = true
            )
        }

        return when (mode) {
            UnlockMode.SQUATS -> processSquat(pose, snapshot)
            UnlockMode.PUSHUPS -> processPushup(pose, snapshot)
            UnlockMode.STEPS -> PoseFeedback(reps = reps, target = targetReps, poseSnapshot = snapshot)
        }
    }

    private fun processSquat(pose: Pose, snapshot: PoseSnapshot?): PoseFeedback {
        val lHip = pose.getPoseLandmark(PoseLandmark.LEFT_HIP)
        val lKnee = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE)
        val lAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE)

        val rHip = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP)
        val rKnee = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE)
        val rAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE)

        val leftOk = PoseMath.isReliable(lHip, SQUAT_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(lKnee, SQUAT_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(lAnkle, SQUAT_MIN_LIKELIHOOD)

        val rightOk = PoseMath.isReliable(rHip, SQUAT_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(rKnee, SQUAT_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(rAnkle, SQUAT_MIN_LIKELIHOOD)

        if (!leftOk || !rightOk) {
            downFrames = 0
            upFrames = 0
            armFrames = 0
            val hint = if (leftOk || rightOk) {
                "Повернитесь ближе к центру — должны быть видны обе ноги"
            } else {
                "Отойдите так, чтобы целиком были видны бёдра, колени и лодыжки"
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

        val leftAngle = PoseMath.calculateLandmarkAngle(lHip!!, lKnee!!, lAnkle!!)
        val rightAngle = PoseMath.calculateLandmarkAngle(rHip!!, rKnee!!, rAnkle!!)
        val angleDiff = abs(leftAngle - rightAngle)
        val rawAvgAngle = (leftAngle + rightAngle) / 2.0
        val angle = angleSmoother.update(rawAvgAngle)

        val currentHipY = (lHip.position.y + rHip.position.y) / 2f
        val currentKneeY = (lKnee.position.y + rKnee.position.y) / 2f
        val currentThighLen = (currentKneeY - currentHipY).coerceAtLeast(1f)

        // Защита от ходьбы, выпадов и взмаха одной ногой
        if (angleDiff > SQUAT_MAX_LEG_ANGLE_DIFF) {
            downFrames = 0
            upFrames = 0
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = true,
                currentAngle = angle.toFloat(),
                phaseText = "Держите обе ноги симметрично",
                isDownPhase = isDown,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        val now = System.currentTimeMillis()

        // Этап 1: калибровка исходной стойки стоя (не засчитывает вставание со стула)
        if (!armed) {
            if (angle >= SQUAT_UP_ANGLE && currentKneeY > currentHipY) {
                armFrames += 1
                if (armFrames >= SQUAT_ARM_FRAMES) {
                    armed = true
                    standingHipY = currentHipY
                    standingThighLen = currentThighLen
                    return PoseFeedback(
                        reps = reps,
                        target = targetReps,
                        bodyInFrame = true,
                        currentAngle = angle.toFloat(),
                        phaseText = "Готово! Присядьте ниже 92°",
                        isDownPhase = false,
                        poseSnapshot = snapshot,
                        completed = false
                    )
                }
            } else {
                armFrames = 0
            }
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = true,
                currentAngle = angle.toFloat(),
                phaseText = "Сначала встаньте ровно и замрите на секунду",
                isDownPhase = false,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        val baseHipY = standingHipY ?: currentHipY
        val baseThighLen = standingThighLen ?: currentThighLen
        val hipDrop = currentHipY - baseHipY
        val hasRealHipDrop = hipDrop >= baseThighLen * SQUAT_MIN_HIP_DROP_RATIO
        val returnedToStandingHeight = currentHipY <= baseHipY + baseThighLen * SQUAT_STAND_RETURN_RATIO

        var phaseText: String

        if (!isDown) {
            // Плавно подстраиваем эталон, когда человек просто стоит прямо
            if (angle >= SQUAT_UP_ANGLE && abs(hipDrop) < baseThighLen * 0.25f) {
                standingHipY = baseHipY * 0.9f + currentHipY * 0.1f
                standingThighLen = baseThighLen * 0.9f + currentThighLen * 0.1f
            }

            if (angle <= SQUAT_DOWN_ANGLE && hasRealHipDrop) {
                downFrames += 1
                if (downFrames >= SQUAT_DOWN_CONFIRM_FRAMES) {
                    isDown = true
                    downFrames = 0
                    upFrames = 0
                    downConfirmedTimestampMs = now
                    phaseText = "Зафиксировано! Вставайте полностью"
                } else {
                    phaseText = "Удерживайте низ ($downFrames/$SQUAT_DOWN_CONFIRM_FRAMES)..."
                }
            } else {
                downFrames = 0
                phaseText = when {
                    angle <= SQUAT_DOWN_ANGLE && !hasRealHipDrop ->
                        "Опустите таз ниже (нужен полноценный присед)"
                    angle < 130.0 -> "Ниже — нужно меньше 92°"
                    else -> "Присядьте ниже 92°"
                }
            }
        } else {
            if (angle >= SQUAT_UP_ANGLE && returnedToStandingHeight) {
                upFrames += 1
                val heldEnough = (now - downConfirmedTimestampMs) >= SQUAT_MIN_DOWN_TO_UP_MS
                val intervalOk = (now - lastRepTimestampMs) >= SQUAT_MIN_INTERVAL_MS

                if (upFrames >= SQUAT_UP_CONFIRM_FRAMES && heldEnough && intervalOk) {
                    isDown = false
                    upFrames = 0
                    downFrames = 0
                    lastRepTimestampMs = now
                    reps += 1
                    phaseText = if (reps >= targetReps) "Задание выполнено!" else "+1 приседание!"
                } else if (upFrames >= SQUAT_UP_CONFIRM_FRAMES && !intervalOk) {
                    phaseText = "Не торопитесь — делайте плавно"
                } else {
                    phaseText = "Выпрямляйтесь полностью..."
                }
            } else {
                upFrames = 0
                phaseText = if (angle >= SQUAT_UP_ANGLE) {
                    "Поднимитесь выше до исходного положения"
                } else {
                    "Внизу! Вставайте до полного выпрямления"
                }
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

    private fun processPushup(pose: Pose, snapshot: PoseSnapshot?): PoseFeedback {
        val leftShoulder = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER)
        val leftElbow = pose.getPoseLandmark(PoseLandmark.LEFT_ELBOW)
        val leftWrist = pose.getPoseLandmark(PoseLandmark.LEFT_WRIST)

        val rightShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER)
        val rightElbow = pose.getPoseLandmark(PoseLandmark.RIGHT_ELBOW)
        val rightWrist = pose.getPoseLandmark(PoseLandmark.RIGHT_WRIST)

        val leftOk = PoseMath.isReliable(leftShoulder, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(leftElbow, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(leftWrist, PUSHUP_MIN_LIKELIHOOD)

        val rightOk = PoseMath.isReliable(rightShoulder, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(rightElbow, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(rightWrist, PUSHUP_MIN_LIKELIHOOD)

        val rawAngle = when {
            leftOk && rightOk -> {
                val leftAngle = PoseMath.calculateLandmarkAngle(leftShoulder!!, leftElbow!!, leftWrist!!)
                val rightAngle = PoseMath.calculateLandmarkAngle(rightShoulder!!, rightElbow!!, rightWrist!!)
                (leftAngle + rightAngle) / 2.0
            }
            leftOk -> PoseMath.calculateLandmarkAngle(leftShoulder!!, leftElbow!!, leftWrist!!)
            rightOk -> PoseMath.calculateLandmarkAngle(rightShoulder!!, rightElbow!!, rightWrist!!)
            else -> null
        }

        if (rawAngle == null) {
            downFrames = 0
            upFrames = 0
            armFrames = 0
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = false,
                currentAngle = null,
                phaseText = "Поставьте телефон на пол сбоку — видны плечи, локти и кисти",
                isDownPhase = isDown,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        val angle = angleSmoother.update(rawAngle)
        val now = System.currentTimeMillis()

        if (!armed) {
            if (angle >= PUSHUP_UP_ANGLE) {
                armFrames += 1
                if (armFrames >= PUSHUP_ARM_FRAMES) {
                    armed = true
                    return PoseFeedback(
                        reps = reps,
                        target = targetReps,
                        bodyInFrame = true,
                        currentAngle = angle.toFloat(),
                        phaseText = "Готово! Опуститесь ниже 92°",
                        isDownPhase = false,
                        poseSnapshot = snapshot,
                        completed = false
                    )
                }
            } else {
                armFrames = 0
            }
            return PoseFeedback(
                reps = reps,
                target = targetReps,
                bodyInFrame = true,
                currentAngle = angle.toFloat(),
                phaseText = "Встаньте в упор лёжа на прямых руках",
                isDownPhase = false,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        var phaseText: String

        if (!isDown) {
            if (angle <= PUSHUP_DOWN_ANGLE) {
                downFrames += 1
                if (downFrames >= PUSHUP_DOWN_CONFIRM_FRAMES) {
                    isDown = true
                    downFrames = 0
                    upFrames = 0
                    downConfirmedTimestampMs = now
                    phaseText = "Зафиксировано! Выжимайте вверх"
                } else {
                    phaseText = "Удерживайте низ..."
                }
            } else {
                downFrames = 0
                phaseText = "Согните локти ниже 92°"
            }
        } else {
            if (angle >= PUSHUP_UP_ANGLE) {
                upFrames += 1
                val intervalOk = (now - lastRepTimestampMs) >= PUSHUP_MIN_INTERVAL_MS
                if (upFrames >= PUSHUP_UP_CONFIRM_FRAMES && intervalOk) {
                    isDown = false
                    upFrames = 0
                    downFrames = 0
                    lastRepTimestampMs = now
                    reps += 1
                    phaseText = if (reps >= targetReps) "Задание выполнено!" else "+1 отжимание!"
                } else {
                    phaseText = "Выпрямляйте руки полностью..."
                }
            } else {
                upFrames = 0
                phaseText = "Отлично! Выпрямляйте руки"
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

    private fun buildSnapshot(
        pose: Pose,
        imageWidth: Int,
        imageHeight: Int,
        mirrorHorizontally: Boolean
    ): PoseSnapshot? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        val points = mutableMapOf<Int, PosePoint>()
        for (landmark in pose.allPoseLandmarks) {
            if (landmark.inFrameLikelihood < 0.45f) continue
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
        // Строгие пороги для приседаний
        private const val SQUAT_MIN_LIKELIHOOD = 0.62f
        private const val SQUAT_DOWN_ANGLE = 92.0
        private const val SQUAT_UP_ANGLE = 160.0
        private const val SQUAT_MAX_LEG_ANGLE_DIFF = 28.0
        private const val SQUAT_MIN_HIP_DROP_RATIO = 0.35f
        private const val SQUAT_STAND_RETURN_RATIO = 0.22f
        private const val SQUAT_ARM_FRAMES = 2
        private const val SQUAT_DOWN_CONFIRM_FRAMES = 3
        private const val SQUAT_UP_CONFIRM_FRAMES = 2
        private const val SQUAT_MIN_DOWN_TO_UP_MS = 280L
        private const val SQUAT_MIN_INTERVAL_MS = 1_000L

        // Улучшенные пороги для отжиманий
        private const val PUSHUP_MIN_LIKELIHOOD = 0.60f
        private const val PUSHUP_DOWN_ANGLE = 92.0
        private const val PUSHUP_UP_ANGLE = 158.0
        private const val PUSHUP_ARM_FRAMES = 2
        private const val PUSHUP_DOWN_CONFIRM_FRAMES = 2
        private const val PUSHUP_UP_CONFIRM_FRAMES = 2
        private const val PUSHUP_MIN_INTERVAL_MS = 850L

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
