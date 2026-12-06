# Better Tripper Pod feature roadmap

The Kotlin app is designed to mirror Google Maps guidance to a Royal Enfield Tripper Pod. Maps owns routing, stops, rerouting, voice, and alerts. The companion owns connection, symbol selection, Compass, clock sync, and its own appearance. The scaffold, codec, and independent debug probes are available. Target-device results are pending. Follow the [implementation handoff](implementation.md) and apply the [write allowlist and hardware checks](security-and-pod-safety.md) at every stage.

| Order | Deliverable | Release gate |
| --- | --- | --- |
| 1a | Jetpack Compose and Material 3 for the companion UI and debug probes, with a Maps search handoff | Implemented in the preview. Device checks cover the launch and probe flows, rotation, and one Maps launch per user action. Release APKs exclude debug probes. |
| 1a | User-run and automated driving checks | The debug app exercises scripted guidance and trip transitions. The emulator runner steps through all 23 checkpoints and compares real Maps turns, distances, screen-off callbacks, and trip events with the probe. [Driving checks](maps-adapter.md#automated-emulator-test) |
| 1b | Online Maps attachment and guidance lifecycle, followed by the first usable Pod mirror | The parked debug build can connect to a remembered Pod and mirror separately confirmed phone and Pod cues. The recorded target-phone candidate currently covers a left turn. Complete target pairing, clock, rendering, bounded recovery, and audio checks before release. |
| 1c | Attach once to an ordered multi-stop trip started in Google Maps | The debug simulation follows three legs in one attachment through two verified stopovers. Live continuation requires target-profile evidence that identifies the trip across replacement notifications. |
| 2 | Offline driving and expanded symbols | An already calculated route continued on the emulator without network. A fresh start needs a downloaded area and cached voice needs a separate check. The rider reports that all guarded bench symbols rendered and the bench stayed connected. Live Maps mappings have their own checks. |
| 3 | Compass when connected with no active route | The parked build offers idle Compass while Pod controls are visible. Target heading quality, live rendering, and clock fallback require device checks. |
| 4 | Ignition auto-connect and clock sync controls | The parked test build adds clock setup, one manual bench sync, and optional foreground and Android presence triggers for a confirmed Pod. Validate association, ignition timing, and the manual clock phase on the target devices. |
| 5 | Compose stop editor for building multi-stop trips from the companion | The emulator ran both reordered editor waypoints in driving mode. Verify stop retention for other supported route modes and follow the verified continuation gate in 1c. |
| 6 | Dark mode and selectable themes | App appearance settings persist independently. The parked build offers Day, Night, and By local time for eligible Pod frames. The timed transition and live day and night rendering require target checks. |
| Throughout | Battery profiling and accuracy regression checks | Measure the companion's additional power cost while preserving correct symbols, timely updates, audio, and reliable reconnection. |
| After the current roadmap | Custom notification symbols in Settings | Select an observed notification cue, preview and assign a supported Pod symbol, then review, disable, or remove the mapping. Verify that it applies only to matching cues and valid guidance. |

## Application UI in Jetpack Compose

The preview uses Kotlin Jetpack Compose with Material 3 for Maps search and launch and both debug probes. Build session setup, Pod selection, pairing, guidance status, and mirror controls on the same UI foundation. Extend it for Compass, clock, multi-stop, and appearance controls. Keep the app palette and the Pod display appearance independent. [Compose setup](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler) · [Material 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)

The debug launcher keeps **Pod controls** and **Tests and diagnostics** on
separate tabs. The maneuver card shows the accepted direction and step distance
while attached. A ready remembered Pod can switch between bench and navigation
from the visible controls on the same foreground link. [Parked connection checks](pod-transport.md#parked-acceptance-sequence)

Expose UI state from a ViewModel and let the session coordinator and transport own the running mirror. Handle permission prompts, launching Maps, and starting or stopping a mirror in response to explicit user actions. Verify rotation, returning from Maps, theme changes, large text, screen reader labels, keyboard insets, and the release APK's debug isolation. [Compose state](https://developer.android.com/develop/ui/compose/state)

## 1. Google Maps online, offline, audio, and symbols

- **Search in Google Maps.** Open search with the documented `geo:` intent. The rider selects the place and starts navigation in Maps, then taps **Attach current Maps trip** in the visible companion. This also supports trips started directly in Maps. The search handoff has no documented place-selection result. [Google Maps search intents](https://developer.android.com/guide/components/google-maps-intents#search_for_a_location)
- **Launch a known destination.** Keep the `google.navigation:` intent for a confirmed address or validated coordinate and an explicit route mode. Prefer coordinates for offline driving. Send broad or ambiguous queries to Maps search so the rider can choose among the matches. Direct navigation may select the first match when a text query has multiple results. [Google Maps navigation intents](https://developer.android.com/guide/components/google-maps-intents#launch_turn-by-turn_navigation)
- **Mirror an active trip.** Once the rider grants Notification access, they can attach to one active Maps navigation notification and enable Pod guidance while the app waits for a usable cue. Only a fresh approved maneuver and step distance reach the Pod. If the tracked guidance becomes unreadable or Maps reroutes, clear the desired display and stop refreshing the previous turn while Maps continues routing and audio. Test active navigation, preview only, a long straight, rerouting, notification replacement, screen lock, and Stop. [Maps adapter](maps-adapter.md) · [Android notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- **Later destination conveniences.** Validate whether a place shared from the target Maps app can populate a destination draft for rider confirmation. If in-app Google suggestions are needed, evaluate Places Autocomplete (New) as an optional online feature with an API key and billing. Consider opt-in detection of the next Maps trip only after verifying the notification feed and Android lifecycle behavior. [Receive text shares](https://developer.android.com/develop/ui/compose/sharing/receive) · [Places SDK usage and billing](https://developers.google.com/maps/documentation/places/android-sdk/usage-and-billing)
- Use an evidence-backed mapping for each supported pair of Maps signal and Pod icon. Start with straight, left, right, and destination. Add sharp and slight turns, keep and exit arrows, U-turns, and roundabouts only after inspecting Maps fixtures and bench-testing their displays. Verify the next-turn distance rather than the total trip distance. For roundabouts, require a verified direction family and exit number before displaying a numbered symbol. Do not reuse an old turn, invent an exit, or silently send a straight arrow for an unknown cue. Optional next-turn and ETA fields remain blank until verified.
- Let Maps speak with the user's current settings. The companion reads notifications passively, keeps its own status silent, and uses BLE only for display. Compare Maps alone and bridged on the phone speaker and helmet headset. Cover spoken directions, alerts-only, mute, screen lock, Pod retries, and an active media stream. Any missing, duplicated, or rerouted audio caused by the bridge blocks release.
- For offline driving, download an unexpired area covering the whole route and let Maps download voice data while online. Start a coordinate trip with Wi-Fi and mobile data off, Bluetooth and location available. Also start online and lose connectivity mid-trip. Record routing, spoken voice, Maps notifications, and Pod rendering separately. Offline turn information still depends on readable notifications. Offline traffic and alternate routes are unavailable, and offline two-wheeler mode needs its own proof. Never silently replace it with driving. [Maps navigation intents](https://developer.android.com/guide/components/google-maps-intents) · [Offline area limits](https://support.google.com/maps/answer/6291838?co=GENIE.Platform%3DAndroid) · [Voice guidance and downloads](https://support.google.com/maps/answer/11523237)

## 2. Compass in idle mode

The debug **Pod display preview** can use the phone's precise foreground GPS
after an explicit user selection. It reads course, speed, and their quality from
Android and clears the fake display when a fresh eligible sample is missing.
The listener runs only while the preview is visible and Compass is eligible.
This lets the phone source be checked independently of BLE rendering. [Android location permissions](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime)

In the parked build, **Show Compass when idle** in **Tripper Pod controls**
uses moving GPS course while those controls are visible and the remembered Pod
is ready. It needs precise Location and Notification access so the app can
check that Maps navigation is idle. The app falls back to the clock path when
course is unreliable or stale, the controls are left, or access is lost.

Idle means the user has an active Pod session with no confirmed active or pending route, for example after a verified Maps session end or an explicit compass-only selection. Use typed display states with the priority **valid navigation → idle compass if enabled and reliable → native clock**. Arming a new route suspends Compass while waiting for Maps. A reroute, unreadable Maps notification, lost listener, or stopover during a route does not count as idle. Stop refreshing the old turn and show the connection or guidance status in the companion. Resume navigation only on fresh accepted guidance. When Maps ends and idle is confirmed, switch to Compass if a valid heading is available. To return from a previously rendered screen to native clock, use the Pod watchdog and bounded reconnect path if that's what target hardware requires.

- **Moving:** Prefer a fresh course of travel from Android location when the device is moving and bearing and accuracy checks pass. Validate sample age with a monotonic clock. Bench and ride tests should set the speed, accuracy, and age limits. Start with location updates around once per second only in connected idle compass mode, and use band hysteresis to prevent jitter near sector boundaries. Unsubscribe during Maps navigation, clock-only mode, disconnect, or Stop.
- **Stationary:** GNSS course does not tell which way the bike is pointing. If stationary compass is needed, add an explicitly calibrated, fixed-phone-mount mode with Android orientation sensors. Verify device-to-bike alignment, north reference, and magnetic interference on the bike before trusting it. Test a phone off the mount, near metal, and with poor sensor accuracy. Use the clock when there is no trustworthy heading. Treat this as an optional feature and request precise location only for the heading source that needs it. If continuing location with the screen locked, use the applicable `location` foreground service requirements and initiate it from visible UI. [Android bearing API](https://developer.android.com/reference/android/location/Location#getBearing()) · [Position sensors](https://developer.android.com/develop/sensors-and-location/sensors/sensors_position) · [Foreground service requirements](https://developer.android.com/develop/background-work/services/fgs/service-types#location)
- **Protocol candidate:** Use a typed Compass operation with the exact upstream `10 11 41` frame template, which differs from normal navigation even though both begin `10 11`. Set byte `6` to `00` or `01`, byte `7` to `FF`, bytes `11..13` to `FF FF FF`, and byte `14` to the heading. Other payload bytes after the command are zero. Eight 45° sectors starting at north use `10 50 20 70 40 80 30 60` for N, NE, E, SE, S, SW, W, NW. Preserve the approximately 2 s screen refresh and only enable this operation for a device profile after it passes the same checks as navigation. [Reference protocol and compass](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#compass-no-route)

Use this upstream hardware fixture for southeast at night in the codec test. [Reference packet fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java)

```text
10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 70 00 00 00 CE D1
```

Test all eight headings, sector boundaries and north wraparound, stationary or inaccurate samples, sensor loss, and transitions in both directions between Compass and navigation. Verify the watchdog and clock fallback on the physical Pod. Missing bearing and an explicit north bearing must produce different results.

## 3. Sync the Pod clock with the phone

Read the phone's current local hour and minute immediately before encoding `50` in the existing remembered-device setup sequence. Use 24-hour encoding initially. Sync once per successful setup, including after ignition and reconnect. Test first pairing separately before adding a clock write to that phase. `50` sets time and does not switch the display to the native clock.

After the basic flow is verified, add an explicit **Sync clock** action and one coalesced sync after a phone time or timezone change when the Pod is in clock mode. While a navigation or Compass screen is active, defer it to clock mode or the next connection. Approve any new write phase for the profile before enabling it. Use phone time offline, avoid polling, and test manual time changes, midnight, and a timezone change. Keep 12-hour encoding a separate test because it differs from ETA formatting.

## 4. Auto-connect on ignition and recover a dropped link

The first build recovers a dropped link within an active user session. Extend this with an explicit foreground auto-connect preference for the remembered Pod when the app opens. Verify its GATT profile each time, start a bounded filtered scan promptly, and measure the post-ignition advertising window. Restore the latest eligible navigation frame or idle display only after setup completes. Repeated faults stop retries and surface a status. Stop, Forget Pod, Bluetooth off, or loss of a required grant cancels pending attempts. Treat Stop as disarmed until the user explicitly starts or re-enables connection.

Then test **opt-in auto-connect while the app is closed** through Android's Companion Device Manager. Associate once with user consent. Use association presence events to start a single direct connection attempt, with the API 36+ association ID request and the supported API 31–35 device callbacks. Confirm that the target device can be matched consistently and advertises long enough for Android to wake the connection path. Use the observed advertised name if needed for selection. Require the GATT UUID after discovery and filter on it at scan time only if it is actually advertised. The app-layer PIN does not establish a Bluetooth bond. Keep foreground auto-connect as the fallback when the OS, device identity, or firmware prevents presence-based recovery. Observe presence without periodic scans, and require a documented Android start path for any foreground service. Auto-connect alone must never launch Maps or enable location. For unattended presence, default to connected clock readiness. Automatically starting idle compass needs separate user opt-in and a supported Android location start path. [Android background BLE](https://developer.android.com/develop/connectivity/bluetooth/ble/background) · [CompanionDeviceService](https://developer.android.com/reference/android/companion/CompanionDeviceService)

Test a closed app, a locked screen, multiple similar Pods nearby, a short ignition window, a dropped link, and a phone with restricted background behavior. Report foreground and closed-app results separately. Treat force-stop as user intent and do not promise auto-connect from that state. Measure time from first observed advertisement to ready, failed attempts, and recovery time. [Android stopped-state behavior](https://developer.android.com/about/versions/15/behavior-changes-all#stopped-state)

## 5. Multiple stops

### Attach once to a trip started in Maps

Prioritize attachment for routes built in Maps once the single-destination mirror is verified. Build the ordered route in Google Maps, start navigation, and tap **Attach current Maps trip** once while parked. Keep that mirror active across verified legs so the rider can stay in Maps or lock the phone. At intermediate stops, Maps handles continuing, skipping, editing stops, rerouting, and audio. Any action to continue the trip happens in Maps. [Add and reorder stops in Maps](https://support.google.com/maps/answer/144339?co=GENIE.Platform%3DAndroid#add_multiple_destinations_in_google_maps)

Stop refreshing the previous arrow when Maps pauses guidance at a stop. Resume in the same mirror session when fresh notifications establish continuity with the attached trip. Exercise notification replacement and longer stopovers, as well as continuous transitions on the same source. End the mirror on a verified trip end or **Detach Maps trip**. If continuity remains uncertain after bounded recovery, require a fresh attachment from the rider. [Maps adapter](maps-adapter.md)

Milestone 1b keeps attachment independent of a maneuver, destination, or leg. Kotlin tests exercise two verified intermediate stops and their continuations in one attachment, including clearing and resuming the fake display. In the milestone 1c emulator capture, **Continue** removed the active navigation card and posted a new card with the same key. The adapter needs verified continuity across that replacement before it can preserve one attachment on this Maps profile. [Emulator capture](maps-adapter.md#attach-once-for-a-trip-with-multiple-stops)

**Release check.** Attach once to a driving route with at least two intermediate stops. Verify correct guidance on every leg with the companion in the background, including after Maps waits for the rider to continue and while the phone is locked. Test an edited or skipped stop, a reroute, notification replacement, final arrival, cancellation, and a subsequent separate trip. Record whether Maps kept the stops, spoke guidance, and provided timely step data across each leg. Test offline multi-stop separately using coordinates with every leg inside the downloaded area. Validate two-wheeler availability separately.

### Build a multi-stop route in the companion

Open **Plan a multi-stop trip** to enter, move, or remove intermediate stops. Enter the final destination, choose a travel mode, and tap **Open route in Google Maps**. Confirm the order, count, and mode in Maps before riding. If the link opens a preview, start the trip in Maps. The editor keeps the complete draft in memory so the rider can review it if Maps leaves out a stop.

The handoff targets the installed Maps app with `ACTION_VIEW` and the fixed `https://www.google.com/maps/dir/` endpoint. It supplies `api=1`, `destination`, `waypoints`, `travelmode`, and `dir_action=navigate`. It leaves `origin` unspecified so Maps can start from the phone's location. The editor accepts up to eight intermediate stops plus the final destination. The launcher validates every place, rejects literal `|` in user input, encodes the ordered query once with `Uri.Builder`, and rejects encoded URLs longer than 2,048 characters. Verify stop order and count on the target Maps build, and apply the multi-stop attachment checks before claiming continuous mirroring. [Maps Directions URLs](https://developers.google.com/maps/documentation/urls/get-started#directions-action) · [Add stops in Maps](https://support.google.com/maps/answer/144339?co=GENIE.Platform%3DAndroid)

## 6. Save power without sacrificing accuracy

| App state | Work that should be active |
| --- | --- |
| Stopped or no Pod nearby | No GNSS, compass sensors, refresh loops, or ongoing scans. Only OS presence observation if explicitly enabled. |
| Connecting or recovering | One bounded scan or presence-triggered attempt at a time. Cancel timers and callbacks when any attempt ends. |
| Ready and clock-only | Only the link traffic needed by the tested profile. No continuous clock sync or location work. |
| Idle compass | One heading source at a time, active only as needed for a reliable heading. Coalesce equal sectors, but refresh the display as required by the watchdog. |
| Active navigation | Event-driven notification parsing and BLE display refresh. Maps owns location. Cache verified icon classification within a bounded session and reuse identical encoded frames. Send a changed turn promptly within the pacing limits. |

Measure the same phone, route, Maps voice and audio output, screen state, and network conditions with Maps alone and with the companion. Repeat runs and measure charge or energy per hour, BLE writes, CPU time, wakeups, scan duration, GNSS time, and reconnection. Measure Compass and clock-only separately. Report direction mismatches, missed turns, time from an accepted Maps update to the Pod display, and the gaps between Maps UI updates and listener updates. Set an energy budget from the pilot results. Start with a target of zero wrong arrows in the fixture and ride sets and a proposed p95 of one second or less from accepted actionable update to Pod render while the link is healthy. Record the actual performance before setting release thresholds. Reject a power optimization if it delays or loses actionable updates, displays stale guidance, changes audio, or causes a watchdog drop. [Android Power Profiler](https://developer.android.com/studio/profile/power-profiler) · [Android location battery guidance](https://developer.android.com/develop/sensors-and-location/location/battery)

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

## 7. Dark mode

**Pod display → By local time** uses the phone's local time for eligible Pod
frames. Day runs from 06:00 through 17:59 and Night from 18:00 through 05:59.
The preference is separate from the phone app palette and the native clock.

The app appearance settings are shared by the release preview and debug tools.
Use Android's per-app night configuration so the launch window, system bars,
and Compose screens agree on the selected brightness mode. Store local mode
and palette IDs independently of navigation and Pod settings.

- **App appearance:** Offer **System**, **Light**, and **Dark** in Appearance settings, with System as the default. Resolve the mode from Android's current configuration and the stored override. Apply it across the app, including pairing, dialogs, the splash screen, and system bars. Persist the override locally and allow app recreation without restarting the active Maps mirror or Pod connection. Google Maps keeps its own appearance and audio settings. [Android dark theme guidance](https://developer.android.com/develop/ui/views/theming/darktheme)
- **Pod appearance:** The parked profile offers **Day**, **Night**, and **By local time**. It rebuilds the next eligible navigation or Compass frame with byte `6` set to `00` for day or `01` for night, recalculates CRC, and uses the normal paced queue. Changing the preference while showing the native clock or disconnected only saves the preference. Verify both modes on each eligible screen before claiming support. [Pod day/night resources](pod-resources.md#colors-backgrounds-and-intensity)
- **Acceptance:** Test system theme changes, manual overrides, process restart, and switching modes during an active trip. Bench-test both byte values for every supported screen and Pod profile. Confirm that changing appearance preserves the current arrow, distance, audio, and connection, and that clock-only mode emits no appearance write.

## 8. Selectable themes

Treat a theme as an app color palette independent of Light or Dark. Proposed first choices are **Default**, **Slate**, **Amber**, and **High Contrast**, each with a light and dark palette. Add previews in Appearance settings and persist a stable `themeId` alongside `appearanceMode`. Restore Default if the saved theme is unavailable. Resolve shared color roles through the Compose Material 3 theme so new screens inherit the chosen palette. Themes must be bundled locally and work offline. [Material 3 theming in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)

Verify text and icon contrast across every palette, sunlight and night readability, large text, and status indicators that remain clear without color. Palette selection changes app visuals only. It must leave navigation symbols, units, audio, Pod packets, and connection behavior intact. The Pod day/night flag is controlled independently in its display setting. The [Pod display catalog](pod-resources.md#colors-backgrounds-and-intensity) distinguishes the firmware's visual resources from app theme colors.
## After the current roadmap

Add **Settings → Custom notification symbols** after the existing milestones are complete. While parked, let the rider select an observed cue from a supported notification, see its current interpretation, choose a supported Pod symbol, and preview it before saving. Let the rider review, disable, or remove a mapping. Require explicit confirmation before applying a correction.

Maintain an app-local hash map keyed by the Maps profile and a normalized cue identifier, such as a verified arrow fingerprint. Map each key to a typed maneuver. Persist the rider's confirmed corrections privately and allow review, removal, and reset. Keep route text, addresses, and destination history out of the mapping. Treat a changed Maps profile as a separate set of cues.

Test that corrections apply only to matching cues, survive a restart, can be undone, and still require a valid step distance. Apply the same Pod profile and write guard checks to corrected maneuvers. A correction cannot authorize an unverified Pod icon.
