# MotionGuard

MotionGuard is a Kotlin Android app that watches a backpack or laptop bag for sustained movement. Arm the app, put the phone in the bag, and set the bag down. Once the phone has a stationary baseline, MotionGuard displays live readings and sounds a repeating alarm if it detects enough movement. The app works offline and uses no account, database, or external service.

## Build and run

You need Android Studio, a JDK 17 Gradle runtime, and Android SDK Platform 35. The phone or emulator must run Android 6.0 (API 23) or newer and provide both an accelerometer and a gyroscope. MotionGuard disables arming and names any missing sensor.

1. Open the repository folder in Android Studio and sync Gradle. Use SDK Manager to install Android SDK Platform 35 if prompted. Set the Gradle JDK to JDK 17.
2. Select the **app** run configuration and choose a phone or emulator.
3. Press **Run**. MotionGuard opens in the disarmed state.

From a terminal using JDK 17, build the debug APK and run the checks with the included wrapper:

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

On Windows, use `gradlew.bat`. The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. The unit tests cover stationary readings, a brief bump, sustained acceleration, rotation, a pickup pattern, disarmed behavior, rearming, sensitivity, quiet periods, missing samples, and calibration extension.

## Install on a physical phone

1. In the phone's developer options, enable USB debugging.
2. Connect with a USB data cable, unlock the phone, and accept the debugging prompt.
3. Select the phone in Android Studio and press **Run**, or run `adb install -r app/build/outputs/apk/debug/app-debug.apk` after building.
4. Open MotionGuard, set the phone's alarm volume to a comfortable audible level, and use the demonstration steps below.

## Test on the Android Emulator

Use an AVD with both motion sensors enabled. Start the app, then open **Extended controls → Virtual sensors → Device Pose**. Leave the pose steady during calibration. After arming, briefly move the pose controls and watch the live readings. The console commands below provide repeatable inputs. [Android Emulator extended controls](https://developer.android.com/studio/run/emulator-extended-controls)

Run `adb -e emu sensor status` and verify that the AVD lists `acceleration` and `gyroscope`. Set a steady baseline before arming:

```sh
adb -e emu sensor set acceleration 0:0:9.81
adb -e emu sensor set gyroscope 0:0:0
```

Wait for **MotionGuard is Armed**, then send a brief acceleration pulse and restore the baseline promptly. The app should stay armed. For a sustained input, set acceleration to `0:0:14`, leave it there for at least a second, and restore it to `0:0:9.81`. The red warning should remain after the sensor returns to baseline. Press **Stop Alarm & Disarm**, rearm, and try holding the gyroscope at `1.5:0:0` for at least a second. Restore it to `0:0:0` after testing. [Android Emulator sensor commands](https://developer.android.com/studio/run/emulator-console)

In Logcat, filter by `MotionGuard` to see calibration results, state transitions, live readings logged about once a second, and confirmed movement.

## How detection works

The accelerometer reports X, Y, and Z values in m/s². Their vector length is `sqrt(x² + y² + z²)` and includes gravity. MotionGuard displays the absolute difference from the calibrated stationary magnitude. The gyroscope reports angular velocity around the three axes. MotionGuard displays its vector length in rad/s and subtracts the calibrated stationary rotation magnitude when scoring motion.

The five-second countdown gives you three seconds to place the phone and two seconds to gather baseline data. MotionGuard requires recent readings from both sensors, checks that the acceleration vector stays close to its mean, and checks for low rotation. If the phone keeps moving, calibration waits for a steady two-second window. No alarm can trigger during calibration.

While armed, MotionGuard uses Android sensor timestamps to average each sensor's readings in 100 ms intervals and examines the most recent second. The live display averages up to two recent intervals. At Normal sensitivity, six intervals of strong motion, or six active intervals that include three with moderate acceleration and three with moderate rotation, confirm motion. Moderate movement on one sensor alone needs nine intervals. The sensors can contribute at different times. An isolated spike contributes at most one interval, and three consecutive quiet or empty intervals clear accumulated evidence. The alarm triggers once per session.

### Thresholds and sensitivity

Select **Low**, **Normal**, or **High** while disarmed. Normal is the default. Low uses 130% of the Normal thresholds and High uses 75%. Edit `DetectionConfig` in `MotionDetector.kt` to tune the base thresholds and confirmation durations. The scale factors are in `Sensitivity` in `MotionGuardState.kt`.

| Measurement | Normal moderate | Normal strong |
| --- | ---: | ---: |
| Acceleration deviation | 1.5 m/s² | 3.0 m/s² |
| Gyroscope magnitude above baseline | 0.6 rad/s | 1.2 rad/s |

## Known limitations

- Keep MotionGuard open. Leaving the app disarms it and stops any playing alarm. Returning displays a message explaining why it disarmed. Screen rotation preserves the session as long as the app stays visible.
- A very slow, level movement can produce little acceleration or rotation. A long vibration or someone intentionally moving the bag can trigger the same alarm as a pickup.
- Sensor noise and bag placement vary by phone. Use the physical demonstration to choose a sensitivity for your setup. Emulator inputs and unit tests cover controlled signals, while a real backpack provides the final pickup and bump check.
- Alarm audibility depends on the phone's alarm volume, audio routing, and system settings.

## Final demonstration

1. Open MotionGuard and show **MotionGuard is Disarmed**. Start at Normal sensitivity.
2. Press **Arm MotionGuard**. Put the phone into the backpack within three seconds and set the bag down.
3. Keep the bag steady until the green **MotionGuard is Armed** screen appears.
4. Leave the bag still for a few seconds and then tap it lightly once. Verify the app stays armed.
5. Pick up the bag and carry it several steps. Verify the repeating sound and the red **Unexpected Movement Detected!** screen with the detection time.
6. Set the bag down. Confirm that the alarm continues. Press **Stop Alarm & Disarm** and verify that the sound stops.
7. Move the bag again while disarmed and verify that the alarm stays off. Repeat the sequence to check consistency.
