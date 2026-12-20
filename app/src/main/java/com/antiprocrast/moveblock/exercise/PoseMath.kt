package com.antiprocrast.moveblock.exercise

import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.abs
import kotlin.math.atan2

object PoseMath {

    /**
     * Вычисляет угол (в градусах от 0 до 180) в вершине B для треугольника A-B-C.
     */
    fun calculateAngle(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float
    ): Double {
        val radians = atan2((cy - by).toDouble(), (cx - bx).toDouble()) -
            atan2((ay - by).toDouble(), (ax - bx).toDouble())
        var angle = abs(Math.toDegrees(radians))
        if (angle > 180.0) {
            angle = 360.0 - angle
        }
        return angle
    }

    fun calculateLandmarkAngle(
        first: PoseLandmark,
        middle: PoseLandmark,
        last: PoseLandmark
    ): Double {
        return calculateAngle(
            ax = first.position.x,
            ay = first.position.y,
            bx = middle.position.x,
            by = middle.position.y,
            cx = last.position.x,
            cy = last.position.y
        )
    }

    fun isReliable(landmark: PoseLandmark?, minLikelihood: Float = 0.5f): Boolean {
        return landmark != null && landmark.inFrameLikelihood >= minLikelihood
    }
}

class AngleSmoother(private val alpha: Double = 0.35) {
    private var smoothed: Double? = null

    fun update(rawAngle: Double): Double {
        val prev = smoothed
        val next = if (prev == null) {
            rawAngle
        } else {
            prev + alpha * (rawAngle - prev)
        }
        smoothed = next
        return next
    }

    fun reset() {
        smoothed = null
    }
}
