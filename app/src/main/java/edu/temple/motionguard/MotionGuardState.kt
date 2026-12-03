package edu.temple.motionguard

enum class MotionGuardState { DISARMED, CALIBRATING, ARMED, ALARM_TRIGGERED }

enum class Sensitivity(val label: String, val thresholdScale: Double) {
    LOW("Low", 1.3), NORMAL("Normal", 1.0), HIGH("High", 0.75)
}

data class MotionReading(
    val accelerationDeviation: Double = 0.0,
    val rotationMagnitude: Double = 0.0,
    val intensity: Float = 0f
)

data class MotionGuardUiState(
    val state: MotionGuardState = MotionGuardState.DISARMED,
    val sensitivity: Sensitivity = Sensitivity.NORMAL,
    val reading: MotionReading = MotionReading(),
    val remainingMs: Long = 5_000,
    val calibrationProgress: Float = 0f,
    val calibratingAgain: Boolean = false,
    val monitoringMs: Long = 0,
    val detectedAt: Long? = null,
    val sensorsAvailable: Boolean = true,
    val message: String? = null
)
