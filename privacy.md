# Privacy Policy

**CWAF**
Last updated: December 5, 2026

The full policy is published at [cwaf.app/privacy](https://cwaf.app/privacy). This file is a summary for people reading the source.

## What the app does with your data

- **No accounts, ads or analytics.** CWAF has no sign-in, no advertising SDKs, no analytics SDKs and no crash-reporting SDKs. We do not receive any data from the app.
- **Microphone.** Audio from the phone's microphone or a connected audio interface is processed in memory on your device to decode Morse code and draw the waterfall. It is not recorded or uploaded.
- **Location.** The app declares no location permission. It does not request or use your location.
- **Callsign.** The callsign you enter in Settings is saved in the app's local settings database. It goes out on the air inside the CW you choose to transmit. The app does not send it to us or to any online service.
- **Contact log.** Contacts you log are saved in the app's local database on your device until you delete them or uninstall the app. They are not uploaded. If you export the log (version 0.6.0 and later), the file goes only to the place you save it or the app you share it with.

## Network

- At launch the app sends one NTP time request to `time.windows.com` to measure your clock's offset.
- The radio code CWAF shares with its sibling apps includes PSK Reporter, QRZ.com, Cloudlog / Wavelog and Parks on the Air integrations. PSK Reporter upload is switched off in code in this app. The others need credentials, and CWAF has no screen to enter them, so nothing is sent.
- Version 0.4.0 and earlier start a small web server on port 7050 while the app is open. It has no password, and other devices on the same network can load pages built from the app's local database, which includes your callsign. Later versions do not start it.

## Children

CWAF is not directed at children under 13, and we do not knowingly collect personal information from anyone.

## Open source

CWAF is open-source software under the MIT License. The source is at [github.com/patrickrb/cwaf](https://github.com/patrickrb/cwaf).

## Changes

If this policy changes, the updated version is posted at [cwaf.app/privacy](https://cwaf.app/privacy) with a new date, and this summary is updated to match.

## Contact

Questions about privacy: open an issue on the [GitHub repository](https://github.com/patrickrb/cwaf/issues).
