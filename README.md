# Watch Hub

An Android app that shows data from a **CMF Watch Pro 2** as a dashboard, trends/analytics and home screen widgets.

## How it gets the data

```
Watch ──Bluetooth──▶ Nothing X ──writes──▶ Health Connect ──reads──▶ Watch Hub
```

Watch Hub does not talk to the watch directly. The Nothing X app syncs the watch and writes its data into
Health Connect; Watch Hub **reads** it. The only thing it writes is steps you add by hand. Nothing leaves the phone.

## Features

- **Today**: steps with goal ring, distance, active and total calories, heart rate (latest, resting, 24 h chart),
  last sleep with stages, SpO2, VO2 max, 7-day steps chart.
- **Trends** (7 / 30 / 90 days): plain-language insights, steps per day with goal streaks, steps by hour of day,
  resting vs. average heart rate, sleep duration / bedtime regularity / stages, distance, calories, SpO2.
  Tap or drag across any chart to see a single day's exact numbers (on Today, tap a bar in the 7-day chart).
- **Widgets**: Summary (4x2), Steps (2x2), Heart rate (2x2). Refresh about every 15 minutes in the background
  and fit their text to the widget size and system font size.
- **Sync watch** (header button, or long-press the app icon): Nothing X has no public "sync now" command, but
  opening it makes it sync the watch. Watch Hub opens Nothing X for 6 seconds, comes back on its own, and reloads
  a few times while the last writes land. Watch Hub also reloads every time it comes back to the screen.
- **Add steps** (Steps card on Today): for walks the watch missed. Saved in Health Connect as manual-entry step
  records owned by Watch Hub, added on top of the watch's steps everywhere (Today, Trends, widgets), and listed
  for 7 days in the dialog so they can be deleted. Asks for step write access the first time.
- **Only watch data** switch: count only what Nothing X wrote, or everything in Health Connect.

## Data corrections

Nothing X's records in Health Connect need some cleanup to match what the Nothing X app shows
(see `app/src/main/java/com/watchhub/app/data/StepMath.kt`):

- **Duplicate records**: on re-sync Nothing X sometimes writes the same stretch twice (e.g. 14:12–14:27 and
  14:13–14:28), and writes long summary records that repeat short ones. Records are walked in start order and any
  that starts before the previous kept one ends is dropped. Applied to steps, active calories and distance.
- **Distance**: Nothing X only writes distance for workouts. Walking outside workouts is estimated as
  steps × stride, with stride = 41.5% of height (from Health Connect, default 170 cm).
- **Calories**: active calories from the watch are the main figure; "total" (Health Connect's value, which adds
  an estimated resting burn) is shown separately.
- **Heart-rate average** is time-weighted (10-minute buckets) so dense workout sampling doesn't skew it.

## Build

Requirements: JDK 17+, Android SDK with platform 36.

```
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On first launch, allow the Health Connect permissions (including background access for widgets and past data
for 90-day trends).

## Stack

Kotlin, Jetpack Compose (Material 3), Glance app widgets, WorkManager, Health Connect client 1.1.0.
Android Gradle Plugin 9.2.1, Gradle 9.7.1, min SDK 28, target SDK 36.

The figures are descriptive and not medical advice.
