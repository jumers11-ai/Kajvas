# VAGEDCSuite+ for Android

An Android port of **VAGEDCSuite+** — the EDC15 map editor, live logger and ECU flasher — built around a
pure-Kotlin core translated from the original C# (WinForms) sources.

**You build the APK yourself** (see *Building* below). Nothing here was compiled against the real Android libraries,
because this port was produced in an environment without access to Google's Maven repository; GitHub Actions does that
part for you on the first push.

---

## ⚠ Read this before you connect anything

* **Writing an ECU can destroy it.** An interrupted write leaves the EDC15 without a working program. A phone is a
  worse host for a flash write than a laptop: it can run out of battery, the USB-OTG plug can work loose, and Android
  can kill an app in the background. The app holds a foreground service and a wake lock for the whole session, but
  that cannot save you from a plug that falls out.
* Keep a **battery charger on the car** and do not let the engine, ignition or phone lose power during a write.
* **Always read and save the original image before writing anything**, and keep that file.
* **Correct the checksums after every edit** (File screen → *Correct*). EDC15 misbehaves on a bad checksum.
* Recovery mode exists for a soft-bricked ECU, but a failed write can also need bench tools (boot mode) that this app
  deliberately does not implement.

The flash code is a port of [kw1281test](https://github.com/gmenounos/kw1281test)'s EDC15 support, byte for byte, but
**no part of this port has been tested against a real ECU** — only against simulated ECUs in the core's self-tests.
Treat the first read as an experiment, on an ECU you can afford to lose, and do not write until a read works reliably.

---

## What it does

| Screen | What you get |
|---|---|
| **File** | Open a 512 KB EDC15P `.bin`, see the Bosch / part / software numbers and the detected maps and code blocks, verify and correct checksums, apply or remove the **fast-diag patch** and the **hot-start fix**, save as a new file, undo/redo. |
| **Maps** | Every detected map grouped by category, with search, a code-block filter, hidden maps, and the Tuning shortcuts of the Windows ribbon (driver wish, SVRL, PID boost maps, BIP, switches). |
| **Map editor** | The table with the original's heat colouring, axis headers with real units, cell selection by long-press and drag, `+/−`, `×%`, set, smooth (linear and proportional), zero/max, hex / decimal / converted views, per-map undo, and **map trace** in two forms: *live* — while a session runs, the cell the engine is in right now is ringed and the recent path shaded — and *from a log*, where a recorded VCDS drive is drawn over the map, every cell it ever reached tinted, with a time cursor you scrub from the log viewer. |
| **Live** | Connects to **controller 01 — Engine** over the KKL cable and shows its identification. Measuring blocks are picked from a list that carries each group's channel names (and any group can be added by number), then read in turn — standard KW1281 groups and the **fast group 96** of a patched ECU. Parameters are ticked individually from a list showing the live value and min/max, the ticked ones are charted, and the run records a **VCDS-style CSV** you save as a file, with markers. |
| **ECU** | Read the full 512 KB flash and write an image back over KWP2000 with the RAM loader, with variant and speed options, per-sector or full writes, verification and recovery mode. |
| **Tools** | Hex viewer/editor, VCDS log viewer (chart, per-channel stats, a time cursor and the map-trace controls), EOI calculator, injector-duration extrapolation, VIN decoder, hidden-map editor. |

## Hardware

A **KKL / "dumb" K-line cable** (FTDI FT232R, CH340, CP210x or PL2303) plus a **USB-OTG adapter**. The app asks for
USB permission the first time the cable is plugged in. Bluetooth and Wi-Fi ELM327 adapters are **not** supported: the
EDC15 protocols here need direct control of the line (5-baud wake-up, break pulses, exact timing), which an ELM327
firmware does not give you.

## Building

### GitHub Actions (no tools needed on your side)

1. Create a repository and push this folder to it (`main` or `master`).
2. The workflow in `.github/workflows/android.yml` runs on every push. Open the **Actions** tab, wait for
   *Android APK* to finish, and download the **VAGEDCSuitePlus-Android-debug-apk** artifact.
3. Unzip it and install the `.apk` on the phone (allow "install from unknown sources" for your file manager).
4. Pushing a tag that starts with `v` (e.g. `git tag v0.1.0 && git push --tags`) also attaches the APK to a GitHub
   release, which is an easier link to install from on the phone.

The debug APK is signed with the standard debug key — fine for your own phone, not for distribution.

### Locally (Android Studio)

Open the folder, let Gradle sync, then *Build → Build APK(s)*, or `./gradlew :app:assembleDebug`.
Requires JDK 17 and the Android SDK (compileSdk 35). Minimum Android version: 8.0 (API 26).

## Layout

```
core/     pure Kotlin/JVM, no Android dependencies — the translated logic
  parser/     EDC15P map detection (port of EDC15PFileParser.cs, ~6.7k lines of C#)
  checksum/   EDC15P checksum verify/correct
  patch/      fast-diag patch, hot-start fix, program families, hidden maps
  map/        map data layer: tables, edit operations, live trace, tuning shortcuts
  kline/      live K-line: KW1281 / KWP2000 sessions, fast groups, CSV recorder
  flash/      KWP2000 + RAM loader: flash read/write, EEPROM, sector checksums
  calc/       EOI calculator, injector-duration extrapolation
  logs/       VCDS CSV log parsing
  session/    an opened image with undo/redo
app/      the Android app (Jetpack Compose) and the USB-serial transport
tools/    run-selftests.sh — runs the core's self-tests with a standalone kotlinc
```

### Self-tests

The core carries its own tests (simulated ECUs for the K-line and loader protocols, synthetic images for the parser,
checksums and patches). They are plain `main()` programs so they need no test framework:

```bash
KOTLINC=/path/to/kotlinc tools/run-selftests.sh
```

All of them pass. What they cannot prove is behaviour against real hardware — see the warning above.

## How it was checked, and what that is worth

* The **core** is covered by its own self-tests (above): simulated ECUs for the KW1281 / KWP2000 / RAM-loader
  protocols, synthetic images for the parser, checksums and patches. All pass.
* The **app layer** could not be compiled against the real Compose here (blocked repository), so it was type-checked
  against hand-written stubs and then reviewed three times — for Compose/Android API correctness, for flash-path
  safety, and once more after the fixes. That found and fixed, among others: a build-breaking `remember` inside a
  `LazyColumn`, a foreground service that could kill the process mid-write on Android 14+, a theme change that
  detached the Stop button from a running write, a USB connection leak that blocked the retry which recovers a
  soft-bricked ECU, and a read loop that dropped bytes at high baud rates.
* What none of that proves: **behaviour against real hardware**. The first read on a real ECU is still the first
  real test this code has ever had.

## What was left out

Deliberately not ported: EDC16/EDC17, MSA and Marelli support, the EEPROM *boot-mode* variants (bench-only), XDF
export, Excel/report export, and the Windows dashboard's tile editor. The parser's map detection and the EDC15P
checksum code cover EDC15P only, as the original's Android-relevant path does.
