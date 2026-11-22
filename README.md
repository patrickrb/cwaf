# CWAF

**CW (Morse code) on Android — listen, send, learn.**

Part of the "AF" radio app family ([FT8AF](https://github.com/patrickrb/FT8AF), RTTYAF, SSTVAF …), CWAF brings Morse code to your Android phone or tablet. Drive your radio over USB CAT + audio, copy CW off the band in plain text, and send CW by typing — no straight key or paddle required.

And if you don't know Morse yet, CWAF is built to get you there: a decoder that turns code into text, an encoder that turns text into code, and a Koch-method trainer to learn to copy by ear.

---

## What CWAF does

### Receive / decode
- **Live CW decoder** — a tuned tone detector with self-calibrating element/gap
  timing reads dits and dahs off the air and prints plain text, adapting to the
  sender's speed.
- **Waterfall** with a keying-tone cursor so you can see where to tune.
- Adjustable **WPM** and **sidetone pitch**.

### Transmit / encode
- **Type-to-send keyer** — type (or tap a macro) and CWAF keys the message as
  CW through the rig. Keying an audio sidetone through SSB puts real CW on the
  air (the same approach fldigi uses), so no external keyer is needed.
- Programmable **macros** with `{CALL}`, `{MYCALL}`, `{RST}` and prosign
  (`{AR}`, `{SK}`, `{BT}`, `{KN}`) substitutions.
- Raised-cosine keying envelope to keep the signal click-free.

### Learn (for operators who don't know CW)
- **Trainer** — a Koch-method "listen & copy" drill: CWAF plays random character
  groups at a character speed you choose (with Farnsworth spacing), you type what
  you hear, and it scores your copy.
- **Text → Morse** — type anything to see its dit/dah pattern and hear it.
- All trainer audio is a local **sidetone** — nothing is transmitted.

---

## Architecture

CWAF is a fork of the FT8AF / RTTYAF Android app. It reuses that family's shared
"radio chassis" wholesale — CAT rig control, USB audio, the QSO logbook, the
Compose UI scaffolding and theme — and swaps in a **CW modem** in place of the
FT8/RTTY one:

- **CW modem (pure Kotlin):** `cwaf/app/src/main/kotlin/radio/ks3ckc/cwaf/cw/`
  — `Morse`, `CwConfig`, `CwEncoder`, `CwDecoder`, `CwEngine`, `CwSidetonePlayer`.
- **CW UI:** `cwaf/app/src/main/kotlin/radio/ks3ckc/cwaf/ui/cw/` — Operate,
  Trainer, Macros, Log, Settings.
- **Shared radio backend (reused, unchanged):** the Java packages under
  `com.k1af.ft8af.*` (rigs, audio, logging, database) and the native
  `libft8af.so` (libusb + USB-audio capture). This is vendored source, not a
  published library — see `AGENTS.md`.

The engine keys the rig through a mode-neutral "keyed audio" transmitter
(`FT8TransmitSignal.transmitKeyedAudio`), so the same proven TX path that RTTY
used carries CW.

> **Platform note:** Android is the active platform. The `desktop/` (Tauri) and
> `ios/` (SwiftUI) directories are inherited FT8-era ports carried along from the
> fork; they are **not yet CW** and are lower priority.

---

## Build

Needs **JDK 17** and the Android SDK. From the `cwaf/` project directory:

```bash
cd cwaf
JAVA_HOME=<jdk17-home> ./gradlew assembleDebug      # build
JAVA_HOME=<jdk17-home> ./gradlew installDebug       # build + install to device
JAVA_HOME=<jdk17-home> ./gradlew testDebugUnitTest  # unit tests (pure DSP, etc.)
```

On Windows use the wrapper: `cmd.exe /c "gradlew.bat …"`.

See `AGENTS.md` / `CLAUDE.md` for the full contributor workflow.

---

## Thanks

Built on the shoulders of the FT8AF family and, through it, **FT8CN** by BG7YOZ
and N0BOY. 73.
