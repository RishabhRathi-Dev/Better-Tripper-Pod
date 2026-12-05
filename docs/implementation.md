# Kotlin implementation handoff

This is the implementation handoff for Better Tripper Pod. The Gradle scaffold and two independent debug device probes are available. Validate them on the target phone and Pod before enabling live mirroring. Use the [Maps adapter guide](maps-adapter.md) for input, the [Pod transport guide](pod-transport.md) for BLE, and the [display catalog](pod-resources.md) for resource evidence. The [feature roadmap](feature-roadmap.md) owns the phased scope. The [security and hardware safeguards](security-and-pod-safety.md) own write and permission policy from the first scaffold onward.

## First usable build

From the Jetpack Compose UI, the rider can select a Pod and grant Nearby devices and Notification access. For a known address or coordinate, they can start navigation directly in Google Maps. For a place name or broad query, they can search in Google Maps, select a result and start navigation there, then return to the companion and tap **Attach current Maps trip**. Google Maps continues handling the route, alert sounds and spoken directions. The Pod mirrors a verified current turn and its distance. When the bridge cannot read the current next turn, the companion reports the reason and stops resending guidance.

Keep the first usable build to one selected Pod, one online single-destination Maps trip, the four initial maneuver icons, and the verified distance in metres. Sync 24-hour phone time during remembered setup and use bounded recovery within the active session. Show silent connection status and a Stop mirroring action. Fill the next icon with `FF`, bytes `8..9` with `FF FF`, and the bottom line with `FF FF FF`. A dedicated debug build may send a known test arrow while parked, with the same write guard and no live mirror at the same time.

Validate offline driving before claiming it, and treat two-wheeler routing as a separate explicit mode and test. The roadmap adds verified symbols, Compass, ignition auto-connect, multi-stop trips, and appearance controls in later stages. No roadmap entry expands the baseline allowlist or permissions by itself.

## Scaffold and boundaries

The starting toolchain uses JDK 17, Gradle wrapper 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.3.0, `minSdk=31`, and `compileSdk=targetSdk=36`. `betterTripperPod` is the Gradle project name, `Better Tripper Pod` is the app name, and `dev.bettertripperpod` is the Android namespace and release application ID. The debug variant adds a `.debug` application ID suffix, Notification access for the Maps probe, and Nearby devices access for the Pod bench. [AGP compatibility](https://developer.android.com/build/releases/agp-8-13-0-release-notes?hl=en)

### Jetpack Compose migration

`:app` enables Compose and uses `org.jetbrains.kotlin.plugin.compose` at the same version as the Kotlin Gradle plugin. The build pins the Compose BOM and declares Material 3, Activity, and Lifecycle dependencies explicitly. The launcher and both debug probes now use Compose. CI checks the release APK manifest for approved permissions and exported components before uploading the unsigned artifact. [Compose compiler setup](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler) · [Compose BOM](https://developer.android.com/develop/ui/compose/bom)

Move the launcher and setup UI, the Maps and Pod status screens, and the two debug-only probes to Compose. Use a shared Material 3 theme for color, typography and components. Follow the system light or dark preference initially and use the theme when adding the roadmap’s appearance controls. Retain separate debug entry points and keep their diagnostic code and manifests in `src/debug`. [Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3)

Use a screen-level `ViewModel` for UI state and collect its immutable `StateFlow` with `collectAsStateWithLifecycle()`. Keep the guidance reducer and connection lifecycle with the coordinator and service. Send search, navigation launch, permission requests, pairing and Stop through explicit user actions so recomposition and returning from Maps cannot repeat them. Keep destination drafts and PINs in memory, outside saved state and logs. Clear PIN input on submission, cancellation or leaving the pairing phase. [Compose state](https://developer.android.com/develop/ui/compose/state)

### Module responsibilities

| Location | Responsibility |
| --- | --- |
| `core/src/main/kotlin/dev/bettertripperpod/core/model` | Typed maneuver, guidance observation, event, and state. No Android classes. |
| `core/src/main/kotlin/dev/bettertripperpod/core/maps` | Pure parser, distance normalization, and `MapsTripSession` reducer with explicit monotonic time, attachment generations, and source continuity. |
| `core/src/main/kotlin/dev/bettertripperpod/core/protocol` | Pod icon mapping, frame encoding, CRC, command validation, and packet fixtures. No BLE operations. |
| `app/src/main/kotlin/dev/bettertripperpod/maps` | `MapsLauncher` for explicit search and navigation intents. `MapsNotificationListener`, `MapsAttachment`, and the emulator extraction profile live under `app/src/debug/kotlin/dev/bettertripperpod/maps` until the target layout is verified. |
| `app/src/main/kotlin/dev/bettertripperpod/session` | `PodSessionService` and coordinator. Own the single running session, timers, status, and permission or adapter transitions. |
| `app/src/main/kotlin/dev/bettertripperpod/ble` | Scan, GATT client and server, serialized operations, handshake, cancellation, and reconnect. Own the final check before every write. |
| `app/src/main/kotlin/dev/bettertripperpod/ui` | Compose screens and Material 3 theme. Render destination and mode, Pod selection and PIN, independent Maps and Pod statuses, and bridge controls. |

`:app` depends on `:core`. Use an application-scoped event relay so the system-bound listener can reach the service in the same process without owning or starting it. Keep UI and service state separate from transient Android callbacks. A serialized coroutine event loop can own state mutations while UI observes immutable `StateFlow` snapshots. Use separate monotonically increasing generations for the user's mirror session and for each GATT connection attempt. A listener event captured during an old mirror session or a BLE callback from an old connection must have no effect.

### Android entry points

- The launcher activity is exported. The foreground service is private and declares `android:foregroundServiceType="connectedDevice"`. Declare `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, and Nearby devices permissions `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`. Handle runtime denials and revocations. Verify the target Pod remains visible when using `neverForLocation`. The baseline has no advertiser, location access, internet permission, audio permissions, or accessibility service. Later Compass location and opt-in background presence need their own permission review. [Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions) · [Foreground service requirements](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device)
- `MapsNotificationListener` has `android:exported="false"`, `android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"`, and the action `android.service.notification.NotificationListenerService`. Notification access is granted via Android settings. Keep ongoing and silent notifications eligible. Filter by Maps package before reading content. `POST_NOTIFICATIONS` controls visibility of the companion's own notification on Android 13+ and is separate from listener access. The service must supply a notification even if this permission is denied. [Notification listener manifest](https://developer.android.com/reference/android/service/notification/NotificationListenerService) · [Notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission)
- Start the foreground service from the visible activity after the required grants. Promote it promptly to foreground with a low-importance, silent channel. An eligible direct launch can arm the mirror before launching Maps. With Maps search, the rider starts navigation in Maps and arms the mirror by explicitly attaching from the visible companion. Maps search and direct navigation are available independently of mirror setup. Use an explicit, immutable Stop action that targets the companion only. Use `START_NOT_STICKY` for the first build and require explicit reactivation after process death. No boot receiver, device presence event, or notification listener may launch a trip.
- When a user taps Stop, invalidate guidance, discard pending frames, cancel retries, close the transport, and stop the foreground service. Do not reconnect in the background after Stop to clear the display. If an old turn is visible briefly, the next user-initiated connection can recover clock mode. Repeated Stop calls must be safe. System destruction or Nearby devices permission loss also takes the immediate BLE cleanup path. Leave the active Maps trip and its audio intact.

## Contracts to implement first

Use these names as starting points. Put input types in `:core` and Android translators in `:app`.

| Type | Minimum contract |
| --- | --- |
| `Maneuver` | Typed values for straight, left, right, and destination initially. Model U-turn direction and numbered roundabout exits explicitly when capture evidence supports them. Unknown has no current-icon encoding. |
| `Guidance` | `maneuver` and `distanceMeters` as a validated nonnegative integer. Reserve typed optional next maneuver and summary for future profiles. The baseline has no text fields or Android objects in the encoder input. |
| `GuidanceEvent` | `GuidanceAvailable(guidance)`, `GuidanceUnavailable(reason)`, `SourceRemoved`, `SourceDisconnected`. Stamp events with mirror generation, notification key when applicable, capture order, and monotonic receive time. Ignore older parser completions for a source after a newer event or disconnect. |
| `GuidanceState` | `Disarmed`, `WaitingForMaps`, `Active`, `Unavailable(reason)`. Internally track the active source key and last valid observation. Reasons distinguish missing distance, unknown maneuver, rerouting, source lost and unsupported layout. |
| `PodConnectionState` | Distinguish idle, scanning, connecting, discovering, waiting for PIN, initializing, ready, recovering and error. Keep this independent of Maps guidance availability. |
| `PodCodec` | Encode allowlisted show PIN, resume, PIN, clock, ping, and navigation payloads as newly owned 20-byte arrays. Validate typed inputs before encoding. CRC, opcode and field validation, and byte-order tests run on the JVM. |
| BLE transport boundary | Accept a selected device, typed pairing actions, and the latest desired navigation snapshot or `null`. Expose connection state. Only the transport submits validated frames and owns retry and refresh timers. No caller can submit a raw frame. |

### Guidance lifecycle

| Trigger | Expected behavior |
| --- | --- |
| Search in Google Maps | Stop any current mirror before opening a search for a new trip. The rider selects a result and starts navigation in Maps, then explicitly attaches from the companion. |
| Launch to a known destination | Check the listener snapshot before arming. If it shows an active route, have the rider end it in Maps before arming a new destination or explicitly attach to the current trip. If the snapshot is unavailable, offer Maps without mirroring. Once armed, require a fresh recognized post. A new post may reuse a key, and neither a key nor a timestamp confirms a destination. |
| Attach current Maps trip | After the rider taps the action, reconcile the connected listener’s active notifications for this mirror generation. Accept one eligible, recognized source with a verified maneuver and step distance under the session freshness rules. When the snapshot’s freshness is uncertain, wait for a fresh valid update before sending guidance. If the source is missing, ambiguous or unreadable, report that state and suppress display writes. An attach follows the running Maps trip without inferring its destination. |
| Valid turn and distance for the active source | Replace the latest snapshot. Independently refresh the current frame while BLE is ready. Treat a distance change as an update even when the arrow stays the same. |
| Unrelated Maps notification | Ignore without affecting the active route. Only a recognized lifecycle event for the tracked source may invalidate it. |
| Tracked source becomes unreadable, reports rerouting, or is removed | Clear desired guidance and pending navigation immediately. Give a replacement notification a short grace window before reporting stop or loss. Never send the old turn during that window, and never infer arrival from removal. An already displayed turn can remain until the Pod's own watchdog expires. |
| Verified intermediate stop or leg transition in the multi-stop milestone | Keep the same mirror generation through the stop and resume updates on a fresh, verified step from the same trip, including a replacement source with established continuity. Suspend screen refresh while waiting. Keep the companion in the background and let Maps handle any Continue action. If continuity remains uncertain after bounded recovery, require a fresh **Attach current Maps trip** action. |
| Listener disconnects while access remains granted | Clear guidance and mark the source unavailable. Reconcile active notifications only for the same armed session. Require a fresh accepted post for a new launch that never acquired a source. |
| A required mirror grant is revoked | Loss of Notification access disarms Maps and clears pending navigation writes. The eligible Pod connection can return to clock mode. Loss of Nearby devices closes the transport and cancels recovery in every mode. Require explicit user reactivation after restoring the relevant grant. Denial of `POST_NOTIFICATIONS` only affects status notification visibility. |
| Pod disconnects | Keep tracking Maps in memory while reconnecting. Reinitialize the GATT session and only send the currently eligible guidance. Never replay the old write queue. |
| Stop, relaunch, or process restart | Invalidate the old generation and stop its timers and callbacks. A new process starts disarmed. Launch failure rolls back the new mirror; Maps should remain launchable even if Pod setup fails. |

Use `SystemClock.elapsedRealtime()` for intervals, captured in Android and passed into the reducer. Avoid extending the lifetime of guidance based on BLE write success or repeated re-encoding. A long unchanged Maps step may be legitimate. For the device probe record notification cadence, including intervals without callbacks while the screen is locked. Use a conservative, configurable age limit in the first debug mirror, for example 30 s, then tune against those observations. Validate that this neither preserves stale directions nor drops out repeatedly on normal long legs before calling the app usable. Keep raw notification text and images in memory. Store only the selected Pod identity and user settings. Never store PINs or ship location history or notification dumps in routine logs.

### UI flow

Show separate Pod and Maps states, such as **Pod ready** and **Waiting for Google Maps**. Setup offers Notification access, Nearby devices, and Bluetooth enable via Android's settings. Scan from a visible screen, let the rider select the physical Pod, and show the PIN field only in the PIN phase. Remember the Pod after validated pairing confirmation and offer **Forget Pod** to clear the selection and cancel reconnect.

Offer **Search in Google Maps** for choosing a place, **Start in Google Maps** with an explicit travel mode for a known destination, **Attach current Maps trip** for a trip already underway, and **Detach Maps trip**. Google’s documented search intent opens the results in Maps and defines no callback with the selected place. The rider can use Maps before configuring a Pod or granting mirror permissions. If a later Sharesheet import can interpret a verified Maps payload, load it into an editable destination draft for explicit confirmation. Returning from Maps, rotating the activity or changing appearance should preserve the active session. [Google Maps intents](https://developer.android.com/guide/components/google-maps-intents#search_for_a_location) · [Maps adapter](maps-adapter.md)

## Implementation order and acceptance

1. **Scaffold and pure Kotlin codec.** Create the wrapper and `:app` and `:core` modules. Implement CRC, fixed commands, distance encoding, and basic maneuver mappings. Match the README's synthetic first-build frame and the fixed command, PIN, and time vectors in the transport guide. Check blank optional fields, endian ordering, `999`/`1000` m, out-of-range rejection by the write guard, and rejection of the reference capture's populated summary by the baseline write guard.
2. **Maps-only phone probe.** Add the explicit intent, notification access onboarding, and a debug screen that reports classification and distance separately. Record actual Maps notifications for normal turns, a long unchanged leg, replacement, lock screen, reroute and stop. A readable direction without a reliable distance is a failed probe for the current screen format. Off-bike or passenger testing is suitable. Save only redacted or synthetic fixtures.
3. **BLE-only bench probe.** Add scan, the dual-role GATT connection, PIN and resume flows, and a debug control to show one known turn with a known distance. Implement the [write guard and pacing limits](security-and-pod-safety.md#allowlisted-pod-operations) before connecting to real hardware. Simulate wrong PIN, malformed input, write failure, and callback ordering in a fake transport. Check physical rendering, ignition behavior, lock screen, reconnect, and native-clock return while parked. Keep the Maps probe independent so either problem can be diagnosed in isolation.
4. **Migrate the UI to Compose and add Maps search.** Preserve both probes and verify that entering a broad query opens search results for rider selection. Verify direct launch for a known address or coordinate, leaving Maps before starting a trip, missing Maps, denied permissions, rotation and large text. Keep the APK build and release checks passing.
5. **Integrate the session and active-trip attachment.** Start in debug with the existing listener, the recorded emulator layout, the Kotlin reducer and an in-memory fake display boundary. The rider starts Maps independently and attaches from Compose. A search or direct launch ends the current attachment before opening Maps. Reuse the lifetime of the system-bound listener for this preview, with no foreground service or BLE session. Test previews, late or ambiguous notifications, loss of the tracked source, recovery, stale guidance, and Stop. Keep the release build and independent bench probe on their existing paths. Add the connected-device service and real transport only after the phone layout and Pod gates pass.
6. **Verify the online baseline.** Compare online Maps-only and bridged runs on the same phone, route, and audio output before calling the first build usable. Repeat with the screen locked, during a BLE retry, with a permission revoked, and after Stop mid-trip.
7. **Extend attachment across a multi-stop trip.** Capture the Maps lifecycle at intermediate stops before enabling automatic continuation on the Pod. Verify that one attach follows all legs on a route with at least two intermediate stops, including a stop at which Maps pauses and the rider continues in Maps. Repeat with a locked screen, a changed or skipped stop, and a replaced notification. Verify final arrival and cancellation, followed by a different trip, to test the session boundary. Use the [multi-stop release checks](feature-roadmap.md#5-multiple-stops) before claiming continuous support.
8. **Verify offline driving.** Download maps and voice, start offline, and repeat with network lost after start. Report routing, voice, notification readability, and Pod rendering separately. Keep two-wheeler results explicit.

Implement the remaining roadmap behavior in parallel with those device checks.
Keep new display commands and connection behavior on a fake transport until a
target profile passes the corresponding gate. The release preview can ship the
ordered Maps stop editor and app appearance independently of Pod compatibility.
Test Compass, clock changes, retries, stopover display clearing, and the Pod
appearance flag with a monotonic test clock and simulated inputs. Preserve the
one-attachment rule for verified continuation and offer a new attach when the
only Android evidence is a replaced notification with a reused key. Keep road
and bench acceptance results in the relevant guide.

Prepare the Android hardware path in debug for parked device validation. Reuse
the bench GATT transport for selection and explicit PIN confirmation. Give the
user-started, private connected-device service one transport owner and a
silent Stop action. Keep candidate screen tests visible and restrict live Maps
frames to separately verified phone observations and a verified screen for the
remembered Pod. The release preview permissions remain scoped to Maps launch
and app appearance until those checks pass.

Run these checks from the repository root in PowerShell.

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleRelease
```

Use `bash ./gradlew` on Linux and macOS. Inspect the merged debug manifest for unexpected permissions and exported components before a device run. Use `:app:installDebug` on a connected test phone. Build and unit checks cannot prove Maps notification compatibility or Pod behavior. Record each device run with the Android build, Maps version, locale, route mode, Live Updates state, screen lock state, audio output, bike model and Pod firmware when available. Keep these results in the corresponding guide as implementation progresses.
