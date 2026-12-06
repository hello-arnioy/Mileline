# Mileline

Mileline is a GPS run tracker for marathon training and race day. It shows your live route, speed, current and average pace, elapsed time, distance, and per-kilometer or per-mile splits.

## Install on Android

1. [Download Mileline.apk](https://github.com/hello-arnioy/Mileline/raw/refs/heads/main/releases/Mileline.apk) on a phone running Android 8.0 or later.
2. Open the APK and follow Android's installation prompts.
3. Open Mileline and grant **Precise location** to see your position on the map.

## Record a run

Tap **Start run** and wait for a GPS fix. On Android, the run keeps recording while you switch apps or lock the screen. Allow notifications to return to your run from the Mileline recording notification. Use **Pause** and **Resume** for breaks, then tap **Finish** to save the run. When using Mileline in a browser, keep the page visible while recording.

Open **History** to see saved runs or choose **Download GPX** to export a route. History is stored on your device and is cleared if you uninstall the app or clear its data. Map tiles load from OpenStreetMap when an internet connection is available.

### Share an achievement card

Tap **Share last run** on the Live Run screen or **Share card** next to any saved run in History. Preview the card, then share it through Android’s share menu or save the PNG. The card shows the run date, distance, elapsed time, average pace, and an outline of the recorded GPS route when available.

## Build the APK

Install a JDK (the project was built with JDK 21), Android SDK Platform 36, Android Build Tools 35.0.0, and the `zip` utility. Set `JAVA_HOME` and `ANDROID_HOME`, then run this command from the repository root.

```sh
./android/build-apk.sh
```

The script builds and verifies a debug-signed APK at `android/build/Mileline.apk`. The shared interface is in `dist/`, and the Android wrapper is in `android/`.
