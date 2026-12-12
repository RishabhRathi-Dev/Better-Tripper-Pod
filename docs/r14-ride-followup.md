# R14 ride follow-up

**Historical release record — superseded by [R15](r15-native-clock-only.md).**
The user requested removal of the experimental custom clock after R14 was
assembled and validated. Its APKs and results below are retained as historical
evidence; they are not the current candidate. The R14 clock description below
records that release's behaviour, not a currently offered feature.

R14 follows the [12 December ride report and R13 changes](r13-ride-followup.md).
It adds a short speed-based distance estimate between native Maps updates, an
optional themed idle clock, and functional connection preferences that remain
saved when a connection is stopped. Physical distance accuracy and the combined
clock layout still require a ride and parked Pod check respectively.

## Distance between native updates

When the integrated Maps source supplies sufficiently accurate recent speed,
the Pod estimates progress from the latest native distance. For example, a
160 m observation at 10 m/s can display 150 m one second later without waiting
for another native distance publication. This addresses the reported lag while
preserving Maps as the authority for the current turn and following arrow.
It does not guarantee equality with Maps' separately rounded banner text.

The estimate is restricted to native distances from 2 through 1,000 m and speed
from 1 through 55 m/s. Speed accuracy must be at most 2 m/s and at most 25% of
the measured speed. The motion fix must precede the cue by no more than one
second; a future or stale fix is rejected. Prediction requires an attached,
usable, on-route publication without rerouting, a new route request, a location
wait or an extraction error. Standalone notification guidance has no motion
payload and continues to use native observed distances.

Progress is capped at 1.5 seconds and 30 m from each accepted anchor. The
estimate never announces zero: it stops at 1 m, and only a real Maps distance
can supply zero or select another maneuver. At the horizon it holds the bounded
estimate until a new native observation replaces it or guidance becomes
ineligible. A stopped or invalid motion update restores the native distance.
Repeated publications of the same route, step, distance and speed fix preserve
the original anchor instead of restarting its countdown.

While interpolation is active, the display refresh target is 250 ms at 200 m
or less, and 500 ms farther away. Once interpolation stops, the normal
two-second watchdog refresh resumes. Writes remain serialized, with the
existing 200 ms gap after an Android completion callback; a slow callback can
therefore make updates slower than the target. Current and following arrows
remain paired, and the connection, source and authorization guards are checked
again before dispatch. R13's source-age, queue-wait and callback-delay summaries
count native changes rather than interpolated refreshes.

## Native motion provenance

The audit is pinned to Maps 11.129.0103 (1067529190). Its `xmd.W(Location)`
copies Android's speed, speed accuracy and elapsed realtime into the `wjn`
builder that produces `wjo`. The bridge reads the guided state's existing
`wjo` and prefers its `j` raw-location member when present, avoiding a newer
timestamp on a snapped or normalized wrapper. Nested raw locations are
rejected. Accepted providers are `gps` and `fused`; the fix must explicitly
have speed, speed accuracy and positive horizontal accuracy no greater than
25 m.

Only bounded speed, speed accuracy and the monotonic sample timestamp cross
the optional motion payload. Horizontal accuracy is an eligibility check;
coordinates are not copied or retained, and this feature makes no new GPS
request. Invalid optional motion disables prediction without discarding an
otherwise usable turn. Motion is part of duplicate-publication identity, so
stopping can withdraw prediction even when the turn and distance are unchanged.
See [native guidance semantics](../tools/maps_embed/NATIVE_GUIDANCE_SEMANTICS.md)
and [the bridge implementation](../tools/maps_embed/runtime/dev/bettertripperpod/bridge/NativeTurnBridge.java).

## Optional themed idle clock

Public documentation and the reviewed upstream and India implementations did
not identify a native-clock theme override. Royal Enfield's Pod FAQ describes
an automatic evening transition; the documented native time command has no
appearance field. The [clock investigation](native-clock-appearance-investigation.md)
records the official sources, inspiration projects and protocol evidence.

**Show themed clock when Maps is idle** is saved and OFF by default. When
enabled, it uses the documented bottom hours/minutes field to display the
phone's current local 24-hour time with the selected Day, Night or By local
time appearance. By local time selects Day from 06:00 through 17:59 and Night
otherwise. This fallback does not modify the native clock's theme or send a
false time. The main distance field does not document an arbitrary `HH.MM`
format, so it is not used for that purpose.

The fallback needs an already active, verified ready Pod connection and known
Maps idle state. Maps guidance has first priority, followed by usable Compass,
then the clock. Unknown source state, an attached trip, bench mode, loss of
connection or disabling the setting withdraws clock output. Changing this
setting does not initiate a connection or request location permission. Time
and appearance are reevaluated on the active display's two-second cadence.
The active screen uses more phone battery than the native clock; its wake
lease remains bounded and is released when output is no longer eligible.

Check the layout while parked: it may show `0 m` above the bottom time and
retain the firmware's arrival-time styling. Codec tests establish the encoded
fields, not their combined physical appearance. Native-clock return after a
display ends remains subject to the existing Pod recovery behaviour.

## Connection preferences

**Connect when the app opens** and **Set up ignition auto-connect** now display
their saved enabled/disabled state. **Stop Pod connection** stops the current
session without erasing either preference. It suppresses automatic restart
within that app-open session and the current Pod-presence cycle. Reopening
the app or a later ignition presence cycle can connect again; the explicit
off buttons disable the saved choices.

The embedded host can load the payload on Maps resume when the saved app-open
choice is enabled. Its small startup hint only requests loading: the payload
still requires the verified remembered Pod record and Bluetooth permission.
Internal screen transitions and activity recreation do not count as another
app opening and cannot immediately undo Stop. Enabling the app-open choice
explicitly makes it effective for the current opening. Ignition auto-connect
still requires the Android companion association and a valid presence event.
These preferences remain tied to the verified Pod record and its Android-build
eligibility; they do not create hardware approval or navigation attachment.

## R13 changes retained

- Diagnostics retain 2,000 events, with 400 shown or copied and all retained
  rows available through **Save full report**. **Record ride diagnostics** is
  persistent; OFF preserves history and keeps clear/export available. Clearing
  while OFF does not enable recording. Disk writes are normally batched every
  2.5 seconds, so recent buffered rows can be lost if the process ends abruptly.
- Fresh accepted completion/arrival can establish Maps idle without waiting
  for a later OFF event. Calibration can start mounted Compass on the ready
  connection; confirmation survives automatic reconnect of the same Pod in
  that ride session. Explicit Stop, disabling Compass, bench handoff, terminal
  failure and process loss still end that confirmation. Fresh usable heading
  and source eligibility remain required. Motorcycle lean versus mount-change
  detection remains a physical-test limitation.
- The symbol check has 54 cases: 32 main arrows, 14 following arrows and eight
  Compass sectors. Numbered roundabouts are tested only in the main slot;
  the following picker follows the same rule. Existing 72-case reports remain
  readable, and live following guidance remains available.

## Validation status

- Core: 90 tests passed. App and embedded debug/release: 309 tests passed in
  each variant. All four lint checks and assemblies passed.
- Python tooling: 53 general tests and 17 embedding tests passed. The compiled
  production transport audit passed 583 checks, including speed correction,
  repeated-fix handling, slow callbacks, clock priority and write coalescing.
- On the isolated Android 15 user-build emulator, debug acceptance passed
  401 assertions (including 13 actual-native-object motion fixtures), optimized
  release UI acceptance passed 167, and cold Maps startup acceptance passed 45.
  The latter exercised the real host-to-payload activity lifecycle, Stop,
  recreation and reopening, then restored its boolean startup preference.
  It does not establish physical Bluetooth reconnection or a verified Pod's
  preference state. These runs issued no hardware commands.
- Debug/release payload parity and all three final APK embedding audits passed.
  Host resources and native libraries remained unchanged outside the documented
  embedding scope. Evidence is under `.tooling/maps-rootless/validation/r14-*`
  and the APKs' sibling `.audit.json` files.

The historical R14 phone candidate was
`.tooling/maps-rootless/output/maps-integrated-release-identity-r14-arm64.apk`
(109,543,959 bytes; SHA-256
`c9010f60021c4bb88e2f74cb87cc34a13c9860ea77bc3e738c5a3cec0a15dfdb`).
It was not installed on the physical phone during R14 validation and is now
superseded. Distance accuracy, mounted Compass during riding, real reconnection
and the optional clock's combined layout were not established by these results.
