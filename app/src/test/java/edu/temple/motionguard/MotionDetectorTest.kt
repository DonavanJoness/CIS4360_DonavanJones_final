package edu.temple.motionguard

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionDetectorTest {
    private val detector = MotionDetector()
    private val start = 1_000L
    private val armedAt = start + MotionDetector.COUNTDOWN_MS
    private val gravity = Vector3(0.0, 0.0, 9.81)
    private val zero = Vector3.ZERO

    @Test
    fun stationaryDeviceStaysArmed() {
        calibrate()
        assertTrue(feed(armedAt, 2_500).isEmpty())
        assertEquals(0.0, detector.liveReading(armedAt + 2_500).linearAcceleration!!, 0.001)
    }

    @Test
    fun isolatedBumpDoesNotTriggerEvenAtHighSensitivity() {
        calibrate(Sensitivity.HIGH)
        assertTrue(feed(armedAt, 2_000) { t ->
            if (t == 400L) Vector3(66.0, -15.0, 8.0) to yaw(10.0) else zero to zero
        }.isEmpty())
    }

    @Test
    fun sustainedAccelerationTriggersWithoutRotation() {
        calibrate()
        assertTrigger(DetectionReason.ACCELERATION, 800, feed(armedAt, 1_500) { Vector3(1.9, 0.0, 0.0) to zero })
    }

    @Test
    fun sustainedRotationTriggersWithoutAcceleration() {
        calibrate()
        assertTrigger(DetectionReason.ROTATION, 600, feed(armedAt, 1_500) { zero to yaw(1.45) })
    }

    @Test
    fun pickupCombinesModerateEvidenceFromDifferentPartsOfWindow() {
        calibrate()
        val triggers = feed(armedAt, 1_500) { t ->
            when (t) {
                in 100L until 400L -> Vector3(2.1, 0.0, 0.0) to yaw(0.12)
                in 400L until 700L -> Vector3(0.0, 0.2, 0.0) to yaw(0.95)
                else -> zero to zero
            }
        }
        assertTrigger(DetectionReason.COMBINED, 700, triggers)
    }

    @Test
    fun movementWhileDisarmedCannotTrigger() {
        assertTrue(feed(start, 2_000) { Vector3(5.0, 2.0, 0.0) to yaw(2.0) }.isEmpty())
    }

    @Test
    fun resetClearsAlarmAndAllowsANewSession() {
        calibrate()
        val move: (Long) -> Pair<Vector3, Vector3> = { Vector3(4.0, 0.0, 0.0) to yaw(2.0) }
        assertEquals(1, feed(armedAt, 2_000, movement = move).size)
        detector.reset()
        assertTrue(feed(9_000, 1_500, movement = move).isEmpty())
        calibrate(sessionStart = 11_000)
        assertTrue(feed(armedAt, 1_000, movement = move).isEmpty())
        assertTrue(feed(16_000, 1_000).isEmpty())
        assertEquals(1, feed(17_000, 1_500, movement = move).size)
    }

    @Test
    fun calibrationWaitsForTwoSteadySecondsAfterMovement() {
        detector.beginCalibration(start, Sensitivity.NORMAL)
        assertTrue(feed(start, 5_000) { Vector3(2.0, 1.0, 0.0) to yaw(1.0) }.isEmpty())
        assertEquals(MotionDetector.Calibration.MOVING, detector.calibrationStatus(armedAt))
        feed(armedAt, 2_000)
        assertEquals(MotionDetector.Calibration.READY, detector.calibrationStatus(armedAt + 2_000))
    }

    @Test
    fun quietPeriodClearsSuspicion() {
        calibrate()
        assertTrue(feed(armedAt, 2_000) { t ->
            if (t < 300L || t in 600L until 900L) Vector3(4.0, 0.0, 0.0) to yaw(1.5)
            else zero to zero
        }.isEmpty())
    }

    @Test
    fun missingSamplesCannotCountAsMotionDuration() {
        calibrate()
        val move: (Long) -> Pair<Vector3, Vector3> = { Vector3(6.0, 0.0, 0.0) to yaw(2.0) }
        assertTrue(feed(armedAt, 60, movement = move).isEmpty())
        assertTrue(feed(armedAt + 900, 60, movement = move).isEmpty())
        assertNull(detector.onSample(sample(MotionSensor.ACCELEROMETER, armedAt + 1_300, gravity)))
        assertNull(detector.liveReading(armedAt + 1_300).linearAcceleration)
    }

    @Test
    fun sensitivityChangesThresholds() {
        val move: (Long) -> Pair<Vector3, Vector3> = { Vector3(1.38, 0.0, 0.0) to zero }
        calibrate(Sensitivity.LOW)
        assertTrue(feed(armedAt, 1_500, movement = move).isEmpty())
        calibrate(Sensitivity.NORMAL)
        assertTrigger(DetectionReason.ACCELERATION, 800, feed(armedAt, 1_500, movement = move))
        calibrate(Sensitivity.HIGH)
        assertTrigger(DetectionReason.ACCELERATION, 800, feed(armedAt, 1_500) { Vector3(1.0, 0.0, 0.0) to zero })
        calibrate(Sensitivity.NORMAL)
        assertTrue(feed(armedAt, 1_500) { Vector3(1.0, 0.0, 0.0) to zero }.isEmpty())
    }

    @Test
    fun stationaryInDifferentOrientations() {
        for (orientation in listOf(gravity, Vector3(-9.81, 0.0, 0.0), Vector3(0.0, 9.81, 0.0), Vector3(5.886, 0.0, -7.848))) {
            calibrate(orientation = orientation)
            assertTrue(feed(armedAt, 1_200, orientation).isEmpty())
            assertEquals(0.0, detector.liveReading(armedAt + 1_200).linearAcceleration!!, 0.001)
        }
    }

    @Test
    fun horizontalThreeMetersPerSecondSquaredTriggers() {
        calibrate()
        val events = feed(armedAt, 1_500) { Vector3(3.0, 0.0, 0.0) to zero }
        assertTrigger(DetectionReason.ACCELERATION, 600, events)
        assertEquals(3.0, events.single().reading.linearAcceleration!!, 0.01)
    }

    @Test
    fun sustainedVerticalAccelerationTriggers() {
        calibrate()
        assertTrigger(DetectionReason.ACCELERATION, 600, feed(armedAt, 1_500) { Vector3(0.0, 0.0, -3.1) to zero })
    }

    @Test
    fun multiAxisAccelerationUsesVectorLength() {
        calibrate()
        val events = feed(armedAt, 1_500) { Vector3(1.5, -2.0, 1.0) to zero }
        assertTrigger(DetectionReason.ACCELERATION, 600, events)
        assertEquals(Vector3(1.5, -2.0, 1.0).magnitude, events.single().reading.linearAcceleration!!, 0.01)
    }

    @Test
    fun sixSparseStrongSamplesCannotBecomeSixMotionIntervals() {
        calibrate()
        for (offset in 0L until 600L step 100L) {
            val t = armedAt + offset
            assertNull(detector.onSample(sample(MotionSensor.ACCELEROMETER, t, gravity + Vector3(6.0, 0.0, 0.0))))
            assertNull(detector.onSample(sample(MotionSensor.GYROSCOPE, t + 6, yaw(2.0))))
        }
        assertTrue(feed(armedAt + 600, 1_200).isEmpty())
    }

    @Test
    fun largeEventGapClearsEvidenceBeforeMotionResumes() {
        calibrate()
        val rotation: (Long) -> Pair<Vector3, Vector3> = { zero to yaw(1.8) }
        assertTrue(feed(armedAt, 440, movement = rotation).isEmpty())
        assertTrue(feed(armedAt + 950, 400, movement = rotation).isEmpty())
        val resumed = feed(armedAt + 1_350, 950, movement = rotation)
        assertEquals(1, resumed.size)
        assertTrue(resumed.single().timeMs >= armedAt + 1_550)
    }

    @Test
    fun oneSensorStopsReportingDuringArmedSession() {
        calibrate()
        feed(armedAt, 600)
        val stopped = armedAt + 600
        for (t in stopped until stopped + 1_000 step 20) {
            assertNull(detector.onSample(sample(MotionSensor.ACCELEROMETER, t, gravity)))
        }
        assertEquals(listOf(MotionSensor.GYROSCOPE), detector.missingSensors(stopped + 1_000))
    }

    @Test
    fun bothSensorsStopReporting() {
        calibrate()
        assertTrue(detector.missingSensors(armedAt + 200).isEmpty())
        assertEquals(MotionSensor.entries.toList(), detector.missingSensors(armedAt + 1_010))
        detector.reset()
        assertTrue(detector.missingSensors(armedAt + 5_000).isEmpty())
    }

    @Test
    fun watchdogRejectsContinuallySparseReporting() {
        val stream = SensorSession(1_000)
        stream.start(start)
        for (t in start..start + 1_800 step 100) {
            for (sensor in MotionSensor.entries) {
                assertTrue(stream.accept(sample(sensor, t, zero), t))
            }
            stream.drain(t) {}
            if (t < start + 1_650) assertTrue(stream.missingSensors(t).isEmpty())
        }
        assertEquals(MotionSensor.entries.toList(), stream.missingSensors(start + 1_800))
    }

    @Test
    fun coverageIsCheckedForTheMovingSensorIndependently() {
        calibrate()
        val acceleration = (0L until 800 step 100).map { elapsed ->
            sample(MotionSensor.ACCELEROMETER, armedAt + elapsed, gravity + Vector3(8.0, 0.0, 0.0))
        }
        val gyroscope = (6L until 800 step 20).map { elapsed ->
            sample(MotionSensor.GYROSCOPE, armedAt + elapsed, zero)
        }
        assertTrue((acceleration + gyroscope).sortedBy { it.timeMs }.mapNotNull { detector.onSample(it) }.isEmpty())
    }

    @Test
    fun watchdogToleratesTemporaryDelayThenTracksBothSensorsAgain() {
        val stream = SensorSession(1_000)
        stream.start(start)
        for (offset in 0L..2_000 step 20) {
            val time = start + offset
            if (offset !in 1_100L until 1_320L) {
                assertTrue(stream.accept(sample(MotionSensor.ACCELEROMETER, time, gravity), time))
            }
            assertTrue(stream.accept(sample(MotionSensor.GYROSCOPE, time, zero), time))
            stream.drain(time) {}
            assertTrue(stream.missingSensors(time).isEmpty())
        }
    }

    @Test
    fun gravityEstimateRecoversAfterShortGyroscopeGapAtRest() {
        calibrate()
        feed(armedAt, 400)
        val newGravity = Vector3(0.0, 9.81, 0.0)
        for (elapsed in 400L until 640L step 20) {
            detector.onSample(sample(MotionSensor.ACCELEROMETER, armedAt + elapsed, newGravity))
        }
        assertTrue(feed(armedAt + 640, 1_360, orientation = newGravity).isEmpty())
        assertFalse(detector.gravityTrackingLost(armedAt + 2_000))
        assertEquals(0.0, detector.liveReading(armedAt + 2_000).linearAcceleration!!, 0.01)
    }

    @Test
    fun unevenSensorRatesStillConfirmMotion() {
        calibrate()
        val events = feed(armedAt, 1_600, accelerationStep = 16, gyroStep = 31) {
            Vector3(3.2, 0.0, 0.0) to zero
        }
        assertTrigger(DetectionReason.ACCELERATION, 600, events)
    }

    @Test
    fun supportsTwentyHertzWithoutGivingSingleSpikesBucketCredit() {
        calibrate()
        val spikes = feed(armedAt, 1_500, accelerationStep = 50, gyroStep = 50) { elapsed ->
            if (elapsed % 100 == 0L) Vector3(10.0, 0.0, 0.0) to zero else zero to zero
        }
        assertTrue(spikes.isEmpty())
        calibrate()
        val sustained = feed(armedAt, 1_500, accelerationStep = 50, gyroStep = 50) {
            Vector3(3.0, 0.0, 0.0) to zero
        }
        assertTrigger(DetectionReason.ACCELERATION, 600, sustained)
    }

    @Test
    fun slightlyOutOfOrderEventsAreSortedWithoutLosingSamples() {
        val stream = SensorSession(1_000)
        stream.start(start)
        val first = sample(MotionSensor.ACCELEROMETER, start + 20, gravity)
        val second = sample(MotionSensor.ACCELEROMETER, start + 32, gravity)
        val gyro = sample(MotionSensor.GYROSCOPE, start + 25, zero)
        assertTrue(stream.accept(second, start + 33))
        assertTrue(stream.accept(first, start + 37))
        assertTrue(stream.accept(gyro, start + 39))
        val ordered = mutableListOf<SensorSample>()
        stream.drain(start + 75, ordered::add)
        assertEquals(listOf(first, gyro, second), ordered)
    }

    @Test
    fun rejectsDuplicateStaleAndPreviousSessionEvents() {
        val stream = SensorSession(1_000)
        stream.start(start)
        val first = sample(MotionSensor.ACCELEROMETER, start + 20, gravity)
        assertTrue(stream.accept(first, start + 25))
        assertFalse(stream.accept(first, start + 30))
        stream.drain(start + 85) {}
        assertFalse(stream.accept(first, start + 90))
        assertFalse(stream.accept(sample(MotionSensor.GYROSCOPE, start - 1, zero), start + 2))
        assertFalse(stream.accept(sample(MotionSensor.GYROSCOPE, start + 50, zero), start + 400))
        assertFalse(stream.accept(sample(MotionSensor.GYROSCOPE, start + 450, zero), start + 400))
        assertFalse(stream.accept(sample(MotionSensor.GYROSCOPE, 0, zero), start + 400))
    }

    @Test
    fun gyroUpdatesGravityThroughDeviceTiltWithoutFalseLinearEvidence() {
        calibrate()
        val speed = 0.50
        val frames = mutableListOf<MotionReading>()
        val movement = (0L until 2_400L step 20).flatMap { t ->
            val angle = speed * minOf(t, 1_600) / 1000.0
            listOf(
                sample(MotionSensor.ACCELEROMETER, armedAt + t, Vector3(-9.81 * sin(angle), 0.0, 9.81 * cos(angle))),
                sample(MotionSensor.GYROSCOPE, armedAt + t + 5, Vector3(0.0, if (t < 1_600) speed else 0.0, 0.0))
            )
        }
        for (event in movement) {
            assertNull(detector.onSample(event))
            frames.add(detector.liveReading(event.timeMs))
        }
        val linear = frames.mapNotNull { it.linearAcceleration }
        assertTrue(linear.size > 100)
        assertTrue("Estimated linear acceleration was ${linear.max()}", linear.max() < 0.2)
    }

    @Test
    fun shortRotationPlusTiltDoesNotBecomeCombinedEvidence() {
        calibrate()
        for (t in 0L until 1_300 step 20) {
            val angle = 0.92 * minOf(t, 500) / 1000.0
            val tilted = Vector3(-9.81 * sin(angle), 0.0, 9.81 * cos(angle))
            assertNull(detector.onSample(sample(MotionSensor.ACCELEROMETER, armedAt + t, tilted)))
            val gyro = Vector3(0.0, if (t < 500) 0.92 else 0.0, 0.0)
            assertNull(detector.onSample(sample(MotionSensor.GYROSCOPE, armedAt + t + 6, gyro)))
        }
    }

    @Test
    fun horizontalMotionDuringYawStillContributesIndependentEvidence() {
        calibrate()
        val events = feed(armedAt, 1_000) { Vector3(1.5, 0.0, 0.0) to yaw(0.8) }
        assertTrigger(DetectionReason.COMBINED, 600, events)
    }

    @Test
    fun pickupAndIntermittentWalkingConfirmMotion() {
        calibrate()
        val events = feed(armedAt, 1_700) { t ->
            when (t) {
                in 0L until 200L -> Vector3(2.5, 0.0, 0.8) to yaw(0.7)
                in 200L until 300L -> Vector3(0.4, 0.0, 0.5) to yaw(0.85)
                in 400L until 500L -> Vector3(-1.8, 0.2, 0.7) to yaw(0.25)
                in 600L until 700L -> Vector3(1.7, 0.4, -0.4) to yaw(0.3)
                in 800L until 900L -> Vector3(-1.8, -0.1, 0.6) to yaw(0.25)
                else -> zero to zero
            }
        }
        assertTrigger(DetectionReason.COMBINED, 900, events)
    }

    @Test
    fun repeatedMinorDisturbancesAndRapidAlternationDoNotTrigger() {
        calibrate()
        val movement = feed(armedAt, 2_500) { t ->
            val amplitude = if (t % 200 < 40) 0.55 else 0.0
            val vibration = 2.8 * sin(t * Math.PI / 40.0)
            Vector3(amplitude, vibration, 0.0) to yaw(0.18)
        }
        assertTrue(movement.isEmpty())
    }

    @Test
    fun calibrationTimesOutWithSeparateMovementAndDataReasons() {
        detector.beginCalibration(start, Sensitivity.NORMAL)
        feed(start, 25_000) { zero to yaw(0.7) }
        assertEquals(MotionDetector.Calibration.TIMED_OUT_MOVING, detector.calibrationStatus(start + 25_000))
        assertNull(detector.baseline)
        detector.beginCalibration(start, Sensitivity.NORMAL)
        assertEquals(MotionDetector.Calibration.TIMED_OUT_DATA, detector.calibrationStatus(start + 25_000))
    }

    @Test
    fun cancelingCalibrationClearsItsSamplesAndWatchdog() {
        detector.beginCalibration(start, Sensitivity.NORMAL)
        feed(start, 4_000)
        detector.reset()
        assertEquals(MotionDetector.Calibration.INACTIVE, detector.calibrationStatus(armedAt))
        assertTrue(detector.missingSensors(armedAt).isEmpty())
        detector.beginCalibration(armedAt, Sensitivity.NORMAL)
        assertEquals(MotionDetector.Calibration.COLLECTING, detector.calibrationStatus(armedAt + 1_000))
        assertTrue(feed(armedAt, 1_200) { Vector3(4.0, 0.0, 0.0) to yaw(1.8) }.isEmpty())
    }

    @Test
    fun confirmedMotionLatchesUntilReset() {
        calibrate()
        val motion: (Long) -> Pair<Vector3, Vector3> = { Vector3(3.5, 0.0, 0.0) to zero }
        assertEquals(1, feed(armedAt, 1_000, movement = motion).size)
        assertTrue(feed(armedAt + 1_000, 1_000).isEmpty())
        assertTrue(feed(armedAt + 2_000, 1_500, movement = motion).isEmpty())
    }

    @Test
    fun rejectsInvalidNumbersAndImplausibleReadings() {
        val stream = SensorSession(1_000)
        stream.start(start)
        for (sensor in MotionSensor.entries) {
            for (vector in listOf(Vector3(Double.NaN, 0.0, 0.0), Vector3(0.0, Double.POSITIVE_INFINITY, 0.0),
                Vector3(0.0, 0.0, Double.NEGATIVE_INFINITY), Vector3(500.0, 0.0, 0.0))) {
                assertFalse(stream.accept(sample(sensor, start + 20, vector), start + 20))
            }
        }
        assertEquals(MotionSensor.entries.toList(), stream.missingSensors(start + 1_000))
        detector.beginCalibration(start, Sensitivity.NORMAL)
        feed(start, 5_000, orientation = Vector3(0.0, 0.0, 4.0))
        assertEquals(MotionDetector.Calibration.INSUFFICIENT_DATA, detector.calibrationStatus(armedAt))
        assertNull(detector.baseline)
    }

    private fun calibrate(
        sensitivity: Sensitivity = Sensitivity.NORMAL,
        sessionStart: Long = start,
        orientation: Vector3 = gravity
    ) {
        detector.beginCalibration(sessionStart, sensitivity)
        feed(sessionStart, 5_000, orientation) { t ->
            if (t < MotionDetector.PLACEMENT_MS) Vector3(4.0, 0.0, 0.0) to yaw(2.0) else zero to zero
        }
        assertEquals(MotionDetector.Calibration.READY, detector.calibrationStatus(sessionStart + 5_000))
        assertNotNull(detector.baseline)
    }

    private fun feed(
        from: Long,
        duration: Long,
        orientation: Vector3 = gravity,
        accelerationStep: Long = 20,
        gyroStep: Long = 20,
        movement: (Long) -> Pair<Vector3, Vector3> = { zero to zero }
    ): List<MotionDetector.Detection> {
        val acceleration = (0L until duration step accelerationStep).map { elapsed ->
            sample(MotionSensor.ACCELEROMETER, from + elapsed, orientation + movement(elapsed).first)
        }
        val rotation = (6L until duration step gyroStep).map { elapsed ->
            sample(MotionSensor.GYROSCOPE, from + elapsed, movement(elapsed).second)
        }
        return (acceleration + rotation).sortedBy { it.timeMs }.mapNotNull { detector.onSample(it) }
    }

    private fun assertTrigger(reason: DetectionReason, offset: Long, events: List<MotionDetector.Detection>) {
        assertEquals(1, events.size)
        assertEquals(reason, events.single().reason)
        assertEquals(armedAt + offset, events.single().timeMs)
    }

    private fun yaw(speed: Double) = Vector3(0.0, 0.0, speed)
    private fun sample(sensor: MotionSensor, time: Long, vector: Vector3) = SensorSample(sensor, time, vector)
}
