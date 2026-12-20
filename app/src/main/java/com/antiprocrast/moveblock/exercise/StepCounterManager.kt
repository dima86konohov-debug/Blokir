package com.antiprocrast.moveblock.exercise

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.antiprocrast.moveblock.logging.AppLogger
import com.antiprocrast.moveblock.permissions.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private var isStarted = false
    private var activeSensorType: Int = -1
    private var registeredAtElapsedNanos: Long = 0L

    // Для TYPE_STEP_DETECTOR
    private var detectorSteps = 0

    // Для TYPE_STEP_COUNTER
    private var initialHardwareSteps: Float? = null

    // Для фоллбэка на акселерометр
    private var gravityMagnitude = SensorManager.GRAVITY_EARTH
    private var aboveThreshold = false
    private var lastStepTimestampMs = 0L
    private var fallbackSteps = 0

    fun start() {
        if (isStarted) return

        resetCountersOnly()
        registeredAtElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val hasActivityPermission = PermissionHelper.hasActivityRecognitionPermission(appContext)

        if (!hasActivityPermission) {
            AppLogger.w(
                TAG,
                "Нет разрешения ACTIVITY_RECOGNITION — сразу использую акселерометр"
            )
        } else {
            // 1. Приоритет: TYPE_STEP_DETECTOR — считает строго каждый НОВЫЙ шаг без старых пачек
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
                        steps = 0,
                        sensorModeLabel = "Детектор шагов (TYPE_STEP_DETECTOR)",
                        isUsingFallback = false,
                        sensorAvailable = true
                    )
                    AppLogger.i(TAG, "Запущен TYPE_STEP_DETECTOR (maxReportLatencyUs=0)")
                    return
                } else {
                    AppLogger.w(TAG, "Не удалось зарегистрировать TYPE_STEP_DETECTOR")
                }
            }

            // 2. Резерв: TYPE_STEP_COUNTER с отсечением устаревших событий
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
                        steps = 0,
                        sensorModeLabel = "Аппаратный шагомер (TYPE_STEP_COUNTER)",
                        isUsingFallback = false,
                        sensorAvailable = true
                    )
                    AppLogger.i(TAG, "Запущен TYPE_STEP_COUNTER (maxReportLatencyUs=0)")
                    return
                } else {
                    AppLogger.w(TAG, "Не удалось зарегистрировать TYPE_STEP_COUNTER")
                }
            }
        }

        // 3. Фоллбэк: Акселерометр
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
                    steps = 0,
                    sensorModeLabel = "Акселерометр (фоллбэк)",
                    isUsingFallback = true,
                    sensorAvailable = true
                )
                AppLogger.i(TAG, "Запущен фоллбэк-датчик TYPE_ACCELEROMETER")
                return
            }
        }

        _state.value = StepState(
            steps = 0,
            sensorModeLabel = "Датчики шагов недоступны на устройстве",
            isUsingFallback = false,
            sensorAvailable = false
        )
        AppLogger.e(TAG, "Ни один датчик шагов не доступен")
    }

    fun stop() {
        if (!isStarted) return
        runCatching { sensorManager.unregisterListener(this) }
        isStarted = false
        activeSensorType = -1
        AppLogger.d(TAG, "StepCounterManager остановлен (итого шагов: ${_state.value.steps})")
    }

    fun reset() {
        resetCountersOnly()
        registeredAtElapsedNanos = SystemClock.elapsedRealtimeNanos()
        _state.value = _state.value.copy(steps = 0)
        AppLogger.i(TAG, "Счётчик шагов сброшен пользователем")
    }

    private fun resetCountersOnly() {
        detectorSteps = 0
        initialHardwareSteps = null
        fallbackSteps = 0
        aboveThreshold = false
        lastStepTimestampMs = 0L
        gravityMagnitude = SensorManager.GRAVITY_EARTH
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_STEP_DETECTOR -> {
                if (activeSensorType != Sensor.TYPE_STEP_DETECTOR) return
                // Отсекаем любые события из буфера, созданные до нажатия start()
                if (event.timestamp < registeredAtElapsedNanos) {
                    AppLogger.d(TAG, "Пропущено устаревшее событие TYPE_STEP_DETECTOR")
                    return
                }
                detectorSteps += 1
                _state.value = _state.value.copy(steps = detectorSteps)
                if (detectorSteps <= 20 || detectorSteps % 10 == 0) {
                    AppLogger.d(TAG, "STEP_DETECTOR: шаг #$detectorSteps")
                }
            }

            Sensor.TYPE_STEP_COUNTER -> {
                if (activeSensorType != Sensor.TYPE_STEP_COUNTER) return
                if (event.timestamp < registeredAtElapsedNanos) {
                    AppLogger.d(TAG, "Пропущено устаревшее событие TYPE_STEP_COUNTER")
                    return
                }
                val total = event.values.firstOrNull() ?: return
                val base = initialHardwareSteps
                if (base == null) {
                    initialHardwareSteps = total
                    _state.value = _state.value.copy(steps = 0)
                    AppLogger.i(TAG, "STEP_COUNTER база установлена: total=$total")
                    return
                }
                val counted = (total - base).toInt().coerceAtLeast(0)
                if (counted != _state.value.steps) {
                    AppLogger.d(
                        TAG,
                        "STEP_COUNTER обновление: total=$total, base=$base, шагов=$counted"
                    )
                    _state.value = _state.value.copy(steps = counted)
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
                        fallbackSteps += 1
                        _state.value = _state.value.copy(steps = fallbackSteps)
                        if (fallbackSteps <= 20 || fallbackSteps % 10 == 0) {
                            AppLogger.d(TAG, "ACCELEROMETER: шаг #$fallbackSteps")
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

    companion object {
        private const val TAG = "StepCounterManager"
        private const val GRAVITY_ALPHA = 0.9f
        private const val STEP_PEAK_THRESHOLD = 2.15f
        private const val STEP_RESET_THRESHOLD = 0.65f
        private const val MIN_STEP_INTERVAL_MS = 320L
    }
}
