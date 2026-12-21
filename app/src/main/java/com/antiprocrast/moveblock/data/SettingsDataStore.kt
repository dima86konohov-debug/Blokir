package com.antiprocrast.moveblock.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.antiprocrast.moveblock.logging.AppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.moveBlockDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "moveblock_settings"
)

data class StepProgress(
    val savedSteps: Int = 0,
    val lastHardwareTotal: Float = -1f,
    val isActive: Boolean = false
)

class SettingsDataStore(context: Context) {

    private val dataStore = context.applicationContext.moveBlockDataStore

    private object Keys {
        val BLOCKING_ENABLED = booleanPreferencesKey("blocking_enabled")
        val BLOCKED_PACKAGES = stringSetPreferencesKey("blocked_packages")
        val UNLOCK_MODE = stringPreferencesKey("unlock_mode")
        val TARGET_STEPS = intPreferencesKey("target_steps")
        val TARGET_SQUATS = intPreferencesKey("target_squats")
        val TARGET_PUSHUPS = intPreferencesKey("target_pushups")
        val UNLOCK_DURATION_MINUTES = intPreferencesKey("unlock_duration_minutes")
        val UNLOCKED_UNTIL_SERIALIZED = stringPreferencesKey("unlocked_until_map")
        val STRICT_MODE = stringPreferencesKey("strict_mode")
        val FREEZE_UNTIL_MILLIS = longPreferencesKey("freeze_until_millis")
        val PENDING_ACTION_SERIALIZED = stringPreferencesKey("pending_action")
        val STEP_SAVED_COUNT = intPreferencesKey("step_saved_count")
        val STEP_LAST_HW_TOTAL = floatPreferencesKey("step_last_hw_total")
        val STEP_SESSION_ACTIVE = booleanPreferencesKey("step_session_active")
    }

    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                AppLogger.e("SettingsDataStore", "Ошибка чтения DataStore", exception)
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            AppSettings(
                blockingEnabled = prefs[Keys.BLOCKING_ENABLED] ?: false,
                blockedPackages = prefs[Keys.BLOCKED_PACKAGES] ?: emptySet(),
                unlockMode = UnlockMode.fromName(prefs[Keys.UNLOCK_MODE]),
                targetSteps = (prefs[Keys.TARGET_STEPS] ?: UnlockMode.STEPS.defaultTarget)
                    .coerceIn(UnlockMode.STEPS.minTarget, UnlockMode.STEPS.maxTarget),
                targetSquats = (prefs[Keys.TARGET_SQUATS] ?: UnlockMode.SQUATS.defaultTarget)
                    .coerceIn(UnlockMode.SQUATS.minTarget, UnlockMode.SQUATS.maxTarget),
                targetPushups = (prefs[Keys.TARGET_PUSHUPS] ?: UnlockMode.PUSHUPS.defaultTarget)
                    .coerceIn(UnlockMode.PUSHUPS.minTarget, UnlockMode.PUSHUPS.maxTarget),
                unlockDurationMinutes = (prefs[Keys.UNLOCK_DURATION_MINUTES] ?: 15)
                    .coerceIn(1, 120),
                unlockedUntilMap = deserializeUnlockMap(prefs[Keys.UNLOCKED_UNTIL_SERIALIZED]),
                strictMode = StrictModeType.fromName(prefs[Keys.STRICT_MODE]),
                freezeUntilMillis = prefs[Keys.FREEZE_UNTIL_MILLIS] ?: 0L,
                pendingAction = PendingAction.deserialize(prefs[Keys.PENDING_ACTION_SERIALIZED])
            )
        }

    suspend fun loadStepProgress(): StepProgress {
        val prefs = dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .first()
        return StepProgress(
            savedSteps = (prefs[Keys.STEP_SAVED_COUNT] ?: 0).coerceAtLeast(0),
            lastHardwareTotal = prefs[Keys.STEP_LAST_HW_TOTAL] ?: -1f,
            isActive = prefs[Keys.STEP_SESSION_ACTIVE] ?: false
        )
    }

    suspend fun saveStepProgress(
        savedSteps: Int,
        lastHardwareTotal: Float,
        isActive: Boolean
    ) {
        dataStore.edit { prefs ->
            prefs[Keys.STEP_SAVED_COUNT] = savedSteps.coerceAtLeast(0)
            prefs[Keys.STEP_LAST_HW_TOTAL] = lastHardwareTotal
            prefs[Keys.STEP_SESSION_ACTIVE] = isActive
        }
    }

    suspend fun clearStepProgress() {
        dataStore.edit { prefs ->
            prefs[Keys.STEP_SAVED_COUNT] = 0
            prefs[Keys.STEP_LAST_HW_TOTAL] = -1f
            prefs[Keys.STEP_SESSION_ACTIVE] = false
        }
    }

    suspend fun setBlockingEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.BLOCKING_ENABLED] = enabled
            // Если защита выключена — строгий режим и очередь изменений тоже сбрасываются
            if (!enabled) {
                prefs[Keys.STRICT_MODE] = StrictModeType.OFF.name
                prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
                prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
            }
        }
        AppLogger.i("SettingsDataStore", "Блокировка ${if (enabled) "включена" else "выключена"}")
    }

    suspend fun setBlockedPackage(packageName: String, blocked: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[Keys.BLOCKED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (blocked) {
                current.add(packageName)
            } else {
                current.remove(packageName)
                val map = deserializeUnlockMap(prefs[Keys.UNLOCKED_UNTIL_SERIALIZED]).toMutableMap()
                map.remove(packageName)
                prefs[Keys.UNLOCKED_UNTIL_SERIALIZED] = serializeUnlockMap(map)
            }
            prefs[Keys.BLOCKED_PACKAGES] = current
        }
    }

    suspend fun setUnlockMode(mode: UnlockMode) {
        dataStore.edit { prefs ->
            prefs[Keys.UNLOCK_MODE] = mode.name
        }
        AppLogger.i("SettingsDataStore", "Выбран режим разблокировки: ${mode.title}")
    }

    suspend fun setTargetSteps(value: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.TARGET_STEPS] = value.coerceIn(UnlockMode.STEPS.minTarget, UnlockMode.STEPS.maxTarget)
        }
    }

    suspend fun setTargetSquats(value: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.TARGET_SQUATS] = value.coerceIn(UnlockMode.SQUATS.minTarget, UnlockMode.SQUATS.maxTarget)
        }
    }

    suspend fun setTargetPushups(value: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.TARGET_PUSHUPS] = value.coerceIn(UnlockMode.PUSHUPS.minTarget, UnlockMode.PUSHUPS.maxTarget)
        }
    }

    suspend fun setUnlockDurationMinutes(minutes: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.UNLOCK_DURATION_MINUTES] = minutes.coerceIn(1, 120)
        }
    }

    suspend fun grantTemporaryUnlock(packageName: String, durationMinutes: Int) {
        val now = System.currentTimeMillis()
        val until = now + durationMinutes.coerceIn(1, 120) * 60_000L
        dataStore.edit { prefs ->
            val map = deserializeUnlockMap(prefs[Keys.UNLOCKED_UNTIL_SERIALIZED])
                .filterValues { it > now }
                .toMutableMap()
            map[packageName] = until
            prefs[Keys.UNLOCKED_UNTIL_SERIALIZED] = serializeUnlockMap(map)
        }
        AppLogger.i(
            "SettingsDataStore",
            "Временная разблокировка '$packageName' на $durationMinutes мин"
        )
    }

    suspend fun clearExpiredUnlocks() {
        val now = System.currentTimeMillis()
        dataStore.edit { prefs ->
            val raw = prefs[Keys.UNLOCKED_UNTIL_SERIALIZED] ?: return@edit
            val existing = deserializeUnlockMap(raw)
            val active = existing.filterValues { it > now }
            if (active.size != existing.size) {
                prefs[Keys.UNLOCKED_UNTIL_SERIALIZED] = serializeUnlockMap(active)
            }
        }
    }

    suspend fun clearAllUnlocks() {
        dataStore.edit { prefs ->
            prefs[Keys.UNLOCKED_UNTIL_SERIALIZED] = ""
        }
        AppLogger.i("SettingsDataStore", "Все временные разблокировки сброшены")
    }

    suspend fun enableStrictChallenge() {
        dataStore.edit { prefs ->
            prefs[Keys.STRICT_MODE] = StrictModeType.CHALLENGE.name
            prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
            prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
        }
        AppLogger.i("SettingsDataStore", "Включён строгий режим: Через задание")
    }

    suspend fun enableStrictCooldown() {
        dataStore.edit { prefs ->
            prefs[Keys.STRICT_MODE] = StrictModeType.COOLDOWN.name
            prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
            prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
        }
        AppLogger.i("SettingsDataStore", "Включён строгий режим: Пауза 15 минут")
    }

    suspend fun enableStrictFreeze(hours: Int) {
        val safeHours = hours.coerceIn(1, 72)
        val until = System.currentTimeMillis() + safeHours * 3_600_000L
        dataStore.edit { prefs ->
            prefs[Keys.STRICT_MODE] = StrictModeType.FREEZE.name
            prefs[Keys.FREEZE_UNTIL_MILLIS] = until
            prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
        }
        AppLogger.i("SettingsDataStore", "Включена заморозка настроек на $safeHours ч")
    }

    suspend fun clearExpiredFreeze() {
        val now = System.currentTimeMillis()
        dataStore.edit { prefs ->
            val mode = StrictModeType.fromName(prefs[Keys.STRICT_MODE])
            val until = prefs[Keys.FREEZE_UNTIL_MILLIS] ?: 0L
            if (mode == StrictModeType.FREEZE && until <= now) {
                prefs[Keys.STRICT_MODE] = StrictModeType.OFF.name
                prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
                AppLogger.i("SettingsDataStore", "Срок заморозки настроек истёк — обычный режим")
            }
        }
    }

    suspend fun resetStrictModeWhenProtectionOff() {
        dataStore.edit { prefs ->
            val blockingOn = prefs[Keys.BLOCKING_ENABLED] ?: false
            if (!blockingOn) {
                prefs[Keys.STRICT_MODE] = StrictModeType.OFF.name
                prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
                prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
            }
        }
        AppLogger.i("SettingsDataStore", "Строгий режим сброшен, так как защита выключена")
    }

    suspend fun schedulePendingAction(action: PendingAction, delayMinutes: Int = 15) {
        val executeAt = System.currentTimeMillis() + delayMinutes.coerceIn(1, 180) * 60_000L
        val scheduled = action.copy(executeAtMillis = executeAt)
        dataStore.edit { prefs ->
            prefs[Keys.PENDING_ACTION_SERIALIZED] = scheduled.serialize()
        }
        AppLogger.i(
            "SettingsDataStore",
            "Запрос отложен на $delayMinutes мин: ${scheduled.description}"
        )
    }

    suspend fun cancelPendingAction() {
        dataStore.edit { prefs ->
            prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
        }
        AppLogger.i("SettingsDataStore", "Отложенный запрос отменён пользователем")
    }

    suspend fun applyPendingActionIfDue(): String? {
        val now = System.currentTimeMillis()
        var appliedDesc: String? = null
        dataStore.edit { prefs ->
            val pending = PendingAction.deserialize(prefs[Keys.PENDING_ACTION_SERIALIZED])
                ?: return@edit
            if (pending.executeAtMillis <= now) {
                applyGuardedActionInPrefs(prefs, pending)
                prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
                appliedDesc = pending.description
            }
        }
        if (appliedDesc != null) {
            AppLogger.i("SettingsDataStore", "Применено отложенное изменение: $appliedDesc")
        }
        return appliedDesc
    }

    suspend fun applyGuardedAction(action: PendingAction) {
        dataStore.edit { prefs ->
            applyGuardedActionInPrefs(prefs, action)
            prefs[Keys.PENDING_ACTION_SERIALIZED] = ""
        }
        AppLogger.i("SettingsDataStore", "Выполнено защищённое изменение: ${action.description}")
    }

    private fun applyGuardedActionInPrefs(
        prefs: MutablePreferences,
        action: PendingAction
    ) {
        when (action.type) {
            GuardedActionType.DISABLE_BLOCKING -> {
                prefs[Keys.BLOCKING_ENABLED] = false
                prefs[Keys.STRICT_MODE] = StrictModeType.OFF.name
                prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
            }

            GuardedActionType.UNBLOCK_APP -> {
                val pkg = action.strValue
                val current = prefs[Keys.BLOCKED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
                current.remove(pkg)
                prefs[Keys.BLOCKED_PACKAGES] = current
                val map = deserializeUnlockMap(prefs[Keys.UNLOCKED_UNTIL_SERIALIZED]).toMutableMap()
                map.remove(pkg)
                prefs[Keys.UNLOCKED_UNTIL_SERIALIZED] = serializeUnlockMap(map)
            }

            GuardedActionType.SET_UNLOCK_MODE -> {
                val mode = UnlockMode.fromName(action.strValue)
                prefs[Keys.UNLOCK_MODE] = mode.name
            }

            GuardedActionType.SET_TARGET_STEPS -> {
                prefs[Keys.TARGET_STEPS] = action.intValue
                    .coerceIn(UnlockMode.STEPS.minTarget, UnlockMode.STEPS.maxTarget)
            }

            GuardedActionType.SET_TARGET_SQUATS -> {
                prefs[Keys.TARGET_SQUATS] = action.intValue
                    .coerceIn(UnlockMode.SQUATS.minTarget, UnlockMode.SQUATS.maxTarget)
            }

            GuardedActionType.SET_TARGET_PUSHUPS -> {
                prefs[Keys.TARGET_PUSHUPS] = action.intValue
                    .coerceIn(UnlockMode.PUSHUPS.minTarget, UnlockMode.PUSHUPS.maxTarget)
            }

            GuardedActionType.SET_UNLOCK_DURATION -> {
                prefs[Keys.UNLOCK_DURATION_MINUTES] = action.intValue.coerceIn(1, 120)
            }

            GuardedActionType.DISABLE_STRICT_MODE -> {
                prefs[Keys.STRICT_MODE] = StrictModeType.OFF.name
                prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
            }

            GuardedActionType.CHANGE_STRICT_MODE -> {
                val targetMode = StrictModeType.fromName(action.strValue)
                prefs[Keys.STRICT_MODE] = targetMode.name
                prefs[Keys.FREEZE_UNTIL_MILLIS] = 0L
            }
        }
    }

    private fun serializeUnlockMap(map: Map<String, Long>): String {
        if (map.isEmpty()) return ""
        return map.entries.joinToString(";") { (pkg, until) -> "$pkg=$until" }
    }

    private fun deserializeUnlockMap(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = mutableMapOf<String, Long>()
        raw.split(";").forEach { item ->
            val parts = item.split("=")
            if (parts.size == 2) {
                val pkg = parts[0]
                val ts = parts[1].toLongOrNull()
                if (pkg.isNotBlank() && ts != null) {
                    result[pkg] = ts
                }
            }
        }
        return result
    }
}
