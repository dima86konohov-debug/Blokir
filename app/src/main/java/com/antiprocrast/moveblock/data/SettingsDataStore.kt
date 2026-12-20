package com.antiprocrast.moveblock.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.antiprocrast.moveblock.logging.AppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.moveBlockDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "moveblock_settings"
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
                unlockedUntilMap = deserializeUnlockMap(prefs[Keys.UNLOCKED_UNTIL_SERIALIZED])
            )
        }

    suspend fun setBlockingEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.BLOCKING_ENABLED] = enabled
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
