# R10 first-cue and stationary Compass report

The rider supplied the 12 December 2026 session from 17:45:18 to 17:47:58
and confirmed that it used **r10**, the bike was **stationary**, and all four
bench test arrows appeared on the physical Pod. Maps guidance did not appear.
This supersedes the earlier statement that r10 had no physical test, without
turning a successful bench test into navigation acceptance.

## What the session establishes

- The Pod connected, accepted setup and displayed the bench samples. Leaving
  the bench stopped sample refresh; its subsequent disconnect and remembered
  reconnect are consistent with the existing display-withdrawal behavior.
- The same link switched to navigation controls at 17:46:27. Maps supplied
  usable current/following pairs from 17:47:25, interspersed with withdrawals.
  Pod guidance was only armed at 17:47:43, after the last usable pair in the log.
- Every subsequent observation was rerouting, had an invalid negative distance,
  or contained `ic_depart` (type 1, side 3, subtype 0). R10 rejected that known
  departure artwork as requiring phone approval. No eligible-navigation,
  submitted-navigation or completed-navigation event appears in the supplied
  session. There is no evidence here of a navigation packet lost after submission.
- GPS Compass waited for a fix/course. It cannot establish motorcycle heading
  while stationary. The brief switch to magnetic mode was blocked by missing
  calibration, then GPS was selected again. The later Maps-status-unavailable
  state is not enough to identify its underlying native transition; accepted
  authoritative OFF already persists without a 30-second idle expiry in r10.

## R11 changes

- The exact observed unmirrored `ic_depart/type=1/side=3/subtype=0` shape now
  maps to the Pod's straight glyph (`09`). Direct inspection of the pinned Maps
  APK shows an upward arrowhead with a dashed stem. Other departure shapes are
  not inferred; saved disables and valid-distance requirements still apply.
- When the verified navigation Pod is ready, **Send current Maps trip to Pod**
  attaches and arms that newly admitted trip in one explicit action. Disconnected
  attachment remains a preview. Native publications do not arm output, and neither
  attachment nor arming renews a cue's original age.
- The switch now says **Show Compass when Maps is idle**. GPS/magnetic guidance
  explains stationary behavior, calibration and mount confirmation. The UI receives
  status and failure together, including reason-only changes, and displays specific
  fix, movement, accuracy, calibration, mount and Maps-state failures.

## Validation

- Core: 86 tests; app and embedded debug/release: 251 tests each, all passing.
  All four lint checks and APK assemblies passed. Python tooling: 53 general and
  17 embedding tests passed. Production transport host checks: 102 passed.
- New regression cases carry the reported departure shape through the real
  parser, source, paired guidance, mirror, packet codec and write guard. They
  verify recovery under the same attachment and reject a prepared frame after
  withdrawal. Combined-action cases verify generation, freshness, unavailable
  recovery, preview behavior and missing/OFF/lost-source rejection.
- Guarded Android 15 Google Play **user** emulator: 316 debug integration/UI
  assertions and 146 minified-release UI/component assertions passed. Bluetooth
  permissions remained denied and no hardware commands were issued.
- A 65-second actual native Maps route observation captured 56 publications,
  all matched to their consumer sequence, with zero extraction errors or dropped
  publications. Real `ic_depart` observations became **straight / right** using
  Maps' supplied zero distance, then progressed to **right / left** and
  **left / destination**. Six negative-distance observations correctly withdrew
  guidance; zero was not substituted for negative distance.
- Separately constructed actual-native-object cases passed the departure and
  negative-departure scenarios along with the existing native matrix. These
  fixtures did not mutate the live route. The full native harness passed 26
  assertions. This short run does not repeat the earlier sustained screen-off,
  reroute or physical Bluetooth tests.
- Debug/release payload parity and independent embedded packaging checks passed.
  Evidence is retained under `.tooling/maps-rootless/validation/r11-*` and the
  adjacent output provenance files.

The phone candidate retains the existing package/signing identity. Physical Maps
guidance on the rider's Pod, locked-phone delivery and magnetic Compass on the
motorcycle remain to be verified using the [updated checklist](phone-pod-checklist.md).

R11 ARM artifact:
`.tooling/maps-rootless/output/maps-integrated-release-identity-r11-arm64.apk`
(109,482,519 bytes), SHA-256
`2fa61b3ad49384b64504f8dbb9c56e0e399c7dc439c4ecd89f858f4ff24bf5aa`.
Its independent packaging audit passed. The APK was not installed on the phone;
the disposable emulator started for these checks was stopped afterward.
