# R15 native clock follow-up

This is the historical R15 release record. [R16](r16-native-clock-test.md)
adds a separate, explicit parked native-clock experiment while preserving
R15's normal time-sync behaviour and removal of the custom clock. The APK
and validation results below remain the R15 baseline.

At the user's request, R15 removes the experimental custom/themed idle clock
introduced in [R14](r14-ride-followup.md), including its setting and display
path. It does not replace the Pod's native clock with an app-rendered clock.

The normal Day/Night flag remains at byte 6 of eligible navigation and Compass
frames (`00` for Day, `01` for Night). Native time synchronization continues
using the phone's actual local time. The reported native clock remaining light
after selecting Night is still under investigation; this removal does not
claim to fix that firmware behaviour. The [online research and evidence
limits](native-clock-appearance-investigation.md) remain available.

R14's bounded distance estimate, saved connection preferences, diagnostics,
Compass fixes and main-only numbered-roundabout tests are retained. R14 APKs
and validation records are preserved as superseded historical artifacts.

## Validation status

- Core: 86 tests passed; app and embedded debug/release: 306 tests passed in
  each variant. All four lint checks and assemblies passed.
- The compiled production transport audit passed 556 checks, retaining native
  time synchronization, navigation/Compass Day/Night encoding, distance
  projection, source freshness and write pacing.
- Optimized release UI acceptance passed 167 assertions in the isolated
  Android 15 user-build emulator. The run covered component recreation,
  resources, assets and native loading, with no hardware commands.
- Debug/release payload parity passed. Release x86 and ARM64 embedding audits
  are recorded beside their APKs. Evidence is under
  `.tooling/maps-rootless/validation/r15-*`.

The historical R15 phone candidate is
`.tooling/maps-rootless/output/maps-integrated-release-identity-r15-arm64.apk`
(109,543,959 bytes; SHA-256
`4ec38915bd3f7676760e351beadf79f06ef60d29cb96a940addb90be0544ba07`).
It has not been installed on the physical phone.

The follow-up Portuguese source review found no appearance argument or byte-6
assignment in `buildSetTimePacket`, manual sync or reconnect time sync in either
reference branch. Their time packets keep byte 6 zero; the night flag is set
for Compass/navigation. This establishes reference behaviour, not whether the
Pod firmware would accept an undocumented byte-6 flag in `0x50`. R15 keeps the
native time packet unchanged pending evidence.
