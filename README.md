# Watch Hub

An Android companion app for the **CMF Watch Pro 2**. It talks to the watch directly over Bluetooth, so it can
replace Nothing X: health sync, watch faces, widgets, notifications, weather, alarms, contacts and more. It also
shows your data in a dashboard, trends and home screen widgets.

## How it works

```
Watch ──Bluetooth (direct)──▶ Watch Hub ──writes──▶ Health Connect ──reads──▶ Watch Hub screens and widgets
```

- Watch Hub pairs with the watch itself (you accept the pairing on the watch) and keeps an always-on connection
  in a foreground service. It syncs on app open, every 5 minutes while connected, when the watch asks, or when you tap Sync.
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
- **Watch faces**: real previews decoded from the face files; switch, install and remove faces (the watch holds 6).
- **Make your own face**: background (plain, patterns or a photo), time layout, font, colours, date and up to three
  live values (steps, heart rate, calories, battery, SpO2), with an always-on version. Built on the phone.
- **Widgets**: the watch's swipe pages, with previews; reorder, remove and add widgets; name them for the preview.
- **Workouts on the watch**: the list and order of workouts the watch offers.
- **Notifications**: forwards phone notifications, with a per-app on/off list; music controls from the watch.
- **Calls and contacts**: call alerts (through Android's Bluetooth calling) and up to 20 favourite contacts.
- **Quick replies**, **Alarms** (up to 5), **Weather** (hourly, from Open-Meteo), **Health monitoring**,
  **Reminders**, **Goals**, heart alerts and units.

**Health**
- Today: steps (with steps you add by hand), distance, calories, heart rate, sleep, SpO2, VO2 max, 7-day chart.
- Every Today card opens a page: steps by hour with walk times, heart rate by day and resting heart rate, SpO2
  readings, VO2 max, and sleep (stages through the night, heart rate, last 7 nights).
- Walk times are exact for workouts and to the minute when the phone counted them. With the phone away, the watch
  saves about one total an hour, so those walks show a period instead.
- Trends (7 / 30 / 90 days) with insights; tap or drag a chart for a day's exact numbers.

**Workouts**
- Workouts recorded on the watch, each with its own page: heart-rate chart, time in heart-rate zones, training load,
  the GPS route (drawn on the phone, no map service) and pace per kilometre. A 7-day summary on top.
- Start a workout in the app: the phone times it, the watch shows it started and finished, and its numbers come
  from what the watch recorded. (No command is known for starting the watch's own workout from a phone.)

**Home screen widgets**: Watch connection (2x1 and up: connected or not, battery, last sync, sync button),
Summary (4x2), Steps (2x2), Heart rate (2x2).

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
Gadgetbridge doesn't cover (widgets, quick replies, Do Not Disturb, the face list, face install and removal, the face file format)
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
