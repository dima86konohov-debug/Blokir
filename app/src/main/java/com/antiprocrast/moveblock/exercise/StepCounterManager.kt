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

    private val stepDetectorSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
    private val stepCounterSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val accelerometerSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _state = MutableStateFlow(StepState())
    val state: StateFlow<StepState> = _state.asStateFlow()

    // Отдельный scope, чтобы запись в DataStore завершалась даже при закрытии экрана
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()

    private var startJob: Job? = null
    private var settingsStore: SettingsDataStore? = null
    private var persistEnabled = false
    private var completedCleared = false

    @Volatile
    private var isStarted = false
    private var activeSensorType: Int = -1

    // Общий прогресс шагов (сохраняется между сворачиваниями и в кармане)
    private var savedSteps = 0
    private var lastHardwareTotal = -1f
    private var hasActiveSession = false

    // Для фоллбэка на акселерометр
    private var gravityMagnitude = SensorManager.GRAVITY_EARTH
    private var aboveThreshold = false
    private var lastStepTimestampMs = 0L

    fun start(persistProgress: Boolean = false) {
        if (isStarted || startJob?.isActive == true) return

        persistEnabled = persistProgress
        completedCleared = false
        if (persistProgress) {
            settingsStore = SettingsDataStore(appContext)
        } else {
            settingsStore = null
        }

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
                }
            } else {
                synchronized(stateLock) {
                    savedSteps = 0
                    lastHardwareTotal = -1f
                    hasActiveSession = false
                }
            }

            withContext(Dispatchers.Main.immediate) {
                registerBestSensor()
            }
        }
    }

    private fun registerBestSensor() {
        val currentSaved = synchronized(stateLock) { savedSteps }
        val hasActivityPermission = PermissionHelper.hasActivityRecognitionPermission(appContext)

        // Если телефон умеет аппаратный TYPE_STEP_COUNTER, для сохранения прогресса в кармане
        // при выключенном экране лучше использовать именно его, когда он есть и активно сохранение.
        if (hasActivityPermission) {
            if (persistEnabled && stepCounterSensor != null) {
                val registered = sensorManager.registerListener(
                    this,
                    stepCounterSensor,
                    SensorManager.SENSOR_DELAY_FASTEST,
                    0
                )
                if (registered) {
                    isStarted = true
                    activeSensorType = Sensor.TYPE_STEP_COUNTER
                    _state.value = StepState(
                        steps = currentSaved,
                        sensorModeLabel = "Аппаратный шагомер",
                        isUsingFallback = false,
                        sensorAvailable = true
                    )
                    AppLogger.i(TAG, "Запущен TYPE_STEP_COUNTER (фон/сохранение активны, старт=$currentSaved)")
                    return
                }
            }

            if (stepDetectorSensor != null) {
                val registered = sensorManager.registerListener(
                    this,
                    stepDetectorSensor,
                    SensorManager.SENSOR_DELAY_FASTEST,
                    0
                )
                if (registered) {
                    isStarted = true
                    activeSensorType = Sensor.TYPE_STEP_DETECTOR
                    _state.value = StepState(
                        steps = currentSaved,
                        sensorModeLabel = "Детектор шагов",
                        isUsingFallback = false,
                        sensorAvailable = true
                    )
                    AppLogger.i(TAG, "Запущен TYPE_STEP_DETECTOR (старт=$currentSaved)")
                    return
                }
            }

            if (stepCounterSensor != null) {
                val registered = sensorManager.registerListener(
                    this,
                    stepCounterSensor,
                    SensorManager.SENSOR_DELAY_FASTEST,
                    0
                )
                if (registered) {
                    isStarted = true
                    activeSensorType = Sensor.TYPE_STEP_COUNTER
                    _state.value = StepState(
                        steps = currentSaved,
                        sensorModeLabel = "Аппаратный шагомер",
                        isUsingFallback = false,
                        sensorAvailable = true
                    )
                    AppLogger.i(TAG, "Запущен TYPE_STEP_COUNTER (старт=$currentSaved)")
                    return
                }
            }
        } else {
            AppLogger.w(TAG, "Нет разрешения ACTIVITY_RECOGNITION — использую акселерометр")
        }

        if (accelerometerSensor != null) {
            val registered = sensorManager.registerListener(
                this,
                accelerometerSensor,
                SensorManager.SENSOR_DELAY_GAME,
                0
            )
            if (registered) {
                isStarted = true
                activeSensorType = Sensor.TYPE_ACCELEROMETER
                _state.value = StepState(
                    steps = currentSaved,
                    sensorModeLabel = "Акселерометр",
                    isUsingFallback = true,
                    sensorAvailable = true
                )
                AppLogger.i(TAG, "Запущен фоллбэк TYPE_ACCELEROMETER (старт=$currentSaved)")
                return
            }
        }

        _state.value = StepState(
            steps = currentSaved,
            sensorModeLabel = "Датчики шагов недоступны",
            isUsingFallback = false,
            sensorAvailable = false
        )
        AppLogger.e(TAG, "Ни один датчик шагов не доступен")
    }

    fun stop() {
        startJob?.cancel()
        startJob = null

        if (isStarted) {
            runCatching { sensorManager.unregisterListener(this) }
            isStarted = false
            activeSensorType = -1
        }

        val shouldSave = synchronized(stateLock) {
            persistEnabled && hasActiveSession && !completedCleared
        }
        if (shouldSave) {
            saveProgressAsync()
        }
        AppLogger.d(TAG, "StepCounterManager остановлен (сохранено шагов: ${_state.value.steps})")
    }

    fun completeSession() {
        completedCleared = true
        synchronized(stateLock) {
            savedSteps = 0
            lastHardwareTotal = -1f
            hasActiveSession = false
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
            aboveThreshold = false
            lastStepTimestampMs = 0L
            gravityMagnitude = SensorManager.GRAVITY_EARTH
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
            Sensor.TYPE_STEP_DETECTOR -> {
                if (activeSensorType != Sensor.TYPE_STEP_DETECTOR) return
                val updated = synchronized(stateLock) {
                    hasActiveSession = true
                    savedSteps += 1
                    savedSteps
                }
                _state.value = _state.value.copy(steps = updated)
                saveProgressAsync()
                if (updated <= 20 || updated % 10 == 0) {
                    AppLogger.d(TAG, "STEP_DETECTOR: шагов $updated")
                }
            }

            Sensor.TYPE_STEP_COUNTER -> {
                if (activeSensorType != Sensor.TYPE_STEP_COUNTER) return
                val total = event.values.firstOrNull() ?: return

                var updatedSteps = 0
                var shouldEmit = false
                var shouldSave = false
                var logLine: String? = null

                synchronized(stateLock) {
                    if (!hasActiveSession || lastHardwareTotal < 0f) {
                        // Новая сессия: запоминаем стартовую отметку аппаратного шагомера
                        lastHardwareTotal = total
                        hasActiveSession = true
                        savedSteps = 0
                        updatedSteps = 0
                        shouldEmit = true
                        shouldSave = true
                        logLine = "STEP_COUNTER новая сессия: base=$total"
                    } else if (total < lastHardwareTotal) {
                        // Телефон перезагружался — сохраняем набранные шаги, обновляем базу
                        lastHardwareTotal = total
                        updatedSteps = savedSteps
                        shouldSave = true
                        logLine = "STEP_COUNTER сброс датчика (перезагрузка): сохраняем $savedSteps, newBase=$total"
                    } else {
                        val delta = (total - lastHardwareTotal).toInt()
                        if (delta > 0) {
                            savedSteps += delta
                            lastHardwareTotal = total
                            updatedSteps = savedSteps
                            shouldEmit = true
                            shouldSave = true
                            logLine = "STEP_COUNTER +$delta (итого=$savedSteps, total=$total)"
                        }
                    }
                }

                if (logLine != null) {
                    AppLogger.d(TAG, logLine!!)
                }
                if (shouldEmit) {
                    _state.value = _state.value.copy(steps = updatedSteps)
                }
                if (shouldSave) {
                    saveProgressAsync()
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                if (activeSensorType != Sensor.TYPE_ACCELEROMETER) return
                if (event.values.size < 3) return
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val magnitude = sqrt(x * x + y * y + z * z)

                gravityMagnitude = GRAVITY_ALPHA * gravityMagnitude + (1f - GRAVITY_ALPHA) * magnitude
                val linearAccel = magnitude - gravityMagnitude
                val now = System.currentTimeMillis()

                if (!aboveThreshold && linearAccel > STEP_PEAK_THRESHOLD) {
                    if (now - lastStepTimestampMs >= MIN_STEP_INTERVAL_MS) {
                        aboveThreshold = true
                        lastStepTimestampMs = now
                        val updated = synchronized(stateLock) {
                            hasActiveSession = true
                            savedSteps += 1
                            savedSteps
                        }
                        _state.value = _state.value.copy(steps = updated)
                        saveProgressAsync()
                        if (updated <= 20 || updated % 10 == 0) {
                            AppLogger.d(TAG, "ACCELEROMETER: шагов $updated")
                        }
                    }
                } else if (aboveThreshold && linearAccel < STEP_RESET_THRESHOLD) {
                    aboveThreshold = false
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Не требуется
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
        private const val GRAVITY_ALPHA = 0.9f
        private const val STEP_PEAK_THRESHOLD = 2.15f
        private const val STEP_RESET_THRESHOLD = 0.65f
        private const val MIN_STEP_INTERVAL_MS = 320L
    }
}
