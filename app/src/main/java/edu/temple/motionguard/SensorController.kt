package edu.temple.motionguard

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

class SensorController(
    context: Context,
    private val onSample: (SensorSample, receivedAt: Long) -> Unit
) {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val accelerometer = findSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = findSensor(Sensor.TYPE_GYROSCOPE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var listener: SensorEventListener? = null

    val missingSensors: String?
        get() = listOfNotNull(
            "accelerometer".takeIf { accelerometer == null },
            "gyroscope".takeIf { gyroscope == null }
        ).takeIf { it.isNotEmpty() }?.joinToString(" and ")

    private fun findSensor(type: Int): Sensor? = try {
        manager?.getDefaultSensor(type)
    } catch (error: RuntimeException) {
        Log.w(TAG, "Could not query sensor type $type", error)
        null
    }

    fun start(): Boolean {
        if (listener != null) return true
        val manager = manager ?: return false
        val acceleration = accelerometer ?: return false
        val rotation = gyroscope ?: return false
        val sessionListener = object : SensorEventListener {
            private val unreliable = mutableSetOf<Int>()

            override fun onSensorChanged(event: SensorEvent) {
                if (listener !== this || event.sensor.type in unreliable || event.values.size < 3) return
                val type = when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> MotionSensor.ACCELEROMETER
                    Sensor.TYPE_GYROSCOPE -> MotionSensor.GYROSCOPE
                    else -> return
                }
                // Android sensor timestamps and elapsedRealtime use the same clock since boot.
                // Using arrival time separately lets the detector reject delayed callbacks.
                onSample(SensorSample(type, event.timestamp / 1_000_000L, Vector3(
                    event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble()
                )), SystemClock.elapsedRealtime())
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                if (listener !== this) return
                if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
                    if (unreliable.add(sensor.type)) Log.w(TAG, "Sensor type ${sensor.type} reported unreliable accuracy")
                } else {
                    unreliable.remove(sensor.type)
                }
            }
        }
        listener = sessionListener
        val registered = try {
            manager.registerListener(sessionListener, acceleration, SensorManager.SENSOR_DELAY_GAME, mainHandler) &&
                manager.registerListener(sessionListener, rotation, SensorManager.SENSOR_DELAY_GAME, mainHandler)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Sensor registration failed", error)
            false
        }
        if (!registered) stop()
        return registered
    }

    fun stop() {
        val active = listener ?: return
        listener = null
        try {
            manager?.unregisterListener(active)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Sensor listener could not be unregistered", error)
        }
    }
}
