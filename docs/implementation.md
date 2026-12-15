# Kotlin implementation handoff

Better Tripper Pod is one Kotlin Android application with the same features in debug and release. Application code, manifests, resources, replay assets, hardware controls, and diagnostics live in `app/src/main`; shared Android unit tests live in `app/src/test`. Debug retains its conventional `.debug` application ID and debug signing. Release remains non-debuggable, optimized, and unsigned until locally signed. These build differences do not remove features or relax the write guard.

Read the [feature status and acceptance guide](feature-roadmap.md), [Maps adapter](maps-adapter.md), [Pod transport](pod-transport.md), [display catalog](pod-resources.md), and [security policy](security-and-pod-safety.md) together. An implemented feature has an application path; physical rendering, phone compatibility, audio behavior, and battery measurements still need device evidence.

The [logical walkthrough](logic-walkthrough.md) traces Maps and Pod authorization, callbacks, deadlines, recovery, and Stop. The [upstream comparison](upstream-comparison.md) records techniques adopted from the original projects and the differences that remain intentional.

The shared source is also compiled into the isolated `:embedded` payload inside
patched Maps. The following-arrow source work below postdates the frozen r4 APKs;
at this update it has not yet been built or tested. The [full integration record](maps-full-integration.md)
tracks subsequent artifacts and validation. Earlier companion and r4 results
must not be presented as acceptance of this new output path.

## First usable build

The Compose application provides Maps search, direct navigation, shared-place review, an ordered stop editor, explicit current-trip attachment, optional next-trip detection, Pod selection and pairing, live mirroring, Compass, clock controls, connection recovery, appearance, custom symbol corrections, and diagnostics. Google Maps owns routing, stops, rerouting, voice, alerts, and audio output.

A live screen requires both an accepted Maps maneuver with a valid step distance and separate confirmation that the selected Pod renders that maneuver. The typed maneuver set includes straight, left, right, destination, sharp/slight/keep/exit arrows, directional U-turns, and clockwise/counterclockwise roundabout exits 1–9. A codec selector does not automatically confirm its Maps interpretation or physical rendering. Unknown current input clears outgoing guidance. An optional following maneuver from the integrated publisher needs independent small-slot approval and the same original-age boundary as the current cue. Its absence or withdrawal leaves that slot blank while preserving an eligible main cue. The standalone notification adapter supplies no following maneuver; secondary distance and bottom-line fields remain blank.

The offline preparation checklist helps the rider prepare downloaded Maps areas and voice. It cannot download them, establish route availability, or prove offline audio/rendering. No external search, Places, routing, cloud account, or API-key integration is included.

## Scaffold and boundaries

The pinned toolchain uses JDK 17, Gradle 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.3.0, `minSdk=31`, and `compileSdk=targetSdk=36`. `betterTripperPod` is the Gradle project name, `Better Tripper Pod` the visible app name, and `dev.bettertripperpod` the namespace and release application ID. Compose uses the matching Kotlin Compose compiler plugin, a pinned BOM, Material 3, Activity, Lifecycle, and coroutines dependencies.

### Jetpack Compose UI

Shared Material 3 screens expose state from ViewModels or application/session owners and collect it with lifecycle-aware flows. Search, navigation launch, permission prompts, pairing, source correction, and Stop originate from explicit user actions. Recomposition does not repeat them. Destination drafts, shared-place text, PINs, and calibration samples stay in memory; only necessary preferences, Pod evidence, confirmed symbol corrections, and mount alignment are persisted privately.

Both variants include **Pod controls**, **Tests and diagnostics**, the Maps probe, display/session previews, bench controls, and the driving test. Diagnostics are application tools, not a separate feature tier. Rotation and appearance changes retain the active service; leaving a parked sample screen withdraws its sample.

### Module responsibilities

| Location | Responsibility |
| --- | --- |
| `core/.../model` | Typed maneuvers, guidance, and unavailable reasons without Android classes. |
| `core/.../maps` | Distance normalization, profile rules, and the monotonic `MapsTripSession` reducer. |
| `core/.../protocol` | Typed commands, capability profiles, exact frame layout, CRC, and canonical frame validation. |
| `core/.../display` | Navigation priority, heading quality, fixed-mount calibration, sectors, hysteresis, and appearance resolution. |
| `core/.../session` | In-memory session simulation for previews and deterministic tests; distinct from the physical GATT implementation. |
| `app/src/main/.../maps` | Package-targeted Maps intents, bounded shared-place import, listener extraction, attachment, phone approval, corrections, and trip options. |
| `app/src/main/.../ble` | `PodHardwareService`, one `PodBenchTransport` owner, selection, GATT client/server, pairing, writes, recovery, clock requests, preferences, evidence, and optional companion association. |
| `app/src/main/.../route` | GPS and calibrated magnetic heading sources, driving fixtures, and explicit mock-location replay. |
| `app/src/main/.../ui` and activities | Compose UI, appearance, route editor, onboarding, controls, and previews. |
| `app/src/main/.../diagnostics` | Bounded redacted events and explicit local report copy. |

`:app` depends on `:core`. Maps attachment and physical GATT ownership use separate generations. Android callbacks are dispatched to serialized owners; events from replaced sources or connections cannot complete current work. The listener updates an explicitly armed Maps session but cannot start a Pod connection.

### Android entry points

- The exported launcher accepts normal launches and bounded `ACTION_SEND`/`text/plain` place imports. A recognized share only presents an editable draft for confirmation. It cannot launch Maps, alter an active route, or start BLE without a subsequent action. Unrecognized extras, content/file URIs, arbitrary URLs, and oversized input are rejected. A recognized shortened Maps link can be opened explicitly in Maps; the companion performs no network resolution.
- `MapsNotificationListener` is private and protected by `BIND_NOTIFICATION_LISTENER_SERVICE`. After Notification access is granted, the system binds it. It filters the OS-delivered Maps package before reading content and never invokes notification actions or suppresses Maps notifications.
- `PodHardwareService` is private, non-sticky, and owns the shared foreground transport. Its silent notification includes an explicit immutable Stop action. Nearby devices permissions gate BLE. `POST_NOTIFICATIONS` controls the companion notification's visibility, not Notification access.
- Moving GPS Compass requires precise Location and a `location` foreground-service type started from visible controls. Fixed-mount magnetic Compass uses orientation sensors without Location. Both require a ready Pod session, Notification access, verified Maps idle state, and eligible source data. No background Location permission is requested.
- Opt-in Companion Device Manager presence can start one matched remembered-Pod connection through its system-protected service. Presence alone cannot launch Maps, arm mirroring, confirm a mount, or start location/sensors.
- Mock route replay is an explicit diagnostic flow using the user-selected mock-location application and a dedicated foreground service. Normal navigation and Compass do not enable mock location.
- Stop clears guidance, pending display work, timers, recovery, Compass authorization, and the foreground service. Process death starts disarmed. Maps navigation/audio remain under Maps control.

The manifest has no Internet, microphone, accessibility, or broad package-query integration. CI checks feature parity, intended permissions, exported components, and replay assets in both APKs. Backup excludes Pod identity/authorization; release signing is a local development step. The project does not distribute application binaries or publish to the Google Play Store.

## Contracts to implement first

These contracts now define implemented boundaries and should remain stable when extending them.

| Type or boundary | Contract |
| --- | --- |
| `Maneuver` / `Guidance` | Typed supported symbol and bounded nonnegative distance. Direction and roundabout exit are explicit; unknown has no encoding. No text or Android objects reach the codec. |
| `MapsTripSession` | Mirror generation, source key/continuity, capture order, and monotonic observation time. Newer lifecycle events invalidate older parser results. |
| `PodCodec` / `PodWriteGuard` | Newly owned 20-byte frames with exact fields and CRC. Canonical validation does not authorize a phase, peer, or unverified symbol. |
| `PodCommand.Navigation` / `PodFollowingManeuver` | Optional last `following` property preserves existing positional appearance calls and null-following frames. An exhaustive 32-candidate small-slot map uses `2B`/`2C` for keep/exit left/right. INITIAL rejects following; PARKED_DISPLAY admits typed candidates subject to transport authorization. |
| `MapsPodGuidance` / `EmbeddedMapsSource` | One immutable current/following publication for the display owner. The following cue must match the current deadline's original age; live eligibility rechecks both semantic mappings. Missing following data does not invalidate current guidance. |
| `PodHardwareRecord` / following bench confirmation | Version 3 stores separate per-peer main and following masks; older records have no following approvals. Explicit fixed straight/75 m Day samples bind confirmation to the exact completed sample/link and grant no main-slot approval. Daytime evidence is not a night-rendering certificate. |
| `PodBenchWriteScope` | One operation in flight, a minimum 200 ms gap including setup, a 2.5 s callback deadline, and exact typed validation before Android submission. |
| `PodBenchTransport` | Sole characteristic writer; owns selected peer, GATT generation, setup, latest display, pacing, callbacks, watchdog recovery, and bounded retry windows. Ordinary stack failures recover eligible remembered sessions; policy/profile/order failures stop them. |
| `CompassBearing` | Moving GPS course and calibrated magnetic mounted orientation validate their own age/quality. Stationary input never pretends to have GPS speed. |
| `MountCalibration` | Private phone-to-bike offset and mount pitch/roll only. Runtime mount confirmation is separate and is lost on physical link loss, Stop, disabling/switching the feature, revocation, or process death. |

### Guidance lifecycle

| Trigger | Behavior |
| --- | --- |
| Search/direct navigation/route handoff | End the old attachment before the Maps action. Maps remains usable independently of Pod setup. A failed launch does not leave a newly armed mirror. |
| Attach current Maps trip | Inspect one active source after the action. An old/unreadable cue can leave attachment waiting; only fresh approved guidance becomes a display. Missing/ambiguous sources remain detached. |
| Opt in to the next Maps trip | Arm a one-shot process-local listener option explicitly. It does not survive restart and cannot start BLE or foreground-service work. |
| Fresh accepted guidance | Replace the snapshot; changed distance/maneuver is actionable. Recheck phone approval, Pod evidence, session generation, freshness, and phase before physical output. |
| Unknown/rerouting/removed/disconnected source | Withdraw guidance and pending navigation immediately. Bounded recovery does not refresh the old turn. Removal is not arrival. |
| Intermediate stop / replaced notification | Verified synthetic continuity preserves generation. Where live evidence cannot prove continuity, pause for explicit same-trip continuation confirmation. This retains the attachment generation; a reused key does not establish continuity automatically. |
| Final arrival / cancellation | End when verified. A later trip needs a new attachment or separately armed one-shot detection. |
| Notification access revoked | Disarm Maps, clear navigation, and stop Compass that depends on Maps-idle checks. An eligible Pod link can recover native-clock mode. |
| Nearby devices lost / Bluetooth off | Close BLE and cancel recovery immediately. Restoration requires reactivation. |
| Pod link loss | Track current Maps state while recovering the same eligible peer, redo setup, and send only currently eligible guidance. Never replay the old queue. |
| Stop / Forget Pod / process death | Invalidate callbacks and session, cancel recovery/heading sources. Forget also removes local identity and association as applicable. |

Intervals use `SystemClock.elapsedRealtime()`. Notification wall timestamps are translated conservatively and cannot extend guidance when the phone clock moves. BLE refresh does not renew a Maps observation. The initial 30 s guidance limit remains a phone-validation parameter, not proof of cadence on every Maps version.

### Compass and clock lifecycle

Navigation has priority over idle Compass, which has priority over native clock. Pending navigation, unreadable guidance, listener loss, rerouting, and stopovers are not idle. Without a saved source choice, GPS course is the default for bag/pocket use, regardless of magnetic hardware. Explicit choices persist. Mounted magnetic mode is optional. Sensor selection never starts GPS to compensate for missing calibration or poor magnetic quality.

Magnetic Compass uses assisted mount calibration: the rider confirms a parked, secured phone with its top edge pointing forward, then a stable window of reliable samples enables saving without typing a heading. The saved heading offset is zero under that placement assumption; pitch/roll record the mount. Existing manual alignments remain readable. Live samples must be under 2 s old. The source prefers a magnetic rotation vector, then a geomagnetic rotation vector, with high sensor status and reported heading uncertainty at most 15°. A magnetometer/accelerometer fallback uses distinct qualitative evidence from fresh synchronized readings, sensor status, and field/gravity validity; it makes no numerical angular-accuracy claim. Near-vertical mounts and changed mount angles are rejected. Sensor coordinates remain fixed across display rotation. See the [source policy](feature-roadmap.md#2-compass-in-idle-mode).

Alignment persists, but the rider confirms the secured calibrated mount for each connection session. A lost physical link revokes that confirmation even if the service remains alive to reconnect. Select **Bag / pocket (GPS)** before putting the phone away: switching revokes mount confirmation, and GPS course ignores mount alignment. It requires precise Location, reliable motion, and fresh bearing accuracy; stopping or losing GPS returns to the clock. Sensor fusion tracks the phone and cannot preserve motorcycle alignment after independent phone movement. The source cannot detect every unmounting action; changed placement requires recalibration, and interference must be checked on the motorcycle. GPS refers to true north; the mounted source uses magnetic north, as stated in the UI. Lost heading withdraws the screen and follows the watchdog/native-clock path.

Remembered setup reads local 24-hour time immediately before encoding. Manual sync and phone time/timezone changes coalesce into one pending request. They wait while navigation/Compass may still be displayed and run only in an eligible native-clock phase or the next setup. A clock write sets time; it cannot clear a screen.

## Implementation order and acceptance

The previously staged application features now share source sets. Acceptance still distinguishes software behavior from hardware evidence:

1. Run codec, parser, display, session, source-quality, and rejection tests. Test physical transport policies as well as the separate simulator; simulation does not prove Android GATT lifecycle behavior.
2. Build both variants and instrumentation, run lint/Python fixtures, and verify APK manifest/asset parity.
3. Validate search/import, route handoff, missing Maps, denial/revocation, restart, rotation, large text, and one action per tap.
4. Pair Maps captures with on-screen meanings. Verify step versus trip distance, expanded symbols, correction isolation/reset, long legs, rerouting, lock screen, cancellation, and replacement.
5. While parked, establish pairing confirmation, per-symbol rendering, day/night, setup/manual clock, watchdog recovery, ordinary write failures, repeated drops, and Stop/Forget on the selected Pod.
6. Test multi-stop trips with explicit continuation after uncertain replacement, two stopovers, edited/skipped stops, final arrival, and a subsequent different trip. Automatic continuation requires independent target-profile continuity evidence.
7. Test fresh offline driving and online-to-offline continuation separately with downloaded areas and voice. Record routing, voice, notification readability, and Pod rendering separately. Two-wheeler behavior needs its own check.
8. Compare Maps-only/bridged audio on phone and helmet output. Validate GPS/fixed-mount quality, lock screen, mounting, interference, power cost, and latency on the actual devices.

From the repository root:

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
python -B -m unittest discover -s tools -p "test_*.py"
```

Use `bash ./gradlew` on Linux/macOS. Record Android build, Maps version, locale, route mode, Live Updates/lock state, audio output, bike model, and Pod firmware when available. Keep historical captures and new observations in their guides; passing builds/fixtures are not compatibility claims.

After building the debug and instrumentation APKs, the [controls UI regression](../tools/controls_ui_test.py) can be repeated on a dedicated, unlocked English-language emulator without remembered Pod evidence or an active Pod/replay service:

```powershell
python -B tools/controls_ui_test.py --serial emulator-5556
```

It verifies returning to an existing controls instance after another instance changes preferences and calibration, then checks simulation catch-up on the first resumed snapshot after screen lock. The assertion bounds visible playback time so a clock incorrectly paused while hidden cannot pass by advancing after unlock; three Python regressions cover that distinction and invalid measurements. It restores the exact original display-preference files (including their absence) and sensor values. Use `--adb`, `--apk`, and `--test-apk` to override discovery or build paths.

### Verification on 2026-12-06

The repeated lint and logical review, including the correctness and efficiency follow-up and pre-commit cleanup, passed 80 core tests and the same 137 app tests in each variant (354 JVM executions), 28 Python tests, 60 independent synthetic CRC fixtures, strict dependency verification, debug/release lint, both APK builds, and the instrumentation APK build. Both lint reports contain zero errors and zero warnings; `warningsAsErrors` now enforces that result. Three application KTX exceptions preserve required synchronous commit failure checks, as explained in the [walkthrough](logic-walkthrough.md#lint-decisions); the emulator Compass-policy test also verifies synchronous preference restoration. APK inspection confirmed matching feature components, permissions/protection, and replay assets; workflow syntax and local documentation paths also passed.

The walkthrough fixed obsolete Maps callbacks clearing newer guidance and delayed owner processing choosing a terminal setup deadline before an expired accepted-write deadline. The [upstream comparison](upstream-comparison.md) led to prompt accepted Compass changes within existing write pacing and an independent CRC corpus. Each change has focused regression coverage.

Further review cycles fixed timestamp-age reuse after clock changes, including approval/continuation paths, source replacements, history compaction, and delayed cues following ambiguous withdrawal. Reviewed snapshots now update the attachment owner and invalidate older parser work. Share-import errors are visible over the route editor without discarding its draft. These changes add 22 shared app regression tests. Independent final passes found no further concrete defects in the reviewed Maps, Pod lifecycle, and protocol flows; the [walkthrough](logic-walkthrough.md#repeated-review-cycle) records the bounded clock policy and evidence limits.

The Android 15 recorded Maps emulator profile passed all 23 simulation checkpoints and the live replay after the Maps/Pod review fixes: pending attachment, right/left updates, screen-off guidance, arrival cleanup, idle-Compass eligibility, separate-trip isolation, rerouting, Stop, explicit reattachment, and cancellation. UI checks covered Maps settings, unavailable-symbol review, shared-place confirmation/cancellation/rejection, visible share errors over the route editor with its draft preserved, and offline preparation without unsolicited Pod service startup. A listener-grant/instrumentation startup race found during the earlier run was fixed in the harness and covered by regression tests. These checks do not replace the physical acceptance evidence listed above.

The Compass follow-up covers GPS-by-default preferences, explicit source preservation, raw sensor fusion and sample ordering, stale mount confirmation, and explicit retry after sensor startup failure. Calibration also reports asynchronous sensor exhaustion instead of waiting indefinitely. Assisted alignment adds 15 core regressions covering consent, stable-window timing, north/roll wraparound, movement, original observation age, raw paired-sensor delivery timing, invalid/duplicate/out-of-order data, expired Save, and lifecycle reset. A separate carry regression checks withdrawal of the mounted source, GPS permission/movement requirements, and independence from the old magnetic offset. The Android Compass-policy check confirmed the GPS default, no Location requirement for optional magnetic mode, and GPS authorization independent of absent or unconfirmed stored calibration; both preference keys were restored exactly. All 23 simulation checkpoints were rerun. The earlier live Maps replay was not rerun for this sensor-only follow-up; physical mounting, magnetic interference, and Pod rendering still require device acceptance.

The assisted-calibration emulator UI check confirmed default GPS selection, optional magnetic mode, no heading-entry field, and disabled Save before placement consent. Controlled emulator sensors delivered stable readings through the real Android callback path and enabled Save. Deselection and screen lock cleared both consent and readiness. Saving stored alignment while session confirmation remained disabled for the disconnected Pod, and no Pod connection service started. GPS authorization fixtures passed with precise Location denied and granted. Test preferences, Location grants, and emulator sensor values were restored afterward.

The subsequent correctness and efficiency review added 11 shared app regressions. It fixed mount confirmation surviving physical reconnect, stale controls retaining preferences and calibration changed by another controls instance, and an old custom-symbol toggle overwriting a newer reviewed maneuver. It also reduced identical early Pod writes, skipped expired or paused Maps decode work, and suspended hidden simulation polling without extending cue age or protocol deadlines. Independent final Maps, UI, BLE, and protocol passes found no further concrete defect in the reviewed flows. The emulator UI regression reproduced the two-controls-instance path and verified refreshed source, toggle, appearance, and calibration; a separate screen-lock check verified simulation catch-up after resume. Both checks restored the original preferences and sensor values. Deterministic work counts and the limits of battery claims are recorded in the [walkthrough](logic-walkthrough.md#correctness-and-quality-per-unit-of-work).

The full live Maps replay was rerun after those efficiency changes and passed all 23 simulation checkpoints plus pending attachment, fresh screen-off updates, arrival cleanup, idle-Compass eligibility, separate-trip isolation, rerouting, Stop, explicit reattachment, and cancellation. An initial run was interrupted by a whole-emulator/ADB stall; after a cold boot and restoration of the interrupted test state, the complete replay passed and cleanup succeeded. This records emulator behavior, not physical GATT or battery-life acceptance.
