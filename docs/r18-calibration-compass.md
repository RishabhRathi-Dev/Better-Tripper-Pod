# R18 calibration guide and automatic display audit

The calibration dialog now illustrates the displayed phone, highlights the
selected forward edge, and points an arrow toward the front of the motorcycle.
Landscape layouts put the graphic beside the edge choices; narrow layouts stack
them. The same choice drives the saved sensor basis. The graphic has a spoken
description and the existing stable-reading status remains the authority for Save.

The R17 landscape alignment rules remain: select the edge pointing forward,
confirm the secured mount, and collect stable readings. A previous landscape
alignment needs one recalibration. Screen rotation after saving does not change
the saved physical edge. Temporary lean pauses Compass without permanently
discarding the ride confirmation.

## Automatic appearance coverage

The shared local-time policy applies to live navigation, following arrows,
idle Compass, ordinary main/following samples, symbol-library displays and
the navigation/session previews. Normal bench selections refresh their theme
when the schedule changes. Typed display conversion preserves glyphs,
distance, following slot and lane layout.

Explicit named protocol reference fixtures and parked Day/Night comparisons
retain their requested theme. The complete symbol sweep records one theme for
its run. Raw codec constructors remain deterministic rather than consulting
the wall clock. Ordinary builders supply the automatic policy explicitly.
Native-clock synchronization remains unchanged. Schedule evidence and its
07:00 morning assumption are recorded in [R17](r17-automatic-appearance.md).

## What the last physical ride log establishes

The retained 400 rows were extracted on 12 December 2026, spanning
18:38:27–19:13:09 IST. The source remains unchanged at
`.tooling/ride-diagnostics/2026-12-12_191351/ride-diagnostics.log`.

After Maps reported OFF at 18:51:24, GPS Compass waited for a fix and then
reported low speed. A second attempt did the same. At 18:51:50 the magnetic
path reported calibration required; Compass became inactive two seconds later.
The retained log contains neither a reliable Compass heading nor a Compass
display write. It does not record successful mount saving/confirmation, and
earlier entries may have rolled out of the old 400-row limit. Therefore it
cannot establish that a valid mounted heading reached the Pod and failed to
render. The later terminal navigation state was addressed by the earlier idle
recovery change.

R18 adds fixed-category setup diagnostics for calibration save/reset, start
requests, and mount confirmation outcomes. These record source choice and
enabled/calibrated/confirmed flags, without location or heading values.

A magnetic backend that registers but emits no events now falls back after
two seconds; the same bound detects a missing component of a raw sensor pair.
Fallback stays within magnetic sources and preserves accuracy checks. A
rotation-vector format without heading-accuracy evidence can reach the existing
format fallback even when its status is not HIGH. These are robustness fixes,
not established causes of the retained physical test.

## Validation and remaining physical checks

Validation passed:

- 97 core tests and 317 tests in each app/embedded debug/release variant;
  all four lint checks and APK assemblies.
- 1,929 transport host assertions, including automatic appearance across the
  normal library and fresh mounted Compass delivery through the fake GATT stack.
- 43 actual-source magnetic sensor assertions covering silent backends,
  unsupported formats, quality rejection, freshness and cancellation.
- 512 debug emulator assertions, 236 release UI assertions, and 80 focused
  calibration UI assertions. All four forward edges were selected and their
  illustrations checked; portrait and landscape screenshots were reviewed.
  These runs issued zero hardware commands and never saved mount consent.
- Separate seed, forced-stop, verify and restore instrumentation phases.
  Verification ran in PID 4869 after seed PID 4797. Idle Compass, magnetic
  source, landscape alignment, palette, diagnostic recording choice and the
  nonauthorizing startup hint survived. Mount confirmation did not survive the
  new process. All four original preference maps were restored and diagnostic
  history hashes were unchanged. This does not prove Android association or
  Bluetooth reconnection on the physical phone.
- Debug/release payload parity, all three final APK embedding audits, and
  `git diff --check`.

The phone candidate is
`.tooling/maps-rootless/output/maps-integrated-release-identity-r18-arm64.apk`
(109,584,919 bytes; SHA-256
`ae4e814b5b623b22a7ddb83bc3ac663ef26900e0c9209773a1890edd606e8975`).
R18 was installed on the physical phone on 12 December 2026 as an in-place
update preserving app data. The installed base APK matched the SHA-256 above.
The remaining physical checks are saved settings after reopening and Compass
while parked with Maps idle, using the new landscape calibration. The old ride
log remains the only physical Compass evidence; installation and software tests
do not prove Pod rendering.
