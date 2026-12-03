package edu.temple.motionguard

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel

internal const val TAG = "MotionGuard"

class MotionGuardViewModel(application: Application) : AndroidViewModel(application) {
    private val detector = MotionDetector()
    private val sensors = SensorController(application, ::onSample)
    private val alarm = AlarmPlayer(application)
    private val handler = Handler(Looper.getMainLooper())
    private var calibrationEnds = 0L
    private var armedAt = 0L
    private var lastLogAt = 0L
    private var latestReading = MotionReading()

    var ui by mutableStateOf(
        MotionGuardUiState(
            sensorsAvailable = sensors.missingSensors == null,
            message = sensors.missingSensors?.let { "Required sensor unavailable: $it." }
        )
    )
        private set

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            when (ui.state) {
                MotionGuardState.CALIBRATING -> updateCalibration(now)
                MotionGuardState.ARMED -> {
                    ui = ui.copy(monitoringMs = now - armedAt, reading = latestReading)
                }
                else -> return
            }
            handler.postDelayed(this, 100)
        }
    }

    fun selectSensitivity(sensitivity: Sensitivity) {
        if (ui.state == MotionGuardState.DISARMED) ui = ui.copy(sensitivity = sensitivity)
    }

    fun arm() {
        if (ui.state != MotionGuardState.DISARMED || !ui.sensorsAvailable) return
        if (!sensors.start()) {
            ui = ui.copy(message = "Could not start both motion sensors. Try arming again.")
            Log.w(TAG, "Sensor registration failed")
            return
        }
        val now = SystemClock.elapsedRealtime()
        detector.beginCalibration(now, ui.sensitivity)
        calibrationEnds = now + MotionDetector.COUNTDOWN_MS
        transition(ui.copy(state = MotionGuardState.CALIBRATING, message = null))
        handler.post(tick)
    }

    private fun updateCalibration(now: Long) {
        val remaining = (calibrationEnds - now).coerceAtLeast(0)
        if (remaining > 0) {
            ui = ui.copy(
                remainingMs = remaining,
                calibrationProgress = 1f - remaining.toFloat() / MotionDetector.COUNTDOWN_MS
            )
            return
        }
        val baseline = detector.tryCompleteCalibration(now)
        if (baseline == null) {
            if (!ui.calibratingAgain) Log.i(TAG, "Calibration extended: waiting for two steady seconds")
            ui = ui.copy(remainingMs = 0, calibrationProgress = 1f, calibratingAgain = true)
            return
        }
        armedAt = now
        lastLogAt = now
        Log.i(TAG, "Calibration complete: acceleration=${baseline.acceleration}, rotation=${baseline.rotation}")
        transition(ui.copy(state = MotionGuardState.ARMED, remainingMs = 0))
    }

    private fun onSample(sample: SensorSample) {
        val result = detector.onSample(sample)
        if (ui.state != MotionGuardState.ARMED) return
        latestReading = result.reading
        if (sample.timeMs - lastLogAt >= 1_000L) {
            lastLogAt = sample.timeMs
            Log.d(TAG, "Motion: acceleration deviation=${latestReading.accelerationDeviation}, " +
                "rotation=${latestReading.rotationMagnitude}, intensity=${latestReading.intensity}")
        }
        if (!result.triggered) return
        Log.i(TAG, "Sustained motion confirmed at sensor time ${sample.timeMs} ms")
        handler.removeCallbacks(tick)
        sensors.stop()
        transition(ui.copy(
            state = MotionGuardState.ALARM_TRIGGERED,
            reading = latestReading,
            monitoringMs = sample.timeMs - armedAt,
            detectedAt = System.currentTimeMillis()
        ))
        alarm.start {
            ui = ui.copy(message = "Alarm audio is unavailable.")
        }
    }

    fun disarm(message: String? = null) {
        stopSession()
        transition(MotionGuardUiState(
            sensitivity = ui.sensitivity,
            sensorsAvailable = ui.sensorsAvailable,
            message = message
        ))
    }

    fun onBackgrounded() {
        if (ui.state != MotionGuardState.DISARMED) {
            disarm("MotionGuard disarmed when the app left the foreground. Keep it open while monitoring.")
        }
    }

    private fun transition(next: MotionGuardUiState) {
        Log.i(TAG, "${ui.state} → ${next.state}")
        ui = next
    }

    private fun stopSession() {
        handler.removeCallbacks(tick)
        sensors.stop()
        alarm.stop()
        detector.reset()
        latestReading = MotionReading()
    }

    override fun onCleared() {
        stopSession()
        super.onCleared()
    }
}
