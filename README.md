# Mileline

Mileline is a GPS run tracker for marathon training and race day. It shows your live route, speed, current and average pace, elapsed time, distance, and per-kilometer or per-mile splits.

## Install on Android

1. [Download Mileline.apk](https://github.com/hello-arnioy/Mileline/raw/refs/heads/main/releases/Mileline.apk) on a phone running Android 8.0 or later.
2. Open the APK and follow Android's installation prompts.
3. Open Mileline and grant **Precise location** to see your position on the map.

## Record a run

Tap **Start run** and wait for a GPS fix. On Android, the run keeps recording while you switch apps or lock the screen. Allow notifications to return to your run from the Mileline recording notification. Use **Pause** and **Resume** for breaks, then tap **Finish** to save the run. When using Mileline in a browser, keep the page visible while recording.

Open **History** to see saved runs or choose **Download GPX** to export a route. History is stored on your device and is cleared if you uninstall the app or clear its data. Map tiles load from OpenStreetMap when an internet connection is available.

Next to **Goal progress**, tap **Edit** and enter a distance in kilometers or miles. Mileline remembers the goal on this device. Reaching the goal fills the progress bar and recording continues until you finish the run.

### Track heart rate on Android

Turn on **Broadcast Heart Rate** on your watch or monitor. In Mileline, tap **Connect device** under Heart Rate and select the device. Connect before you start a run or while it is paused. If the phone asks, allow **Nearby devices** (or **Precise location** on Android 11 and earlier).

Mileline displays live BPM and saves readings during the recorded part of the run, including while the phone is locked. History shows average and peak BPM. A GPS run can still be recorded without a heart-rate device.

The device must provide the standard Bluetooth Low Energy Heart Rate Service. If it broadcasts heart rate but does not appear in the default list, try **Show other devices** and select it by name. Compatibility depends on the device model and settings. Devices that share heart rate exclusively through a manufacturer app or a different wireless protocol require a separate integration.

### Import heart rate from a watch app

On Android 14 or later, enable heart-rate sharing to Health Connect in your watch app and let it finish syncing. In Mileline, open **History**, tap **Import heart rate** on a saved run, and allow Mileline to read heart rate when prompted. If the watch app syncs more data later, tap **Refresh heart rate**.

Mileline saves average and peak BPM from the source with the most coverage during the run. For older runs, it estimates the import window from the GPS timestamps and elapsed time. A run with Bluetooth readings keeps those readings. Imported summaries stay on the phone. Health Connect applies its normal historical access limits.

This imports recorded data after the watch app shares it. A watch app that keeps readings private or does not write heart rate to Health Connect still needs a supported manufacturer integration.

### Share an achievement card

Tap **Share last run** on the Live Run screen or **Share card** next to any saved run in History. Preview the card, then share it through Android’s share menu or save the PNG. The card shows the run date, distance, elapsed time, average pace, and an outline of the recorded GPS route when available.

## Build the APK

Install a JDK (the project was built with JDK 21), Android SDK Platform 36, Android Build Tools 35.0.0, and the `zip` utility. Set `JAVA_HOME` and `ANDROID_HOME`, then run this command from the repository root.

```sh
./android/build-apk.sh
```

The script builds and verifies a debug-signed APK at `android/build/Mileline.apk`. The shared interface is in `dist/`, and the Android wrapper is in `android/`.
