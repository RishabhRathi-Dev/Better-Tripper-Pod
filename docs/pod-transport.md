# Tripper Pod BLE transport

This is the Android transport design for Better Tripper Pod. The [engineering reference](engineering-reference.md#tripper-pod-ble-protocol) describes the command format and Maps integration. Keep encoding, guidance models, and state reduction in the pure Kotlin/JVM `:core` module. Keep GATT, permissions, device selection, and scheduling in the Android `:app` module. The minimum Android version is API 31. The [security and Pod safety guide](security-and-pod-safety.md) defines the initial write allowlist and hardware checks. The [feature roadmap](feature-roadmap.md) stages clock actions, automatic connection, Compass, and appearance separately. The [resource catalog](pod-resources.md) records additional reference data for research.

The timings below are starting points from the WazeTripper references unless labeled as application defaults. Both references implement the same phone-to-Pod frame format. Their observations are limited to the tested Tripper Pod and phone, so verify the full sequence on the target Pod before claiming compatibility. [Upstream protocol](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md) · [Upstream transport](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperBridge.java) · [India fork transport](https://github.com/Fahrudeen/wazetripper-india/blob/0f07c323ee434e4c74e1fee374e1baa117783a0b/src/com/waze/wazetripper/TripperBridge.java)

Following-arrow support described here is source work after the frozen r4 APKs.
Those APKs and measurements do not validate the new output path. Its build/test
status is tracked in the [full integration record](maps-full-integration.md);
physical small-slot behavior remains unverified.

## Connection lifecycle

| Phase | Android operation and transition |
| --- | --- |
| Prepare | Check `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, adapter support, and whether Bluetooth is on. Launch discovery from the user's connection action. |
| Register receiver | Use `BluetoothManager.openGattServer()` to register a primary service `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0` and characteristic `01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0` with `PROPERTY_WRITE`, `PROPERTY_WRITE_NO_RESPONSE`, and `PERMISSION_WRITE`. Check the `addService()` result and wait for a successful `onServiceAdded()` before starting the handshake. |
| Discover Pod | Use a bounded BLE scan for `RE_DISP` and let the user select their physical Pod on first use. For a remembered connection, filter by its exact stored address even if an advertisement omits the name. Confirm the service and characteristic after connecting before writing. |
| Connect | Stop scanning once a candidate is selected. Open the client with `connectGatt(context, false, callback, TRANSPORT_LE)` and call `discoverServices()` after a successful connected callback. Match the discovered service, characteristic, and write properties against a tested Pod profile. Wait about 200 ms from discovery before the first frame. Close the client on an incompatible profile before sending any commands. |
| Handshake | Run the new or remembered path below. The session service owns the transport. Distinguish a connected GATT client, an operational Pod session, and available navigation guidance in state and UI. |
| Close | Stop scans and timers, invalidate the connection generation, discard pending frames, and disconnect and close the client. Close the local server when the transport owner stops. A user Stop cancels automatic reconnect. Forget Pod also removes the saved identity and disables presence observation for it if enabled. |

The client sends display data to the Pod's characteristic. The local server receives writes from the Pod over the same BLE connection. There is no phone-side advertising in the observed path. Subscribe to a remote characteristic only if a later device profile actually exposes and requires a notification or indication path. The recorded Pod's reply path uses the server. [Android GATT client](https://developer.android.com/reference/android/bluetooth/BluetoothGatt) · [Android GATT server callbacks](https://developer.android.com/reference/android/bluetooth/BluetoothGattServerCallback) · [BLE permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)

Dispatch server callbacks through the same transport scope as client callbacks. Verify the selected peer and connection generation, the local service and characteristic, and a small supported payload bound before inspecting an inbound write. Handle the basic offset-zero, unprepared write path. Reject unsupported peers, prepared writes, and offsets. Call `sendResponse()` when Android marks a response as required. Keep unknown payloads opaque. Accept PIN results only through a verified response or physical confirmation. A GATT response acknowledges the attribute operation. [Android GATT server](https://developer.android.com/reference/android/bluetooth/BluetoothGattServer)

### First use and remembered connections

- **New Pod:** Send `21 01` with zero padding and CRC. Start the firmware keepalive while awaiting the PIN displayed on the Pod. Require the verified profile's PIN length. The vendor documents a six-digit display. Encode the digits as ASCII in bytes `1..6` of `20`, preserve leading zeros, and zero-pad shorter verified formats. Each submission requires fresh user input and confirmation while parked. Clear the PIN from transient state after submission, disconnect, or timeout. Exclude it from logs and automatic retries. The reference treats submission as operational and saves the identity immediately. Keep the proposed session provisional and store the identity only after verified Pod feedback or the rider confirms a bench-established setup cue. Do not send a navigation frame to prove pairing in a provisional session. Provide a manual retry or forget option.
- **Remembered Pod:** The reference sends `21 00`, waits about 200 ms, sends `50` with the phone's local hour and minute, waits about 150 ms, sends two `03 00` pings, and allows about 300 ms to settle. It schedules its delays from enqueueing. Use 24-hour setup time and wait for completion of each preceding queued operation in Kotlin. For bench tests, start with a 200 ms minimum between all writes, including the two pings. Apply the longer of this minimum and the phase's required gap, so the reference's 150 ms clock-to-ping gap becomes at least 200 ms in the bench sequence. If resume fails repeatedly, offer retry or re-pair in the companion.

The displayed PIN is carried in the Tripper Pod application payload. It is a separate exchange from Android Bluetooth bonding. A platform write callback and the reference's setup timers do not validate the PIN. [Upstream pairing code](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperBridge.java)

### Automatic connection stages

Use **Tests and diagnostics → Pod session preview** to exercise setup, the foreground
and presence connection triggers, clock sync, and bounded reconnect with an
in-memory transport. The preview can receive the same current fake Maps
attachment as the launcher. Start from a remembered simulator Pod and use the
link and availability controls to test interruption. The running preview reports
scan, connection, and write counts and schedules work only for pending deadlines.

Both builds implement manual connection, bounded recovery during an eligible session, and opt-in foreground connection to the remembered Pod. Resume requires a confirmed remembered Pod and fresh GATT profile discovery. Display writes become eligible only after the ready phase and valid guidance or an approved idle display.

Closed-app ignition detection is implemented as a separate opt-in using Android Companion Device Manager presence, with one direct attempt per eligible event. It still needs target-phone ignition validation. Require a reliable identity match, an approved Android service start path, and the same discovery/resume checks. Presence alone starts neither Maps nor location; native clock readiness is the unattended default. Compass requires visible-session authorization. Fall back to foreground connection if presence misses the ignition window. [Auto-connect tests](feature-roadmap.md#4-auto-connect-on-ignition-and-recover-a-dropped-link)

The shared adapter scopes the system association picker to the confirmed Pod's
Bluetooth address. Before opening the picker it stops active scans, unfinished
connections, and queued retries; an already ready link remains available.
Discovery and recovery stay blocked until the request finishes. A request
generation rejects a result delivered after Stop or Forget. Observation requires
explicit opt-in. Check for exactly
one matching system association before observing or forwarding an event. Android
12 uses address callbacks, Android 13 through 15 uses association callbacks,
and Android 16 uses association-ID events. Ignore unrelated, duplicate, and
post-Stop events. The adapter emits a typed presence event to the connection
owner and performs no connection itself. [Companion association](https://developer.android.com/develop/connectivity/bluetooth/companion-device-pairing) · [Presence service](https://developer.android.com/reference/android/companion/CompanionDeviceService)

The fake session models foreground opt-in and association-matched presence
separately. Foreground connection scans for one remembered peer and recovers
with 1 s, 3 s, and 8 s backoff. Presence allows one direct attempt per arrival
and starts clock-only. Stop, Forget Pod, and loss of connection eligibility
cancel pending work. Each setup sends resume, local 24-hour time, and two
pings before it becomes ready. Manual sync and phone clock changes use one
pending request while a screen is active. The scheduler checks freshness just
before sending and discards queued display work when eligibility changes.
These checks run against an in-memory transport. Android association delivery,
foreground service startup, hardware write phases, and ignition timing still
need a target-device run.

The live transport also handles **Sync clock**, `TIME_SET`, and `TIMEZONE_CHANGED`. Requests coalesce over 250 ms and wait for a ready remembered link with no desired display and no screen ever submitted on that connection. Once a screen has been sent, a pending sync waits for the next remembered setup, whose normal clock write satisfies it. An empty desired frame is not proof that the physical screen has returned to native clock.

Platform write rejection, failed completion callbacks, and timeouts recover through the same bounded policy when the established remembered session remains eligible. Permission loss, user Stop, and local policy/validation failures remain terminal. Stop closes the transport before withdrawing Compass or Maps state so their synchronous callbacks cannot submit queued clock or ping work during teardown.

After an owner-thread stall, check an expired accepted-write deadline before the enclosing setup deadline. Otherwise the same missing callback could trigger either recovery or a terminal setup error depending only on when Android resumes processing. Scheduler and callback entry use the same timeout rule.

## Sending frames on Android

Choose `WRITE_TYPE_NO_RESPONSE` if the Pod exposes `PROPERTY_WRITE_NO_RESPONSE`. Otherwise use `WRITE_TYPE_DEFAULT` when `PROPERTY_WRITE` is present. The reference frames fit in a 20-byte write, so the initial transport can operate at the default ATT MTU.

| Android version | Submit one frame | Handle completion |
| --- | --- | --- |
| API 31–32 | On the transport's serialized context, set the characteristic's `writeType` and `value` from the immutable queued frame, then call `gatt.writeCharacteristic(characteristic)`. Its Boolean return reports whether Android accepted submission. Limit use of these deprecated APIs to the compatibility branch. | Match `onCharacteristicWrite(gatt, characteristic, status)` to the active operation and require `BluetoothGatt.GATT_SUCCESS`. |
| API 33+ | Call `gatt.writeCharacteristic(characteristic, frame, writeType)` directly. Check for `BluetoothStatusCodes.SUCCESS` on submission. | Same write callback and status check. |

The submission result describes acceptance by the local Android stack. The callback reports completion, and with a no-response write it does not prove remote delivery or rendering. Bench tests must check the display itself. [Android write APIs](https://developer.android.com/reference/android/bluetooth/BluetoothGatt) · [Android client callbacks](https://developer.android.com/reference/android/bluetooth/BluetoothGattCallback)

Use one coroutine or event loop to own the GATT client, session state, and pending operations. Post Android callbacks to the owner for handling. Bind callbacks and timers to both the current GATT instance and a connection generation. Handshake and clock operations are ordered control writes. Guidance is a replaceable snapshot with a route generation and monotonic receipt time. Keep at most one unsent display frame. Replace it with the latest eligible display snapshot. Give setup writes priority and schedule keepalives only when control and display traffic leave the link idle. Use copies of frame bytes for queued work, especially around the API 31–32 characteristic mutation.

### Gate every write

Expose typed operations for the supported tasks listed in [security and Pod safety](security-and-pod-safety.md). Build bytes only in the `:core` codec and keep the Android write entry point private to the transport. UI, notification parsing, and diagnostic screens submit typed requests. The app has no raw write console or generic hex override.

Immediately before invoking the platform write API, enforce all of the following on the serialized transport context:

1. The user session permits a write and the connection still belongs to the selected peer. The current GATT instance and its discovered service and characteristic must match the approved Pod profile.
2. The operation is allowed in the current transport phase and connection generation. A navigation write must carry the current route generation and valid guidance. A Compass write needs a still-eligible heading on the current connection in confirmed idle mode. A PIN submission must reflect the current explicit user action.
3. The payload matches the typed operation and release allowlist. Check the fixed 20-byte length, command and field values, required zero or sentinel bytes, and the big-endian CRC over the first 18 bytes. A valid CRC alone does not approve a command.
4. No operation is in flight, and the next submission falls within the tested pacing limits. Use the greater of the global minimum interval and any setup gap required for that operation. Coalesce updates and discard work invalidated by a newer session. Delayed ticks must never trigger a burst of catch-up writes.

For integrated current/following guidance, consume one `MapsPodGuidance` snapshot,
not two independently collected flows. A following cue must share the current
cue's original observation/deadline boundary; neither callback receipt nor review
renews it. The service passes the complete snapshot's currentness check to the
transport, which rechecks that check and both applicable semantic/rendering
approvals immediately before dispatch. Small-slot expiry or revocation selects
a current-only frame while the main cue remains valid. No queued old following
arrow may survive a pair replacement or reconnect.

`PodCommand.Navigation.following` is optional. Its slot-specific typed map changes
byte `7` only: keep/exit left uses `2B`, right uses `2C`. Missing or ineligible
following data uses `FF`; bytes `8..9` and `11..13` remain blank. The standalone
notification source supplies no following cue. These choices introduce neither
a second distance field nor a claimed firmware visibility threshold.

Drop stale guard failures without submitting them. A profile, state, or frame invariant failure suspends the bridge and clears its queued writes. Surface the reason using a status category that excludes frame contents and PIN data.

Start a deadline for accepted submissions and clear it on the matching callback. If Android rejects submission immediately, record the status and recover according to the connection state. Treat a failed completion as a transport failure. The India fork waits 2.5 s for a missing write callback, clears the queue, and disconnects to trigger the reconnect path. Use 2.5 s as the initial Kotlin timeout and invalidate and close that GATT instance on expiry. This prevents a late callback for the same characteristic from completing a different write. Drop the previous generation's work after reconnect and compute the first frame from the current guidance. [India fork write recovery](https://github.com/Fahrudeen/wazetripper-india/commit/0f07c323ee434e4c74e1fee374e1baa117783a0b)

## Timers and recovery

| Situation | Reference behavior | Planned behavior |
| --- | --- | --- |
| Ignition and advertising | Upstream observed less than about 30 s of advertising and uses a 15 s manual scan. The Meteor 350 guide describes a 120 s window. | Measure the target Pod's actual window. Start with a bounded 15 s manual scan immediately before ignition and allow an explicit retry. [Meteor 350 guide](https://www.royalenfield.com/in/en/support/digital-quickstart/meteor350/rider/) |
| Idle session | Upstream checks every 1 s and sends `03 00` after about 2 s without writes. | Base keepalive timing on a monotonic clock. Track accepted writes and completions separately for diagnosis. |
| Active screen | Upstream resends the current screen about every 2 s. A screen can expire despite generic pings. | Send a changed frame promptly within the pacing limit, then refresh about every 2 s. Recheck the active display and the validity of its input before every send. Coalesce updates if the stack is busy. |
| Route ends or guidance invalidates | Upstream observed Pod disconnect about 4–5 s after stopping screen frames, even with pings. The Pod then resumed advertising, and upstream scheduled reconnection about 1 s after a disconnect it classified as Pod-initiated. | Drop the pending screen and stop refreshing. If the Pod closes the link, reconnect within the user's active connection session and use clock mode until fresh guidance exists. Treat disconnect status `19` as a diagnostic signal seen in the reference, never as a requirement for recovery. |
| Connection fault | Upstream reported that phone-initiated disconnect did not reliably restart advertising on the tested Pod. | Bound each registration, connect, discovery, and scan attempt. Back off between recovery attempts for an established peer. Stop on guard or profile failure. If the Pod stops advertising, an ignition cycle while parked can make it discoverable again. |

Both inspirations resend active navigation and Compass screens about every two seconds and check once a second for a two-second gap before sending a firmware ping. When a screen ends, both let the Pod's display watchdog close the link and reconnect to the clock. Both schedule the first reconnect after about one second for status `19` and five seconds for other drops, with a search window of up to 30 minutes. The India fork also times out missing Android GATT write callbacks after 2.5 seconds. [Original bridge](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperBridge.java#L75-L84) · [India fork bridge](https://github.com/Fahrudeen/wazetripper-india/blob/0f07c323ee434e4c74e1fee374e1baa117783a0b/src/com/waze/wazetripper/TripperBridge.java#L712-L823)

Keep screen-refresh and firmware-keepalive schedules separate. A keepalive leaves the screen's refresh deadline unchanged. When an active screen must return to the native clock, clear the pending display frame, stop the screen refresh, and let the observed watchdog path run if required by the target profile. After a connection has reached ready, recover the same Pod with bounded scans and increasing delays up to 60 seconds. Each new GATT connection verifies the profile and returns to clock readiness until fresh eligible guidance or a new sample is available. A user Stop cancels this recovery. Revoking Notification access disarms Maps guidance and leaves the Pod connection in clock mode. A transient listener disconnect with permission still granted invalidates guidance and allows reconciliation in the same armed session. Nearby permission loss or Bluetooth off cancels transport attempts and closes the link. [Upstream watchdog observations](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#41-other-screens-and-commands)

In the earlier parked trace, Android reported disconnect status `19` 5.305 s
after the last display-write callback and 1.165 s after a successful keepalive
callback. The timing is consistent with a separate display watchdog. An
Android callback for a write without response records Android-side completion.
Observe the Pod itself to confirm rendering and the clock transition.

### Display, clock, and appearance stages

The shared app profile allows typed navigation and the exact
[Compass template](pod-resources.md#compass-symbols). Navigation takes
priority. **Show Compass when idle** starts from visible Pod controls on a
ready remembered connection and Notification access. GPS is the default for bag/pocket use and additionally needs precise Location; optional fixed-mount mode uses checked magnetic orientation with assisted alignment, explicit session confirmation, and no Location permission. The appropriate foreground-service mode can keep sampling while locked, subject to sensor delivery and freshness. Sampling requires a ready Pod and verified Maps idle state. A pending route, reroute,
unreadable notification, or stopover suppresses Compass. Either eligible
screen refreshes on the normal schedule. Clock mode issues no display frames.

The `50` setup write sets clock time. Native clock entry uses the idle path above. The parked bench can exercise one explicit sync on a remembered link before a screen sample. Live manual/phone-time requests use the guarded clock phase: after any screen submission, defer to the next remembered setup. These phase checks are implemented; physical behavior still needs validation.

**Day**, **Night**, and **By local time** set the appearance byte of the next
eligible navigation or Compass frame. The time option uses the phone's local
clock with changes at 06:00 and 18:00. If the Pod is disconnected or showing
its native clock, the setting waits until the next eligible display frame.
The Pod controls native-clock appearance and the app palette stays independent.
An accepted Compass sector or appearance change becomes due promptly within the normal write gap; an unchanged sector keeps its two-second refresh deadline. Navigation takes priority and withdrawn headings cannot be replayed.
To check the physical display separately from Maps, use **Open parked display
check**, switch the existing link to bench mode, and compare **Test Day** and
**Test Night**. Both use a left turn at 167 m and stop refreshing after six
seconds. Display-write submissions log the requested appearance without
claiming that the screen rendered it.

## Validation

### Parked device test build

1. Open **Tests and diagnostics → Tripper Pod bench**. Grant Nearby devices, start the
   bounded scan, and select the parked Pod. Enter only the PIN visible on the
   physical display and confirm the observed pairing cue.
2. Run a sample and confirm the matching glyph and 167 m on the Pod. The app
   binds that evidence to the remembered device and Android build. The parked
   app mirrors only individually confirmed glyphs from its 32 typed maneuvers. Expanded samples require a fresh remembered setup first; initial-pairing confirmation alone is insufficient.
   After first pairing, tap **Stop bench and disconnect**, then **Reconnect remembered Pod** to
   complete the remembered setup before switching to Maps.
3. Grant Notification access and start real turn-by-turn guidance in Maps.
   Attach to the existing navigation notification even on a long straight.
   If inline review is offered, compare the arrow and step distance while
   parked before confirming. **Review supported turn** remains available
   on the attachment when a later cue needs confirmation. The **Google Maps
   probe** can inspect a redacted snapshot when attachment stays unavailable.
4. On a ready remembered bench link, tap **Use connected Pod for navigation**
   directly from the bench. This opens Pod controls on the existing link.
   **Stop bench and disconnect** closes Bluetooth and cancels recovery. For a
   fresh separate session, open **Pod controls** and tap **Connect to Pod**.
   Tap **Attach current Maps trip** and **Send Maps guidance to Pod**. Check the initial
   display, callback gaps, link loss,
   stopovers, screen lock, the native clock, and Maps audio. Stop from the
   activity or silent session notification.
5. Check the two optional connection triggers separately. The foreground path
   starts a bounded lookup. Ignition auto-connect uses Android's explicit
   association picker and starts with one direct attempt on a matching arrival. Both start in native
   clock mode, and require a separate visible action to arm mirroring.
   **Stop Pod connection** stops the current session without erasing either saved
   preference. Returning after the app was backgrounded or a new ignition cycle
   may reconnect; use the separate preference buttons to disable those triggers.
   **Forget Pod** also
   drops rendering evidence and removes the saved association when available.

The separate **Pod display preview** can use Android GPS to verify a reliable
moving bearing and a cleared display after the sample expires. Live Compass
and night appearance use the shared app profile. Expanded typed glyphs require independent Maps-cue and Pod-rendering evidence. Remaining catalog-only glyphs stay in the fixed library.
The parked symbol library uses fixed typed reference frames for documented
maneuvers, roundabout exits, lane cues, and Compass headings. The bench checks
the exact frame on the selected link and uses the same pacing and callback
guard. The 32 typed main-slot daytime rendering samples remain separate from the 14 following-slot bench samples and from the 50 large library symbols, two lane cues, eight Compass headings, and two night references. Numbered roundabouts are tested in the main slot only; live following cues remain supported. A library frame does not record rendering approval. All library/night/expanded/following sample paths require remembered resume, clock, and both pings on the current link. Undefined selectors and indicators without a verified frame layout
stay outside the library.

The following-sample picker holds the main arrow at straight/75 m in Day mode.
After a successful write, the rider can confirm the named small glyph on the
same selected link. The confirmation token belongs to that exact sample;
reselection, leaving the visible bench, Stop or link replacement invalidates it.
The fixed large straight arrow does not receive main-slot approval from this
action. Version-3 hardware evidence stores a separate per-maneuver small-slot
mask; older records retain their main approvals with the small mask empty.
Recording small-slot evidence requires existing main evidence for the same peer.
The daytime observation is not proof of night rendering or the reported stock
under-100-m appearance behavior.
On a fresh remembered bench connection, **Sync native clock once** can test one
manual 24-hour update while the Pod displays its native clock. Run this before
any display sample on that connection. Live clock/timezone handling now uses the guarded coalescing path described above; the extra physical phase still requires target-Pod validation.

### Diagnose a dropped connection

The bench refreshes the selected sample while the bench is visible. Choose
another sample to replace it or tap **Clear sample** to return to clock mode.
Bench setup is limited to 90 seconds. Ready bench and live connections have no
session timer. One connected-device foreground service owns the selected link.
The Pod may close its Bluetooth link a few seconds after display refresh stops.
The app keeps trying the same Pod, with 15-second scan windows and retry delays
capped at 60 seconds. **Stop bench and disconnect** and **Stop Pod connection** cancel the
connection and recovery.

An explicit mode switch can keep a ready, verified remembered link to the same
Pod. The old mode's pending display is discarded and one submitted write may
finish before the new mode can write. Entering navigation starts with Pod
guidance off. Returning to the visible bench disarms live output and requires a
new sample selection. A mode switch may coincide with the firmware watchdog
when the old screen's refresh ends. Check the log for mode changes and for
separate drop and recovery events. Stop before selecting a different Pod.

After a bench drop, **Reconnect remembered Pod** starts one bounded scan for
the saved Pod and runs the remembered setup on a fresh connection. Start the
next sample explicitly after the bench is ready. If the Pod has stopped
advertising, try an ignition cycle while parked.

Open **Ride diagnostics** from Pod controls, the stopped bench, or **Tests
and diagnostics**. Both builds keep the latest 2,000 redacted rows in
private phone storage across app restarts. The report combines GATT phases,
drop codes and retries, Maps acceptance or rejection, live-send approval
state, Compass status and blockers, chosen appearance, and Android completion
of typed display writes. An Android completion records the write callback.
Check the physical screen to confirm rendering.

**Record ride diagnostics** switches recording on or off and remembers the choice
across app restarts. Recording defaults to on. Turning it off preserves the existing
report, flushes pending events, and prevents further diagnostic rows; it does not
stop Pod guidance. **Clear report** remains available in the header and leaves the
recording switch unchanged. The screen and clipboard show the latest 400 rows;
**Save full report** exports every stored row, oldest first, through the Android
file picker. Once a destination is selected, saving continues across screen
recreation. Cancelling the picker writes no report.

Regular disk writes are batched over 2.5 seconds to limit full-file rewrites with
the larger history. Abrupt process death can lose the pending batch; slow storage
or write failures can extend that window. Clear and recording-off flush immediately,
and export snapshots include events still waiting for the regular disk flush.

For one retest, clear the previous report and use **Mark test moment** while
parked. Compare **Test Day** and **Test Night** on the ready bench first.
Then switch to navigation controls and start idle Compass before moving
with Maps ended. At a safe stop, start the Maps trip, attach, and enable Pod
guidance. Finish with **Save full report**. If Maps shows a turn the app cannot
read, use the redacted Maps probe snapshot while the cue is visible and
compare it to the Maps banner. The unified report keeps only the shape
metadata and typed result for that cue. It excludes phone location, street
names, route distances, notification keys, raw frames, PINs, and Bluetooth
addresses.

### Parked acceptance sequence

The Android 15 emulator verified that a visible scan enters the foreground
service, Stop releases it, and leaving the bench cancels unconfirmed setup.
Fake transport checks cover the independent display deadline, in-flight write
pacing across a mode change, and rejection of late callbacks. The sequence
below checks the physical link and display.

On December 6, 2026, the signed debug build was installed in place on the
CPH2401 test phone running Android 14. The installed APK matched the build by
SHA-256. The parked reconnect and ignition checks are still pending. Record
the first real drop and recovery in the redacted Pod connection log and
confirm the native clock on the Pod before marking recovery verified.

The rider subsequently reported that all bench symbols rendered and that the
Pod stayed connected during testing. After stopping the bench they needed
another ignition cycle, and attachment to the test ride in Maps failed.
Notification access and saved Pod rendering evidence were present when
checked. The previous build required a saved Maps turn approval, which was
absent. The phone had no retained `PodConnection` entries for that run. Test
the direct switch and inline Maps confirmation on the next parked attempt and
record whether Bluetooth stays up through the switch.

The follow-up emulator check verified that the time preference persisted,
the Compass preview encoded the current local appearance, and stale course
or a route stopover returned the preview to the clock. The Maps replay
confirmed that active navigation blocks Compass until the trip ends.
The follow-up signed APK was installed on the same phone and verified by
SHA-256. Notification access was still enabled after the update.

The next parked ride left the connection log open on the CPH2401. Both
bench-to-navigation handoffs retained the ready link. Android then reported
status `19` about 5.15 seconds after the last bench display callback in both
cases. Same-peer recovery reached Ready about 3.1 and 3.0 seconds after
those drops. The Ready intervals showed keepalives and no Maps or Compass
display writes. Two later drops reported status `8`, and repeated scans did
not see the Pod after the second one. The captured log does not establish
why those later links dropped. The phone had no saved Maps turn approval.
Its saved baseline Pod confirmations covered Straight, Left, and Destination.

During a retry wait, **Try reconnect now** starts the scheduled remembered-Pod
scan immediately. This is useful while the Pod is advertising after ignition.
It keeps the current session and its same-peer and profile checks.

Use the signed debug build with the bike parked. Compare what the Pod shows
with the redacted connection log. Capture the Android build, Maps version,
and known Pod model and firmware with the results.

| Check | What to observe |
| --- | --- |
| Remembered setup and idle | Before any sample, confirm the native clock shows the expected local time. Keep the link idle for at least two minutes. Test the explicit manual sync on a fresh eligible bench connection. |
| Sustained visible sample | Select a known arrow at 167 m and leave it visible for at least two minutes. Confirm the glyph and distance throughout. Compare the display callback cadence with keepalive callbacks. Repeat for the guarded catalog choices and note each actual glyph, displayed fields, and day or night legibility. |
| Following slot | On a remembered ready link, explicitly select a following sample and confirm only its small glyph. Check slot-specific keep/exit meanings, each used roundabout/direction, replacement and blank fallback, Day/Night, and actual visibility versus current-turn distance. Main-slot evidence, a successful callback and the fixed 75 m sample do not establish these results automatically. |
| Sample to idle | Clear the sample, then repeat by locking the screen with a sample selected. Check for display refresh ending, the Pod's clock returning, and any same-peer reconnect. Unlock without selecting a sample and confirm the old sample stays cleared. |
| Maps to idle | Start a verified trip, attach and enable mirroring, then arrive or end it in Maps. Check that the last screen stops refreshing and that the clock returns, with same-peer recovery if the Pod drops the link. While still on a route, lock the phone and verify a fresh turn and its distance reach the Pod. |
| Same-Pod handoff | From a ready remembered bench link, tap **Use connected Pod for navigation**. Confirm no extra phone-initiated disconnect or setup, then attach, arm, and observe the fresh turn. Open the visible bench, tap **Use connected Pod for bench** and select a new sample. Verify that the old display stops refreshing at each switch. |
| Timed appearance and idle Compass | Compare Day and Night on an eligible live screen, then verify changes at 06:00 and 18:00 phone-local time. With Maps idle, start Compass from visible controls and check reliable moving course while locked. Heading loss stops display refresh; active Maps or link loss suspends sampling. Stop, disabling Compass, or required permission loss releases the source and ends its authorization. |
| Ignition and recovery | Turn the bike off and on while the phone is locked. Time the same-Pod recovery. Repeat separately with the Android presence opt-in and the app closed after the association is confirmed. |
| Stop and change of Pod | Stop during a sample, during live guidance, and during a retry. Check that the companion releases the connection and stays stopped across an ignition cycle. Check that Maps continues on the phone. For another Pod, select and confirm it explicitly on the bench. |

For navigation audio, repeat a short route with Maps alone and with the Pod
connected. Compare the phone speaker and helmet headset while locked and during
a retry. Record navigation speech, alerts, and whether output routing changes.

To check for interaction with the Royal Enfield app, keep Bluetooth on and
force-stop the Royal Enfield app before a parked test. Repeat the same test
with the app open and compare when the link closes in both logs. The Tripper
can close an idle navigation connection on its own. [Royal Enfield Tripper instructions](https://www.royalenfield.com/uk/en/after-sales/digital-quickstart/super-meteor-650/rider/)

Build byte fixtures in `:core` and use a fake transport, monotonic clock, and scripted callbacks to exercise the controller. Keep upstream hardware captures, external CRC checks, and locally derived regression fixtures labeled separately. The examples below test bytes. They do not expand the allowlist or authorize replay. The PIN fixture is synthetic, and the hardware navigation capture uses a populated bottom line outside the initial live layout.

| Case | Expected bytes |
| --- | --- |
| Show PIN | `21 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 50 A7` |
| Resume | `21 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 40 45` |
| Firmware ping | `03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 45 D9` |
| Synthetic PIN `0123`, preserving the leading zero | `20 30 31 32 33 00 00 00 00 00 00 00 00 00 00 00 00 00 17 91` |
| Synthetic clock, 13:55 in 24-hour mode | `50 0D 37 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 95 30` |
| Synthetic first-release frame, left at 167 m, day, optional fields blank | `10 11 14 00 A7 01 00 FF FF FF 41 FF FF FF 00 00 00 00 A7 EB` |
| Upstream Pod capture, left at 167 m, night, 2.5 km total displayed | `10 11 14 00 A7 01 01 FF FF FF 41 00 19 02 00 00 00 00 19 1A` |

In the hardware navigation fixture, 2,542 m remaining encodes as `00 19 02` in the bottom line, with `FF` for the next maneuver and `FF FF` in the reserved bytes. Also check `123456789` → CRC `29 B1`, the 999 m (`03 E7 01`) to 1,000 m (`00 0A 02`) boundary, PIN padding, and absent optional fields. Test reference saturation in isolation. The live write guard rejects out-of-range inputs. Reference assertions separate frames observed on a Pod from regression-only layouts. [Upstream packet fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java)

Controller tests should show that one stalled write cannot block the session indefinitely, an old callback cannot release a new operation, removing guidance invalidates queued frames, and the active screen refreshes even without new Maps notifications. Test clock mode after a Pod-initiated disconnect, user stop, and suspension after abnormal statuses. Assert zero platform writes when the peer, profile, generation, frame shape, CRC, or opcode fails validation. Exercise malformed frames, fuzz cases, late callbacks, and timing extremes only against the codec or fake BLE transport. Live bench checks use validated operations within the candidate profile.

The debug bench uses one write scope per connection. Its fake submission tests
verify the 200 ms pacing floor, 2.5 s callback timeout, late and mismatched
callbacks, and rejection of malformed frames. Stop and transport failure close
the affected scope. The parked hardware run is still required to verify PIN
acceptance, actual rendering, and the watchdog.

On a parked bike, record Android version, Pod model and firmware if available, and elapsed times for service discovery, writes, reverse callbacks, disconnects, and reconnects. Exercise both Android write API paths, first PIN, remembered resume, screen refresh, link drop, clock return, and missing permission recovery. Use simulated rejected credentials and absence of acknowledgement to test timeout and manual retry without repeated PIN attempts on the Pod. Record categories and status codes when possible. Redact device addresses and omit PIN bytes from diagnostic exports. Verify the observed write pacing, watchdog and advertising limits, and end-to-end recovery for each supported Pod profile before release. Compare Google Maps audio with and without the bridge as described in the [validation matrix](engineering-reference.md#kotlin-implementation-and-validation).
