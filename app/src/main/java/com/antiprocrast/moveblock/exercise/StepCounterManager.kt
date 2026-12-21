package com.antiprocrast.moveblock.exercise

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
    private var liveSensorType: Int = -1

    private var savedSteps = 0
    private var livePendingSteps = 0
    private var lastHardwareTotal = -1f
    private var hasActiveSession = false

    // Фильтр акселерометра + фильтр ритма ходьбы (отсекает случайные движения рукой)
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
                        livePendingSteps = 0
                        lastHardwareTotal = restored.lastHardwareTotal
                        hasActiveSession = true
                        AppLogger.i(
                            TAG,
                            "Восстановлен прогресс шагов: $savedSteps (lastTotal=$lastHardwareTotal)"
                        )
                    } else {
                        savedSteps = 0
                        livePendingSteps = 0
                        lastHardwareTotal = -1f
                        hasActiveSession = false
                    }
                }
            } else {
                synchronized(stateLock) {
                    savedSteps = 0
                    livePendingSteps = 0
                    lastHardwareTotal = -1f
                    hasActiveSession = false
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
        liveSensorType = -1
        resetAccelFilter()

        // 1. Аппаратный TYPE_STEP_COUNTER — точный счёт в фоне и в кармане
        if (hasActivityPermission && stepCounterSensor != null) {
            hwCounterRegistered = sensorManager.registerListener(
                this,
                stepCounterSensor,
                SensorManager.SENSOR_DELAY_FASTEST,
                0
            )
        }

        // 2. Приоритет для живого счёта: аппаратный TYPE_STEP_DETECTOR
        if (hasActivityPermission && stepDetectorSensor != null) {
            val ok = sensorManager.registerListener(
                this,
                stepDetectorSensor,
                SensorManager.SENSOR_DELAY_FASTEST,
                0
            )
            if (ok) {
                liveSensorType = Sensor.TYPE_STEP_DETECTOR
            }
        }

        // 3. Запасной живой датчик: акселерометр с жёстким фильтром ритма
        if (liveSensorType == -1 && accelerometerSensor != null) {
            val ok = sensorManager.registerListener(
                this,
                accelerometerSensor,
                SensorManager.SENSOR_DELAY_GAME,
                0
            )
            if (ok) {
                liveSensorType = Sensor.TYPE_ACCELEROMETER
            }
        }

        if (!hwCounterRegistered && liveSensorType == -1) {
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
            hwCounterRegistered && liveSensorType != -1 -> "Шагомер (живой + фон)"
            hwCounterRegistered -> "Аппаратный шагомер"
            liveSensorType == Sensor.TYPE_STEP_DETECTOR -> "Детектор шагов"
            else -> "Акселерометр"
        }
        val usingFallback = !hwCounterRegistered && liveSensorType == Sensor.TYPE_ACCELEROMETER

        _state.value = StepState(
            steps = currentSaved,
            sensorModeLabel = label,
            isUsingFallback = usingFallback,
            sensorAvailable = true
        )

        AppLogger.i(
            TAG,
            "Шагомер запущен: hwCounter=$hwCounterRegistered, " +
                "live=${sensorName(liveSensorType)}, старт=$currentSaved"
        )
    }

    fun stop() {
        startJob?.cancel()
        startJob = null

        if (isStarted || hwCounterRegistered || liveSensorType != -1) {
            runCatching { sensorManager.unregisterListener(this) }
            isStarted = false
            hwCounterRegistered = false
            liveSensorType = -1
        }

        val shouldSave = synchronized(stateLock) {
            livePendingSteps = 0
            resetAccelFilter()
            persistEnabled && hasActiveSession && !completedCleared
        }
        if (shouldSave) {
            saveProgressAsync()
        }
        AppLogger.d(TAG, "StepCounterManager остановлен (сохранено: ${synchronized(stateLock) { savedSteps }})")
    }

    fun completeSession() {
        completedCleared = true
        synchronized(stateLock) {
            savedSteps = 0
            livePendingSteps = 0
            lastHardwareTotal = -1f
            hasActiveSession = false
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
            livePendingSteps = 0
            lastHardwareTotal = -1f
            hasActiveSession = false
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
                if (liveSensorType != Sensor.TYPE_STEP_DETECTOR) return
                handleLiveStep("DETECTOR")
            }

            Sensor.TYPE_ACCELEROMETER -> {
                if (liveSensorType != Sensor.TYPE_ACCELEROMETER) return
                if (event.values.size < 3) return
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val magnitude = sqrt(x * x + y * y + z * z)

                gravityMagnitude = GRAVITY_ALPHA * gravityMagnitude + (1f - GRAVITY_ALPHA) * magnitude
                val linearAccel = magnitude - gravityMagnitude
                smoothedLinear = SMOOTH_ALPHA * smoothedLinear + (1f - SMOOTH_ALPHA) * linearAccel

                val now = System.currentTimeMillis()
                // Если давно не было шагов — сбрасываем серию ритма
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
                            repeat(RHYTHM_CONFIRM_STEPS) { handleLiveStep("ACCEL") }
                        } else if (accelStreak > RHYTHM_CONFIRM_STEPS) {
                            handleLiveStep("ACCEL")
                        }
                    }
                } else if (aboveThreshold && smoothedLinear < STEP_RESET_THRESHOLD) {
                    aboveThreshold = false
                }
            }
        }
    }

    private fun handleHardwareCounter(total: Float) {
        var displaySteps = 0
        var shouldEmit = false
        var shouldSave = false
        var logLine: String? = null

        synchronized(stateLock) {
            if (!hasActiveSession || lastHardwareTotal < 0f) {
                lastHardwareTotal = total
                hasActiveSession = true
                displaySteps = savedSteps + livePendingSteps
                shouldEmit = true
                shouldSave = true
                logLine = "STEP_COUNTER база: total=$total, saved=$savedSteps, live=$livePendingSteps"
            } else if (total < lastHardwareTotal) {
                lastHardwareTotal = total
                shouldSave = true
                logLine = "STEP_COUNTER сброс после перезагрузки: saved=$savedSteps, newBase=$total"
            } else {
                val delta = (total - lastHardwareTotal).toInt()
                if (delta > 0) {
                    savedSteps += delta
                    livePendingSteps = (livePendingSteps - delta).coerceAtLeast(0)
                    lastHardwareTotal = total
                    displaySteps = savedSteps + livePendingSteps
                    shouldEmit = true
                    shouldSave = true
                    logLine = "STEP_COUNTER +$delta (saved=$savedSteps, live=$livePendingSteps, показ=$displaySteps)"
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

    private fun handleLiveStep(source: String) {
        var displaySteps: Int? = null
        var shouldSave = false

        synchronized(stateLock) {
            if (hwCounterRegistered) {
                // Не уходим далеко вперёд без подтверждения аппаратного шагомера
                if (livePendingSteps < MAX_LIVE_AHEAD_STEPS) {
                    livePendingSteps += 1
                    displaySteps = savedSteps + livePendingSteps
                }
            } else {
                hasActiveSession = true
                savedSteps += 1
                displaySteps = savedSteps
                shouldSave = true
            }
        }

        val updated = displaySteps
        if (updated != null) {
            _state.value = _state.value.copy(steps = updated)
            if (updated <= 20 || updated % 10 == 0) {
                AppLogger.d(TAG, "LIVE($source): показ=$updated")
            }
        }
        if (shouldSave) {
            saveProgressAsync()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Не требуется
    }

    private fun resetAccelFilter() {
        gravityMagnitude = SensorManager.GRAVITY_EARTH
        smoothedLinear = 0f
        aboveThreshold = false
        lastStepTimestampMs = 0L
        accelStreak = 0
    }

    private fun sensorName(type: Int): String = when (type) {
        Sensor.TYPE_STEP_DETECTOR -> "STEP_DETECTOR"
        Sensor.TYPE_ACCELEROMETER -> "ACCELEROMETER"
        else -> "NONE"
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
        private const val MAX_LIVE_AHEAD_STEPS = 6
        private const val GRAVITY_ALPHA = 0.90f
        private const val SMOOTH_ALPHA = 0.60f
        private const val STEP_PEAK_THRESHOLD = 2.85f
        private const val STEP_RESET_THRESHOLD = 0.85f
        private const val MIN_STEP_INTERVAL_MS = 380L
        private const val MAX_STEP_CADENCE_MS = 1_150L
        private const val RHYTHM_CONFIRM_STEPS = 2
    }
}
