# Automatic symbol check

The bench now has **Start all 54 symbols**. With the remembered Pod connected
in bench mode, one tap runs the display test inventory:

1. All 32 main arrows, with a fixed distance of 167 m and no following arrow.
2. The 14 non-roundabout following arrows, alongside a fixed large straight arrow at 75 m.
3. All eight fixed Compass directions.

The run freezes the automatic Pod Day/Night appearance resolved when it starts.
Day is 07:00–18:59 in phone local time; Night applies otherwise. A normal run
takes about three minutes. No unknown firmware selectors or catalog-only symbols
are added to this sweep.

The rider confirmed on 12 December 2026 that the small following slot does not
display roundabout exit numbers. The 18 numbered roundabouts remain in the main
arrow test; their following-slot repetitions are omitted from the sweep and
manual following-sample picker. Live following guidance still retains the route's
roundabout maneuver. Previously saved 72-case reports remain readable.

## Use

While parked, open **Pod → Setup and tests**, reconnect the remembered Pod, then
tap **Start all 54 symbols**. If navigation currently owns the connection, use
the bench's existing connected-Pod handoff first. The screen shows the active
symbol, arrow position, appearance and progress. The normal bench actions are
hidden during the run and the screen stays awake.

Compare the indicated position on the physical Pod. Tap **This symbol is missing
or wrong** for any bad sample; the sequence continues automatically. The button
only applies to that exact acknowledged sample. Its captured identity prevents
a late tap or old write callback from marking the next sample or a new run.

Each sample gets at least three seconds after its first successful Android write
callback. The transport maintains the normal two-second refresh and 200 ms
post-callback pacing. A slow in-flight refresh finishes before the next sample
is selected; a refresh failure remains attributed to the original sample.

The Compass samples are fixed display tests, so they need no GPS fix, movement,
magnetic sensor or calibration. They test whether the Pod renders its eight
directions. Live Compass source quality and mount alignment remain separate.

## Results

The final panel separates:

- Automatic Android write failures, including missing callbacks and failed refreshes.
- Symbols the rider marked missing or wrong.
- Completed phone writes whose visual result was not reviewed.
- Interrupted writes and samples not attempted.

**Copy last symbol report** exports every case with its slot, meaning, selector,
appearance and separate transport/visual outcome. The bounded last report is
saved privately and remains available after reopening the app. If the process
ends mid-run, its checkpoint is shown as interrupted and does not resume output.
The export contains no Pod address, PIN, route or location.

The app cannot observe the Pod screen. A successful callback or an unflagged
sample is not a physical rendering pass, and this run does not add hardware
approvals or disable navigation mappings automatically.

## Stop and recovery

**Stop symbol check**, leaving/backgrounding the bench, switching connection
ownership, losing the connection, permission loss, or a failed sweep write ends
the run. Completed results and flags remain; unsent cases remain unattempted.
The ordinary remembered-link recovery can reconnect, but never resumes a sweep
without another explicit Start tap. The whole run is bounded to six minutes.

An already pending keepalive or manual sample may finish before the sweep starts
sending. Its failure must not be reported as a failure of an unsent sweep symbol.
Stopping display refresh does not promise immediate native-clock return; the
Pod retains its existing timeout behavior.

## Validation boundary

The pure controller tests cover case inventory, frozen appearance, first-callback
timing, refreshes, identity fencing, interruptions and report outcomes. The
production transport host runner exercises the actual scheduling, command encoding
and write guard against deterministic Android/GATT fakes, including a complete
54-case run and failure/reconnect paths. The emulator checks the real bench UI
in debug and minified release, including disabled start without a ready Pod.
These checks do not claim physical rendering; the sweep is the tool for recording
that evidence on the rider's Pod.

## R12 candidate, 12 December 2026

- Core: 86 tests; app and embedded debug/release: 263 tests each. All passed,
  together with all four lint checks and APK assemblies.
- Production transport host runner: 570 assertions passed, including the full
  72-case sweep and failure attribution. General Python checks: 53; embedding
  tooling checks: 17, all passing.
- Guarded rootless emulator: 357 debug integration/UI assertions and 161
  minified-release UI assertions passed. The active screen was inspected through
  a synthetic presentation fixture that preserved the real disconnected state;
  it did not invoke the transport or create remembered-Pod evidence. Bluetooth
  permissions stayed denied and no hardware commands were issued.
- Payload parity and independent debug, release and ARM packaging checks passed.
  Evidence and UI captures are under `.tooling/maps-rootless/validation/r12-*`.

Phone APK: `.tooling/maps-rootless/output/maps-integrated-release-identity-r12-arm64.apk`
(109,519,383 bytes). SHA-256:
`ad2f841fd9a48d96c1ce34ce292ea92d31bf2e64c7fad5d11ccf9c1311f330d6`.
It retains the existing package/signing identity and includes the r11 fixes.
The disposable emulator used for validation was stopped afterward. On
12 December 2026 at 18:29 IST, r12 was installed as an update on the CPH2401
phone, preserving app data. The installed APK's SHA-256 matches the artifact
above. The app was not launched and no Pod commands were sent during installation;
physical glyph rendering remains unvalidated.
