# Engineering reference and development notes

This document preserves the detailed project overview, protocol notes, and dated
development history from the original README. Validation statements describe the
evidence recorded at the time; they are not a general compatibility guarantee.
Start with the [project overview](../README.md), [documentation index](README.md),
and [ownership and third-party rights notice](legal-and-attribution.md).

Better Tripper Pod is a Kotlin Android companion project for the Royal Enfield **Tripper Pod** (`RE_DISP`). The app lets the rider find a place in Google Maps and attach to the active trip, or launch Maps navigation to a known destination. It mirrors approved maneuvers and distances to the Pod over BLE. Google Maps keeps control of the route, voice guidance, alerts, and audio output. The Tripper Dash uses a different interface and is outside this project's scope.

Use **Better Tripper Pod** for the app's visible name and `betterTripperPod` for its programmatic project name. Refer to the hardware as **Tripper Pod** or **Pod**.

**Status:** Debug and release contain the same features: Maps search and navigation, shared-place drafts, ordered stops with explicit continuation, offline preparation, custom notification-symbol mappings, 32 typed maneuvers, GPS Compass for bag/pocket use with optional assisted magnetic calibration for a mounted phone, clock sync, connection recovery, appearance, and diagnostics. All app code and replay assets live in `app/src/main`; both variants run the same app unit tests. Live output requires a usable Maps cue, verified selected Pod and explicit guidance arming. The standalone notification adapter additionally requires per-maneuver rendering confirmation; embedded Maps uses the registered protocol defaults described below. Physical compatibility, audio, ignition, and offline behavior require target-device validation. No external API integration or API key is required; in-app Places suggestions are deferred.

**Integrated Maps work (6 December 2026):** the `:embedded` module now compiles the
same Pod screens, transport, resources and replay assets into a private payload
inside patched Maps. Its Pod button opens those controls in the same app/process.
The existing `:app` builds remain a regression reference. Official Google Play
services are still the first compatibility target; MicroG is not an established
requirement. Real native navigation has now been exercised on the emulator;
physical-device acceptance remains pending. The [12 December stream audit](maps-stream-audit.md)
records the r7 failure baseline, r10 fixes and the limits of each validation layer.
Start continuation work with the [patched Maps decision and handoff](patched-maps-handoff.md),
then the [full integration record](maps-full-integration.md) and
[feature acceptance inventory](maps-integration-acceptance.md).

R6 recognizes known Maps maneuvers automatically for both arrows. After normal
Pod verification and explicit guidance arming, the embedded app allows the 32
typed protocol maneuvers in both slots. Bench rendering results remain separate
by Pod and slot. The full integration record lists the ARM release, emulator
results and remaining physical checks.

The earlier [guidance recovery work](maps-guidance-recovery.md) addresses
long reroutes, unreadable following steps and additional known symbols, and adds
source-state diagnostics for the reported clock-only behavior. The
[Maps update workflow](maps-updates.md) keeps the integrated interface and
requires a reviewed adapter for each changed Maps version.

The [default symbol registry](maps-default-symbols.md) supplies all 32 typed
symbols for both arrows, shows them in Maps settings before any custom capture,
and preserves corrections across Pod payload updates to the same Maps version.

## Build and test the preview

Build with JDK 17 and the Android SDK command-line tools. Install `platforms;android-36`, `build-tools;35.0.0`, and `platform-tools` using `sdkmanager`. Set `JAVA_HOME` and `ANDROID_HOME` to those installations. Android Studio is optional. [Android command-line build guide](https://developer.android.com/build/building-cmdline)

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleRelease
```

On Linux or macOS, run the same tasks with `bash ./gradlew`. For the device probes, connect an Android 12 or newer phone and run `:app:installDebug`, or install `app/build/outputs/apk/debug/app-debug.apk` with `adb install -r`. The debug app uses its own package ID. A local `:app:assembleRelease` produces `app/build/outputs/apk/release/app-release-unsigned.apk` for signing.

- **Driving test.** Open **Tests and diagnostics → Driving test** in the debug APK on an emulator or phone. **Simulation** runs a 23-checkpoint scenario through two trips using the Kotlin parser, attachment reducer, and local fixtures. **GPS replay** runs a public street route against Google Maps after you enable mock location and Notification access. [Driving test instructions](maps-adapter.md#simulated-driving-check)
- **Google Maps probe.** Grant Notification access, start the probe, then launch a trip in Maps. Compare the reported hints and callback timing with the next step in Maps, including while the phone is locked. For attachment validation, return to the probe while Maps is navigating and tap **Inspect active Maps notifications**. The dialog shows the available bitmap thumbnail and where distance tokens were found. The probe keeps observations in memory for up to 15 minutes and omits street and destination text.
- **Tripper Pod bench.** While parked, grant Nearby devices access, start the scan before switching on the ignition, and select your physical Pod. Compare the Pod’s screen with the bench instructions and record the phone and Pod versions. Pairing stays provisional until a bench-established physical cue is confirmed. The test display uses a fixed left turn at 167 m.

The [automated emulator driving test](maps-adapter.md#automated-emulator-test) steps through all 23 in-app checkpoints. Its live mode compares the Maps banner and notifications with the fake display and exercises the debug attach and Stop actions.

Use **Open Pod controls → Connect to Pod** for a remembered Pod, or **Use connected Pod for navigation** after bench setup.
Then **Attach current Maps trip → Send Maps guidance to Pod** to enable approved turns with automatic Day/Night appearance.
Inside patched Maps, r11 combines these into **Send current Maps trip to Pod**
when the verified Pod is already connected. The [r10 report and r11 follow-up](r10-stationary-ride-followup.md)
records the departure-arrow fix and explains stationary versus moving Compass.
Use **Ride diagnostics** to inspect connection events. [Parked device test instructions](pod-transport.md#parked-device-test-build)

The [r13 ride follow-up](r13-ride-followup.md) adds switchable recording,
2,000-event retention and full report export, repairs idle Compass recovery, and
keeps numbered roundabout tests in the main slot only. It also documents the
native-clock theme limitation and adds measurements for the reported distance lag.

The [r14 ride follow-up](r14-ride-followup.md) introduced bounded speed-based
distance updates and saved connection preferences that remain effective after
Stop and a later app opening or ignition cycle. Its experimental custom clock
was removed at the user's request in [r15](r15-native-clock-only.md).
Normal navigation/Compass Day/Night flags remain; native-clock appearance is
still under investigation.

The [r16 native-clock test](r16-native-clock-test.md) adds an explicit,
one-shot parked comparison of native clock byte 6 (`00 → 01 → 00`). Normal
clock synchronization stays unchanged; a successful write does not prove that
the clock appearance changed.

The [r17 follow-up](r17-automatic-appearance.md) makes companion screens,
navigation and Compass use Day from 07:00 to 19:00 and Night otherwise, using
phone local time. Manual brightness overrides are removed; color palettes
remain. It also adds forward-edge selection for landscape mount calibration.
The R16 physical observation did not establish a native-clock theme override.

The [r18 follow-up](r18-calibration-compass.md) adds an illustrated mount
calibration guide, audits automatic appearance through ordinary display builders,
and adds Compass setup diagnostics and bounded magnetic-source fallback.

The [r19 follow-up](r19-mounted-compass-lean.md) keeps the saved fixed-mount
alignment through lean, turns and ride restarts, corrects heading for an inclined
phone mount, and adds tilt/lean readings to ride diagnostics.

The bench's **Start all 54 symbols** runs the [automatic symbol check](automatic-symbol-check.md)
in the automatic appearance resolved when it starts. It records Android write failures separately from
symbols the rider marks missing or wrong, and saves a copyable report.

### Continuous integration

The [Android workflow](../.github/workflows/android.yml) checks Python tools, builds both app variants and the instrumentation APK, and verifies matching feature components, permissions, and replay assets. It also validates both embedded payload variants. The project is source only: CI does not upload APKs, no compiled application binaries are distributed, and there is no Play Store publication. Build locally for device testing. Release retains normal signing, optimization, and non-debuggable packaging; these do not remove features.

## Roadmap and validation guides

The mirror targets one selected Pod and one explicitly attached Maps trip. It mirrors verified maneuvers and distances, syncs the local 24-hour clock, and recovers a dropped connection while the session remains eligible. Optional foreground/presence connection, idle Compass, display appearance, and diagnostics share the same source in both variants. The integrated source can supply a following maneuver from the same original observation as the current turn; output also requires its own selected-Pod small-slot approval. Missing or ineligible following data leaves that slot blank without suppressing a valid current turn. The standalone notification adapter supplies no following maneuver. The bottom line remains blank during live guidance. The roadmap separates source implementation from build and device evidence.

| Guide | What it covers |
| --- | --- |
| [Phone and Pod test checklist](phone-pod-checklist.md) | Concise parked setup, Maps guidance, reconnect, GPS/magnetic Compass, and paired battery checks on your own devices |
| [Feature roadmap](feature-roadmap.md) | Build order and acceptance checks for Compose, Maps search and guidance, audio, Compass, clock sync, auto-connect, multi-stop trips, battery life, and themes |
| [Kotlin implementation handoff](implementation.md) | Toolchain, Compose UI, component contracts, session lifecycle, permission flow, and build order |
| [Google Maps adapter](maps-adapter.md) | Destination search and launch, active-trip attachment, notification input, and audio and offline checks |
| [Pod BLE transport](pod-transport.md) | GATT client and server, pairing, write scheduling, reconnect, native-clock recovery, and packet tests |
| [Pod display resources](pod-resources.md) | Full reference icon map, compass sectors, digits and units, day/night flags, startup screens, and evidence limits |
| [Security and Pod safety](security-and-pod-safety.md) | App trust boundaries, the command allowlist, write validation and pacing, and release checks |
| [Logical walkthrough](logic-walkthrough.md) | Maps and Pod state transitions, failure paths, regression coverage, and lint decisions |
| [Upstream comparison](upstream-comparison.md) | Exact inspiration-project revisions, adopted improvements, and implementation tradeoffs |

## Google Maps navigation and the data bridge

**Search in Google Maps** opens Maps search. Pick the place and start navigation in Maps. On the recorded emulator profile, grant Notification access and tap **Attach current Maps trip** in the debug app once Maps shows a supported turn with a step distance. **Detach Maps trip** clears the preview and leaves the trip running in Maps. Maps search has no documented callback that returns the selected place to the companion. [Google Maps search intents](https://developer.android.com/guide/components/google-maps-intents#search_for_a_location) · [Google Maps adapter](maps-adapter.md)

For multiple stops, use **Pause at this stop** and then **Confirm same trip continues** after continuing in Maps. The fresh cue is reviewed before resuming the same attachment. Automatic continuity is not inferred from notification keys: the emulator reused them across different trips. An optional one-shot watcher can attach to the next navigation started directly in Maps; sending it to the Pod remains a separate action. [Multi-stop capture](maps-adapter.md#two-stop-emulator-observation)

For a known destination, use `ACTION_VIEW` with the documented `google.navigation:` URI and target `com.google.android.apps.maps` to request driving navigation from the phone's current location to a coordinate.

```kotlin
val navigation = Intent(
    Intent.ACTION_VIEW,
    Uri.parse("google.navigation:q=28.6129,77.2295&mode=d"),
).setPackage("com.google.android.apps.maps")
startActivity(navigation)
```

The app should catch `ActivityNotFoundException` and explain that Google Maps needs to be installed or enabled. Encode user-entered destinations with `Uri.encode()` and prefer validated coordinates for offline launch. `mode=d` is driving. `mode=l` is the documented two-wheeler mode where Maps supports it. Keep the selected mode explicit because two-wheeler routes can avoid roads that prohibit motorcycles. [Google Maps intents](https://developer.android.com/guide/components/google-maps-intents#launch_turn-by-turn_navigation) · [Google Maps two-wheeler directions](https://support.google.com/maps/answer/11473680)

The intent hands off the destination. It has no documented result or callback for turns, distances, or rerouting. A user-authorized Kotlin `NotificationListenerService` can read matching Maps notifications after the user arms mirroring. The [Maps adapter guide](maps-adapter.md) defines package and layout filtering, safe extraction, and when the listener may reconcile an active notification. A notification alone cannot establish which destination the intent launched. Google's structured Navigation SDK feed belongs to SDK-managed routes. [Android notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService) · [Navigation SDK turn-by-turn feed](https://developers.google.com/maps/documentation/navigation/android-sdk/tbt-feed)

```mermaid
flowchart LR
    App[Compose companion] -->|Search or navigation intent| Maps[Google Maps]
    Maps -->|Voice and alerts| Audio[Phone or user-selected Bluetooth audio]
    Maps -->|Navigation notification| Listener[Notification listener]
    Listener -->|Typed maneuver and distance| Session[Session validator]
    Session --> Codec[Kotlin Pod codec]
    Codec --> Guard[BLE write guard]
    Guard -->|Approved 20-byte GATT writes| Pod[Tripper Pod]
```

Google Maps can change its notification channel, extras, layout, and icons. Inspect standard title, text, subtext, and icon fields first, then assess reading known custom `RemoteViews` layouts if needed. Existing integrations report that the direction can live only in an arrow image and the distance to the turn can be absent from standard text fields. The trip summary's distance is distance to the destination. Test a small set of verified arrow templates or versioned resource identifiers if needed. Street names alone are insufficient for inferring direction. Gadgetbridge reports that Maps Live Updates can make its parser miss instructions. Test these layouts, report when guidance cannot be read, and leave Maps settings under the user's control. [Maps for Pebble notification analysis](https://github.com/peblum/maps-for-pebble/blob/main/docs/google-maps.md) · [StarPath implementation notes](https://github.com/LiberiFatali/starpath/blob/main/docs/IMPLEMENTATION.md) · [Gadgetbridge Maps integration](https://freeyourgadget.codeberg.page/gadgetbridge_org/basics/integrations/navigation/#google-maps)

Normalize the maneuver and its distance to metres, including localized digits and units. Do not infer a following turn from a notification that lacks it: this adapter leaves the secondary slot blank. The integrated publisher has a separate atomic current/following path and slot-specific approval; bottom-line extras remain deferred. Stop resending the old turn as soon as the active arrow or distance is unknown, Maps reroutes, or its notification disappears. A replacement window keeps the session open without resending old guidance. Use measured notification cadence and lifecycle evidence to handle long legs. A missing distance is unknown and a removed notification does not establish arrival.

### Preserve the audio path

The companion reads notifications passively and uses BLE GATT only for display data. It leaves Maps notifications in place and does not request audio focus, capture or synthesize speech, change volume or routing, open an audio Bluetooth profile, or toggle Bluetooth. Use a silent status notification if running the connection in a foreground service. Connecting, retrying, or stopping the Pod mirror should leave the user's Google Maps mute, alerts-only, and Bluetooth speaker preferences effective. Verify this by comparing a Maps-only baseline with the bridge enabled using the phone speaker and a helmet headset. [Android audio focus](https://developer.android.com/media/optimize/audio-focus) · [Google Maps voice settings](https://support.google.com/maps/answer/11523237)

### Offline behavior

The companion's notification and BLE paths are local and need no network or routing API. Offline mirroring should work **if** Google Maps can calculate a route and continues posting readable instructions. Google's offline instructions cover driving when the entire route is inside an unexpired downloaded area. Offline traffic and alternate routes are unavailable. Use a coordinate and `mode=d` for the first offline test. Test `mode=l` separately, since the offline documentation does not promise two-wheeler routing. Maps downloads voice directions separately, so verify that spoken prompts already work before testing offline. [Google Maps offline navigation](https://support.google.com/maps/answer/6291838?co=GENIE.Platform%3DAndroid) · [Google Maps voice downloads](https://support.google.com/maps/answer/11523237)

## Tripper Pod BLE protocol

Both reference implementations patch Waze to read its in-process guidance callbacks. Only the Pod protocol and connection behavior carry over to a standalone Kotlin app. The India branch adds a default roundabout mapping for left-hand traffic, makes compatible radar mode the default, and adds a 2.5 s timeout for a missing GATT write callback. The characteristic UUIDs, frame layout and CRC are shared. The upstream project reports testing on a Meteor 350 Pod with a Galaxy S23. The fork cites the same setup and provides code and fixture evidence for its changes. Its numbered roundabouts and write-timeout recovery still need a target-Pod test. [Upstream protocol at `7c4235d`](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md) · [India fork change at `0f07c32`](https://github.com/Fahrudeen/wazetripper-india/commit/0f07c323ee434e4c74e1fee374e1baa117783a0b)

Use the [transport guide](pod-transport.md) for Android API calls and callback sequencing and the [display catalog](pod-resources.md) for the full reference icon map and screen resources. The tables below describe the typed navigation layout. The initial capability profile still rejects any following arrow; the broader display profile and transport impose separate slot approval. The [safety guide](security-and-pod-safety.md#allowlisted-pod-operations) defines what the app may send.

### Transport and session

| Field | Value |
| --- | --- |
| Advertised name | `RE_DISP` |
| GATT service | `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |
| GATT characteristic | `01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0` |

1. Open a phone-side GATT server and register the same writable service and characteristic (`WRITE` and `WRITE_NO_RESPONSE`). The Pod writes replies to it over the same BLE connection. The reference Pod has no usable notify path for these replies, and the phone need not advertise. Verify service registration before starting the handshake.
2. Connect to the selected Pod as a GATT client with `TRANSPORT_LE`. Check the service, characteristic, and write properties. Allow about 200 ms after discovery before the first command. Upstream observed a short ignition advertising window on its setup, so open the connect screen before turning on the bike. Measure the window on the target Pod.
3. For first use, send `21 01` to show the PIN. Accept digits of the verified profile's length, preserve leading zeros, and encode them as ASCII in bytes `1..6` of `20`, padding unused positions. This exchange has no decoded acknowledgement in the references. Remember the Pod only after verified feedback or a validated physical confirmation, with manual retry on failure.
4. For a remembered Pod, use the `21 00` resume, `50` clock, and two-ping sequence in the [transport guide](pod-transport.md#first-use-and-remembered-connections). Use 24-hour phone time and apply the safety pacing floor as well as the setup delays.
5. Prefer `WRITE_TYPE_NO_RESPONSE` if the characteristic supports it, otherwise use `WRITE_TYPE_DEFAULT`. Serialize GATT operations and handle platform rejection, callback failure, and timeouts. Scope callbacks and timers to the current GATT connection so a late callback cannot release a pending write on a new connection. A successful local write callback does not prove that the Pod rendered the frame. On reconnect, clear the old queue and send only guidance that is still valid for the current route.

The upstream implementation checks once per second and sends `03 00` when there has been no write for roughly 2 s. It also resends the current navigation screen about every 2 s while guidance is active. These timers serve different purposes. The Pod reportedly closes the connection roughly 4–5 s after screen refresh stops even if pings continue. On route end or unreadable guidance, stop refreshing the turn. The observed route back to the native clock is to let the Pod close the link and reconnect without sending a screen. A phone-initiated disconnect did not consistently bring back advertising in upstream testing. Use bounded retries and test the recovery path on the target Pod. [Upstream GATT implementation](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperBridge.java) · [India fork GATT implementation](https://github.com/Fahrudeen/wazetripper-india/blob/0f07c323ee434e4c74e1fee374e1baa117783a0b/src/com/waze/wazetripper/TripperBridge.java)

### Frame and maneuver encoding

Each command is **20 bytes**. Compute CRC-16/CCITT-FALSE across bytes `0..17` with polynomial `0x1021`, initial value `0xFFFF`, MSB first, no reflection or final XOR. Store the CRC high byte first in `18..19`. Zero-fill unused command payload bytes. The zero-padded commands `21 01`, `21 00`, and `03 00` have CRCs `50 A7`, `40 45`, and `45 D9`, respectively.

| Byte offset | `10 11` navigation frame |
| --- | --- |
| `0..1` | `10 11` command |
| `2` | Current maneuver icon |
| `3..5` | Distance to current maneuver, unsigned 16-bit big-endian value plus one unit byte |
| `6` | `00` day, `01` night for the initial implementation. References also encode an intensity ramp here |
| `7` | Separately approved following-maneuver selector, otherwise `FF`; small keep/exit left uses `2B`, right uses `2C` |
| `8..9` | `FF FF` for ordinary navigation |
| `10` | `41` |
| `11..13` | `FF FF FF` for no trip summary in the first usable build |
| `14..17` | `00 00 00 00` |
| `18..19` | CRC, big-endian |

Distances through 999 m use raw metres and unit `01`. From 1,000 m use `floor(metres / 100)` with unit `02`. Reject values that would exceed `0xFFFF` after conversion. Reference encoder saturation can be checked in isolation. The [display catalog](pod-resources.md#digits-units-and-fixed-characters) describes optional bottom-line formats and the separate clock command.

| Maneuver | Pod icon bytes |
| --- | --- |
| Straight / destination | `09` / `00` |
| Left / right | `14` / `15` |

These four baseline icons remain in the minimal codec profile. The shared app profile adds sharp/slight turns, keep/exit directions, both U-turn directions, and exits 1–9 for both roundabout directions (32 typed maneuvers total). The [display catalog](pod-resources.md#navigation-icons) lists their selectors. Each maneuver needs its own parked rendering confirmation before live output; reference screens cannot grant that confirmation.

This first-build codec fixture encodes left at 167 m in day mode and leaves optional fields blank. It is a synthetic byte check and requires bench validation before live use. The [transport fixtures](pod-transport.md#validation) also include the upstream capture with a populated summary for reference-only codec tests.

```text
10 11 14 00 A7 01 00 FF FF FF 41 FF FF FF 00 00 00 00 A7 EB
```

Also check CRC for ASCII `123456789` (`29B1`) and the distance boundary (`03 E7 01` at 999 m, `00 0A 02` at 1,000 m). The upstream fixture suite separates real captures from external vectors and regression locks. A passing byte test alone does not confirm how every firmware renders a packet. [Upstream packet fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java)

## Kotlin implementation and validation

Start with two independent probes. A phone prototype must extract both the direction and distance **to the next maneuver** on the target Maps version, including with the screen locked. A BLE bench prototype must render known test frames on the target Pod. Combine the two only after both probes pass. Then check offline and audio alongside the combined bridge.

- Keep the notification adapter, navigation session, pure Kotlin packet codec, and Android BLE transport separate. The BLE transport should use a serialized queue, coalesce redundant guidance updates, and keep handshake operations ordered. Refresh a valid screen on its own timer while the phone is locked. Expose connection and Maps guidance availability as separate statuses.
- Start the `connectedDevice` foreground service from the visible app and use a silent status notification. Follow the [Android entry points](implementation.md#android-entry-points) for the Android 12+ baseline. Maps owns navigation location; optional GPS Compass requests its own precise Location grant and foreground-service type. Calibrated mounted Compass uses local sensors instead.
- Filter unrelated packages before reading notification content. Keep route data in memory and retain only the selected Pod identity and user preferences. Use redacted fixtures for parser tests and keep notification text, destinations, and PINs out of routine logs.

| Validation | What to prove |
| --- | --- |
| Maps feed | Record Android version, Maps version, locale, navigation mode and Live Updates state. Verify turn direction and distance, rerouting, arrival, manual stop, screen lock, and listener loss. Unsupported layouts must stop showing old guidance. |
| Pod bench test | Record bike model and Pod firmware if available. Verify PIN, remembered connection, the four initial arrows, watchdog, drop recovery, and clock return. Test Compass, roundabouts, appearance, and other new resources separately when their profile checks are ready. |
| Audio regression | Compare Maps alone with the bridge active on the phone speaker and helmet headset. Verify spoken directions, alerts-only, mute, screen lock, and that BLE retries leave audio routing and media ducking as Maps handled them in the baseline. |
| Offline | Download the area and voice before testing. Disable Wi-Fi and mobile data while keeping GPS and Bluetooth available. Launch a coordinate route fully inside the downloaded area, then verify Maps voice, notification updates, and Pod display separately. Repeat after starting online then losing data. Record two-wheeler results separately. |

The reference projects license their original code under Apache-2.0 and credit wazeology. The Kotlin companion is a separate implementation. Preserve applicable license and notice text if source is reused. [Upstream license and notices](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/NOTICE.md) · [India fork license](https://github.com/Fahrudeen/wazetripper-india/blob/0f07c323ee434e4c74e1fee374e1baa117783a0b/LICENSE)
