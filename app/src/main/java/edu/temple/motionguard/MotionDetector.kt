package edu.temple.motionguard

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class MotionSensor { ACCELEROMETER, GYROSCOPE }

data class SensorSample(
    val sensor: MotionSensor,
    val timeMs: Long,
    val x: Double,
    val y: Double,
    val z: Double
) {
    val magnitude: Double get() = sqrt(x * x + y * y + z * z)
}

data class DetectionConfig(
    val moderateAcceleration: Double = 1.5,
    val strongAcceleration: Double = 3.0,
    val moderateRotation: Double = 0.6,
    val strongRotation: Double = 1.2,
    val combinedConfirmationMs: Long = 600,
    val singleSensorConfirmationMs: Long = 900
)

class MotionDetector(private val config: DetectionConfig = DetectionConfig()) {
    data class Baseline(val acceleration: Double, val rotation: Double)
    data class Result(val reading: MotionReading, val triggered: Boolean = false)

    companion object {
        const val PLACEMENT_MS = 3_000L
        const val BASELINE_MS = 2_000L
        const val COUNTDOWN_MS = PLACEMENT_MS + BASELINE_MS
        private const val WINDOW_MS = 1_000L
        private const val BUCKET_MS = 100L
        private const val QUIET_BUCKETS = 3
        private const val MAX_SAMPLE_GAP_MS = 300L
        private const val STATIONARY_ACCELERATION_SPREAD = 0.8
        private const val STATIONARY_ROTATION_LIMIT = 0.25
    }

    private data class Bucket(
        val start: Long,
        var accelerationTotal: Double = 0.0,
        var accelerationCount: Int = 0,
        var rotationTotal: Double = 0.0,
        var rotationCount: Int = 0
    ) {
        val acceleration get() = if (accelerationCount == 0) 0.0 else accelerationTotal / accelerationCount
        val rotation get() = if (rotationCount == 0) 0.0 else rotationTotal / rotationCount
    }

    private val calibrationSamples = ArrayDeque<SensorSample>()
    private val history = ArrayDeque<Bucket>()
    private var calibrationStart: Long? = null
    private var baseline: Baseline? = null
    private var sensitivity = Sensitivity.NORMAL
    private var activeBucket: Bucket? = null
    private var armedAt = 0L
    private var alarmLatched = false
    private var reading = MotionReading()

    fun beginCalibration(now: Long, sensitivity: Sensitivity) {
        reset()
        calibrationStart = now + PLACEMENT_MS
        this.sensitivity = sensitivity
    }

    fun tryCompleteCalibration(now: Long): Baseline? {
        val start = calibrationStart ?: return null
        if (now < start + BASELINE_MS) return null
        val cutoff = now - BASELINE_MS
        calibrationSamples.removeAll { it.timeMs < cutoff }
        val acceleration = calibrationSamples.filter { it.sensor == MotionSensor.ACCELEROMETER }
        val rotation = calibrationSamples.filter { it.sensor == MotionSensor.GYROSCOPE }
        if (!coversWindow(acceleration, cutoff, now) || !coversWindow(rotation, cutoff, now)) return null

        val accelerationMean = acceleration.map { it.magnitude }.average()
        val meanX = acceleration.map { it.x }.average()
        val meanY = acceleration.map { it.y }.average()
        val meanZ = acceleration.map { it.z }.average()
        val stableAcceleration = acceleration.all {
            val dx = it.x - meanX
            val dy = it.y - meanY
            val dz = it.z - meanZ
            sqrt(dx * dx + dy * dy + dz * dz) <= STATIONARY_ACCELERATION_SPREAD
        }
        if (!stableAcceleration || rotation.any { it.magnitude > STATIONARY_ROTATION_LIMIT }) return null

        return Baseline(accelerationMean, rotation.map { it.magnitude }.average()).also {
            baseline = it
            armedAt = now
            calibrationStart = null
            calibrationSamples.clear()
        }
    }

    private fun coversWindow(samples: List<SensorSample>, start: Long, end: Long): Boolean {
        return samples.isNotEmpty() &&
            samples.first().timeMs - start <= MAX_SAMPLE_GAP_MS &&
            end - samples.last().timeMs <= MAX_SAMPLE_GAP_MS &&
            samples.zipWithNext().all { (first, second) ->
                second.timeMs - first.timeMs <= MAX_SAMPLE_GAP_MS
            }
    }

    fun onSample(sample: SensorSample): Result {
        calibrationStart?.let { start ->
            if (sample.timeMs >= start) {
                calibrationSamples.addLast(sample)
                calibrationSamples.removeAll { it.timeMs < sample.timeMs - BASELINE_MS }
            }
        }
        val reference = baseline ?: return Result(reading)
        if (alarmLatched || sample.timeMs < armedAt) return Result(reading)

        val bucketStart = armedAt + (sample.timeMs - armedAt) / BUCKET_MS * BUCKET_MS
        val previous = activeBucket
        if (previous != null && bucketStart < previous.start) return Result(reading)
        if (previous == null || bucketStart > previous.start) {
            if (previous != null) {
                history.addLast(previous)
                while (history.firstOrNull()?.let { bucketStart - it.start > WINDOW_MS } == true) {
                    history.removeFirst()
                }
                val motionConfirmed = evaluateWindow(bucketStart)
                if (motionConfirmed) {
                    alarmLatched = true
                    return Result(reading, triggered = true)
                }
            }
            activeBucket = Bucket(bucketStart)
        }

        val bucket = checkNotNull(activeBucket)
        when (sample.sensor) {
            MotionSensor.ACCELEROMETER -> {
                bucket.accelerationTotal += abs(sample.magnitude - reference.acceleration)
                bucket.accelerationCount++
            }
            MotionSensor.GYROSCOPE -> {
                bucket.rotationTotal += sample.magnitude
                bucket.rotationCount++
            }
        }
        return Result(reading)
    }

    private fun evaluateWindow(windowEnd: Long): Boolean {
        val scale = sensitivity.thresholdScale
        val recent = history.takeLast(2)
        val acceleration = recent.filter { it.accelerationCount > 0 }.map { it.acceleration }
        val rotation = recent.filter { it.rotationCount > 0 }.map { it.rotation }
        val latest = history.last()
        val smoothAcceleration = if (acceleration.isEmpty() || windowEnd - latest.start > BUCKET_MS) {
            0.0
        } else {
            acceleration.average()
        }
        val smoothRotation = if (rotation.isEmpty() || windowEnd - latest.start > BUCKET_MS) {
            0.0
        } else {
            rotation.average()
        }
        val rotationDeviation = max(0.0, smoothRotation - checkNotNull(baseline).rotation)
        reading = MotionReading(
            smoothAcceleration,
            smoothRotation,
            max(
                smoothAcceleration / (config.strongAcceleration * scale),
                rotationDeviation / (config.strongRotation * scale)
            ).toFloat().coerceIn(0f, 1f)
        )

        // Each occupied 100 ms bucket can earn at most 100 ms of evidence. A
        // single spike cannot earn extra time, and gaps count as quiet buckets.
        var quietBuckets = 0
        var accelerationBuckets = 0
        var rotationBuckets = 0
        var activeBuckets = 0
        var strongBuckets = 0
        val rotationBaseline = checkNotNull(baseline).rotation
        for (time in windowEnd - WINDOW_MS until windowEnd step BUCKET_MS) {
            val bucket = history.firstOrNull { it.start == time }
            val a = bucket?.acceleration ?: 0.0
            val r = max(0.0, (bucket?.rotation ?: 0.0) - rotationBaseline)
            val accelerationActive = a >= config.moderateAcceleration * scale
            val rotationActive = r >= config.moderateRotation * scale
            if (accelerationActive || rotationActive) {
                quietBuckets = 0
                activeBuckets++
                if (accelerationActive) accelerationBuckets++
                if (rotationActive) rotationBuckets++
                if (a >= config.strongAcceleration * scale || r >= config.strongRotation * scale) {
                    strongBuckets++
                }
            } else {
                quietBuckets++
                if (quietBuckets >= QUIET_BUCKETS) {
                    accelerationBuckets = 0
                    rotationBuckets = 0
                    activeBuckets = 0
                    strongBuckets = 0
                }
            }
        }

        // Mixed evidence can arrive in different buckets. Strong motion can
        // also qualify by itself, and moderate single-sensor motion needs longer.
        return (activeBuckets * BUCKET_MS >= config.combinedConfirmationMs &&
            (accelerationBuckets >= 3 && rotationBuckets >= 3 ||
                strongBuckets * BUCKET_MS >= config.combinedConfirmationMs)) ||
            max(accelerationBuckets, rotationBuckets) * BUCKET_MS >= config.singleSensorConfirmationMs
    }

    fun reset() {
        calibrationStart = null
        calibrationSamples.clear()
        baseline = null
        activeBucket = null
        history.clear()
        armedAt = 0L
        alarmLatched = false
        reading = MotionReading()
    }
}
