package edu.temple.motionguard

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper

class SensorController(context: Context, private val onSample: (SensorSample) -> Unit) :
    SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    val missingSensors: String?
        get() = listOfNotNull(
            "accelerometer".takeIf { accelerometer == null },
            "gyroscope".takeIf { gyroscope == null }
        ).takeIf { it.isNotEmpty() }?.joinToString(" and ")

    fun start(): Boolean {
        if (registered) return true
        val acceleration = accelerometer ?: return false
        val rotation = gyroscope ?: return false
        registered = manager.registerListener(this, acceleration, SensorManager.SENSOR_DELAY_GAME, mainHandler) &&
            manager.registerListener(this, rotation, SensorManager.SENSOR_DELAY_GAME, mainHandler)
        if (!registered) manager.unregisterListener(this)
        return registered
    }

    fun stop() {
        if (registered) manager.unregisterListener(this)
        registered = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!registered) return
        val sensor = when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> MotionSensor.ACCELEROMETER
            Sensor.TYPE_GYROSCOPE -> MotionSensor.GYROSCOPE
            else -> return
        }
        onSample(
            SensorSample(
                sensor, event.timestamp / 1_000_000L,
                event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble()
            )
        )
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
