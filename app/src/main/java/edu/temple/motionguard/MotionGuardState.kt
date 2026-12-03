package edu.temple.motionguard

enum class MotionGuardState { DISARMED, CALIBRATING, ARMED, ALARM_TRIGGERED }

enum class Sensitivity(val label: String, val thresholdScale: Double) {
    LOW("Low", 1.3), NORMAL("Normal", 1.0), HIGH("High", 0.75)
}

enum class DetectionReason(val label: String) {
    ACCELERATION("Sustained acceleration"),
    ROTATION("Sustained rotation"),
    COMBINED("Combined acceleration and rotation")
}

data class MotionReading(
    val linearAcceleration: Double? = null,
    val rotationMagnitude: Double? = null,
    val intensity: Float? = null
)

data class MotionGuardUiState(
    val state: MotionGuardState = MotionGuardState.DISARMED,
    val sensitivity: Sensitivity = Sensitivity.NORMAL,
    val reading: MotionReading = MotionReading(),
    val remainingMs: Long = MotionDetector.COUNTDOWN_MS,
    val calibrationProgress: Float = 0f,
    val calibrationNotice: String? = null,
    val monitoringMs: Long = 0,
    val detectedAt: Long? = null,
    val detectionReason: DetectionReason? = null,
    val sensorsAvailable: Boolean = true,
    val testingAlarm: Boolean = false,
    val audioNotice: String? = null,
    val message: String? = null
)
