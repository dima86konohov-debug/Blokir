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

enum class StrictModeType(
    val shortTitle: String,
    val title: String
) {
    OFF(
        shortTitle = "Выкл",
        title = "Обычный режим"
    ),
    CHALLENGE(
        shortTitle = "Задание",
        title = "Через задание"
    ),
    FREEZE(
        shortTitle = "Заморозка",
        title = "Заморозка по времени"
    ),
    COOLDOWN(
        shortTitle = "Пауза",
        title = "Пауза 15 минут"
    );

    companion object {
        fun fromName(name: String?): StrictModeType {
            return entries.firstOrNull { it.name == name } ?: OFF
        }
    }
}

enum class GuardedActionType {
    DISABLE_BLOCKING,
    UNBLOCK_APP,
    SET_UNLOCK_MODE,
    SET_TARGET_STEPS,
    SET_TARGET_SQUATS,
    SET_TARGET_PUSHUPS,
    SET_UNLOCK_DURATION,
    DISABLE_STRICT_MODE,
    CHANGE_STRICT_MODE;

    companion object {
        fun fromName(name: String?): GuardedActionType? {
            return entries.firstOrNull { it.name == name }
        }
    }
}

data class PendingAction(
    val type: GuardedActionType,
    val strValue: String = "",
    val intValue: Int = 0,
    val description: String = "",
    val executeAtMillis: Long = 0L
) {
    fun serialize(): String {
        val safeDesc = description.replace("|", " ")
        return "${type.name}|$strValue|$intValue|$executeAtMillis|$safeDesc"
    }

    companion object {
        fun deserialize(raw: String?): PendingAction? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split("|", limit = 5)
            if (parts.size < 4) return null
            val type = GuardedActionType.fromName(parts[0]) ?: return null
            val strVal = parts[1]
            val intVal = parts[2].toIntOrNull() ?: 0
            val execAt = parts[3].toLongOrNull() ?: 0L
            val desc = if (parts.size >= 5) parts[4] else ""
            return PendingAction(
                type = type,
                strValue = strVal,
                intValue = intVal,
                description = desc,
                executeAtMillis = execAt
            )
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
    val unlockedUntilMap: Map<String, Long> = emptyMap(),
    val strictMode: StrictModeType = StrictModeType.OFF,
    val freezeUntilMillis: Long = 0L,
    val pendingAction: PendingAction? = null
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

    fun isFreezeActive(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return strictMode == StrictModeType.FREEZE && freezeUntilMillis > nowMillis
    }

    fun effectiveStrictMode(nowMillis: Long = System.currentTimeMillis()): StrictModeType {
        return if (strictMode == StrictModeType.FREEZE && freezeUntilMillis <= nowMillis) {
            StrictModeType.OFF
        } else {
            strictMode
        }
    }

    fun remainingFreezeSeconds(nowMillis: Long = System.currentTimeMillis()): Long {
        if (!isFreezeActive(nowMillis)) return 0L
        return ((freezeUntilMillis - nowMillis) / 1000L).coerceAtLeast(0L)
    }

    fun remainingPendingSeconds(nowMillis: Long = System.currentTimeMillis()): Long {
        val action = pendingAction ?: return 0L
        return ((action.executeAtMillis - nowMillis) / 1000L).coerceAtLeast(0L)
    }
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)
