package edu.temple.motionguard

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

data class DetectionConfig(
    val moderateAcceleration: Double = 1.2,
    val strongAcceleration: Double = 2.6,
    val moderateRotation: Double = 0.55,
    val strongRotation: Double = 1.15,
    val strongOrCombinedMs: Long = 600,
    val moderateOnlyMs: Long = 800,
    val sensorTimeoutMs: Long = 1_000,
    val calibrationTimeoutMs: Long = 25_000
)

class MotionDetector(private val config: DetectionConfig = DetectionConfig()) {
    data class Baseline(val gravity: Vector3, val gyroBias: Vector3)
    data class Detection(val reading: MotionReading, val reason: DetectionReason, val timeMs: Long)

    enum class Calibration { INACTIVE, COLLECTING, MOVING, INSUFFICIENT_DATA, READY, TIMED_OUT_MOVING, TIMED_OUT_DATA }

    companion object {
        const val PLACEMENT_MS = 3_000L
        const val BASELINE_MS = 2_000L
        const val COUNTDOWN_MS = PLACEMENT_MS + BASELINE_MS
        private const val WINDOW_MS = 1_200L
        private const val BUCKET_MS = 100L
        private const val QUIET_BUCKETS = 3
        private const val MIN_COMBINED_BUCKETS_PER_SENSOR = 3
        private const val MIN_BUCKET_SAMPLES = 2
        private const val MIN_BUCKET_SPAN_MS = 40L
        private const val MAX_BUCKET_EDGE_MS = 55L
        private const val MAX_BUCKET_SAMPLE_GAP_MS = 55L
        private const val CALIBRATION_EDGE_MS = 100L
        private const val CALIBRATION_SAMPLE_GAP_MS = 60L
        private const val MIN_CALIBRATION_SAMPLES = 32
        private const val STATIONARY_ACCELERATION_SPREAD = 0.65
        private const val STATIONARY_ROTATION_LIMIT = 0.25
        private const val MAX_GYRO_AGE_MS = 80L
        private const val GRAVITY_CORRECTION_TIME_MS = 1_500.0
        private const val MAX_GRAVITY_CORRECTION_RESIDUAL = 0.55
        private const val QUIET_ROTATION = 0.15
        private const val ROTATION_GUARD = 0.35
        private const val ROTATION_GRAVITY_MARGIN = 0.25
        private const val REALIGN_GRAVITY_MARGIN = 0.15
        private const val REALIGN_MS = 300L
        private const val READING_TIMEOUT_MS = 250L
    }

    private data class TimedVector(val timeMs: Long, val vector: Vector3)
    private class Bucket(val start: Long) {
        val rawAcceleration = mutableListOf<TimedVector>()
        val linear = mutableListOf<TimedVector>()
        val accelerationEvidence = mutableListOf<TimedVector>()
        val rotation = mutableListOf<TimedVector>()
    }

    private data class Evidence(
        val start: Long,
        val acceleration: Double?,
        val rotation: Double?,
        val bothReporting: Boolean
    )

    private val stream = SensorSession(config.sensorTimeoutMs)
    private val calibrationSamples = ArrayDeque<SensorSample>()
    private val history = ArrayDeque<Evidence>()
    private var sessionStart: Long? = null
    var baseline: Baseline? = null
        private set
    private var sensitivity = Sensitivity.NORMAL
    private var armedAt = 0L
    private var bucket: Bucket? = null
    private var reading = MotionReading()
    private var readingAt = 0L
    private var latched = false
    private var gravity = Vector3.ZERO
    private var gravityTime = 0L
    private var gravityLostAt: Long? = null
    private var lastAngularVelocity = Vector3.ZERO
    private var lastGyroTime = 0L
    private var alignmentStart: TimedVector? = null
    private var lastAccelerationTime = 0L

    fun beginCalibration(now: Long, sensitivity: Sensitivity) {
        reset()
        sessionStart = now
        this.sensitivity = sensitivity
        stream.start(now)
    }

    fun calibrationStatus(now: Long): Calibration {
        val start = sessionStart ?: return Calibration.INACTIVE
        if (baseline != null) return Calibration.READY
        if (now - start < COUNTDOWN_MS) return Calibration.COLLECTING
        stream.drain(now, ::collectBaseline)
        val cutoff = now - BASELINE_MS
        calibrationSamples.removeAll { it.timeMs < cutoff }
        val acceleration = calibrationSamples.filter { it.sensor == MotionSensor.ACCELEROMETER }
        val rotation = calibrationSamples.filter { it.sensor == MotionSensor.GYROSCOPE }
        val timedOut = now - start >= config.calibrationTimeoutMs
        if (!coversCalibration(acceleration, cutoff, now) || !coversCalibration(rotation, cutoff, now)) {
            return if (timedOut) Calibration.TIMED_OUT_DATA else Calibration.INSUFFICIENT_DATA
        }
        val meanGravity = meanVector(acceleration.map { it.vector })
        val meanGyro = meanVector(rotation.map { it.vector })
        if (meanGravity.magnitude !in 8.0..11.5) {
            return if (timedOut) Calibration.TIMED_OUT_DATA else Calibration.INSUFFICIENT_DATA
        }
        if (acceleration.any { (it.vector - meanGravity).magnitude > STATIONARY_ACCELERATION_SPREAD } ||
            rotation.any { it.vector.magnitude > STATIONARY_ROTATION_LIMIT }
        ) {
            return if (timedOut) Calibration.TIMED_OUT_MOVING else Calibration.MOVING
        }
        if (timedOut) return Calibration.TIMED_OUT_MOVING

        baseline = Baseline(meanGravity, meanGyro)
        gravity = meanGravity
        armedAt = now
        gravityTime = now
        lastGyroTime = now
        lastAccelerationTime = now
        calibrationSamples.clear()
        return Calibration.READY
    }

    private fun collectBaseline(sample: SensorSample) {
        val start = sessionStart ?: return
        if (sample.timeMs < start + PLACEMENT_MS) return
        calibrationSamples.addLast(sample)
        while (calibrationSamples.first().timeMs < sample.timeMs - BASELINE_MS) {
            calibrationSamples.removeFirst()
        }
    }

    private fun coversCalibration(samples: List<SensorSample>, start: Long, end: Long): Boolean =
        samples.size >= MIN_CALIBRATION_SAMPLES &&
            samples.first().timeMs - start <= CALIBRATION_EDGE_MS &&
            end - samples.last().timeMs <= CALIBRATION_EDGE_MS &&
            samples.zipWithNext().all { (a, b) -> b.timeMs - a.timeMs <= CALIBRATION_SAMPLE_GAP_MS }

    fun missingSensors(now: Long): List<MotionSensor> = stream.missingSensors(now)

    fun healthSummary(now: Long): String = stream.healthSummary(now)

    fun gravityTrackingLost(now: Long): Boolean =
        gravityLostAt?.let { now - it >= config.sensorTimeoutMs } == true

    fun liveReading(now: Long): MotionReading =
        if (now - readingAt <= READING_TIMEOUT_MS) reading else MotionReading()

    fun onSample(sample: SensorSample, receivedAt: Long = sample.timeMs): Detection? {
        if (latched || !stream.accept(sample, receivedAt)) return null
        val reference = baseline
        if (reference == null) {
            stream.drain(receivedAt, ::collectBaseline)
            return null
        }

        var detection: Detection? = null
        stream.drain(receivedAt) { ordered ->
            if (!latched && ordered.timeMs >= armedAt) {
                val result = scoreSample(ordered, reference)
                if (result != null && receivedAt - result.timeMs <= READING_TIMEOUT_MS &&
                    missingSensors(receivedAt).isEmpty()
                ) {
                    latched = true
                    detection = result
                }
            }
        }
        return detection
    }

    private fun scoreSample(sample: SensorSample, reference: Baseline): Detection? {
        val start = armedAt + (sample.timeMs - armedAt) / BUCKET_MS * BUCKET_MS
        val previous = bucket
        var detection: Detection? = null
        if (previous == null || start > previous.start) {
            if (previous != null && start - previous.start == BUCKET_MS) {
                detection = finishBucket(previous)
            } else {
                // No readings in one or more intervals. Never award evidence across the gap.
                history.clear()
                reading = MotionReading()
            }
            bucket = Bucket(start)
        }
        val current = checkNotNull(bucket)
        advanceGravity(sample.timeMs)
        when (sample.sensor) {
            MotionSensor.GYROSCOPE -> {
                lastAngularVelocity = sample.vector - reference.gyroBias
                lastGyroTime = sample.timeMs
                current.rotation.add(TimedVector(sample.timeMs, sample.vector))
            }
            MotionSensor.ACCELEROMETER -> {
                current.rawAcceleration.add(TimedVector(sample.timeMs, sample.vector))
                val linear = linearAcceleration(sample, reference) ?: return detection
                current.linear.add(TimedVector(sample.timeMs, linear))
                // During rotation, a nearly unchanged raw magnitude is ambiguous. Suppress
                // independent acceleration credit where gyro integration error can mimic motion.
                val tiltRate = lastAngularVelocity.cross(gravity).magnitude / reference.gravity.magnitude
                val ambiguousTilt = tiltRate >= ROTATION_GUARD &&
                    abs(sample.vector.magnitude - reference.gravity.magnitude) < ROTATION_GRAVITY_MARGIN
                val independentLinear = if (ambiguousTilt) Vector3.ZERO else linear
                current.accelerationEvidence.add(TimedVector(sample.timeMs, independentLinear))
            }
        }
        return detection
    }

    private fun advanceGravity(now: Long) {
        val dt = now - gravityTime
        gravityTime = now
        if (now - lastGyroTime > MAX_GYRO_AGE_MS) {
            if (gravityLostAt == null) gravityLostAt = now
            alignmentStart = null
            return
        }
        if (gravityLostAt != null || dt <= 0) return
        val speed = lastAngularVelocity.magnitude
        if (speed < 1e-6) return

        // When the phone rotates, its measured gravity vector rotates the opposite way.
        // Rotate about the last bias-corrected gyro axis by angular speed × elapsed time.
        val axis = lastAngularVelocity * (1.0 / speed)
        val angle = -speed * dt / 1000.0
        gravity = gravity * cos(angle) + axis.cross(gravity) * sin(angle) +
            axis * (axis.dot(gravity) * (1.0 - cos(angle)))
    }

    private fun linearAcceleration(sample: SensorSample, reference: Baseline): Vector3? {
        val dt = sample.timeMs - lastAccelerationTime
        lastAccelerationTime = sample.timeMs
        val quiet = lastAngularVelocity.magnitude < QUIET_ROTATION &&
            sample.timeMs - lastGyroTime <= MAX_GYRO_AGE_MS
        val gravityMagnitude = reference.gravity.magnitude
        if (gravityLostAt != null) {
            // After a gyro gap, wait for a steady, gravity-like vector before realigning.
            if (!quiet || abs(sample.vector.magnitude - gravityMagnitude) > REALIGN_GRAVITY_MARGIN) {
                alignmentStart = null
                return null
            }
            val candidate = alignmentStart
            if (candidate == null || (sample.vector - candidate.vector).magnitude > ROTATION_GRAVITY_MARGIN ||
                dt > MAX_BUCKET_SAMPLE_GAP_MS
            ) {
                alignmentStart = TimedVector(sample.timeMs, sample.vector)
                return null
            }
            if (sample.timeMs - candidate.timeMs < REALIGN_MS) return null
            gravity = sample.vector * (gravityMagnitude / sample.vector.magnitude)
            gravityLostAt = null
            alignmentStart = null
        }
        val linear = sample.vector - gravity
        if (quiet && linear.magnitude < MAX_GRAVITY_CORRECTION_RESIDUAL) {
            val corrected = gravity + linear * (1.0 - exp(-dt / GRAVITY_CORRECTION_TIME_MS))
            gravity = corrected * (gravityMagnitude / corrected.magnitude)
        }
        return linear
    }

    private fun finishBucket(bucket: Bucket): Detection? {
        val rawCovered = coversBucket(bucket.rawAcceleration, bucket.start)
        val linearCovered = coversBucket(bucket.linear, bucket.start)
        val gyroCovered = coversBucket(bucket.rotation, bucket.start)
        val acceleration = if (linearCovered) medianMagnitude(bucket.linear) else null
        val rotation = if (gyroCovered) medianMagnitude(bucket.rotation) else null
        val gyroBias = checkNotNull(baseline).gyroBias
        // A component median rejects isolated spikes and suppresses rapidly alternating vibration.
        val linearEvidence = if (linearCovered) evidenceMagnitude(bucket.accelerationEvidence) else null
        val rotationEvidence = if (gyroCovered) evidenceMagnitude(bucket.rotation, gyroBias) else null
        val scale = sensitivity.thresholdScale
        readingAt = bucket.start + BUCKET_MS
        reading = MotionReading(
            acceleration, rotation,
            if (acceleration == null && rotation == null) null else maxOf(
                (acceleration ?: 0.0) / (config.strongAcceleration * scale),
                (rotationEvidence ?: 0.0) / (config.strongRotation * scale)
            ).toFloat().coerceIn(0f, 1f)
        )
        history.addLast(Evidence(bucket.start, linearEvidence, rotationEvidence, rawCovered && gyroCovered))
        while (readingAt - history.first().start > WINDOW_MS) history.removeFirst()
        val reason = confirmation(scale) ?: return null
        return Detection(reading, reason, readingAt)
    }

    private fun coversBucket(samples: List<TimedVector>, start: Long): Boolean =
        samples.size >= MIN_BUCKET_SAMPLES &&
            samples.last().timeMs - samples.first().timeMs >= MIN_BUCKET_SPAN_MS &&
            samples.first().timeMs - start <= MAX_BUCKET_EDGE_MS &&
            start + BUCKET_MS - samples.last().timeMs <= MAX_BUCKET_EDGE_MS &&
            samples.zipWithNext().all { (a, b) -> b.timeMs - a.timeMs <= MAX_BUCKET_SAMPLE_GAP_MS }

    private fun confirmation(scale: Double): DetectionReason? {
        var quiet = 0
        var acceleration = 0
        var rotation = 0
        var active = 0
        var strongAcceleration = 0
        var strongRotation = 0
        for (interval in history) {
            val a = interval.acceleration ?: 0.0
            val r = interval.rotation ?: 0.0
            val movingA = interval.bothReporting && a >= config.moderateAcceleration * scale
            val movingR = interval.bothReporting && r >= config.moderateRotation * scale
            if (movingA || movingR) {
                quiet = 0
                active++
                if (movingA) acceleration++
                if (movingR) rotation++
                val strongA = movingA && a >= config.strongAcceleration * scale
                val strongR = movingR && r >= config.strongRotation * scale
                if (strongA) strongAcceleration++
                if (strongR) strongRotation++
            } else if (!interval.bothReporting || ++quiet >= QUIET_BUCKETS) {
                acceleration = 0
                rotation = 0
                active = 0
                strongAcceleration = 0
                strongRotation = 0
            }
        }
        val last = history.last()
        val a = (last.acceleration ?: 0.0) >= config.moderateAcceleration * scale
        val r = (last.rotation ?: 0.0) >= config.moderateRotation * scale
        val combined = active * BUCKET_MS >= config.strongOrCombinedMs &&
            acceleration >= MIN_COMBINED_BUCKETS_PER_SENSOR && rotation >= MIN_COMBINED_BUCKETS_PER_SENSOR
        return when {
            !last.bothReporting || (!a && !r) -> null
            a && strongAcceleration * BUCKET_MS >= config.strongOrCombinedMs -> DetectionReason.ACCELERATION
            r && strongRotation * BUCKET_MS >= config.strongOrCombinedMs -> DetectionReason.ROTATION
            combined -> DetectionReason.COMBINED
            a && acceleration * BUCKET_MS >= config.moderateOnlyMs -> DetectionReason.ACCELERATION
            r && rotation * BUCKET_MS >= config.moderateOnlyMs -> DetectionReason.ROTATION
            else -> null
        }
    }

    private fun meanVector(vectors: List<Vector3>): Vector3 =
        vectors.fold(Vector3.ZERO) { sum, vector -> sum + vector } * (1.0 / vectors.size)

    private fun medianVector(samples: List<TimedVector>): Vector3 = Vector3(
        median(samples.map { it.vector.x }),
        median(samples.map { it.vector.y }),
        median(samples.map { it.vector.z })
    )

    private fun evidenceMagnitude(samples: List<TimedVector>, bias: Vector3 = Vector3.ZERO): Double {
        val medianMagnitude = (medianVector(samples) - bias).magnitude
        // At lower sampling rates two well-separated readings can cover a bucket.
        // The weaker reading caps their score, so one spike cannot give it credit.
        return if (samples.size == MIN_BUCKET_SAMPLES) {
            minOf(medianMagnitude, samples.minOf { (it.vector - bias).magnitude })
        } else medianMagnitude
    }

    private fun medianMagnitude(samples: List<TimedVector>): Double = median(samples.map { it.vector.magnitude })

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0
    }

    fun reset() {
        stream.reset()
        calibrationSamples.clear()
        history.clear()
        sessionStart = null
        baseline = null
        bucket = null
        reading = MotionReading()
        readingAt = 0
        armedAt = 0
        latched = false
        gravity = Vector3.ZERO
        gravityTime = 0
        gravityLostAt = null
        lastAngularVelocity = Vector3.ZERO
        lastGyroTime = 0
        alignmentStart = null
        lastAccelerationTime = 0
    }
}
