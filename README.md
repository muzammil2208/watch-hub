# Watch Hub

An Android companion app for the **CMF Watch Pro 2**. It talks to the watch directly over Bluetooth, so it can
replace Nothing X: health sync, watch faces, widgets, notifications, weather, alarms, contacts and more. It also
shows your data in a dashboard, trends and home screen widgets.

## How it works

```
Watch ──Bluetooth (direct)──▶ Watch Hub ──writes──▶ Health Connect ──reads──▶ Watch Hub screens and widgets
```

- Watch Hub pairs with the watch itself (you accept the pairing on the watch) and keeps an always-on connection
  in a foreground service. It syncs every 15 minutes, when the watch asks, or when you tap Sync.
- Synced records are first saved to a raw backup in the app's private storage, then written to Health Connect as
  Watch Hub's own records: steps, distance, active calories, heart rate, resting heart rate, SpO2, sleep (with
  deep, light, REM and awake stages) and workouts.
- If Watch Hub isn't paired, it can still read what Nothing X wrote to Health Connect, and **Sync** opens
  Nothing X for a few seconds so it syncs.

## Features

**Device** (home)
- A drawing of the watch with your bezel colour, showing the face that's on the watch (when known), battery and
  connection status.
- Quick actions: Sync, Find watch (rings the watch; the watch's Find phone rings the phone), Do Not Disturb,
  start a workout.
- **Watch faces**: real previews decoded from the face files; switch between installed faces; install saved faces.
- **Widgets**: the watch's swipe pages, with previews; reorder, remove and add widgets; name them for the preview.
- **Workouts on the watch**: the list and order of workouts the watch offers.
- **Notifications**: forwards phone notifications, with a per-app on/off list; music controls from the watch.
- **Calls and contacts**: call alerts (through Android's Bluetooth calling) and up to 20 favourite contacts.
- **Quick replies**, **Alarms** (up to 5), **Weather** (hourly, from Open-Meteo), **Health monitoring**,
  **Reminders**, **Goals**, heart alerts and units.

**Health**
- Today: steps (with steps you add by hand), distance, calories, heart rate, sleep, SpO2, VO2 max, 7-day chart.
- Trends (7 / 30 / 90 days) with insights; tap or drag a chart for a day's exact numbers.

**Workouts**
- Workouts recorded on the watch, with duration, distance, steps, calories, heart rate and pace.
- Start a workout in the app: the phone times it, the watch shows it started and finished, and its numbers come
  from what the watch recorded. (No command is known for starting the watch's own workout from a phone.)

**Home screen widgets**: Summary (4x2), Steps (2x2), Heart rate (2x2).

## Privacy

- Health data stays on the phone, in Health Connect and Watch Hub's private storage.
- The only network requests are for weather, and only if you turn weather on: a location rounded to about 1 km,
  or a city name you type, is sent to Open-Meteo.
- Watch face files you add are kept in the app's private storage. Faces made by Nothing are not part of this
  repository.

## Data corrections

When reading Nothing X's records (see `data/StepMath.kt`): overlapping re-sync records are dropped; walking
distance outside workouts is estimated from steps × stride (41.5% of height); active and total calories are shown
separately; heart-rate averages are time-weighted.

## Watch protocol

The Bluetooth protocol follows the reverse-engineering work of the [Gadgetbridge](https://gadgetbridge.org) project
for the CMF Watch Pro. Watch Hub is its own implementation (`app/src/main/java/com/watchhub/app/ble/`). Features
Gadgetbridge doesn't cover (widgets, quick replies, Do Not Disturb, the face list and face install, face previews)
were worked out on a Watch Pro 2 with firmware 1.0.0.73. Use at your own risk: an unexpected command can make the
watch restart, and sending a shortened face list removes the faces left out.

## Build

Requirements: JDK 17+, Android SDK with platform 36.

```
./gradlew assembleRelease          # optimised, smooth; signed with the local debug key
adb install -r app/build/outputs/apk/release/app-release.apk
```

`assembleDebug` builds a slower development version with a test receiver for adb.

## Stack

Kotlin, Jetpack Compose (Material 3), Glance app widgets, WorkManager, Health Connect client 1.1.0.
Android Gradle Plugin 9.2.1, Gradle 9.7.1, min SDK 28, target SDK 36.

The figures are descriptive and not medical advice.
