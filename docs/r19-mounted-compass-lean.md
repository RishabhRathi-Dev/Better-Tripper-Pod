# R19 fixed-mount Compass through lean and turns

The 13 December 2026 ride log contains ten `mount tilted` interruptions between
11:09:07 and 11:13:04 IST. The previous 15° attitude check treated ordinary
motorcycle lean as a changed mount and withdrew Compass. The saved calibration
was still present. Two actual Bluetooth disconnects occurred at 11:09:51 and
11:13:09; the first reconnected and resumed Compass without recalibration.
The second did not find the Pod during the remaining scans. These rows do not
establish the cause of either Bluetooth disconnect.

## Fixed-mount behavior

The saved alignment now defines the motorcycle's forward, right and upright
vectors in phone coordinates. Every fresh magnetic orientation rotates that
frame into world coordinates. This compensates for a pitched or rolled phone
mount while the motorcycle banks or turns. Merely adding the old azimuth offset
could introduce about 22.2° of false heading with a 30° inclined mount and 45°
bank, even while the motorcycle still faced north.

Ordinary attitude changes no longer invalidate the alignment or revoke the
ride session. Starting enabled mounted Compass on a ready ride connection
reuses the persisted alignment; the separate per-ride confirmation button is
removed. Stop still ends the current sampling session. GPS mode, bench mode,
disabled Compass, missing calibration and unavailable connections cannot
automatically grant mounted output. A `calibration reused` setup event records
when an eligible new start restores the alignment after session/process end.

Existing R18 calibration data works without a migration or new calibration.
Recalibrate if the phone is physically repositioned in the mount. Calibration
assumes the motorcycle is parked upright on level ground; sensors cannot distinguish a loose
phone from a moving motorcycle. Screen rotation does not change the saved edge.

Freshness, magnetic quality and near-vertical heading checks remain. A failed
reading withdraws output without erasing calibration, and subsequent fresh,
reliable readings resume it. No last heading is replayed as a current direction.
Navigation still takes priority over idle Compass.

## Tilt and lean diagnostics

Mounted readings now produce rows such as:

```text
Compass attitude · tilt=7° · lean=-35° · reliable
```

These are estimated motorcycle angles relative to the saved upright alignment:
positive tilt points uphill and positive lean banks right. Values are rounded
to whole degrees. Logging is limited to one row per second when either angle
changes by at least 5° or reading quality changes, with a ten-second heartbeat
while stable. A new sampling session records its first reading immediately.
Sensor samples and Pod updates retain their existing frequency.

The existing diagnostic recording switch, retention, clear and export controls
also apply to attitude rows. They contain no magnetic heading or location.

## Validation

The software checks include:

- 100 core tests, including 6,480 independent vehicle poses with different
  mount angles, all four saved edges, heading wrap, banks and road grades.
- 325 unit tests in each app and embedded debug/release variant, including
  saved-alignment reuse, stopped/off/bench guards, and bounded attitude logging.
- 4,358 transport host assertions, including actual transport code delivering
  bank-corrected Compass selectors through simulated GATT while retaining its
  bounded wake lease. No wake-lock or Bluetooth retry policy was changed.
- 43 magnetic-source host assertions covering quality, silence, fallback,
  freshness and recovery. All four lint checks and APK assemblies also passed.

- 512 debug and 236 release UI emulator assertions with zero hardware commands. Separate
  seed/forced-stop/verify/restore phases confirmed settings survived a different
  process (PID 4817 → 4875) and restored the original preference maps and logs.
- Debug/release payload and integrated manifest parity, plus independent
  embedding audits for all three packaged APKs.

The phone candidate is
`.tooling/maps-rootless/output/maps-integrated-release-identity-r19-arm64.apk`
(109,580,823 bytes; SHA-256
`e334ebe106c34222f241fb54e23a41bba33f120e6d701b6e58749391ed2d181c`).
Installed on the physical phone on 13 December 2026 as an in-place update,
preserving app data. The installed base APK matched the checksum above. After
USB transfer stalls, a separate uncompressed transfer and package install
completed successfully.

Software validation does not establish the cause of the two physical Bluetooth
drops; another ride log is needed to check those with the corrected Compass active.
