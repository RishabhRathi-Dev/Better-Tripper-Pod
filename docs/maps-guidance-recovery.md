# Maps guidance recovery, 12 December 2026

The rider reports that individual Pod commands work but relayed Maps guidance
leaves the clock visible on **r7**. The supplied excerpt repeats the 6 December
21:49–22:45 section of the retained ride log. The installed build is rider-reported;
the excerpt itself does not contain a build identifier or the newer arrow rows.

The log records repeated rerouting, source loss, invalid distance and symbol
approval waits before the later Bluetooth status-8 disconnect. At that disconnect
the last Android-confirmed write is a keepalive and the last confirmed display is
none. This establishes that the app was withholding display output. It does not
identify why every native Maps state was unavailable or prove Pod rendering.

## Corrected paths

- An authoritative, fresh in-process `mode=2` publication now keeps an attached
  navigation session waiting through a long reroute. Previously, an interruption
  after GUIDING used the notification adapter's 10-second recovery deadline and
  could permanently detach before Maps produced a valid replacement. No old cue
  remains eligible while waiting. OFF, arrival, source-process replacement,
  malformed delivery and freshness checks retain their separate behavior. The
  standalone notification adapter retains its existing recovery policy.
- Copying an unreadable following step no longer discards a valid current step.
  The pair remains atomic; the secondary slot becomes blank and is diagnosed as
  unreadable. A failed current-step copy still withdraws guidance.
- The pinned Maps symbol table now recognizes additional ramp directions,
  straight ramp exits, keep-left/right and U-turns using artwork, side, mirror and
  semantic fields together. The evidence is the retained `rmn` table and
  `Maneuvers$BaseTurnManeuver` matching in the reviewed 11.129.0103 input. Unknown
  combinations and explicit disabled corrections remain blocked. This is not
  automatic support for every Maps symbol or every Maps version.
- Mode-2 extraction errors preserve their bounded error category while discarding
  any accompanying cue. `Maps feed` log entries now distinguish native flags,
  missing/negative/invalid distance categories and extraction failures. Unchanged
  categories are coalesced. They contain no route text, coordinates, raw distance,
  route identifiers or exception messages.

The native rerouting/on-route/distance fields were checked against the retained
Maps implementation. These gates were not bypassed. A real negative distance or
off-route indication must still clear the turn; showing a fabricated or stale
turn would conceal the remaining source problem.

## Parked follow-up

Install the new patched APK as an update, preserving the installed package and
signer. Connect the verified Pod, start navigation in the patched Maps app, attach
the trip, and enable guidance. Mark a test moment when the clock remains visible.
Compare the visible Maps turn with these adjacent Ride diagnostics rows:

1. `Maps feed` — why source data was withheld.
2. `Maps arrows` — native symbol fields and recognized main/following cues.
3. `Submitted Maps display write` and `Android completed Maps display write` —
   whether the display frame reached Android's write callback.

A completed write with a clock-only physical display is a different remaining
problem from an unavailable feed. Retain the first transition and nearby rows,
before repeated reconnect messages overwrite the bounded log. Real road testing,
screen-off navigation and physical Pod rendering remain separate acceptance work.

Maps updates retain the integrated interface through the
[reviewed patched-APK update workflow](maps-updates.md). Only 11.129.0103 is
currently supported; adding a newer input requires porting and validating its
private bridge rather than changing a version label.

## R8 validation and artifact

The core suite passed 86 tests. App and embedded debug/release suites each passed
216 tests (950 executed unit cases across all five suites). All four Android lint
tasks and APK assemblies passed. Tooling passed 52 general Python tests and 17
embedding tests, including the 78 Java boundary assertions. Payload parity and
60 independent CRC fixtures passed.

On the unrooted `BetterTripperRootlessLab` emulator, the debug host passed 305
synthetic guidance/component assertions and the minified release passed 138
UI/component assertions. Both reported zero hardware commands. The synthetic
guidance assertions include a 25-second reroute and original-age expiry, but
neither run is evidence of real native Maps navigation or physical Pod rendering.
The navigation-data notice was not dismissed and no phone was changed.

The signed ARM64 candidate is
`.tooling/maps-rootless/output/maps-integrated-release-identity-r8-arm64.apk`
(109,457,943 bytes), SHA-256
`a2b13e329f3b55f1023330dac2d98a6215fa90016bae3981d5951de91e3c0300`.
Signature verification passed and its signer matches r7. Independent structural
validation passed for the debug, release and ARM hosts, checking the frozen
payload and preserved Maps resources/native code. Adjacent provenance, contract
and independent-check reports retain the build evidence; test reports are under
`.tooling/maps-rootless/validation/r8-*`.
