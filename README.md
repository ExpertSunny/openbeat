# OpenBeat

A private Android app for beatXP smartwatches. It pairs with the watch, shows your stats, and makes custom watch faces, without an account, telemetry or any network access.

**[Open the web face editor](https://expertsunny.github.io/openbeat/editor/)** to design a face in your browser.

OpenBeat is an independent project. It is not made by, affiliated with or endorsed by beatXP or the makers of the watch firmware.

> **Status:** version 0.8.0, early. It has been used with **one watch model, the beatXP Marv Neo (GloryFit firmware)**, and one phone. See [Supported watches](#supported-watches) and [What has been tested](#what-has-been-tested).

| Watch faces | Face editor |
|---|---|
| <img src="docs/images/faces.png" width="260" alt="Gallery with two saved watch faces"> | <img src="docs/images/editor.png" width="260" alt="Editor showing a terminal style face for root@kurumi"> |

## Contents

- [Features](#features)
- [Privacy](#privacy)
- [Supported watches](#supported-watches)
- [What has been tested](#what-has-been-tested)
- [Known limits](#known-limits)
- [Build and install](#build-and-install)
- [Using the app](#using-the-app)
- [Watch faces](#watch-faces)
- [Web editor](#web-editor)
- [Adding support for another watch](#adding-support-for-another-watch)
- [Project structure](#project-structure)
- [Troubleshooting](#troubleshooting)
- [Contributing](#contributing)
- [Disclaimer](#disclaimer)
- [Licence](#licence)

## Features

**Watch**
- Finds the watch, pairs, and reconnects while the app is open
- Sets the time on the watch, and reads its battery level and firmware version
- Syncs on connecting, on returning to the app after more than 5 minutes, and with the **Sync** button

**Stats**

| Stat | What you get |
|---|---|
| Steps | Hourly steps, running steps, progress towards your own goal |
| Active time | Minutes per hour, against a goal of 30 minutes a day |
| Distance and calories | Estimated from steps and your height, weight and sex |
| Heart rate | 10-minute readings, range, average, and an estimated resting rate |
| Blood oxygen | Readings through the day, with lowest, highest and average |
| Blood pressure | The watch's own estimates |
| Sleep | Deep, light, REM and awake time ([not yet confirmed with real data](#what-has-been-tested)) |

- Views for a day (compared with the 7 days before), 7 days and 30 days (compared with the same length of time before)
- Interactive charts, with every value also available as text
- History stays on the phone, so you can look at it without the watch

**Watch faces**
- Standard style with five kinds of digits, and a Terminal style with your own prompt
- Colour or photo background
- Weekday, date, AM/PM, steps, heart rate and battery, which you can drag into place
- Gallery of saved faces, with import and export as `.openbeat` files
- [Web editor](#web-editor) with layers, any font, pictures, shapes, gradients and glow
- [Instructions for having an AI make a face](docs/make-a-face-with-ai.md)

## Privacy

- **No network access.** The app does not request Android's `INTERNET` permission, so Android blocks it from opening network connections. The [manifest](app/src/main/AndroidManifest.xml) also removes that permission if a library tries to add it.
- **No account, analytics, ads or crash reporting.**
- **Data stays in the app's private storage.** It is excluded from Android's cloud backup and device transfer. Uninstalling the app deletes it.
- **Height, weight and sex** are only used on the phone and are not sent to the watch.
- **Files leave the app only when you export a face.** An exported face contains its photo.

| Permission | Why |
|---|---|
| Nearby devices (Android 12 and later) | To find the watch and connect to it. Declared as not used for location. |
| Location (Android 8 to 11) | Those versions require it for any Bluetooth scan. OpenBeat does not read your location. |

You can check the permissions of an APK yourself:

```sh
aapt2 dump permissions app-debug.apk
```

## Supported watches

What decides whether a watch works is its **firmware family**, not the name on the box. The beatXP app contains code for the two families below, and OpenBeat recognises both.

| Firmware family | Pairing, time, battery | Stats | Watch faces | Status |
|---|---|---|---|---|
| **GloryFit** (UTE) | Yes | Yes | Yes | **Works on a real beatXP Marv Neo** |
| **Moyoung** (DaFit) | Written | No | No | **Experimental.** Only run against a simulated watch. |

| Watch | Family | Result |
|---|---|---|
| beatXP Marv Neo, firmware `RH345LCV006213`, 240 × 280 | GloryFit | Works |
| Other GloryFit watches | GloryFit | Not tested. They may work, fully or partly. |
| Other beatXP watches | Either | Not tested |
| Watches from other makers | Other | Not supported unless they use one of these families |

**To find out about your watch,** open OpenBeat and tap **Find my watch**. Recognised watches are labelled `GloryFit` or `Moyoung`. The label is a guess made from the watch's Bluetooth broadcast. The real check happens on connecting, and an unknown device gets the message "This device is not a supported watch".

If you try another watch, please [report how it went](#contributing), including when it works.

## What has been tested

Tested in December 2026 with a beatXP Marv Neo and a Pixel 8a running Android 17, and on an Android 16 emulator without a watch.

| Area | Real watch | Emulator or automated tests | Not yet tested |
|---|---|---|---|
| Pairing, time, battery, firmware | ✅ | ✅ | |
| Steps, active time | ✅ synced | ✅ | Accuracy |
| Heart rate | ✅ synced | ✅ | Accuracy |
| Blood oxygen, blood pressure | ✅ synced | ✅ | Accuracy |
| Sleep | Only empty nights so far | ✅ with made-up data | A real night |
| Distance, calories | Calculated on the phone | ✅ | Accuracy |
| Standard face with a plain background | ✅ | ✅ | |
| Terminal face, with own prompt and colour | ✅ | ✅ | |
| Importing a face | ✅ | ✅ | |
| Exporting, duplicating, renaming, deleting | No watch needed | ✅ | On a real phone |
| Face with a photo, made in the app | | ✅ preview | On a watch |
| Face from the web editor, with a full-screen picture and an added font | ✅ | ✅ | Overlapping live parts on a watch |
| Dragged items | | ✅ preview | On a watch |
| AM/PM with the watch set to 24 hours | | | On a watch |
| Pinch to zoom a photo | | | Anywhere |
| Moyoung watches | | ✅ simulated watch | On a watch |
| Android 8 to 15 | | | Anywhere |
| Round or other screen sizes | | | Anywhere |

"Synced" means that real readings arrived and were understood. Nobody has compared them with medical or reference equipment.

There are 39 automated tests. They cover the messages of both firmware families, damaged and incomplete transfers, stat calculations, face layout and import. One checks that face files are byte for byte what the beatXP app makes from the same pictures.

## Known limits

- No notifications, calls, alarms, find my watch, weather or music control
- No firmware updates
- No live heart rate or alerts
- No workouts: the test watch had none stored, so their format is unknown
- No background sync. OpenBeat syncs while it is open.
- One watch at a time
- Custom faces cannot show seconds, year or battery percentage, or be animated. The beatXP app's face builder has no parts for these.
- Stats cannot be exported yet

Open work is listed in [TODO.md](TODO.md).

## Build and install

**Download:** get the APK from the [latest release](https://github.com/ExpertSunny/openbeat/releases/latest), open it on your phone and allow the installation when Android asks. You need Android 8.0 or later.

**Or build it yourself,** as described below. A build of your own is signed with a different key, so it does not install over the download, and the other way round.

**You need**
- JDK 17 or later (developed with JDK 21)
- Android SDK with platform 36, for example from Android Studio
- An Android phone with Android 8.0 (API 26) or later and Bluetooth LE

**With Android Studio:** open the project folder, let it sync, connect your phone and press **Run**.

**From the command line:** set `JAVA_HOME` to your JDK and `ANDROID_HOME` to your Android SDK. Then, in the project folder:

```sh
# Linux and macOS
sh gradlew assembleDebug

# Windows
.\gradlew.bat assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. With USB debugging on, install it with:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Building downloads Gradle and the libraries. The finished app itself never uses the network.

**Run the tests and lint:**

```sh
sh gradlew testDebugUnitTest lintDebug
```

Debug builds are signed with a key that belongs to your computer. An APK built on another computer will not install over yours, and uninstalling first deletes your data.

### Make a signed release

You need a key store with your own signing key (`.jks`, `.keystore`, `.p12` or `.pfx`). On Windows:

```powershell
powershell -ExecutionPolicy Bypass -File tools\release.ps1 -KeyStore C:\path\to\key.jks
```

The script runs the tests and lint, builds the release, asks for the key store password, signs the APK and verifies it. The result is `build/release/OpenBeat-<version>.apk`. If the key store holds several keys, add `-Alias name`.

On Linux and macOS, run `sh gradlew assembleRelease` and sign `app/build/outputs/apk/release/app-release-unsigned.apk` with `apksigner` from the Android build tools.

- **Keep the key store and its password safe, with a backup.** Without them you cannot publish updates that install over earlier releases.
- **Never commit them.** Git ignores these file types here, but keep the key store outside the project anyway.
- **A release does not install over a debug build,** because the keys differ. Uninstalling the debug build deletes its data.

## Using the app

1. **Disconnect the original app.** Force stop or uninstall beatXP, as the watch may not be found while another app is connected to it.
2. **Pair.** Open OpenBeat, allow the permission, tap **Find my watch**, then **Pair** next to your watch.
3. **Set up your profile.** In the **Watch** tab, enter height, weight, sex and step goal. Distance and calories stay hidden until you do.
4. **Sync.** This happens on connecting. The **Sync** button on the **Home** tab does it again.

Tap a card on the Home tab for details, and tap or drag on a chart to read its values.

## Watch faces

In the **Faces** tab, tap **New face** or an existing one. Changes are saved automatically. **Send to watch** replaces the custom or downloaded face on the watch. The built-in faces stay, but OpenBeat cannot bring back the face it replaced.

**Sharing:** use **Export** at the bottom of a face's page, and **Import** in the gallery. An example is in [`faces/`](faces). OpenBeat cannot import beatXP's own face files.

**With AI:** copy the instructions in [Make a watch face with AI](docs/make-a-face-with-ai.md) into an assistant, describe the face you want, and import the file it gives you. That page also documents the `.openbeat` format.

**Web editor:** for full control over every part, use the [web editor](#web-editor).

**How it works:** a face contains no code. It is a set of small pictures and a table that says what each one stands for and where it goes. OpenBeat draws the pictures, and the watch picks the ones that match the current time and readings.

## Web editor

**[Open the editor](https://expertsunny.github.io/openbeat/editor/)** to design faces in detail in your browser. Its source is in [`docs/editor/`](docs/editor). It exports `.openbeat` files, which OpenBeat 0.9.0 and newer can import.

- **Live parts:** hours, minutes, colon, AM/PM, weekday, day, month, steps, heart rate and battery. Each has its own place, font, size, colour or gradient, outline and glow. Digits can be stacked, words can be in any language, and you can use your own pictures for digits, words and battery levels.
- **Artwork:** up to 100 texts, images, icons, emoji and shapes, which can be turned and layered. Images can be darkened, recoloured and blurred. You can pick, drop or paste several at once.
- **Transparency:** for every colour, and for each layer as a whole.
- **Gridlines:** with adjustable spacing and optional snapping. They are never part of the face.
- **Preview:** shows the colours the watch can display, with your own test values, and how much of the watch's space the face takes.
- **Opens faces made in the app** too. Their fonts may look a little different, because the editor uses the fonts of your device.

It is made for 240 × 280 screens. Everything happens in the browser: the page has no server part, and its security policy blocks it from connecting to anything. The open face is kept in the browser until you replace it. An exported file contains the original layers, including whole pictures and any font files you added, so check the licence of a font before you share the file.

**Host it yourself:** the page is only static files, so any web host works. For GitHub Pages, open the repository's **Settings → Pages**, choose **Deploy from a branch**, then `main` and `/docs`. After a few minutes it is at `https://<user>.github.io/<repository>/editor/`.

**Run it on your computer:** with Python installed, run this in the repository and open `http://localhost:8000`.

```
python -m http.server --bind 127.0.0.1 --directory docs/editor
```

## Adding support for another watch

Most of the app does not know which watch it is talking to. Everything specific to a firmware family sits behind one interface, `WatchSession`:

```
UI  ->  WatchManager  ->  WatchSession  ->  GattLink  ->  watch
        scan, connect,    one class per     Bluetooth LE
        sync, retry       firmware family   read/write/notify
```

### Is it the same family?

Check this first, as it can save most of the work. With a Bluetooth LE scanner app, look at the services the watch offers:

| Family | Send commands to | Receive replies on |
|---|---|---|
| GloryFit | service `55ff`, characteristic `33f1` | service `55ff`, characteristic `33f2` |
| Moyoung | service `feea`, characteristic `fee2` | service `feea`, characteristic `fee3` |

- **GloryFit:** try the app as it is. If something is missing or wrong, the messages of that model probably differ slightly from those in [`Ute.kt`](app/src/main/java/onl/sunny/openbeat/protocol/Ute.kt). The face editor takes the screen size from the watch, but only 240 × 280 has been tried.
- **Moyoung:** pairing exists. Stats and faces still have to be added to [`Moyoung.kt`](app/src/main/java/onl/sunny/openbeat/protocol/Moyoung.kt), as in steps 4 and 5 below.
- **Something else:** add a new family with all the steps below.

OpenBeat only speaks Bluetooth LE. It has no support for watches that use classic Bluetooth, or that need system-level pairing or a secret key from their maker's servers.

### 1. Learn what the watch says

You need to know which bytes ask for something and what the reply means. Useful sources:

- The connection log in the **Watch** tab, which shows all traffic for a watch that OpenBeat can connect to
- Android's *Bluetooth HCI snoop log* (in Developer options), recorded while the original app talks to your own watch, and opened in Wireshark
- Existing open source projects and documentation for the same firmware

Change one thing at a time, such as walking 20 steps, and see which bytes change. Check the law where you live and the licences of anything you use. Do not add code, pictures or other files copied from a maker's app to this repository.

### 2. Add the family

Add an entry to `WatchProtocol` in [`GattLink.kt`](app/src/main/java/onl/sunny/openbeat/protocol/GattLink.kt), then use it in three places:

| Where | What it does |
|---|---|
| `open` | Creates your session |
| `fromCharacteristics` | Decides, once connected, whether this is your family |
| `fromAdvert` | Guesses the family while scanning, for the label in the list |

### 3. Write the session

Create a file next to `Ute.kt`. This is the minimum for pairing:

```kotlin
package onl.sunny.openbeat.protocol

import java.time.LocalDateTime

object Example {
    // Replace these with the ids your watch uses.
    val COMMAND_OUT = CharId(uuid16(0x1234), uuid16(0x1235))
    val COMMAND_IN = CharId(uuid16(0x1234), uuid16(0x1236))
    val BATTERY = CharId(uuid16(0x180f), uuid16(0x2a19)) // Standard Bluetooth battery level
}

class ExampleSession(private val link: GattLink) : WatchSession {
    override suspend fun initialise() {
        link.enableNotifications(Example.COMMAND_IN)
    }

    override suspend fun syncTime(now: LocalDateTime) {
        val command = byteArrayOf(0x01, now.hour.toByte(), now.minute.toByte()) // Made up
        link.write(Example.COMMAND_OUT, command, withResponse = true)
    }

    override suspend fun readInfo() = WatchInfo(
        batteryPercent = link.read(Example.BATTERY).firstOrNull()?.toInt(),
        firmware = null,
    )
}
```

- `readInfo` must return a battery level or a firmware version. OpenBeat treats that as proof that the watch answers, and gives up on the connection without it.
- Leave `screen` in `WatchInfo` as `null` until faces work. It is what opens the face editor.
- For watches that answer through notifications, `request` and `collect` in `UteSession` show how to wait for a reply with a timeout.

The watch can now be paired. Its stats show "Stats are not supported for this watch yet".

### 4. Add stats

Override `readHistory` and return a `WatchHistory` ([`History.kt`](app/src/main/java/onl/sunny/openbeat/protocol/History.kt)). Storage, charts and comparisons then work without changes.

- **`null` or an empty list:** `null` means that a transfer failed, and asks the user to sync again. If the watch does not have a sensor, return `emptyList()`.
- **Times** are the watch's own local time, without a time zone.
- **Steps** are per hour. If your watch reports them differently, convert them.
- **Sleep stages** must be translated to the four in `SleepStage`.
- **Bad data:** use the checksum if there is one, and drop impossible values such as a heart rate of 255.

### 5. Add watch faces

This is the largest part, and optional. Three things are needed:

1. Return a `WatchScreen` from `readInfo`, with the size, shape and largest face the watch accepts.
2. Build the file. [`Face.kt`](app/src/main/java/onl/sunny/openbeat/protocol/Face.kt) makes GloryFit files, and `FaceRenderer` in [`FaceDesign.kt`](app/src/main/java/onl/sunny/openbeat/ui/FaceDesign.kt) currently always uses it. Another family needs its own encoder, and `FaceRenderer` has to choose between them.
3. Override `sendFace` to transfer the file, reporting progress from 0 to 100.

Be careful here: a wrong file could leave a watch showing a broken face, or worse. Compare your files with known good ones before sending the first, and start with a plain face. Never experiment with firmware update commands.

### 6. Test without a watch

`GattLink` has no Android types in it, so a session can be tested on your computer against a fake watch that gives scripted replies. See [`ProtocolTest.kt`](app/src/test/java/onl/sunny/openbeat/protocol/ProtocolTest.kt) and [`HistoryTest.kt`](app/src/test/java/onl/sunny/openbeat/HistoryTest.kt). Please cover at least:

- The order of the first messages
- Each kind of reply, with made-up readings instead of your own
- A watch that does not answer, and a transfer that stops halfway

Then try it on the real watch, and add the model and firmware version to [Supported watches](#supported-watches).

## Project structure

OpenBeat is written in Kotlin with Jetpack Compose. Its only libraries are AndroidX, Compose and Kotlin coroutines.

| Path in `app/src/main/java/onl/sunny/openbeat/` | Contents |
|---|---|
| `protocol/` | What the watches say. No Android code. |
| `protocol/GattLink.kt` | Interfaces for Bluetooth and watches, and the list of families |
| `protocol/Ute.kt`, `protocol/Moyoung.kt` | The two firmware families |
| `protocol/History.kt` | Types for synced data |
| `protocol/Face.kt` | GloryFit watch face files |
| `ble/GattConnection.kt` | Android Bluetooth LE, one operation at a time |
| `ble/WatchManager.kt` | Scanning, pairing, reconnecting, syncing and sending |
| `stats/` | Database, daily summaries and profile |
| `ui/` | Screens, charts, and the face editor and gallery |

Tests are in `app/src/test`.

## Troubleshooting

| Problem | Try this |
|---|---|
| The watch is not found | Force stop the beatXP app, wake the watch, hold it close, and check that Bluetooth is on. |
| "This device is not a supported watch" | It uses another firmware family. See [Adding support for another watch](#adding-support-for-another-watch). |
| "The watch connected but did not reply" | Restart the watch and try again. |
| "Some data did not arrive" | Keep the watch close and tap **Sync**. |
| No distance or calories | Fill in height, weight and sex in the **Watch** tab. |
| A face is too big | Remove some items or use a plain background. |
| Sending a face fails | Keep the watch close and the page open, and send it again. |

For anything else, the **Watch** tab has a **Connection log** that you can copy.

> **Before you share a log:** it contains the raw messages from the watch, which include health readings and their times. Post only the lines that matter. The log is kept in memory and is gone when the app closes. Debug builds also write it to Android's system log.

## Contributing

Reports from other watches are the most useful help right now. Please include:

- Watch model, and the firmware version from the **Watch** tab
- Phone model and Android version
- What works and what does not
- The relevant lines of the connection log, after reading the warning above

For code changes:

- Run the tests and lint before opening a pull request.
- Add tests for new watch messages, with made-up readings.
- Say what you tried on a real watch and what you did not.
- If you change the settings of faces, update [the AI guide](docs/make-a-face-with-ai.md) and the [web editor](docs/editor) as well.
- Contributions are accepted under the same licence as the project, [GPL-3.0](LICENSE).
- **Do not add network access, analytics or accounts.** Changes that do will not be accepted.

## Disclaimer

- **Not a medical device.** Readings come from a consumer watch and can be wrong. Blood pressure is estimated without a cuff. Do not use any of it for medical decisions.
- **At your own risk.** OpenBeat relies on undocumented messages, worked out by studying the beatXP app and a real watch. It comes without any warranty.
- beatXP, Marv Neo, GloryFit, Moyoung and other names belong to their owners. They are used here only to say what OpenBeat works with.

## Licence

Copyright (C) 2026 OpenBeat contributors

OpenBeat is free software under the [GNU General Public License, version 3](LICENSE) (`GPL-3.0-only`). You may use, study, change and share it. If you distribute it, changed or not, you must also make the source code available under the same licence. It comes without any warranty.

The libraries it uses keep their own licences.
