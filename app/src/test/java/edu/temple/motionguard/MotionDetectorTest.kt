package edu.temple.motionguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionDetectorTest {
    private val detector = MotionDetector()
    private val armedAt = MotionDetector.COUNTDOWN_MS
    private val gravity = 9.81

    @Test
    fun stationaryDeviceStaysArmed() {
        calibrate()
        assertEquals(0, feed(armedAt, 2_500).size)
    }

    @Test
    fun isolatedBumpDoesNotTriggerEvenAtHighSensitivity() {
        calibrate(Sensitivity.HIGH)
        assertTrue(feed(armedAt, 2_000) { elapsed ->
            if (elapsed == 400L) 9.0 to 3.0 else 0.0 to 0.02
        }.isEmpty())
    }

    @Test
    fun sustainedAccelerationTriggersWithoutRotation() {
        calibrate()
        val triggers = feed(armedAt, 1_500) { 1.9 to 0.02 }
        assertEquals(listOf(900L), triggers)
    }

    @Test
    fun sustainedRotationTriggersWithoutAcceleration() {
        calibrate()
        val triggers = feed(armedAt, 1_500) { 0.0 to 1.45 }
        assertEquals(listOf(600L), triggers)
    }

    @Test
    fun pickupCombinesModerateEvidenceFromDifferentPartsOfWindow() {
        calibrate()
        val triggers = feed(armedAt, 1_500) { elapsed ->
            when {
                elapsed in 100L until 400L -> 2.1 to 0.12
                elapsed in 400L until 700L -> 0.6 to 0.95
                else -> 0.0 to 0.02
            }
        }
        assertEquals(listOf(700L), triggers)
    }

    @Test
    fun movementWhileDisarmedCannotTrigger() {
        assertTrue(feed(0, 2_000) { 5.0 to 2.0 }.isEmpty())
    }

    @Test
    fun resetClearsAlarmAndAllowsANewSession() {
        calibrate()
        assertEquals(1, feed(armedAt, 1_500) { 4.0 to 2.0 }.size)
        detector.reset()
        assertTrue(feed(7_000, 1_500) { 4.0 to 2.0 }.isEmpty())
        calibrate(start = 9_000)
        assertEquals(1, feed(9_000 + armedAt, 1_500) { 4.0 to 2.0 }.size)
    }

    @Test
    fun calibrationWaitsForTwoSteadySecondsAfterMovement() {
        detector.beginCalibration(0, Sensitivity.NORMAL)
        assertTrue(feed(0, 4_900) { 3.0 to 1.0 }.isEmpty())
        assertNull(detector.tryCompleteCalibration(5_000))
        feed(5_000, 2_000)
        assertNotNull(detector.tryCompleteCalibration(7_000))
    }

    @Test
    fun quietPeriodClearsSuspicion() {
        calibrate()
        assertTrue(feed(armedAt, 2_000) { elapsed ->
            if (elapsed < 300L || elapsed in 600L until 900L) 4.0 to 1.5
            else 0.0 to 0.02
        }.isEmpty())
    }

    @Test
    fun missingSamplesCannotCountAsMotionDuration() {
        calibrate()
        assertTrue(feed(armedAt, 60) { 6.0 to 2.0 }.isEmpty())
        assertTrue(feed(armedAt + 900, 60) { 6.0 to 2.0 }.isEmpty())
        assertFalse(detector.onSample(sample(MotionSensor.ACCELEROMETER, armedAt + 1_300, 0.0)).triggered)
    }

    @Test
    fun sensitivityChangesThresholds() {
        calibrate(Sensitivity.LOW)
        assertTrue(feed(armedAt, 1_500) { 1.7 to 0.02 }.isEmpty())
        calibrate(Sensitivity.HIGH, start = 8_000)
        assertEquals(1, feed(8_000 + armedAt, 1_500) { 1.7 to 0.02 }.size)
    }

    private fun calibrate(sensitivity: Sensitivity = Sensitivity.NORMAL, start: Long = 0) {
        detector.beginCalibration(start, sensitivity)
        // Placement motion should never enter the stationary baseline.
        feed(start, armedAt) { elapsed ->
            if (elapsed < MotionDetector.PLACEMENT_MS) 4.0 to 2.0 else 0.0 to 0.02
        }
        assertNotNull(detector.tryCompleteCalibration(start + armedAt))
    }

    private fun feed(
        start: Long,
        duration: Long,
        movement: (Long) -> Pair<Double, Double> = { 0.0 to 0.02 }
    ): List<Long> = buildList {
        for (elapsed in 0L until duration step 20) {
            val (acceleration, rotation) = movement(elapsed)
            val a = detector.onSample(sample(MotionSensor.ACCELEROMETER, start + elapsed, acceleration))
            // The gyroscope arrives independently and sometimes later in the interval.
            val offset = if (elapsed % 40 == 0L) 6L else 12L
            val r = detector.onSample(sample(MotionSensor.GYROSCOPE, start + elapsed + offset, rotation))
            if (a.triggered || r.triggered) add(elapsed)
        }
    }

    private fun sample(sensor: MotionSensor, time: Long, reading: Double): SensorSample =
        if (sensor == MotionSensor.ACCELEROMETER) SensorSample(sensor, time, 0.0, 0.0, gravity + reading)
        else SensorSample(sensor, time, reading, 0.0, 0.0)
}
