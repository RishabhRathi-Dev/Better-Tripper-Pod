# Better Tripper Pod feature roadmap

The roadmap's application features are implemented in one shared Kotlin/Compose app. Debug and release expose the same controls, diagnostics, permissions, and bundled fixtures; their package ID, signing, debuggability, and optimization differ conventionally. Physical compatibility remains evidence-based. Google Maps owns routing, stops, voice, and alerts; the companion owns its Pod connection, approved display output, heading sources, clock, and appearance.

**Integrated architecture agreed on 6 December 2026:** the shared feature source
is packaged inside patched Maps, reached through its Pod button. Unrooted operation,
no Frida, no Maps Platform keys, and feature parity remain requirements. Existing
Google Play services remain the first target. The guarded following-arrow source
additions postdate r4 and have not yet been built or tested at this update; r4
results cannot validate them. See the [full integration record](maps-full-integration.md)
for subsequent artifact/test status and the [decision and continuation handoff](patched-maps-handoff.md)
for the remaining emulator and physical gates.

| Feature | Implemented behavior | Remaining acceptance evidence |
| --- | --- | --- |
| Compose and Material 3 | Shared launcher, setup, Maps/Pod controls, stop editor, settings, and diagnostics. | Phone accessibility, large text, rotation, and lifecycle checks. |
| Maps input and attachment | Search, direct launch, local shared-place review, active-trip attachment, and optional one-shot detection of the next trip. | Target Maps version/layout, long legs, lock screen, and cancellation. |
| Live Pod mirror | Separately approved Maps cues and confirmed Pod glyphs, typed writes, setup, and same-peer recovery. | Pairing cue, firmware rendering, sustained workload, native-clock return, and audio baseline. |
| Following maneuver | Source path for an atomic current/following pair, optional secondary-slot encoding and separate selected-Pod slot approval. Missing or withdrawn following data preserves an eligible current turn. | New source builds/tests, native Maps advancement and each target small-slot glyph, Day/Night rendering and visibility behavior. R4 predates this output path. |
| Multi-stop trips | Ordered editor; simulated continuity; explicit same-trip confirmation after uncertain live replacement preserves attachment generation. | Target automatic continuity evidence, edited/skipped stops, final arrival, and offline/two-wheeler behavior. |
| Symbols and corrections | 32 typed maneuvers, per-glyph Pod confirmation, profile-scoped custom cue mappings with review/disable/remove/reset. | Each real cue's meaning and physical glyph, including roundabout direction/exit. |
| Offline preparation | Local checklist, coordinate handoff, local notification/BLE path, and offline-driving test tooling. | Downloaded Maps/voice, fresh offline routing, spoken prompts, and physical rendering. |
| Idle Compass | GPS course is the default for bag/pocket use. Optional mounted magnetic mode has assisted calibration without a typed heading and session confirmation. Explicit source choices persist. | Mounted heading quality, interference, locked-screen delivery, battery cost, rendering, and fallback. |
| Auto-connect and clock | Foreground/presence opt-ins, bounded connection attempts, setup sync, coalesced manual/time-change sync deferred to clock mode. | Target association/ignition timing, background delivery, clock phases, and retry workload. |
| Appearance | Persistent color palettes and one automatic local-time Day/Night policy for companion screens and Pod frames. | Palette accessibility, physical day/night on each screen, and timed transitions. |
| Power and diagnostics | Event-driven parser, paced/coalesced writes, bounded redacted report, and paired emulator profiling. | Repeated phone/Pod energy and accepted-update-to-render measurements. |

No external API integration is included. Google Places autocomplete, API-key search, cloud routing, and automatic remote short-link resolution are excluded. Existing Maps app handoffs remain available without those services.

## Application UI in Jetpack Compose

**Pod controls** and **Tests and diagnostics** have separate launcher tabs in both variants. A remembered ready Pod can switch between navigation and parked bench controls on the same foreground link. A maneuver card shows the accepted symbol and step distance. Appearance and Maps settings use the shared Material 3 theme.

State and user actions are separate: rotation, returning from Maps, and recomposition do not relaunch an intent, resubmit a PIN, or restart a stopped connection. Destination/share drafts and PINs stay in memory. Test large text, screen-reader labels, keyboard insets, and one launch per explicit action. See the [implementation boundaries](implementation.md).

## 1. Google Maps online, offline, audio, and symbols

- **Search / direct navigation:** Search opens Maps for the rider to choose a place. Direct navigation hands a reviewed address or validated coordinate to Maps with an explicit mode. Maps search has no selected-place callback. No unavailable two-wheeler route silently falls back to driving.
- **Shared places:** The exported `ACTION_SEND` text entry accepts bounded recognized text/Maps shapes and presents an editable draft. A separate confirmation applies it; another explicit action launches Maps. Unknown URLs, arbitrary payloads, and file/content URI reads are rejected. Recognized shortened Maps links can be opened explicitly in Maps but are never resolved over the network by the companion.
- **Attach:** Notification access permits inspection of one active Maps navigation source. An unreadable or old cue can leave attachment waiting. Only a fresh, approved maneuver and its step distance reach the Pod. Rerouting, loss, or ambiguity clears pending output.
- **Next trip:** The user can opt in to one process-local detection of the next Maps trip. It is not restored after process death and cannot start BLE, launch Maps, or grant live output approval.
- **Expanded symbols:** Straight/left/right/destination, sharp/slight/keep/exit arrows, both U-turn directions, and exits 1–9 for both roundabout directions are typed. A physical confirmation is required per symbol and intended slot for the selected Pod. A cue correction still needs a valid step distance and matching profile; it cannot authorize an unverified glyph. Bottom-line fields stay blank.
- **Following arrow:** The integrated publisher supplies the maneuver after the current turn in one atomic snapshot. It must share the current cue's original-age boundary and retain its own semantic and small-slot rendering approval. Keep/exit left uses `2B`, right uses `2C`; other typed candidates follow the documented families. Expiry or revocation blanks this slot while retaining a valid current turn. The notification adapter has no following input and leaves it blank. Daytime bench confirmations do not prove night rendering or a firmware-enforced 100 m threshold.
- **Audio:** The companion passively reads notifications and uses BLE display writes. It does not request audio focus, speak, capture a microphone, change volume/routing, or dismiss Maps notifications. Compare Maps alone and bridged on phone and helmet output with voice, alerts-only, mute, media ducking, lock screen, retries, and Stop.
- **Offline:** The local preparation checklist reminds the rider to download an unexpired route-covering Maps area and voice, choose coordinates/driving, and test routing, voice, notifications, and Pod separately. The app cannot download Maps data or guarantee offline routing. Test both a new offline trip and network loss after an online start; offline multi-stop and two-wheeler behavior have independent checks.

The recorded emulator continued an already calculated route without network. That is evidence for continuation on that profile, not a successful fresh offline start with downloaded areas or target-phone voice. See [Maps observations and driving checks](maps-adapter.md).

## 2. Compass in idle mode

Idle means a ready user-authorized Pod connection with no confirmed active or pending Maps route. Output priority is **valid navigation → eligible idle Compass → native clock**. Waiting for Maps, rerouting, unreadable guidance, listener loss, and stopovers do not count as idle. The source stops sampling while navigation is active or the Pod is retrying; Stop, mode change to bench, feature disable, and required authorization loss end its session.

**Bag / pocket (GPS)** is the default when no explicit source preference has been saved, even on phones with magnetic sensors. An explicit choice of magnetic or GPS heading is preserved. **Mounted phone (magnetic)** is optional on supported hardware. It uses local sensors without Location permission, including when stationary, while the phone remains secured in its calibrated mount. Missing calibration or poor magnetic quality does not silently start GPS; it keeps the heading unavailable until corrected or the rider chooses GPS.

Assisted calibration requires no typed heading. Park the motorcycle upright, secure the phone in its riding orientation, and select the screen-relative edge pointing forward. This supports landscape and flat mounts, including locked screen rotation. Hold it still while the app gathers a stable window of reliable magnetic readings, then save the alignment. It records the selected physical sensor basis and mount pitch/roll; later UI rotation does not change that basis. It does not learn an arbitrary forward direction. Legacy three-field alignments retain their natural sensor basis; recalibrate a landscape mount to use the new edge selection. Then **Confirm phone is secured in the calibrated mount** authorizes its use against the currently ready Pod session. A stale UI button cannot grant confirmation after that session has ended. Process death, Stop, feature disable/switch, revocation, and substantial mount-angle changes withdraw that authorization. Ordinary tilt pauses output until the calibrated position returns. A persisted calibration alone cannot start the source. [R17 details](r17-automatic-appearance.md)

The assisted window needs at least eight distinct observations spanning at least 2 s. Heading, pitch and roll must stay within 3° of the first sample, with circular comparisons across north and ±180° roll. Observation gaps and delivery gaps cannot exceed 500 ms. Save rechecks the original sample age and the time since the last delivery; receiving an older paired sensor sample does not refresh its age. Movement, invalid/repeated/out-of-order samples, gaps, or clock rollback discard the window. Pausing, deselecting or leaving the dialog also discards placement consent; unavailable readings require confirming placement again. Polling the UI cannot count as new sensor evidence.

The magnetic source prefers Android's magnetic rotation vector, then its geomagnetic rotation vector. Both require high sensor accuracy and reported heading uncertainty no greater than 15°. Absent sensors, registration failure, or an otherwise high-status fused sensor with no angular estimate can fall through to the next magnetic backend. Reported poor quality withdraws the reading instead of bypassing that evidence.

Android's preferred rotation-vector source already combines the accelerometer, gyroscope, and magnetometer for tilt compensation and orientation tracking. Accelerometer/gyroscope-only orientation has no north reference and can drift in yaw. This sensor fusion is separate from mount calibration: while parked, the phone cannot infer the motorcycle's forward direction from its own sensors. Assisted alignment therefore relies on the rider's explicit top-edge-forward placement. It does not automatically remove magnetic interference. [Android sensor-fusion definitions](https://source.android.com/docs/core/interaction/sensors/sensor-types#rotation_vector)

The final fallback uses a calibrated magnetometer and accelerometer pair. Both readings need high status, age below 2 s and timestamp separation at most 250 ms; the older timestamp controls expiry. Checks require finite values, gravity magnitude 8.3–11.3 m/s², magnetic field magnitude 20–80 µT, and a usable horizontal field. Invalid new input clears cached components; a future timestamp cannot block later valid samples. This is qualitative quality evidence, not a numeric heading-accuracy bound. Game rotation vectors are never used because their reference can drift away from north. [Android orientation sensors](https://developer.android.com/develop/sensors-and-location/sensors/sensors_position) · [Rotation-vector accuracy](https://developer.android.com/reference/android/hardware/SensorEvent#values)

Samples must be less than 2 s old. Interference, stale or invalid samples, pitch beyond 70° from horizontal, or mount tilt more than 15° from calibration rejects the reading. Sector hysteresis reduces boundary jitter. Magnetic north differs from the true-north GPS course; the UI says so. A sensor cannot detect every way the phone can leave its mount or every static magnetic distortion, so re-confirm the actual mounting and recalibrate after repositioning. Check interference on the motorcycle against an independent compass. Unreliable input withdraws Compass and leaves native-clock recovery eligible.

If every magnetic subscription fails, the service clears sensor/output state and exposes a visible retry. Passive callbacks cannot repeatedly restart failed subscriptions. Ordinary temporary poor readings keep the current sensor subscription so a fresh reliable reading can recover.

A temporary radio drop suspends Compass sampling and output. The same remembered-Pod ride session retains its magnetic mount confirmation through automatic reconnect, then waits for a fresh sample taken after the link becomes ready. Stop, terminal connection failure, service shutdown, bench mode, source changes, disabling Compass, and a detected mount change revoke confirmation. A new ride session requires a visible confirmation; saving a stable calibration on a ready Pod can perform that confirmation with **Save and start Compass**. GPS ride authorization remains independent of this mount assertion. A temporarily unavailable embedded Maps source suspends Compass and reports that it is waiting for Maps; it retains the explicitly enabled session and resumes only after Maps again supplies a known idle state. Location/mount authorization or standalone Notification access loss still ends the Compass session.

**Bag / pocket (GPS)** uses moving course. Select it before removing the phone from its mount. It uses direction of travel independently of phone orientation; a saved mount calibration is ignored and switching modes revokes mount confirmation. It starts from visible Pod controls with precise Location and Notification access and uses a location foreground service. It requires a bearing younger than 3 s, speed of at least 2 m/s, and bearing uncertainty at most 25°. Missing bearing is different from north. Stationary, slow, stale, or inaccurate input withdraws Compass and returns to the native-clock path. Course describes travel direction, including when reversing, rather than the motorcycle's forward-facing direction. The GPS-only display preview remains independently available. [Android bearing semantics](https://developer.android.com/reference/android/location/Location#getBearing())

Calibrating in the mount and then putting the phone in a pocket or bag does not preserve magnetic bike alignment. Its sensors track the phone's subsequent motion, which can be independent of the motorcycle. Automatic removal detection cannot cover every movement, particularly rotation around the vertical axis. There is no automatic GPS/magnetic blending or stale-heading hold in carry mode. At a standstill with a freely moving phone, the app has no reliable bike heading. Returning to magnetic mode requires securing the phone and confirming the mount again; recalibrate if its placement changed.

Both sources use the separate typed `10 11 41` Compass frame. Byte `6` controls approved Day/Night, byte `7` is `FF`, bytes `11..13` are `FF FF FF`, byte `14` selects the sector, and the remaining Compass payload fields are zero. N/NE/E/SE/S/SW/W/NW use `10 50 20 70 40 80 30 60`. This upstream southeast-at-night fixture remains a byte reference:

```text
10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 70 00 00 00 CE D1
```

Test all sectors, north wraparound, source loss, low speed, mount removal/repositioning, poor magnetic accuracy, screen lock, and transitions to/from navigation. Locked-screen sensor delivery and physical Compass rendering require a target-device run. With no eligible heading, withdraw display refresh and use the observed watchdog/reconnect path if needed for native clock.

## 3. Sync the Pod clock with the phone

Remembered setup reads local time immediately before its `50` write and uses 24-hour encoding. Each successful setup, including reconnect, syncs once. A visible manual **Sync clock** request and phone time/timezone broadcasts coalesce into one pending live request. They wait while navigation/Compass may still be on the display, then run in an eligible native-clock phase or the next remembered setup.

`50` sets the clock value; it does not clear a navigation or Compass screen. No periodic clock polling is used. Validate manual changes, midnight, timezone changes, a request during a display, and post-watchdog reconnection on the Pod. The original one-shot bench phase remains separately constrained. Twelve-hour encoding is not enabled.

## 4. Auto-connect on ignition and recover a dropped link

Manual connection and explicitly enabled foreground auto-connect use bounded scans for one remembered peer. Every new link verifies GATT characteristics and reruns setup. Ordinary stack write failure, write timeout, and link loss recover eligible remembered sessions; invalid policy/frame/profile/ordering and lost permission stop them. Retry delays increase up to 60 s, with bounded scan windows. Stop and Forget cancel the active connection and recovery.

Saved connection preferences survive **Stop Pod connection**. Stop suppresses both
the current visible app session and current device-presence signal; it does not
silently turn the settings off. A new app foreground session or departure/appearance
cycle may reconnect. Internal navigation and configuration recreation do not count
as another app opening. Explicit Connect or re-enabling the preference can resume
immediately.

In patched Maps, the native Maps resume hook reads only a namespaced boolean
startup hint to decide whether to load the Pod payload. The payload still checks
its private verified Pod record and Nearby permission before connecting. Opening
Pod controls once migrates an older saved preference into that hint. Direct Pod
control entry and subsequent Maps launches use the same application lifecycle
observer; opening Maps no longer requires first tapping the Pod button.

Closed-app auto-connect is opt-in through Companion Device Manager. The system association chooser temporarily owns discovery instead of racing an app scan. Only matching current association/presence authorization can trigger one direct attempt. Presence defaults to clock readiness and never launches Maps, arms guidance, confirms a mount, or starts a heading source. Force-stop is respected.

Test closed app, locked screen, multiple similar Pods, short ignition windows, adapter/permission changes, association removal, OEM background restrictions, ordinary failed writes, repeated losses, and late callbacks after Stop. Record time to ready, failed attempts, and recovery separately for foreground and presence paths. See [transport acceptance](pod-transport.md).

## 5. Multiple stops

### Attach once to a trip started in Maps

Build the ordered route in Maps and attach once. Maps owns Continue, skipping/editing stops, rerouting, and audio. Suspend the prior arrow while waiting at a stop. Simulated verified continuity supports all legs in one attachment. On a real profile whose replacement notification cannot prove same-trip continuity, the app pauses and offers explicit **Continue same trip** confirmation while preserving the attachment generation. It does not silently equate a reused notification key with the same trip.

The milestone 1c historical emulator capture showed Continue removing the current navigation card and posting another with the same key. That observation still does not establish automatic continuity. Target-profile evidence is required before claiming unattended continuation across replacements. Test two intermediate stops, a locked phone, edited/skipped stops, replacement, final arrival, cancellation, and a subsequent different trip. Offline and two-wheeler variants need separate results.

### Build a multi-stop route in the companion

**Plan a multi-stop trip** supports entering, reordering, and removing up to eight intermediate stops plus a final destination. It keeps the draft in memory. An explicit handoff targets Maps with the fixed `https://www.google.com/maps/dir/` endpoint, `api=1`, destination, ordered waypoints, travel mode, and `dir_action=navigate`; origin is left to the phone's current location. Inputs reject literal `|`, are encoded once, and cannot exceed the 2,048-character URL limit.

The recorded emulator ran both reordered editor waypoints in driving mode. Confirm stop order/count and mode in each supported target Maps build before riding. Building a route successfully does not establish continuous mirror support.

## 6. Save power without sacrificing accuracy

| App state | Work allowed |
| --- | --- |
| Stopped | No app scans, heading sensors, or refresh timers. Only explicitly enabled OS presence observation. |
| Connecting/recovering | One bounded scan or direct presence attempt; canceled when that attempt ends. |
| Ready native clock | Tested link keepalives and coalesced explicit/event-driven clock work; no heading source unless opted in and eligible. |
| Idle Compass | One selected heading source; freshness/quality checks, equal-sector coalescing, normal screen refresh. |
| Active navigation | Event-driven parsing, bounded cue cache, latest-display replacement, paced BLE refresh. Maps owns navigation location. |

Measure identical phone/route/voice/output/screen/network conditions with Maps alone and bridged. Record charge or energy/hour, writes, CPU, wakeups, scans, GPS/sensor time, reconnection, wrong/missed arrows, and accepted-update-to-render latency. The proposed healthy-link p95 target of one second remains a target, not a measured hardware claim. Preserve accuracy and audio when reducing power.

The software work checks now coalesce wire-identical navigation screens while retaining the two-second refresh, reject already-expired parser work before bitmap extraction, skip unconfirmed parsing while paused at a stop, and suspend hidden simulation rendering polls. See the [correctness and work-count evidence](logic-walkthrough.md#correctness-and-quality-per-unit-of-work). These reductions do not establish a percentage improvement in physical battery life.

### Historical emulator profiling evidence

The following records describe the original debug/fake-display runs, retained as historical evidence. The same tooling is now packaged with both app variants; those earlier measurements are not fresh physical-Pod results.

To check the debug adapter on the [recorded Maps emulator profile](maps-adapter.md#automated-emulator-test), build the debug and debug instrumentation APKs, then run from the repository root.

```powershell
python -B tools/driving_test.py --serial emulator-5556 --profile
```

Use a dedicated emulator and leave Maps audio and network settings fixed between passes. The paired run keeps Maps awake and foreground on the same 195 m section of the direct route. The diagnostic listener runs in both passes. First run with mirroring off, then attach to the fake display before the second measured segment. The harness verifies the right and left steps at the boundaries and compares the mirrored arrow, step distance, and candidate frame with Maps. The `PROFILE` lines report elapsed time, Maps callbacks, retained navigation post gaps, and fake display revisions including clears. Repeat pairs to see how results vary with routing, caches, and host load.

Optional companion and Maps UID counters come from read-only Android battery stats. Missing or reset counters and intervals without a continuous battery timebase appear as `null`. Wakeup alarms cover only that Android counter, and estimated mAh comes from the emulator's model. The paired run measures the debug preview with instrumentation. Real BLE traffic, current draw, and Pod rendering latency still require the matched phone and parked Pod checks above. [Android dumpsys](https://developer.android.com/tools/dumpsys) · [Android 15 battery statistics format](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/os/BatteryStats.java)

On the recorded emulator, both 24.5-second passes produced six navigation
callbacks and the same 30 m right and 483 m left boundary turns. The attached
pass matched both candidate frames and made four fake display revisions. The
diagnostic companion UID recorded 93 ms of CPU time with mirroring off and
108 ms with the fake display attached. The roadmap handoff repeated this pair
and recorded 103 ms and 120 ms on the companion UID. Both new passes matched the
same distance and direction at each boundary. The attached run verified two
fake frames and four display revisions. Use repeat target-device runs to measure
energy and establish an energy budget.

### Efficiency follow-up on 2026-12-06

A fresh pair after the correctness and work-reduction changes kept both measured
segments at 24.517 seconds and matched the same 30 m right and 483 m left boundary
turns. Maps-only produced seven navigation callbacks; fake mirroring produced
five, verified both frame checkpoints, and recorded four display revisions.
Both callback timelines were complete; their largest observed post gaps were
4,982 ms and 6,993 ms respectively. Maps determines this notification cadence,
so different callback counts in one pair do not establish a companion efficiency
gain. The battery-stat deltas were unavailable (`null`) for both UIDs, so this run
provides no new CPU, wakeup, or energy measurement. Cleanup restored the temporary
emulator state. The deterministic work-count regressions above provide the
evidence for reduced redundant work; physical energy and rendering latency still
need matched device measurements.

## 7. Dark mode

Companion screens, preview, navigation and Compass share an automatic policy: Day from 07:00 inclusive to 19:00 exclusive, Night otherwise, using phone local time. The phone Light/Dark/System and Pod Day/Night/By local time selectors are removed. Saved overrides are retired while palettes and Compass settings remain. Visible screens reevaluate on resume, minute boundaries and time/time-zone changes. Embedded styling does not change Maps' own theme.

The same policy rebuilds eligible navigation/Compass frames through the normal codec and write guard. It does not send a theme frame while native-clock-only or disconnected. Standard native time synchronization remains unchanged. The official Pod FAQ documents 19:00 Night; 07:00 Day is an explicit approximation, not a verified firmware schedule. [Evidence and R17 behavior](r17-automatic-appearance.md)

Test legacy-setting migration, restart, local-time/time-zone changes, active guidance, each supported screen's Day/Night rendering, and no appearance write in clock mode. Parked diagnostic Day/Night samples remain available. App palette changes must not affect Pod bytes, route meaning, units, audio, or connection.

## 8. Selectable themes

Bundled **Default**, **Slate**, **Amber**, and **High Contrast** palettes each have light/dark variants selected by the shared automatic policy. Stable palette IDs persist locally; unknown IDs fall back to Default. Previews live in Appearance settings and work offline. Check text/icon contrast, sunlight/night readability, large text, and status meaning without relying on color.

## Custom notification symbols

**Maps settings → Custom notification symbols** supports profile-scoped local corrections. The rider selects an observed supported cue, previews a typed symbol, and confirms it. Saved corrections can be reviewed, disabled, removed, or reset. Keys use the profile and normalized cue identity rather than addresses or route history.

A changed Maps profile has a distinct cue scope. Corrections do not invent distance, establish trip continuity, or grant Pod capability. They require a valid step distance and the same per-glyph physical approval as built-in mappings. Test matching/nonmatching cues, profile upgrades, persistence, reset, valid distance, directional U-turns, and numbered roundabout orientation/exit.

## Remaining validation and exclusions

Automated checks establish local logic, frame bytes, bounded work, and variant parity. They do not establish compatibility with every Maps build or Pod firmware. Physical pairing/rendering, audio comparisons, downloaded offline routes/voice, mounted magnetic reliability, ignition behavior, power, and latency still need recorded target-device runs. Automatic same-trip identification remains unavailable where the notification evidence cannot prove it; explicit confirmation is the implemented fallback.

Features that require external API access, including Google Places autocomplete and cloud routing/search, are excluded from this implementation.
