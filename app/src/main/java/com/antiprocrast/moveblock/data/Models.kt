package com.antiprocrast.moveblock.data

import android.graphics.drawable.Drawable

enum class UnlockMode(
    val title: String,
    val shortTitle: String,
    val unit: String,
    val defaultTarget: Int,
    val minTarget: Int,
    val maxTarget: Int,
    val stepSize: Int
) {
    STEPS(
        title = "Шагомер",
        shortTitle = "Шаги",
        unit = "шагов",
        defaultTarget = 100,
        minTarget = 10,
        maxTarget = 500,
        stepSize = 10
    ),
    SQUATS(
        title = "Приседания (камера)",
        shortTitle = "Приседания",
        unit = "раз",
        defaultTarget = 15,
        minTarget = 3,
        maxTarget = 60,
        stepSize = 1
    ),
    PUSHUPS(
        title = "Отжимания (камера)",
        shortTitle = "Отжимания",
        unit = "раз",
        defaultTarget = 10,
        minTarget = 3,
        maxTarget = 50,
        stepSize = 1
    );

    companion object {
        fun fromName(name: String?): UnlockMode {
            return entries.firstOrNull { it.name == name } ?: STEPS
        }
    }
}

data class AppSettings(
    val blockingEnabled: Boolean = false,
    val blockedPackages: Set<String> = emptySet(),
    val unlockMode: UnlockMode = UnlockMode.STEPS,
    val targetSteps: Int = UnlockMode.STEPS.defaultTarget,
    val targetSquats: Int = UnlockMode.SQUATS.defaultTarget,
    val targetPushups: Int = UnlockMode.PUSHUPS.defaultTarget,
    val unlockDurationMinutes: Int = 15,
    val unlockedUntilMap: Map<String, Long> = emptyMap()
) {
    fun targetFor(mode: UnlockMode = unlockMode): Int = when (mode) {
        UnlockMode.STEPS -> targetSteps
        UnlockMode.SQUATS -> targetSquats
        UnlockMode.PUSHUPS -> targetPushups
    }

    fun isCurrentlyUnlocked(
        packageName: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val until = unlockedUntilMap[packageName] ?: return false
        return until > nowMillis
    }

    fun remainingUnlockSeconds(
        packageName: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val until = unlockedUntilMap[packageName] ?: return 0L
        return ((until - nowMillis) / 1000L).coerceAtLeast(0L)
    }
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)
