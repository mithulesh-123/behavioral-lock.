package com.block.behaviortlock

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.block.behaviortlock.ui.DiagnosticsBus
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// SensorProbe.kt — lightweight live sensor listener for the Diagnostics screen.
// Registered on resume and unregistered cleanly on pause/exit.
// ---------------------------------------------------------------------------

class SensorProbe(private val sensorManager: SensorManager) : SensorEventListener {

    private var running = false

    private val accel = FloatArray(3)
    private val gyro = FloatArray(3)
    private val matrix = FloatArray(9)
    private val orientation = FloatArray(3)

    fun start() {
        if (running) return
        running = true
        val delay = SensorManager.SENSOR_DELAY_UI
        fun reg(type: Int): Boolean {
            val sensor = sensorManager.getDefaultSensor(type) ?: return false
            return runCatching {
                sensorManager.registerListener(this, sensor, delay, 0)
            }.getOrDefault(false)
        }
        reg(Sensor.TYPE_ACCELEROMETER)
        reg(Sensor.TYPE_GYROSCOPE)
        if (!reg(Sensor.TYPE_GAME_ROTATION_VECTOR)) {
            reg(Sensor.TYPE_ROTATION_VECTOR)
        }
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { sensorManager.unregisterListener(this) }
        DiagnosticsBus.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running) return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, accel, 0, 3)
                val mag = sqrt(
                    (accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2]).toDouble()
                ).toFloat()
                if (mag.isFinite()) {
                    DiagnosticsBus.magAccel = mag
                    DiagnosticsBus.push((mag - 9.81f) / 9.81f)
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                System.arraycopy(event.values, 0, gyro, 0, 3)
                val mag = sqrt(
                    (gyro[0] * gyro[0] + gyro[1] * gyro[1] + gyro[2] * gyro[2]).toDouble()
                ).toFloat()
                if (mag.isFinite()) {
                    DiagnosticsBus.magGyro = mag
                }
            }
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                SensorManager.getOrientation(matrix, orientation)
                val p = Math.toDegrees(orientation[1].toDouble()).toFloat()
                val r = Math.toDegrees(orientation[2].toDouble()).toFloat()
                if (p.isFinite() && r.isFinite()) {
                    DiagnosticsBus.pitch = p
                    DiagnosticsBus.roll = r
                    DiagnosticsBus.tilt = p
                    DiagnosticsBus.push(p / 90f)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
