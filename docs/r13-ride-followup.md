# R13 ride follow-up

The 12 December 2026 phone extraction retained 400 events from 18:38:27 to
19:13:09 IST. The unmodified capture and chronological log are under
`.tooling/ride-diagnostics/2026-12-12_191351/`. The user reported a light native
clock despite selecting Night, missing idle Compass after calibration, distance
lag near turns, and no exit numbers in the following-arrow slot.

## Ride diagnostics

The log now retains 2,000 events. **Clear report** remains available in the
screen header and explains that recording continues into the empty log.
**Save full report** writes all retained events to a user-selected text file,
oldest first. The screen and clipboard are limited to the latest 400 rows so a
long ride does not create an oversized text layout or clipboard transaction.
Existing reports remain readable. The already-extracted phone report was not
cleared during development.

**Record ride diagnostics** is a persistent switch. Turning it off stops new
entries without deleting the saved report; exporting and clearing remain
available. The switch affects diagnostics only, independently of navigation,
Compass and the Bluetooth connection.

## Native clock appearance

The user clarified that the clock remains visible but light. The reviewed
protocol's appearance byte belongs to navigation and Compass display frames.
The native clock command synchronizes time and has no documented appearance
field. Settings now state that scope explicitly. R13 does not claim native-clock
Night support or send guessed firmware commands.

## Idle Compass

The retained log contains GPS low-speed and mounted-calibration blockers. Its
final native publication reports completion without a subsequent OFF event.
The attachment already treated that publication as trip ended, but idle Compass
waited for OFF. Fresh, ordered, error-free completion/arrival now establishes
idle state too. Unknown, stale, rerouting, newly requested, paused-stop and
lost-source states continue to block it.

Saving calibration on a ready connection can explicitly start mounted Compass
in the same action. Mount confirmation also survives automatic recovery of the
same remembered Pod within the running ride session. It still ends on explicit
Stop, source change, disabling Compass, bench handoff, terminal failure or
process loss. Output remains gated on readiness and a fresh usable heading.
Temporary loss of the embedded Maps feed suspends Compass without revoking the
enabled ride session; a fresh accepted idle state can resume it automatically.

The existing mount-change detector still revokes confirmation when pitch/roll
differs by more than its calibrated tolerance. Motorcycle lean can resemble a
mount change to those sensors; this remains a physical-test limitation.

## Distance mismatch

Changed encoded distances already trigger immediate submission, subject to an
in-flight write and the existing 200 ms post-callback pacing. The two-second
timer is for repeated identical screens. Increasing that timer's frequency
would resend the same distance rather than recover a missing fresh observation.

The pinned Maps formatter rounds metric distances below 300 m to the nearest
10 m, while the Pod uses raw native metres. That can explain small differences,
but does not fully explain Maps showing 150 m while the Pod shows 157–160 m.
No speculative distance subtraction or prediction was added.

New bounded diagnostic rows summarize original-source age at submission,
transport wait and Android callback delay for changed navigation frames. They
exclude route distances, coordinates and identifiers. Reports emit after the
first completed frame, then at 30-second intervals and when guidance ends.
Failed writes retain their separate transport failure events. These counters
can distinguish upstream age from phone-side delivery delay on the next ride;
Android callbacks still cannot prove when the physical screen updated.

## Symbol tests

The automatic check now has 54 cases: 32 main arrows, 14 following arrows and
eight Compass sectors. Numbered roundabouts remain in the main slot only;
the manual following-sample picker follows the same rule. Live following
guidance remains available. Previously saved 72-case reports remain readable.

## Validation status

- Core: 86 unit tests. App and embedded debug/release: 285 tests each. All pass,
  along with all four lint checks and debug/release assemblies.
- Production transport host checks: 506 assertions, including current-distance
  replacement under slow callbacks and the complete 54-case symbol check.
- Python tooling: 53 general and 17 embedding tests pass.
- Guarded Android 15 Google Play user emulator: 388 debug integration/UI
  assertions and 167 minified-release UI/component assertions pass. The new
  diagnostic checks verify OFF persistence across recreation, disabled markers,
  retained reports, clearing while OFF and recording after resume. Debug cleanup
  restores the original report and recording preference. Bluetooth permissions
  remain denied; no Pod commands are issued.
- Payload feature parity and independent debug, release and ARM embedding
  audits pass. Evidence is under `.tooling/maps-rootless/validation/r13-*` and
  adjacent output provenance/audit files.

Phone candidate:
`.tooling/maps-rootless/output/maps-integrated-release-identity-r13-arm64.apk`
(109,539,863 bytes), SHA-256
`12a57143a83477eb19d5b433423e0d013bd7cf519705e91b3b298f5cb25d8c79`.
It preserves the existing package and signing identity. It has not been installed
on the phone. Native-clock Night rendering and physical distance-lag resolution
are not established by these changes. The emulator used for checks was stopped
afterward.
