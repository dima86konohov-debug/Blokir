package com.antiprocrast.moveblock.exercise

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.logging.AppLogger
import com.antiprocrast.moveblock.permissions.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

data class StepState(
    val steps: Int = 0,
    val sensorModeLabel: String = "Инициализация датчика...",
    val isUsingFallback: Boolean = false,
    val sensorAvailable: Boolean = true
)

class StepCounterManager(context: Context) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager =
        appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val stepCounterSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val stepDetectorSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
    private val accelerometerSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _state = MutableStateFlow(StepState())
    val state: StateFlow<StepState> = _state.asStateFlow()

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()

    private var startJob: Job? = null
    private var settingsStore: SettingsDataStore? = null
    private var persistEnabled = false
    private var completedCleared = false

    @Volatile
    private var isStarted = false
    private var hwCounterRegistered = false
    private var detectorRegistered = false
    private var accelRegistered = false

    private var savedSteps = 0
    private var lastHardwareTotal = -1f
    private var hasActiveSession = false

    // Скользящее окно для фильтрации быстрой тряски/взмахов рукой (> 3 шагов/сек)
    private val hwEventHistory = ArrayDeque<Pair<Long, Int>>()
    private var lastHwEventElapsedMs = 0L

    // Используется ТОЛЬКО если на телефоне нет ни одного аппаратного датчика шагов
    private var gravityMagnitude = SensorManager.GRAVITY_EARTH
    private var smoothedLinear = 0f
    private var aboveThreshold = false
    private var lastStepTimestampMs = 0L
    private var accelStreak = 0

    fun start(persistProgress: Boolean = false) {
        if (isStarted || startJob?.isActive == true) return

        persistEnabled = persistProgress
        completedCleared = false
        settingsStore = if (persistProgress) SettingsDataStore(appContext) else null

        startJob = persistScope.launch {
            if (persistProgress) {
                val restored = runCatching { settingsStore?.loadStepProgress() }.getOrNull()
                synchronized(stateLock) {
                    if (restored != null && restored.isActive) {
                        savedSteps = restored.savedSteps
                        lastHardwareTotal = restored.lastHardwareTotal
                        hasActiveSession = true
                        AppLogger.i(
                            TAG,
                            "Восстановлен прогресс шагов: $savedSteps (lastTotal=$lastHardwareTotal)"
                        )
                    } else {
                        savedSteps = 0
                        lastHardwareTotal = -1f
                        hasActiveSession = false
                    }
                    resetShakeWindowLocked()
                }
            } else {
                synchronized(stateLock) {
                    savedSteps = 0
                    lastHardwareTotal = -1f
                    hasActiveSession = false
                    resetShakeWindowLocked()
                }
            }

            withContext(Dispatchers.Main.immediate) {
                registerSensors()
            }
        }
    }

    private fun registerSensors() {
        val currentSaved = synchronized(stateLock) { savedSteps }
        val hasActivityPermission = PermissionHelper.hasActivityRecognitionPermission(appContext)

        hwCounterRegistered = false
        detectorRegistered = false
        accelRegistered = false
        resetAccelFilter()

        // 1. Строгий приоритет: чистый аппаратный TYPE_STEP_COUNTER
        if (hasActivityPermission && stepCounterSensor != null) {
            hwCounterRegistered = sensorManager.registerListener(
                this,
                stepCounterSensor,
                SensorManager.SENSOR_DELAY_FASTEST,
                0
            )
        }

        // 2. TYPE_STEP_DETECTOR подключаем ТОЛЬКО если нет TYPE_STEP_COUNTER
        if (!hwCounterRegistered && hasActivityPermission && stepDetectorSensor != null) {
            detectorRegistered = sensorManager.registerListener(
                this,
                stepDetectorSensor,
                SensorManager.SENSOR_DELAY_FASTEST,
                0
            )
        }

        // 3. Акселерометр — только крайний резерв, если нет ни одного аппаратного датчика шагов
        if (!hwCounterRegistered && !detectorRegistered && accelerometerSensor != null) {
            accelRegistered = sensorManager.registerListener(
                this,
                accelerometerSensor,
                SensorManager.SENSOR_DELAY_GAME,
                0
            )
        }

        if (!hwCounterRegistered && !detectorRegistered && !accelRegistered) {
            _state.value = StepState(
                steps = currentSaved,
                sensorModeLabel = "Датчики шагов недоступны",
                isUsingFallback = false,
                sensorAvailable = false
            )
            AppLogger.e(TAG, "Ни один датчик шагов не доступен")
            return
        }

        isStarted = true
        val label = when {
            hwCounterRegistered -> "Аппаратный шагомер"
            detectorRegistered -> "Детектор шагов"
            else -> "Акселерометр (резерв)"
        }

        _state.value = StepState(
            steps = currentSaved,
            sensorModeLabel = label,
            isUsingFallback = accelRegistered,
            sensorAvailable = true
        )

        AppLogger.i(
            TAG,
            "Шагомер запущен: hwCounter=$hwCounterRegistered, detector=$detectorRegistered, " +
                "accel=$accelRegistered, старт=$currentSaved"
        )
    }

    fun stop() {
        startJob?.cancel()
        startJob = null

        if (isStarted || hwCounterRegistered || detectorRegistered || accelRegistered) {
            runCatching { sensorManager.unregisterListener(this) }
            isStarted = false
            hwCounterRegistered = false
            detectorRegistered = false
            accelRegistered = false
        }

        val shouldSave = synchronized(stateLock) {
            resetShakeWindowLocked()
            resetAccelFilter()
            persistEnabled && hasActiveSession && !completedCleared
        }
        if (shouldSave) {
            saveProgressAsync()
        }
        AppLogger.d(
            TAG,
            "StepCounterManager остановлен (сохранено: ${synchronized(stateLock) { savedSteps }})"
        )
    }

    fun completeSession() {
        completedCleared = true
        synchronized(stateLock) {
            savedSteps = 0
            lastHardwareTotal = -1f
            hasActiveSession = false
            resetShakeWindowLocked()
            resetAccelFilter()
        }
        if (persistEnabled) {
            val store = settingsStore
            if (store != null) {
                persistScope.launch {
                    runCatching { store.clearStepProgress() }
                }
            }
        }
        AppLogger.i(TAG, "Сессия шагомера завершена — прогресс очищен")
    }

    fun reset() {
        synchronized(stateLock) {
            savedSteps = 0
            lastHardwareTotal = -1f
            hasActiveSession = false
            resetShakeWindowLocked()
            resetAccelFilter()
        }
        _state.value = _state.value.copy(steps = 0)
        if (persistEnabled) {
            val store = settingsStore
            if (store != null) {
                persistScope.launch {
                    runCatching { store.clearStepProgress() }
                }
            }
        }
        AppLogger.i(TAG, "Счётчик шагов сброшен пользователем")
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                if (!hwCounterRegistered) return
                val total = event.values.firstOrNull() ?: return
                handleHardwareCounter(total)
            }

            Sensor.TYPE_STEP_DETECTOR -> {
                if (!detectorRegistered) return
                handleSimpleStep("STEP_DETECTOR")
            }

            Sensor.TYPE_ACCELEROMETER -> {
                if (!accelRegistered) return
                if (event.values.size < 3) return
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val magnitude = sqrt(x * x + y * y + z * z)

                gravityMagnitude = GRAVITY_ALPHA * gravityMagnitude + (1f - GRAVITY_ALPHA) * magnitude
                val linearAccel = magnitude - gravityMagnitude
                smoothedLinear = SMOOTH_ALPHA * smoothedLinear + (1f - SMOOTH_ALPHA) * linearAccel

                val now = System.currentTimeMillis()
                if (accelStreak > 0 && now - lastStepTimestampMs > MAX_STEP_CADENCE_MS) {
                    accelStreak = 0
                }

                if (!aboveThreshold && smoothedLinear > STEP_PEAK_THRESHOLD) {
                    val gap = now - lastStepTimestampMs
                    if (lastStepTimestampMs == 0L || gap >= MIN_STEP_INTERVAL_MS) {
                        aboveThreshold = true
                        if (lastStepTimestampMs > 0L && gap <= MAX_STEP_CADENCE_MS) {
                            accelStreak += 1
                        } else {
                            accelStreak = 1
                        }
                        lastStepTimestampMs = now

                        if (accelStreak == RHYTHM_CONFIRM_STEPS) {
                            repeat(RHYTHM_CONFIRM_STEPS) { handleSimpleStep("ACCEL") }
                        } else if (accelStreak > RHYTHM_CONFIRM_STEPS) {
                            handleSimpleStep("ACCEL")
                        }
                    }
                } else if (aboveThreshold && smoothedLinear < STEP_RESET_THRESHOLD) {
                    aboveThreshold = false
                }
            }
        }
    }

    private fun handleHardwareCounter(total: Float) {
        val nowElapsed = SystemClock.elapsedRealtime()
        var displaySteps = 0
        var shouldEmit = false
        var shouldSave = false
        var logLine: String? = null

        synchronized(stateLock) {
            if (!hasActiveSession || lastHardwareTotal < 0f) {
                lastHardwareTotal = total
                hasActiveSession = true
                lastHwEventElapsedMs = nowElapsed
                hwEventHistory.clear()
                displaySteps = savedSteps
                shouldEmit = true
                shouldSave = true
                logLine = "STEP_COUNTER база: total=$total, saved=$savedSteps"
            } else if (total < lastHardwareTotal) {
                // После перезагрузки телефона сохраняем набранный прогресс и обновляем базу
                lastHardwareTotal = total
                lastHwEventElapsedMs = nowElapsed
                hwEventHistory.clear()
                shouldSave = true
                logLine = "STEP_COUNTER сброс после перезагрузки: saved=$savedSteps, newBase=$total"
            } else {
                val delta = (total - lastHardwareTotal).toInt()
                if (delta > 0) {
                    val dt = if (lastHwEventElapsedMs > 0L) {
                        nowElapsed - lastHwEventElapsedMs
                    } else {
                        Long.MAX_VALUE
                    }
                    lastHwEventElapsedMs = nowElapsed

                    // Всегда сдвигаем базу на новое total, чтобы отброшенные взмахи не накопились
                    lastHardwareTotal = total
                    shouldSave = true

                    if (dt > POCKET_BATCH_GAP_MS && delta > MAX_STEPS_IN_RATE_WINDOW) {
                        // Пачка шагов из кармана после паузы — принимаем полностью
                        hwEventHistory.clear()
                        savedSteps += delta
                        displaySteps = savedSteps
                        shouldEmit = true
                        logLine = "STEP_COUNTER (из кармана) +$delta (итого=$displaySteps, total=$total)"
                    } else {
                        // Очищаем окно старше 2 секунд
                        while (hwEventHistory.isNotEmpty() &&
                            nowElapsed - hwEventHistory.first().first > RATE_WINDOW_MS
                        ) {
                            hwEventHistory.removeFirst()
                        }
                        hwEventHistory.addLast(nowElapsed to delta)
                        val windowSteps = hwEventHistory.sumOf { it.second }

                        if (windowSteps > MAX_STEPS_IN_RATE_WINDOW) {
                            logLine = "STEP_COUNTER отброшено (быстрая тряска): +$delta " +
                                "($windowSteps шагов за 2с, лимит=$MAX_STEPS_IN_RATE_WINDOW)"
                        } else {
                            savedSteps += delta
                            displaySteps = savedSteps
                            shouldEmit = true
                            logLine = "STEP_COUNTER +$delta (итого=$displaySteps, total=$total)"
                        }
                    }
                }
            }
        }

        if (logLine != null) {
            AppLogger.d(TAG, logLine!!)
        }
        if (shouldEmit) {
            _state.value = _state.value.copy(steps = displaySteps)
        }
        if (shouldSave) {
            saveProgressAsync()
        }
    }

    private fun handleSimpleStep(source: String) {
        val updated = synchronized(stateLock) {
            hasActiveSession = true
            savedSteps += 1
            savedSteps
        }
        _state.value = _state.value.copy(steps = updated)
        if (updated <= 20 || updated % 10 == 0) {
            AppLogger.d(TAG, "$source: шагов=$updated")
        }
        saveProgressAsync()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Не требуется
    }

    private fun resetShakeWindowLocked() {
        hwEventHistory.clear()
        lastHwEventElapsedMs = 0L
    }

    private fun resetAccelFilter() {
        gravityMagnitude = SensorManager.GRAVITY_EARTH
        smoothedLinear = 0f
        aboveThreshold = false
        lastStepTimestampMs = 0L
        accelStreak = 0
    }

    private fun saveProgressAsync() {
        if (!persistEnabled) return
        val store = settingsStore ?: return
        val stepsSnapshot: Int
        val totalSnapshot: Float
        val activeSnapshot: Boolean
        synchronized(stateLock) {
            if (completedCleared) return
            stepsSnapshot = savedSteps
            totalSnapshot = lastHardwareTotal
            activeSnapshot = hasActiveSession
        }
        persistScope.launch {
            runCatching {
                store.saveStepProgress(
                    savedSteps = stepsSnapshot,
                    lastHardwareTotal = totalSnapshot,
                    isActive = activeSnapshot
                )
            }
        }
    }

    companion object {
        private const val TAG = "StepCounterManager"

        // Фильтр быстрой тряски для аппаратного TYPE_STEP_COUNTER
        private const val RATE_WINDOW_MS = 2_000L
        private const val MAX_STEPS_IN_RATE_WINDOW = 6
        private const val POCKET_BATCH_GAP_MS = 2_500L

        // Резервный акселерометр
        private const val GRAVITY_ALPHA = 0.90f
        private const val SMOOTH_ALPHA = 0.60f
        private const val STEP_PEAK_THRESHOLD = 3.60f
        private const val STEP_RESET_THRESHOLD = 1.00f
        private const val MIN_STEP_INTERVAL_MS = 380L
        private const val MAX_STEP_CADENCE_MS = 1_100L
        private const val RHYTHM_CONFIRM_STEPS = 3
    }
}
