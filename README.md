# MotionGuard

MotionGuard is a Kotlin Android app that watches a backpack or laptop bag for sustained movement. After stationary calibration, it displays live motion readings and can sound a repeating alarm. It works offline and requires an accelerometer and a gyroscope.

**Keep MotionGuard on screen while it monitors.** Leaving the app disarms it and stops playback. The app explains this when reopened. Screen rotation preserves the session, and the screen stays awake during calibration, monitoring, and an alarm.

## Build and install

Use JDK 17, Android SDK Platform 35, and the included Gradle wrapper. The phone or emulator needs Android 6.0 (API 23) or later. If either sensor is missing, MotionGuard displays its name and disables arming.

1. Open the repository in Android Studio. Set the Gradle JDK to 17 and install Android SDK Platform 35 from SDK Manager if needed.
2. Select the **app** configuration and press **Run**, or build and check it from a terminal.

```sh
./gradlew clean assembleDebug testDebugUnitTest lintDebug
```

On Windows, use `gradlew.bat`. For a physical phone, enable USB debugging in Developer options, connect with a data cable, and approve the debugging prompt on the phone. Select the phone in Android Studio or install the built APK manually.

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Test on the Android Emulator

Start an AVD with both motion sensors. Use **Extended controls → Virtual sensors → Device Pose** for interactive tilt, or use the emulator console for repeatable inputs. [Emulator controls](https://developer.android.com/studio/run/emulator-extended-controls) · [Emulator sensor commands](https://developer.android.com/studio/run/emulator-console)

```sh
adb -e emu sensor status
adb -e emu sensor set acceleration 0:0:9.81
adb -e emu sensor set gyroscope 0:0:0
```

Press **Test Alarm** to exercise the two-second preview. Arm and wait for the green status. Set acceleration to `3:0:9.81` and promptly restore `0:0:9.81` for a brief pulse. Repeat with the value held for at least a second to trigger sustained acceleration. Restore the stationary value and confirm that the red warning persists. Disarm and rearm, then try a one-second gyroscope input of `0:0:1.5` with stationary acceleration. Reset the gyroscope to `0:0:0` after testing. The Z-axis input represents rotation about the gravity axis in this simulated pose.

The Gradle unit tests feed deterministic 3-axis vectors and timestamps into Kotlin code. Emulator checks drive the installed Android app through the emulated sensor APIs. A physical phone is required to validate the tap, pickup, walking motion, and audibility for the actual demonstration.

## How detection works

**Calibration.** The first three seconds are for placement. MotionGuard then checks a rolling two-second interval for enough valid readings from both sensors, a stable three-axis acceleration vector of plausible gravity magnitude, and low rotation. It averages all three accelerometer axes and estimates the gyroscope's stationary bias. It extends calibration if the bag is still moving or coverage is incomplete. At 25 seconds it disarms with a message about movement or insufficient data. Cancellation discards the baseline and unregisters the sensors immediately.

**Estimating linear acceleration.** The accelerometer measures on all three axes and includes the effect of gravity. MotionGuard starts with the calibrated gravity vector and rotates it as the phone turns, using bias-corrected angular velocity and elapsed sensor time. It slowly corrects small errors when rotation and the estimated linear acceleration are both low. Subtracting the estimated gravity vector from the three-axis reading reveals horizontal acceleration as well as vertical acceleration. During noticeable tilt, an acceleration reading close in raw magnitude to gravity gets no independent acceleration credit. This reduces the chance of counting uncertainty from the same tilt twice. Gyroscope magnitude is shown in rad/s. The detector uses the bias-corrected rate when scoring rotation.

**Confirming evidence.** Each sensor must independently cover a 100 ms interval with at least two readings spanning at least 40 ms, with no more than 55 ms between samples or at either edge. With two samples, the weaker sample caps the score. With more samples, component medians reduce the effect of isolated spikes and fast alternating vibration. The app considers the latest 1.2 seconds. Six strong intervals on one sensor, eight moderate intervals on one sensor, or six active intervals with at least three moderate-or-strong intervals on each sensor confirm motion. A sensor gap with inadequate coverage immediately clears the evidence, and three covered quiet intervals also clear it. One or two quiet intervals can occur between pickup and walking peaks. The current motion level shows recent intensity. The red alarm represents confirmed motion and freezes the triggering readings and reason.

**Sensor health.** Android sensor timestamps and the app's elapsed clock share the same monotonic time base. MotionGuard uses a short reordering buffer for sensor callbacks and rejects old, duplicate, invalid, or implausible events. It tracks both sensors separately. A sensor silent for about a second, persistently sparse valid reporting, or an orientation estimate that fails to recover after a gyro gap causes disarm with an explanation. Temporary gaps earn no motion credit. The screen shows **Unavailable** when a reading cannot be estimated and displays zero when the measurement is actually zero. [Android sensor timestamps and axes](https://developer.android.com/reference/android/hardware/SensorEvent)

### Normal thresholds

| Measurement | Moderate | Strong |
| --- | ---: | ---: |
| Estimated linear acceleration | 1.20 m/s² | 2.60 m/s² |
| Bias-corrected rotation | 0.55 rad/s | 1.15 rad/s |

Select **Low**, **Normal**, or **High** while disarmed. Low uses 130% of the Normal thresholds and High uses 75%. The timing rules stay the same. Edit `DetectionConfig` in `MotionDetector.kt` to change the base thresholds and timeouts.

## Troubleshooting with Logcat

```sh
adb logcat -s MotionGuard
```

Look for calibration results, periodic linear acceleration and rotation readings, confirmed evidence, sensor registration or accuracy failures, foreground disarm, and audio errors. If calibration extends, put the bag down and keep it still. If the app reports unreliable sensor data, rearm and check that both sensors work on the device. If the alarm preview is silent, check Android's **Alarm** volume, audio routing, and device sound settings. MotionGuard reports zero alarm volume and playback errors and leaves system audio settings under your control.

## Physical demonstration

1. Launch MotionGuard and show the disarmed screen. Press **Test Alarm** and listen for the short preview to stop. Set sensitivity to **Normal**.
2. Press **Arm MotionGuard**, put the phone in the backpack within three seconds, and set the bag down.
3. Keep the bag stationary until the green armed status appears. Leave it still for a few seconds, then tap it lightly once and verify that it stays armed.
4. Pick up the bag normally and carry it several steps. Show the red warning, detection time, captured readings, and explanation.
5. Set the bag down. The alarm continues while the app stays on screen. Press **Stop Alarm & Disarm** and verify it stops. Repeat the sequence.
6. If your usual pickup stays below the thresholds, try **High**, then verify that a light tap still passes. If ordinary bumps trigger the alarm, try **Low** and repeat the carrying check.

MotionGuard measures movement and cannot determine intent, theft, or position. Slow, level movement at nearly constant velocity may produce little detectable motion. Long or low-frequency vibration can resemble carrying. Phone placement, sensor noise, and the bag affect the result. Use the actual demonstration phone and backpack to choose a sensitivity and confirm audibility.
