# Pomodoro for Android

A small offline focus timer. The defaults are 25 minutes of focus, a 5-minute break and a 15-minute long break after every fourth completed focus session. Change durations in Settings. Start each phase when you are ready. Pause, resume or reset an in-progress phase without losing your session count.

The timer uses a foreground service and a monotonic countdown while running with the screen off. Enable notifications for the countdown notification and phase-end alerts. Counts, preferences and timer state are stored on the device. A reboot does not resume the countdown automatically. Android's force stop and some battery restrictions can interrupt alerts. There are no accounts, ads, analytics or network permissions.

## Build

Open the repository in Android Studio or use JDK 17 and Android SDK 35:

```sh
sh ./gradlew testDebugUnitTest assembleDebug
```

The debug APK is at `build/outputs/apk/debug/`. Runs on Android 8.0 or later. The APK is debug-signed for testing, not a Play Store release.
