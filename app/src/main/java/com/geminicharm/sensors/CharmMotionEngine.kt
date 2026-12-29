package com.geminicharm.sensors

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import com.geminicharm.model.MotionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Tracks accelerometer/gravity tilt, upside-down flips, playful shakes,
 * and USB-C charging status to drive Tamagotchi-style Charm avatar physics.
 */
class CharmMotionEngine(private val context: Context) : SensorEventListener {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _motionState = MutableStateFlow(MotionState())
    val motionState: StateFlow<MotionState> = _motionState.asStateFlow()

    private var smoothX = 0f
    private var smoothY = 9.8f
    private var lastShakeTime = 0L
    private var lastEmitTimeMs = 0L
    private var isStarted = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = if (level >= 0) (level * 100) / scale else 100

            _motionState.update {
                it.copy(isCharging = isCharging, batteryPercent = pct)
            }
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        accelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val sticky = context.registerReceiver(batteryReceiver, filter)
        batteryReceiver.onReceive(context, sticky)
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        sensorManager.unregisterListener(this)
        runCatching { context.unregisterReceiver(batteryReceiver) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val ax = event.values[0]
        val ay = event.values[1]
        val az = event.values[2]

        // Low-pass filter for smooth gravity vector
        smoothX = smoothX * 0.82f + ax * 0.18f
        smoothY = smoothY * 0.82f + ay * 0.18f

        val magnitude = sqrt(ax * ax + ay * ay + az * az)
        val delta = abs(magnitude - SensorManager.GRAVITY_EARTH)
        val now = System.currentTimeMillis()
        val shake = if (delta > 6.5f) {
            lastShakeTime = now
            (delta / 14f).coerceIn(0f, 1f)
        } else if (now - lastShakeTime < 1400L) {
            ((1400L - (now - lastShakeTime)) / 1400f) * 0.7f
        } else {
            0f
        }

        val upsideDown = smoothY < -5.5f

        // Throttle emissions to ~30 Hz and skip negligible jitter when still
        if (now - lastEmitTimeMs < 33L) return
        val prev = _motionState.value
        val changedSignificantly =
            abs(prev.gravityX - smoothX) > 0.12f ||
                abs(prev.gravityY - smoothY) > 0.12f ||
                prev.isUpsideDown != upsideDown ||
                abs(prev.shakeIntensity - shake) > 0.05f
        if (!changedSignificantly) return
        lastEmitTimeMs = now

        _motionState.update {
            it.copy(
                gravityX = smoothX,
                gravityY = smoothY,
                isUpsideDown = upsideDown,
                shakeIntensity = shake
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
