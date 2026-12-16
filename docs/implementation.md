# Maps and Pod implementation

**Better Tripper Pod** installs as one Maps app, `app.bettertripper.android.apps.maps`.
Its only launcher opens Maps. Tap **Pod** to open the controls in the same app
and use Back to return to the map. The app takes live guidance directly from
the Maps navigation publisher. It needs no Android Notification access.

Gradle has two modules. `:app` packages the Android screens, transport and
resources with Maps. `:core` holds Android-independent protocol and session
logic. The [assembler](../tools/maps_embed/README.md) embeds the Pod code as
a private asset to isolate its Kotlin, Compose and resource versions. Users
install only the signed APK described in the [build guide](../README.md).

Read the [feature roadmap](feature-roadmap.md), [native guidance contract](../tools/maps_embed/NATIVE_GUIDANCE_SEMANTICS.md),
[Pod transport](pod-transport.md), [display catalog](pod-resources.md) and
[security policy](security-and-pod-safety.md) for the individual boundaries.

## User controls

The Compose application provides Maps search, direct navigation, shared-place review, an ordered stop editor, explicit current-trip attachment, optional next-trip detection, Pod selection and pairing, live mirroring, Compass, clock controls, connection recovery, appearance, custom symbol corrections, and diagnostics. Google Maps owns routing, stops, rerouting, voice, alerts, and audio output.

Live output requires a verified Pod, explicit guidance enablement and a fresh
Maps cue with a supported maneuver and step distance. The [built-in registry](maps-default-symbols.md)
covers 32 maneuvers. Parked rendering observations are recorded separately for
the main and following arrows. Missing following data leaves the small slot
blank. Losing the current cue withdraws guidance.

The offline preparation checklist helps the rider prepare downloaded Maps areas and voice. It cannot download them, establish route availability, or prove offline audio/rendering. No external search, Places, routing, cloud account, or API-key integration is included.

## Scaffold and boundaries

The Kotlin code uses namespace `dev.bettertripperpod` and Android SDK 36.
The private Pod asset uses resource package `0x80` alongside the Maps host's
`0x7f`. The installed APK keeps the Maps application ID, version and target SDK
and requires Android 12 or newer. Both variants have the same Pod controls.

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
| `tools/maps_embed/runtime` | The Maps activity's Pod button, native navigation snapshots and the Pod resource and class loaders. |
| `app/src/main/.../integration` | `EmbeddedRuntime` receives navigation snapshots and host lifecycle events. |
| `app/src/main/.../maps` | In-app Maps intents, shared-place import, native cue validation, trip attachment, corrections and trip options. |
| `app/src/main/.../ble` | `PodHardwareService`, one `PodBenchTransport` owner, selection, GATT client/server, pairing, writes, recovery, clock requests, preferences, evidence, and optional companion association. |
| `app/src/main/.../route` | GPS and calibrated magnetic heading sources, driving fixtures, and explicit mock-location replay. |
| `app/src/main/.../ui` and activities | Compose UI, appearance, route editor, onboarding, controls, and previews. |
| `app/src/main/.../diagnostics` | Bounded redacted events and explicit local report copy. |

`:app` depends on `:core`. Maps attachment and physical GATT ownership use separate generations. Android callbacks are dispatched to serialized owners; events from replaced sources or connections cannot complete current work. The Maps publisher updates the active session but cannot start a Pod connection.

### Android entry points

- `MapsActivity` opens Maps. `PodHost` adds the **Pod** button and starts `MainActivity` in the same task.
- Pod `MainActivity` also accepts bounded `ACTION_SEND`/`text/plain` place imports. A recognized share presents an editable draft for confirmation. Receiving it cannot change routes or start BLE.
- `PodHardwareService` is private and owns the foreground transport. Its silent notification includes an immutable Stop action. Nearby devices permission gates BLE. `POST_NOTIFICATIONS` controls status visibility.
- Moving GPS Compass requires precise Location and a `location` foreground service started from visible controls. Mounted magnetic Compass uses orientation sensors. Both require a ready Pod, verified Maps idle state and fresh sensor data.
- Opt-in Companion Device Manager presence can start one matched remembered-Pod connection through its system-protected service. Presence alone cannot launch Maps, arm mirroring, confirm a mount, or start location/sensors.
- Mock route replay is an explicit diagnostic flow using the user-selected mock-location application and a dedicated foreground service. Normal navigation and Compass do not enable mock location.
- Stop clears guidance, pending display work, timers, recovery, Compass authorization, and the foreground service. Process death starts disarmed. Maps navigation/audio remain under Maps control.

The Pod code adds no Internet, microphone, accessibility or broad package-query permission. Maps retains its host permissions. Backup is disabled for the integrated app. The project distributes source only.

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
| `MountCalibration` | Saved alignment defines the motorcycle's forward, right and upright vectors in phone coordinates. Recalibrate when the phone moves in its mount. |

### Guidance lifecycle

| Trigger | Behavior |
| --- | --- |
| Search or open a shared link from Pod controls | A successful launch clears the old attachment and any next-trip request. A failed launch leaves the current state intact. |
| Start navigation or open an ordered route | After a successful launch, detach any old trip. Preserve an explicit next-trip preview request and ignore guidance captured before launch. |
| Attach current Maps trip | Inspect one active source after the action. An old/unreadable cue can leave attachment waiting; only fresh approved guidance becomes a display. Missing/ambiguous sources remain detached. |
| Attach the next Maps trip | While Maps is idle, request a one-time preview. It survives returning to the map, clears on restart or source loss, and cannot enable Pod output. |
| Start GPS replay | Check for navigation, an attached trip or a pending next-trip preview before loading and again before starting. Leave ongoing trips untouched. |
| Fresh accepted guidance | Replace the snapshot; changed distance/maneuver is actionable. Recheck phone approval, Pod evidence, session generation, freshness, and phase before physical output. |
| Unknown/rerouting/removed/disconnected source | Withdraw guidance and pending navigation immediately. Bounded recovery does not refresh the old turn. Removal is not arrival. |
| Intermediate stop / route replacement | Verified synthetic continuity preserves generation. When continuity is uncertain, pause for explicit confirmation using fresh guidance observed after the pause. A reused key alone cannot establish continuity. |
| Final arrival / cancellation | End when verified. A later trip needs a new attachment or separately armed one-shot detection. |
| Native publisher unavailable | Clear stale guidance and suspend Compass until Maps reports an eligible state again. |
| Nearby devices lost / Bluetooth off | Close BLE and cancel recovery immediately. Restoration requires reactivation. |
| Pod link loss | Track current Maps state while recovering the same eligible peer, redo setup, and send only currently eligible guidance. Never replay the old queue. |
| Stop / Forget Pod / process death | Invalidate callbacks and session, cancel recovery/heading sources. Forget also removes local identity and association as applicable. |

Guidance deadlines use the original monotonic observation time. A cached snapshot, later review or BLE refresh cannot extend the 30-second guidance lifetime.

### Compass and clock lifecycle

Navigation has priority over idle Compass, which has priority over native clock. Pending navigation, unreadable guidance, source loss, rerouting, and stopovers are not idle. Without a saved source choice, GPS course is the default for bag/pocket use, regardless of magnetic hardware. Explicit choices persist. Mounted magnetic mode is optional. Sensor selection never starts GPS to compensate for missing calibration or poor magnetic quality.

[Mounted Compass](r19-mounted-compass-lean.md) reuses saved alignment when a
mounted session starts on a ready Pod. Ordinary lean preserves that alignment.
Only fresh, reliable sensor readings qualify. If the phone moves independently
of the bike, recalibrate or select **Bag / pocket (GPS)**. GPS requires precise
Location and a reliable moving course. The [source policy](feature-roadmap.md#2-compass-in-idle-mode)
describes the quality checks.

Remembered setup reads local 24-hour time immediately before encoding. Manual sync and phone time/timezone changes coalesce into one pending request. They wait while navigation/Compass may still be displayed and run only in an eligible native-clock phase or the next setup. A clock write sets time; it cannot clear a screen.

## Implementation order and acceptance

The previously staged application features now share source sets. Acceptance still distinguishes software behavior from hardware evidence:

1. Run codec, parser, display, session, source-quality, and rejection tests. Test physical transport policies as well as the separate simulator; simulation does not prove Android GATT lifecycle behavior.
2. Run lint, Python fixtures and variant parity checks. Build the integrated app with the approved local inputs.
3. Validate the Maps launcher, **Pod** button, return to Maps, search/import, route handoff, permission denial and revocation, restart, rotation and large text.
4. Pair Maps captures with on-screen meanings. Verify step versus trip distance, expanded symbols, correction isolation/reset, long legs, rerouting, lock screen, cancellation, and replacement.
5. While parked, establish pairing confirmation, per-symbol rendering, day/night, setup/manual clock, watchdog recovery, ordinary write failures, repeated drops, and Stop/Forget on the selected Pod.
6. Test multi-stop trips with explicit continuation after uncertain replacement, two stopovers, edited/skipped stops, final arrival, and a subsequent different trip. Automatic continuation requires independent target-profile continuity evidence.
7. Test fresh offline driving and online-to-offline continuation separately with downloaded areas and voice. Record routing, voice, native guidance, and Pod rendering separately. Two-wheeler behavior needs its own check.
8. Compare Maps-only/bridged audio on phone and helmet output. Validate GPS/fixed-mount quality, lock screen, mounting, interference, power cost, and latency on the actual devices.

Use the [development checks](../CONTRIBUTING.md) and [local assembly guide](../tools/maps_embed/README.md).
On the dedicated Android 15 lab emulator with the debug build installed, run
`python tools/controls_ui_test.py --serial emulator-5560` to follow the single
launcher through preview request and cancellation, Pod controls, diagnostics, simulation and Back to Maps.
The [Maps emulator harness](../tools/maps_embed/tests_harness/README.md)
adds synthetic source and lifecycle checks. The optional native route test
`python tools/driving_test.py --serial emulator-5560` uses that harness and
the emulator's GPS. Repeat with `--next-trip` to request a preview while idle
and start the same route through the Pod destination action. Both runs check the
native right and left turns, distance and attachment continuity.
Record Android and Maps versions, locale, route mode, lock state, audio output,
bike model and Pod firmware for the [phone checklist](phone-pod-checklist.md).

### Integrated build verification on 2026-12-16

Both local variants passed signing, alignment, host integrity and feature parity
checks for Maps 11.129.0103. The ARM release build was inspected locally.
The Android 15 x86-64 emulator ran the debug build with Bluetooth permissions
denied. Android reported a single launcher, `com.google.android.maps.MapsActivity`.

The in-process harness passed 511 assertions covering the guidance consumer,
component launches and lifecycle. Separate runs used native Maps guidance with
replayed GPS on the public Sunset route. The current-trip attachment run matched
62 sampled publication sequences. The next-trip preview run matched 60 after
launching directions from Pod controls. Both observed the right turn followed
by the left, with matching step distances and a single attachment per run.
These checks leave Bluetooth delivery, physical Pod rendering and phone-specific
background behavior for the parked and controlled ride checklist.

### Earlier companion verification on 2026-12-06

The repeated lint and logical review, including the correctness and efficiency follow-up and pre-commit cleanup, passed 80 core tests and the same 137 app tests in each variant (354 JVM executions), 28 Python tests, 60 independent synthetic CRC fixtures, strict dependency verification, debug/release lint, both APK builds, and the instrumentation APK build. Both lint reports contain zero errors and zero warnings; `warningsAsErrors` now enforces that result. Three application KTX exceptions preserve required synchronous commit failure checks, as explained in the [walkthrough](logic-walkthrough.md#lint-decisions); the emulator Compass-policy test also verifies synchronous preference restoration. APK inspection confirmed matching feature components, permissions/protection, and replay assets; workflow syntax and local documentation paths also passed.

The walkthrough fixed obsolete Maps callbacks clearing newer guidance and delayed owner processing choosing a terminal setup deadline before an expired accepted-write deadline. The [upstream comparison](upstream-comparison.md) led to prompt accepted Compass changes within existing write pacing and an independent CRC corpus. Each change has focused regression coverage.

Further review cycles fixed timestamp-age reuse after clock changes, including approval/continuation paths, source replacements, history compaction, and delayed cues following ambiguous withdrawal. Reviewed snapshots now update the attachment owner and invalidate older parser work. Share-import errors are visible over the route editor without discarding its draft. These changes add 22 shared app regression tests. Independent final passes found no further concrete defects in the reviewed Maps, Pod lifecycle, and protocol flows; the [walkthrough](logic-walkthrough.md#repeated-review-cycle) records the bounded clock policy and evidence limits.

The Android 15 recorded Maps emulator profile passed all 23 simulation checkpoints and the live replay after the Maps/Pod review fixes: pending attachment, right/left updates, screen-off guidance, arrival cleanup, idle-Compass eligibility, separate-trip isolation, rerouting, Stop, explicit reattachment, and cancellation. UI checks covered Maps settings, unavailable-symbol review, shared-place confirmation/cancellation/rejection, visible share errors over the route editor with its draft preserved, and offline preparation without unsolicited Pod service startup. A listener-grant/instrumentation startup race found during the earlier run was fixed in the harness and covered by regression tests. These checks do not replace the physical acceptance evidence listed above.

The Compass follow-up covers GPS-by-default preferences, explicit source preservation, raw sensor fusion and sample ordering, stale mount confirmation, and explicit retry after sensor startup failure. Calibration also reports asynchronous sensor exhaustion instead of waiting indefinitely. Assisted alignment adds 15 core regressions covering consent, stable-window timing, north/roll wraparound, movement, original observation age, raw paired-sensor delivery timing, invalid/duplicate/out-of-order data, expired Save, and lifecycle reset. A separate carry regression checks withdrawal of the mounted source, GPS permission/movement requirements, and independence from the old magnetic offset. The Android Compass-policy check confirmed the GPS default, no Location requirement for optional magnetic mode, and GPS authorization independent of absent or unconfirmed stored calibration; both preference keys were restored exactly. All 23 simulation checkpoints were rerun. The earlier live Maps replay was not rerun for this sensor-only follow-up; physical mounting, magnetic interference, and Pod rendering still require device acceptance.

The assisted-calibration emulator UI check confirmed default GPS selection, optional magnetic mode, no heading-entry field, and disabled Save before placement consent. Controlled emulator sensors delivered stable readings through the real Android callback path and enabled Save. Deselection and screen lock cleared both consent and readiness. Saving stored alignment while session confirmation remained disabled for the disconnected Pod, and no Pod connection service started. GPS authorization fixtures passed with precise Location denied and granted. Test preferences, Location grants, and emulator sensor values were restored afterward.

The subsequent correctness and efficiency review added 11 shared app regressions. It fixed mount confirmation surviving physical reconnect, stale controls retaining preferences and calibration changed by another controls instance, and an old custom-symbol toggle overwriting a newer reviewed maneuver. It also reduced identical early Pod writes, skipped expired or paused Maps decode work, and suspended hidden simulation polling without extending cue age or protocol deadlines. Independent final Maps, UI, BLE, and protocol passes found no further concrete defect in the reviewed flows. The emulator UI regression reproduced the two-controls-instance path and verified refreshed source, toggle, appearance, and calibration; a separate screen-lock check verified simulation catch-up after resume. Both checks restored the original preferences and sensor values. Deterministic work counts and the limits of battery claims are recorded in the [walkthrough](logic-walkthrough.md#correctness-and-quality-per-unit-of-work).

The full live Maps replay was rerun after those efficiency changes and passed all 23 simulation checkpoints plus pending attachment, fresh screen-off updates, arrival cleanup, idle-Compass eligibility, separate-trip isolation, rerouting, Stop, explicit reattachment, and cancellation. An initial run was interrupted by a whole-emulator/ADB stall; after a cold boot and restoration of the interrupted test state, the complete replay passed and cleanup succeeded. This records emulator behavior, not physical GATT or battery-life acceptance.
