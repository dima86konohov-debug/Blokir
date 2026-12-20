package com.antiprocrast.moveblock.exercise

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.antiprocrast.moveblock.logging.AppLogger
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

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val stepCounterSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val accelerometerSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _state = MutableStateFlow(StepState())
    val state: StateFlow<StepState> = _state.asStateFlow()

    private var isStarted = false
    private var activeSensorType: Int = -1

    // Для аппаратного TYPE_STEP_COUNTER
    private var initialHardwareSteps: Float? = null

    // Для фоллбэка на акселерометр
    private var gravityMagnitude = SensorManager.GRAVITY_EARTH
    private var aboveThreshold = false
    private var lastStepTimestampMs = 0L
    private var fallbackSteps = 0

    fun start() {
        if (isStarted) return

        resetCountersOnly()

        if (stepCounterSensor != null) {
            val registered = sensorManager.registerListener(
                this,
                stepCounterSensor,
                SensorManager.SENSOR_DELAY_UI
            )
            if (registered) {
                isStarted = true
                activeSensorType = Sensor.TYPE_STEP_COUNTER
                _state.value = StepState(
                    steps = 0,
                    sensorModeLabel = "Аппаратный шагомер",
                    isUsingFallback = false,
                    sensorAvailable = true
                )
                AppLogger.i(TAG, "Запущен аппаратный датчик TYPE_STEP_COUNTER")
                return
            } else {
                AppLogger.w(TAG, "TYPE_STEP_COUNTER найден, но не зарегистрирован — пробую акселерометр")
            }
        }

        if (accelerometerSensor != null) {
            val registered = sensorManager.registerListener(
                this,
                accelerometerSensor,
                SensorManager.SENSOR_DELAY_GAME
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
        AppLogger.e(TAG, "Ни TYPE_STEP_COUNTER, ни TYPE_ACCELEROMETER не доступны")
    }

    fun stop() {
        if (!isStarted) return
        runCatching { sensorManager.unregisterListener(this) }
        isStarted = false
        activeSensorType = -1
        AppLogger.d(TAG, "StepCounterManager остановлен")
    }

    fun reset() {
        resetCountersOnly()
        _state.value = _state.value.copy(steps = 0)
    }

    private fun resetCountersOnly() {
        initialHardwareSteps = null
        fallbackSteps = 0
        aboveThreshold = false
        lastStepTimestampMs = 0L
        gravityMagnitude = SensorManager.GRAVITY_EARTH
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                if (activeSensorType != Sensor.TYPE_STEP_COUNTER) return
                val total = event.values.firstOrNull() ?: return
                val base = initialHardwareSteps
                if (base == null) {
                    initialHardwareSteps = total
                    _state.value = _state.value.copy(steps = 0)
                    return
                }
                val counted = (total - base).toInt().coerceAtLeast(0)
                if (counted != _state.value.steps) {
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

                // Фильтр низких частот для выделения гравитации
                gravityMagnitude = GRAVITY_ALPHA * gravityMagnitude + (1f - GRAVITY_ALPHA) * magnitude
                val linearAccel = magnitude - gravityMagnitude
                val now = System.currentTimeMillis()

                if (!aboveThreshold && linearAccel > STEP_PEAK_THRESHOLD) {
                    if (now - lastStepTimestampMs >= MIN_STEP_INTERVAL_MS) {
                        aboveThreshold = true
                        lastStepTimestampMs = now
                        fallbackSteps += 1
                        _state.value = _state.value.copy(steps = fallbackSteps)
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
