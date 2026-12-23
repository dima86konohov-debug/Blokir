package com.antiprocrast.moveblock.exercise

import com.antiprocrast.moveblock.data.UnlockMode
import com.antiprocrast.moveblock.logging.AppLogger
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.abs
import kotlin.math.hypot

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
    private val angleSmoother = AngleSmoother(alpha = 0.50)
    private var reps = 0

    // Состояние цикла повторения
    private var armed = false
    private var isDown = false
    private var armFrames = 0
    private var downFrames = 0
    private var upFrames = 0
    private var missedFrames = 0
    private var lastRepTimestampMs = 0L
    private var downConfirmedTimestampMs = 0L
    private var lastLogTimestampMs = 0L

    // Калибровка высоты бёдер для приседаний
    private var standingHipY: Float? = null
    private var standingThighLen: Float? = null

    // Калибровка высоты плеч и длины руки для отжиманий
    private var plankShoulderY: Float? = null
    private var plankArmLength: Float? = null

    fun reset() {
        angleSmoother.reset()
        reps = 0
        armed = false
        isDown = false
        armFrames = 0
        downFrames = 0
        upFrames = 0
        missedFrames = 0
        lastRepTimestampMs = 0L
        downConfirmedTimestampMs = 0L
        lastLogTimestampMs = 0L
        standingHipY = null
        standingThighLen = null
        plankShoulderY = null
        plankArmLength = null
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

        val leftStrong = PoseMath.isReliable(lHip, SQUAT_SINGLE_SIDE_LIKELIHOOD) &&
            PoseMath.isReliable(lKnee, SQUAT_SINGLE_SIDE_LIKELIHOOD) &&
            PoseMath.isReliable(lAnkle, SQUAT_SINGLE_SIDE_LIKELIHOOD)

        val rightStrong = PoseMath.isReliable(rHip, SQUAT_SINGLE_SIDE_LIKELIHOOD) &&
            PoseMath.isReliable(rKnee, SQUAT_SINGLE_SIDE_LIKELIHOOD) &&
            PoseMath.isReliable(rAnkle, SQUAT_SINGLE_SIDE_LIKELIHOOD)

        val rawAvgAngle: Double
        val currentHipY: Float
        val currentKneeY: Float

        when {
            leftOk && rightOk -> {
                val leftAngle = PoseMath.calculateLandmarkAngle(lHip!!, lKnee!!, lAnkle!!)
                val rightAngle = PoseMath.calculateLandmarkAngle(rHip!!, rKnee!!, rAnkle!!)
                if (abs(leftAngle - rightAngle) > SQUAT_MAX_LEG_ANGLE_DIFF) {
                    downFrames = 0
                    upFrames = 0
                    return PoseFeedback(
                        reps = reps,
                        target = targetReps,
                        bodyInFrame = true,
                        currentAngle = ((leftAngle + rightAngle) / 2.0).toFloat(),
                        phaseText = "Держите обе ноги примерно ровно",
                        isDownPhase = isDown,
                        poseSnapshot = snapshot,
                        completed = false
                    )
                }
                rawAvgAngle = (leftAngle + rightAngle) / 2.0
                currentHipY = (lHip.position.y + rHip.position.y) / 2f
                currentKneeY = (lKnee.position.y + rKnee.position.y) / 2f
            }

            leftStrong -> {
                rawAvgAngle = PoseMath.calculateLandmarkAngle(lHip!!, lKnee!!, lAnkle!!)
                currentHipY = lHip.position.y
                currentKneeY = lKnee.position.y
            }

            rightStrong -> {
                rawAvgAngle = PoseMath.calculateLandmarkAngle(rHip!!, rKnee!!, rAnkle!!)
                currentHipY = rHip.position.y
                currentKneeY = rKnee.position.y
            }

            else -> {
                downFrames = 0
                upFrames = 0
                armFrames = 0
                return PoseFeedback(
                    reps = reps,
                    target = targetReps,
                    bodyInFrame = false,
                    currentAngle = null,
                    phaseText = "Встаньте так, чтобы были видны бёдра, колени и лодыжки",
                    isDownPhase = isDown,
                    poseSnapshot = snapshot,
                    completed = false
                )
            }
        }

        val angle = angleSmoother.update(rawAvgAngle)
        val currentThighLen = (currentKneeY - currentHipY).coerceAtLeast(1f)
        val now = System.currentTimeMillis()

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
                        phaseText = "Готово! Присядьте ниже ${SQUAT_DOWN_ANGLE.toInt()}°",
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
                phaseText = "Сначала встаньте ровно перед камерой",
                isDownPhase = false,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        val baseHipY = standingHipY ?: currentHipY
        val baseThighLen = standingThighLen ?: currentThighLen
        val hipDrop = currentHipY - baseHipY
        val hasRealHipDrop = hipDrop >= baseThighLen * SQUAT_MIN_HIP_DROP_RATIO
        val returnedUp = currentHipY <= baseHipY + baseThighLen * SQUAT_STAND_RETURN_RATIO

        var phaseText: String

        if (!isDown) {
            if (angle >= SQUAT_UP_ANGLE && abs(hipDrop) < baseThighLen * 0.28f) {
                standingHipY = baseHipY * 0.88f + currentHipY * 0.12f
                standingThighLen = baseThighLen * 0.88f + currentThighLen * 0.12f
            }

            if (angle <= SQUAT_DOWN_ANGLE && hasRealHipDrop) {
                downFrames += 1
                if (downFrames >= SQUAT_DOWN_CONFIRM_FRAMES) {
                    isDown = true
                    downFrames = 0
                    upFrames = 0
                    downConfirmedTimestampMs = now
                    phaseText = "Отлично! Вставайте"
                } else {
                    phaseText = "Ещё чуть-чуть..."
                }
            } else {
                downFrames = 0
                phaseText = when {
                    angle <= SQUAT_DOWN_ANGLE && !hasRealHipDrop ->
                        "Опустите таз ниже"
                    angle < 130.0 -> "Чуть глубже — ниже ${SQUAT_DOWN_ANGLE.toInt()}°"
                    else -> "Присядьте ниже ${SQUAT_DOWN_ANGLE.toInt()}°"
                }
            }
        } else {
            if (angle >= SQUAT_UP_ANGLE && returnedUp) {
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
                } else {
                    phaseText = "Выпрямляйтесь до конца..."
                }
            } else {
                upFrames = 0
                phaseText = "Внизу! Вставайте вверх"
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
        val lShoulder = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER)
        val lElbow = pose.getPoseLandmark(PoseLandmark.LEFT_ELBOW)
        val lWrist = pose.getPoseLandmark(PoseLandmark.LEFT_WRIST)

        val rShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER)
        val rElbow = pose.getPoseLandmark(PoseLandmark.RIGHT_ELBOW)
        val rWrist = pose.getPoseLandmark(PoseLandmark.RIGHT_WRIST)

        val leftOk = PoseMath.isReliable(lShoulder, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(lElbow, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(lWrist, PUSHUP_MIN_LIKELIHOOD)

        val rightOk = PoseMath.isReliable(rShoulder, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(rElbow, PUSHUP_MIN_LIKELIHOOD) &&
            PoseMath.isReliable(rWrist, PUSHUP_MIN_LIKELIHOOD)

        val rawAngle: Double
        val currentShoulderY: Float
        val currentArmLength: Float

        when {
            leftOk && rightOk -> {
                val leftAngle = PoseMath.calculateLandmarkAngle(lShoulder!!, lElbow!!, lWrist!!)
                val rightAngle = PoseMath.calculateLandmarkAngle(rShoulder!!, rElbow!!, rWrist!!)
                val leftLen = armSegmentLength(lShoulder, lElbow, lWrist)
                val rightLen = armSegmentLength(rShoulder, rElbow, rWrist)
                rawAngle = (leftAngle + rightAngle) / 2.0
                currentShoulderY = (lShoulder.position.y + rShoulder.position.y) / 2f
                currentArmLength = ((leftLen + rightLen) / 2f).coerceAtLeast(1f)
            }

            leftOk -> {
                rawAngle = PoseMath.calculateLandmarkAngle(lShoulder!!, lElbow!!, lWrist!!)
                currentShoulderY = lShoulder.position.y
                currentArmLength = armSegmentLength(lShoulder, lElbow, lWrist).coerceAtLeast(1f)
            }

            rightOk -> {
                rawAngle = PoseMath.calculateLandmarkAngle(rShoulder!!, rElbow!!, rWrist!!)
                currentShoulderY = rShoulder.position.y
                currentArmLength = armSegmentLength(rShoulder, rElbow, rWrist).coerceAtLeast(1f)
            }

            else -> {
                // Прощаем до 3 пропущенных кадров, чтобы не сбрасывать повтор внизу
                missedFrames += 1
                if (missedFrames > PUSHUP_GRACE_FRAMES) {
                    downFrames = 0
                    upFrames = 0
                    armFrames = 0
                }
                return PoseFeedback(
                    reps = reps,
                    target = targetReps,
                    bodyInFrame = false,
                    currentAngle = null,
                    phaseText = "Поставьте телефон на пол сбоку/под углом — видны плечи, локти и кисти",
                    isDownPhase = isDown,
                    poseSnapshot = snapshot,
                    completed = false
                )
            }
        }

        missedFrames = 0
        val angle = angleSmoother.update(rawAngle)
        val now = System.currentTimeMillis()

        // Калибровка упора лёжа (просто выпрямленные руки — без жёсткого условия по оси Y)
        if (!armed) {
            if (angle >= PUSHUP_UP_ANGLE) {
                armFrames += 1
                if (armFrames >= PUSHUP_ARM_FRAMES) {
                    armed = true
                    plankShoulderY = currentShoulderY
                    plankArmLength = currentArmLength
                    AppLogger.d(TAG, "PUSHUP armed: angle=${angle.toInt()}°, shoulderY=$currentShoulderY, armLen=$currentArmLength")
                    return PoseFeedback(
                        reps = reps,
                        target = targetReps,
                        bodyInFrame = true,
                        currentAngle = angle.toFloat(),
                        phaseText = "Готово! Опуститесь ниже ${PUSHUP_DOWN_ANGLE.toInt()}°",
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
                phaseText = "Встаньте в упор лёжа на прямых руках (${angle.toInt()}°)",
                isDownPhase = false,
                poseSnapshot = snapshot,
                completed = false
            )
        }

        val prevShoulderY = plankShoulderY ?: currentShoulderY
        val prevArmLen = plankArmLength ?: currentArmLength

        // Самокоррекция верхней точки планки: самое высокое положение плеч (минимальный Y)
        val baseShoulderY = if (angle >= PUSHUP_UP_ANGLE) {
            val updated = minOf(prevShoulderY, currentShoulderY) * 0.6f + currentShoulderY * 0.4f
            plankShoulderY = updated
            plankArmLength = prevArmLen * 0.85f + currentArmLength * 0.15f
            updated
        } else {
            prevShoulderY
        }

        val baseArmLen = plankArmLength ?: currentArmLength
        val shoulderDrop = currentShoulderY - baseShoulderY
        val dropRatio = shoulderDrop / baseArmLen.coerceAtLeast(1f)
        val hasRealBodyDrop = dropRatio >= PUSHUP_MIN_SHOULDER_DROP_RATIO

        if (now - lastLogTimestampMs >= 1_500L) {
            lastLogTimestampMs = now
            AppLogger.d(
                TAG,
                "PUSHUP: angle=${angle.toInt()}°, drop=${String.format("%.2f", dropRatio)}, " +
                    "isDown=$isDown, reps=$reps"
            )
        }

        var phaseText: String

        if (!isDown) {
            if (angle <= PUSHUP_DOWN_ANGLE && hasRealBodyDrop) {
                downFrames += 1
                if (downFrames >= PUSHUP_DOWN_CONFIRM_FRAMES) {
                    isDown = true
                    downFrames = 0
                    upFrames = 0
                    downConfirmedTimestampMs = now
                    phaseText = "Отлично! Выжимайте вверх"
                } else {
                    phaseText = "Ещё чуть ниже..."
                }
            } else {
                downFrames = 0
                phaseText = if (angle <= PUSHUP_DOWN_ANGLE && !hasRealBodyDrop) {
                    "Опустите корпус к полу"
                } else {
                    "Согните локти (${angle.toInt()}° → <${PUSHUP_DOWN_ANGLE.toInt()}°)"
                }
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
                    AppLogger.i(TAG, "PUSHUP +1 -> $reps/$targetReps (angle=${angle.toInt()}°)")
                    phaseText = if (reps >= targetReps) "Задание выполнено!" else "+1 отжимание!"
                } else {
                    phaseText = "Выпрямляйте руки..."
                }
            } else {
                upFrames = 0
                phaseText = "Внизу! Выпрямляйте руки (${angle.toInt()}° → >${PUSHUP_UP_ANGLE.toInt()}°)"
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

    private fun armSegmentLength(
        shoulder: PoseLandmark,
        elbow: PoseLandmark,
        wrist: PoseLandmark
    ): Float {
        val upper = hypot(
            (elbow.position.x - shoulder.position.x).toDouble(),
            (elbow.position.y - shoulder.position.y).toDouble()
        )
        val lower = hypot(
            (wrist.position.x - elbow.position.x).toDouble(),
            (wrist.position.y - elbow.position.y).toDouble()
        )
        return (upper + lower).toFloat()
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
        private const val TAG = "ExerciseRepCounter"

        // Приседания (не трогали — сбалансированные пороги)
        private const val SQUAT_MIN_LIKELIHOOD = 0.50f
        private const val SQUAT_SINGLE_SIDE_LIKELIHOOD = 0.60f
        private const val SQUAT_DOWN_ANGLE = 105.0
        private const val SQUAT_UP_ANGLE = 152.0
        private const val SQUAT_MAX_LEG_ANGLE_DIFF = 38.0
        private const val SQUAT_MIN_HIP_DROP_RATIO = 0.22f
        private const val SQUAT_STAND_RETURN_RATIO = 0.30f
        private const val SQUAT_ARM_FRAMES = 1
        private const val SQUAT_DOWN_CONFIRM_FRAMES = 2
        private const val SQUAT_UP_CONFIRM_FRAMES = 1
        private const val SQUAT_MIN_DOWN_TO_UP_MS = 200L
        private const val SQUAT_MIN_INTERVAL_MS = 750L

        // Отжимания (облегчены углы + устойчивая проверка опускания корпуса по длине руки)
        private const val PUSHUP_MIN_LIKELIHOOD = 0.40f
        private const val PUSHUP_DOWN_ANGLE = 115.0
        private const val PUSHUP_UP_ANGLE = 140.0
        private const val PUSHUP_MIN_SHOULDER_DROP_RATIO = 0.11f
        private const val PUSHUP_ARM_FRAMES = 1
        private const val PUSHUP_DOWN_CONFIRM_FRAMES = 2
        private const val PUSHUP_UP_CONFIRM_FRAMES = 1
        private const val PUSHUP_GRACE_FRAMES = 3
        private const val PUSHUP_MIN_INTERVAL_MS = 500L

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
