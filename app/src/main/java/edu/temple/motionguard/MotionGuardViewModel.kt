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
    private companion object {
        const val UPDATE_MS = 100L
        const val ALARM_TEST_MS = 2_000L
        const val AUDIO_ERROR = "Alarm sound could not play. The visual warning is still available."
    }

    private val detector = MotionDetector()
    private val sensors = SensorController(application, ::onSample)
    private val alarm = AlarmPlayer(application)
    private val handler = Handler(Looper.getMainLooper())
    private var calibrationEnds = 0L
    private var armedAt = 0L
    private var lastLogAt = 0L

    var ui by mutableStateOf(
        MotionGuardUiState(
            sensorsAvailable = sensors.missingSensors == null,
            message = sensors.missingSensors?.let { "Required sensor unavailable: $it." },
            audioNotice = alarm.volumeNotice()
        )
    )
        private set

    private val stopAlarmTest = Runnable {
        if (ui.testingAlarm) {
            alarm.stop()
            ui = ui.copy(testingAlarm = false)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (ui.state == MotionGuardState.CALIBRATING || ui.state == MotionGuardState.ARMED) {
                val missing = detector.missingSensors(now)
                if (missing.isNotEmpty()) {
                    val names = missing.joinToString(" and ") { it.label }
                    val phase = if (ui.state == MotionGuardState.CALIBRATING) "calibration" else "monitoring"
                    Log.w(TAG, detector.healthSummary(now))
                    disarm("MotionGuard disarmed. Sensor data became unreliable during $phase ($names). Try arming again.")
                    return
                }
            }
            when (ui.state) {
                MotionGuardState.CALIBRATING -> updateCalibration(now)
                MotionGuardState.ARMED -> {
                    if (detector.gravityTrackingLost(now)) {
                        disarm("MotionGuard disarmed after losing track of the phone’s orientation. Set the backpack down and rearm.")
                        return
                    }
                    val reading = detector.liveReading(now)
                    ui = ui.copy(monitoringMs = (now - armedAt).coerceAtLeast(0), reading = reading)
                    if (now - lastLogAt >= 1_000L) {
                        lastLogAt = now
                        Log.d(TAG, "Linear acceleration=${reading.linearAcceleration}, rotation=${reading.rotationMagnitude}")
                    }
                }
                else -> return
            }
            if (ui.state == MotionGuardState.CALIBRATING || ui.state == MotionGuardState.ARMED) {
                handler.postDelayed(this, UPDATE_MS)
            }
        }
    }

    fun selectSensitivity(sensitivity: Sensitivity) {
        if (ui.state == MotionGuardState.DISARMED) ui = ui.copy(sensitivity = sensitivity)
    }

    fun testAlarm() {
        if (ui.state != MotionGuardState.DISARMED || ui.testingAlarm) return
        ui = ui.copy(testingAlarm = true, audioNotice = alarm.volumeNotice())
        alarm.start {
            handler.removeCallbacks(stopAlarmTest)
            ui = ui.copy(testingAlarm = false, audioNotice = AUDIO_ERROR)
        }
        if (ui.testingAlarm) handler.postDelayed(stopAlarmTest, ALARM_TEST_MS)
    }

    fun arm() {
        if (ui.state != MotionGuardState.DISARMED || !ui.sensorsAvailable) return
        handler.removeCallbacks(stopAlarmTest)
        alarm.stop()
        val now = SystemClock.elapsedRealtime()
        detector.beginCalibration(now, ui.sensitivity)
        if (!sensors.start()) {
            detector.reset()
            ui = ui.copy(testingAlarm = false, message = "Could not start both motion sensors. Try arming again.")
            Log.w(TAG, "Sensor registration failed")
            return
        }
        calibrationEnds = now + MotionDetector.COUNTDOWN_MS
        transition(ui.copy(
            state = MotionGuardState.CALIBRATING, message = null,
            testingAlarm = false, audioNotice = alarm.volumeNotice()
        ))
        handler.post(tick)
    }

    private fun updateCalibration(now: Long) {
        val remaining = (calibrationEnds - now).coerceAtLeast(0)
        when (detector.calibrationStatus(now)) {
            MotionDetector.Calibration.INACTIVE -> return
            MotionDetector.Calibration.COLLECTING -> ui = ui.copy(
                remainingMs = remaining,
                calibrationProgress = 1f - remaining.toFloat() / MotionDetector.COUNTDOWN_MS
            )
            MotionDetector.Calibration.MOVING ->
                showCalibrationNotice("Movement detected. Keep the backpack still.")
            MotionDetector.Calibration.INSUFFICIENT_DATA ->
                showCalibrationNotice("Waiting for continuous readings from both sensors.")
            MotionDetector.Calibration.TIMED_OUT_MOVING ->
                disarm("Calibration timed out. Set the backpack down, keep it still, and try again.")
            MotionDetector.Calibration.TIMED_OUT_DATA ->
                disarm("Calibration timed out without enough reliable sensor data. Try arming again.")
            MotionDetector.Calibration.READY -> {
                armedAt = now
                lastLogAt = now
                Log.i(TAG, "Calibration complete: ${detector.baseline}")
                transition(ui.copy(state = MotionGuardState.ARMED, remainingMs = 0, calibrationNotice = null))
            }
        }
    }

    private fun showCalibrationNotice(notice: String) {
        if (ui.calibrationNotice != notice) Log.i(TAG, notice)
        ui = ui.copy(remainingMs = 0, calibrationProgress = 1f, calibrationNotice = notice)
    }

    private fun onSample(sample: SensorSample, receivedAt: Long) {
        val detection = detector.onSample(sample, receivedAt) ?: return
        if (ui.state != MotionGuardState.ARMED) return
        Log.i(TAG, "Confirmed ${detection.reason}: ${detection.reading}")
        handler.removeCallbacks(tick)
        sensors.stop()
        transition(ui.copy(
            state = MotionGuardState.ALARM_TRIGGERED,
            reading = detection.reading,
            monitoringMs = (detection.timeMs - armedAt).coerceAtLeast(0),
            detectedAt = System.currentTimeMillis() - (receivedAt - detection.timeMs).coerceAtLeast(0),
            detectionReason = detection.reason,
            audioNotice = alarm.volumeNotice()
        ))
        alarm.start { ui = ui.copy(audioNotice = AUDIO_ERROR) }
    }

    fun disarm(message: String? = null) {
        stopSession()
        if (message != null) Log.w(TAG, message)
        transition(MotionGuardUiState(
            sensitivity = ui.sensitivity,
            sensorsAvailable = ui.sensorsAvailable,
            message = message,
            audioNotice = alarm.volumeNotice()
        ))
    }

    fun onForegrounded() {
        if (ui.state == MotionGuardState.DISARMED && ui.audioNotice != AUDIO_ERROR) {
            ui = ui.copy(audioNotice = alarm.volumeNotice())
        }
    }

    fun onBackgrounded() {
        if (ui.state != MotionGuardState.DISARMED) {
            disarm("MotionGuard disarmed when the app left the foreground. Keep it open while monitoring.")
        } else if (ui.testingAlarm) {
            handler.removeCallbacks(stopAlarmTest)
            stopAlarmTest.run()
        }
    }

    private fun transition(next: MotionGuardUiState) {
        Log.i(TAG, "${ui.state} → ${next.state}")
        ui = next
    }

    private fun stopSession() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(stopAlarmTest)
        sensors.stop()
        alarm.stop()
        detector.reset()
    }

    override fun onCleared() {
        stopSession()
        super.onCleared()
    }
}
