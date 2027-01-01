# Seat Presets

Pre-alpha Android app for two favourite driving presets on BYD DiLink 5.
Dark matte cards, editable driver names, preset backups and an optional home panel.

## Load a preset

**Experimental physical movement.** Stay in P with the parking brake applied, driver door closed and travel clear. Keep the physical controls ready. Check the seat and mirrors before driving. The owner reported successful seat loading. Check mirror behavior separately on your firmware.

1. In Settings, use **Set up seat access** if shown. Enable **Allow seat movement** when ready.
2. Choose **Save position** or hold the seat image on a saved card to save independent seat and available mirror coordinates. Compatible typed captures from 0.1.18 onward still work.
3. Choose **Load seat** on a saved card. When all four mirror readings were saved, choose **Mirrors** and confirm **Mirrors only** or **Seat and mirrors** for that request. The home panel and child-lock shortcuts move only the seat.
4. Use **Stop** to cancel. Each changed axis gets one held direction, followed by release and a settled position check. A reading in range does not confirm physical completion. The app never retries a stopped load or reverses to fix overshoot.

No native memory slots are written. Startup, updates and phone identity never trigger a load. The [movement contract](docs/SEAT-RECALL-CONTRACT.md) covers timing, feedback and field limits. [Release notes](docs/RELEASE-0.2.1.md) cover the UI changes.

## Driver setup (experimental)

Open **Driver setup** below either favourite. Choose HUD height, angle, brightness, cluster navigation or a phone app. **Read current settings** fills available display values. Review the rest, then **Save**. Saving only updates the local profile. **Leave as is** skips a field.

Use **Apply** then **Apply now** to try the saved preferences in P with the parking brake applied. Check the results in BYD. Seat and mirrors stay still. Optionally enable **Apply after loading the seat** to change the main button to **Load driver**. This runs setup once after a successful in-app seat load. Panel, child-lock and mirror actions stay separate.

Selecting a paired phone requests a change to BYD’s favourite phone and a Bluetooth connection. Android Auto and CarPlay open their respective apps. BYD may keep an active session. The app never forces a disconnect. Clearing the preference stops future requests. To undo an applied change, use BYD settings. Compatibility needs a parked check. See [driver setup](docs/DRIVER-SETUP.md).

## Install

Download the **live** APK from [Releases](https://github.com/luads/byd-auto-seat-preset/releases)
and install it through the car's file manager or ADB. The **demo** APK is for emulator/UI exploration.
These are separate apps. Existing debug builds use a different signing key: export presets before
uninstalling once and installing the public build. Import the backup afterwards. Later public
updates keep the same signing key and preserve data.

## Setup and updates

Rename drivers in Settings. Enable the app in BYD's autostart manager.
In **Settings → Startup**, check **Car startup settings**. Enable **Restore connection after restart** to let the app restore its local connection when BYD clears it. This switch is optional.
The optional home panel requires one-time home access setup. ADB must already be enabled through
your trusted setup route; approve Android's debugging prompt if shown.

Check updates in Settings. APKs are checked for checksum, package, newer version and matching
signature. **Install updates automatically** is off by default and uses the app's local ADB access.
Without that access, use the Android installer option. Checks run while the app is naturally alive;
there is no always-on update worker, VPN, wake lock or wakeup alarm.

If the panel or shortcuts disappear after restart, check **Settings → Home panel**. Use **Reconnect home panel** if shown. **Developer tools → View setup log** shows startup, observer and connection status.

The live app uses a floating home panel. Compact and Full keep both favourites tappable. Drag the header to move it. Close hides the panel until the next park or service restart. Switch it off in Settings to disable it. Standard Android widget setup and the old trial screens are removed.
The optional home panel stays visible on home while P is reported, without a preview timeout.
It hides when another window opens, the screen turns off or gear becomes non-P/unknown.
Panel taps and opt-in child-lock doubles use the same recall controller as the app. Stop is available in the app and panel while loading; another recognized child-lock double cancels an active load. File backup is a developer
tool on supported devices. Sharing was removed because the car has no usable share targets.
Presets and keys stay private on the device; exported preset backups contain personal data.

Developer tools has the read-only **Seat feedback** comparison, confirmed single-axis **Seat trials**, **Set up vehicle readings**, **Inspect saved positions** and **View private report**.
New captures retain per-axis source and sample/cache timestamps; none establishes verified ECU freshness. Legacy coordinates are preserved. SDK signatures are kept in a separate bounded private inventory and included only in explicit diagnostic transfer.
The private report records capture attempts, persisted save readback, request origins, raw P/parking-brake
checks, child-lock state changes and failure causes. It is capped at 180,000 characters and is separate
from setup logs. Early pending memory cannot survive process death. Developer tools also has **Trusted ADB Lab certificate** and **Send diagnostics to ADB Lab**.
Set the trusted Lab signing certificate SHA-256 from your trusted build first. It is blank by default.
The installed Lab certificate is checked on every transfer. The owner confirms private seat readings,
preset IDs, timing and failures before a bounded JSON snapshot is passed to Lab. Lab shows another
preview and confirmation before any Telegram upload. No preset backup or setup log is included. The log-only payload drops whole lines with sensitive identity/credential labels, VIN-shaped values, MAC addresses or key material, and reports the number omitted.
This action uses a separate process-owned export worker, so a stalled OEM inspection cannot queue the export behind it. Only one preparation runs at a time, including across Activity recreation. Leaving Settings cancels the eventual handoff. This action does not read the vehicle or change movement settings. The separate credential-protected,
non-exported diagnostic provider grants one read of one random snapshot, unlinks/revokes it after open,
and rejects expired snapshots after five minutes when next accessed. Temporary copies are also removed
when clearing the private report. Only live Seat Presets supports this transfer.
Flush failures, buffer drops and export byte truncation are warnings, not successful complete captures.
Earlier rotated history and pending memory lost on process death cannot be recovered.
The filter does not recognize arbitrary unlabelled personal text in old free-form errors; review the private preview before sending.

## Development

OpenJDK 21 and Android SDK 34:

```sh
./gradlew test assembleDemoDebug assembleLiveDebug lintDemoDebug lintLiveDebug
```

Public releases use a private stable keystore, outside the repo. See scripts/release.sh.
See [startup safeguards](docs/STARTUP.md), [home integration](docs/HOME-INTEGRATION.md),
[vehicle validation](docs/LIVE-SEAT-VALIDATION.md) and [validation notes](docs/VALIDATION.md).

See [parked trial instructions](docs/FIELD-TRIALS.md) before testing movement.

The optional single-pulse trial can save an owner-confirmed numeric direction per axis and firmware. Stale, flat, coupled or unusually large changes are not accepted as direction evidence. This changes no preset coordinates, and the loader never learns/reverses direction automatically after an unexpected step.
