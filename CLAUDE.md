# CWAF Project Instructions

> **Placeholders.** This file is written for any contributor's machine.
> Substitute your own values wherever you see `<…>`:
> `<mac-checkout>` / `<windows-checkout>` — your clone of this repo;
> `<jdk17-home>` — the home of a JDK 17 install;
> `<phone-serial>` — your phone's serial from `adb devices`;
> `<android-sdk>` — your Android SDK root.
> Machine-specific notes (paths, serials, rig quirks) belong in an untracked
> `CLAUDE.local.md`, not here.

CWAF is a fork of the FT8AF / RTTYAF Android app: it keeps that family's shared
radio chassis and swaps in a **CW (Morse) modem**. The active platform is
**Android** (the nested `cwaf/` Gradle project). `desktop/` and `ios/` are
inherited FT8-era ports, not yet ported to CW.

## Layout

- **CW modem (pure Kotlin):** `cwaf/app/src/main/kotlin/radio/ks3ckc/cwaf/cw/`
  — `Morse`, `CwConfig`, `CwEncoder`, `CwDecoder` (with `CwToneTracker` and
  `CwTimingEstimator`), `CwEngine`, `CwSidetonePlayer`, `SimpleFft`.
- **CW UI:** `cwaf/app/src/main/kotlin/radio/ks3ckc/cwaf/ui/cw/` — `CwafApp`,
  `OperateScreen`, `TrainerScreen`, `CwScreens`, `CwNavBar`, `CwTrainer`.
- **App namespace:** Kotlin is `radio.ks3ckc.cwaf.*`; `applicationId` is
  `radio.ks3ckc.cwaf`.
- **Shared radio backend (reused, DO NOT rename):** the Java packages under
  `com.k1af.ft8af.*` (rigs/CAT, `wave/` audio, `ft8transmit/`, `database/`,
  logging, maidenhead) and the `namespace 'com.k1af.ft8af'`. This namespace is
  wired into JNI symbol names (`Java_com_k1af_ft8af_…`) and the generated R
  class, so renaming it breaks the native link for no user-visible gain. It is
  the vendored "common radio library" shared across the AF family.

> **Native code is present.** Unlike an earlier claim in the inherited template,
> `cwaf/app/src/main/cpp/` (libusb + USB-audio capture + the vendored FT8 DSP) is
> tracked and built into `libft8af.so` via `externalNativeBuild`. The CW modem
> itself is pure Kotlin, but the app still loads the native lib for the USB-audio
> TX path and rig control, so a fresh checkout needs the NDK/CMake toolchain.

## Workflow

Every work item goes through a feature branch and a PR to `main` — no direct
commits. Prefer a git worktree per task:

```
git worktree add ../cwaf-<short-task-name> -b feat/<task>
```

## Testing

**Every new code path needs a unit test.** Pure modem/logic (`cw/`, `CwTrainer`,
wordmark/settings helpers) is unit-testable with JUnit4 + Truth and **no
Robolectric**; add `@RunWith(RobolectricTestRunner::class)` only when the code
touches Android/Play-Services types. Extract decision/geometry logic out of
`@Composable`/`DrawScope` into plain `internal` functions and test those.

Tests live in `cwaf/app/src/test/` (Kotlin under `.../kotlin`). Run from the
`cwaf/` dir:

```
# macOS (needs JDK 17)
export JAVA_HOME=<jdk17-home>
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests "*CwModemTest"

# Windows
cmd.exe /c "gradlew.bat testDebugUnitTest"
```

The modem test (`radio.ks3ckc.cwaf.cw.CwModemTest`) is the reference: Morse-table
checks, encoder→decoder round-trips at several WPM, odd-chunk streaming, light
noise, squelch, and the TX helpers. `CwOffAirTest` is its off-air counterpart:
the decoder against simulated band conditions from the test-side `CwChannelSim`
(noise, a sender off the tone and at another speed, hand-sent timing, fading, a
neighbouring station, receiver AGC).

## Build & Deploy

AGP 8.7.3 / Gradle 8.9 want **JDK 17** (`sourceCompatibility`/`jvmTarget` 17).
From the `cwaf/` dir:

```
# macOS
cd cwaf && JAVA_HOME=<jdk17-home> ./gradlew assembleDebug
adb -s <phone-serial> install -r app/build/outputs/apk/debug/app-debug.apk

# Windows (picks up the Android Studio JBR)
cd cwaf && cmd.exe /c "gradlew.bat installDebug"
```

`installDebug` installs to every attached device; target the phone explicitly
with `adb -s <phone-serial>` when an emulator is also attached.

## Releasing

A merge to `main` is not a release. To publish a version, push an
`android-v<version>` tag:

```
git tag android-v1.2.0 && git push origin android-v1.2.0
```

`.github/workflows/android.yml` builds the signed APK and attaches it to a
GitHub Release as `CWAF-1.2.0.apk`. Details, the signing secrets it needs, and
when it also publishes to Play: `docs/release-pipeline.md`.

## Debug logs

The app writes a structured event log to
`/sdcard/Android/data/radio.ks3ckc.cwaf/files/debug.log` via `fileLog()` in
`ComposeMainActivity.kt`. Pull it with:

```
adb -s <phone-serial> pull /sdcard/Android/data/radio.ks3ckc.cwaf/files/debug.log /tmp/
```

## Rig handoff

One rig, several ks3ckc apps (FT8AF, SSTVAF, RTTYAF, JTTYAF, CWAF): the app in
front of the operator owns it. `com.k1af.ft8af.handoff.*` is FT8AF's handoff
ported here. **`RigHandoffProtocol`'s actions, extras, timings and
`FAMILY_PACKAGES` are the wire contract and must stay identical in every app**;
each sibling on the list must also be declared under the manifest's `<queries>`
(`ManifestRigHandoffQueriesTest` checks that).

CWAF differs from FT8AF in one way: it has no foreground service, so once
Android has frozen its background process it cannot count on hearing a
sibling's request. It therefore lets go of the rig on its own
`RigHandoffController.BACKGROUND_RELEASE_DELAY_MS` (5 s) after leaving the
foreground, never in the middle of an over, and takes it back in `onStart`. A
release closes the CAT link (USB, Bluetooth or network), gives up the Bluetooth
hands-free (SCO) audio link and the direct-USB audio claim; `RigHandoffGate`
keeps every auto-reconnect path shut until the rig is taken back. The wiring is
`RigHandoffWiring.kt` (lifecycle) and `MainViewModel.*ForHandoff` (radio layer).

## CW TX path

CWAF keys the rig by playing a pre-rendered on/off-keyed tone through the shared
**keyed-audio transmitter** (`FT8TransmitSignal.transmitKeyedAudio(pcm, rate)` /
`stopKeyedAudioTx()` / `mutableIsKeyedAudioTransmitting`) — the mode-neutral
rename of the plumbing RTTY TX introduced. `CwEngine.transmit()` builds the
waveform at the sound-card rate (`GeneralVariables.audioSampleRate`), not the RX
rate, so the tone plays at the correct pitch. Keying a single audio tone through
SSB produces real CW on the air (the fldigi approach); the same buffer drives the
in-app trainer sidetone, but the trainer plays it through `CwSidetonePlayer`
(speaker only, **no PTT**) so practice never transmits.

Because the tone is keyed through USB, the signal is on **dial + tone**. The
chassis (`GeneralVariables.band`, the saved `bandFreq`, everything sent to the
rig) works in dial frequencies; the Operate screen shows the signal's frequency
with the dial under it, and band picks and the dial steppers are worked out on
the signal's frequency. The conversion lives in `ui/cw/CwOnAir.kt`; keep it in
the UI.

## CW RX path

`CwDecoder` is built for off-air signals. It mixes the audio down around the
configured tone, and a `CwToneTracker` finds the station within
`CwConfig.CAPTURE_RANGE_HZ` (±100 Hz) of it and measures the noise beside it; a
narrow detector then follows that station, and a `CwTimingEstimator` works its
speed out from the marks and gaps heard, so `CwConfig.charWpm` is only where
the decoder starts. The squelch opens on a tracked station standing a margin
over the measured noise floor. The decoder runs about 0.2 s behind its input;
call `finish()` when a buffer is all there is.

When changing the decoder, measure before and after with the bench — it writes a
table of error rates over some forty simulated conditions to
`app/build/cw-bench.txt` — and pin anything newly handled in `CwOffAirTest`:

```
CW_BENCH=1 ./gradlew testDebugUnitTest --tests "*CwDecoderBench"
```

Known limits: all of this is tuned against the simulator, not recordings; copy
falls apart below about −7 dB SNR (2.5 kHz); a station that drifts out of the
±100 Hz window is lost; two stations inside the window are not separated (the
stronger wins); a run of marks that is no character in `Morse.TABLE` — a
run-together `SK`, say — prints nothing.
