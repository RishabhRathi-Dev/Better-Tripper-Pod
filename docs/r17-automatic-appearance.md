# R17 automatic appearance and landscape mount calibration

R17 uses one local-time Day/Night policy for the companion screens, display
preview, live navigation and idle Compass. Day runs from 07:00 inclusive to
19:00 exclusive; Night applies otherwise. The phone's current local time and
time zone determine the choice. The phone Light/Dark/System selector and the
Pod Day/Night/By local time selector are removed. Default, Slate, Amber and
High contrast palettes remain selectable.

Old phone brightness overrides and the old Pod appearance key are removed
when their preferences load. The palette, idle Compass choice, Compass source
and saved mount alignment are preserved. This does not change connection
approval, guidance attachment or the requirement for fresh usable heading.
Explicit parked Day/Night samples and the native-clock experiment remain
diagnostic actions, not persistent appearance choices.

Visible companion screens reevaluate the policy on resume, at minute boundaries
and after time/time-zone changes. Embedded companion styling does not change
Maps' own theme. Eligible Pod navigation and Compass frames use the same policy
through their existing refresh/write guards. Normal native-clock synchronization
continues sending the actual phone time with the unchanged standard `50` frame;
there is no custom clock, time spoofing or automatic experimental byte-6 write.

## Native-clock evidence and the schedule

R16 was installed on the physical phone. The rider reported that the native
clock was already dark before the comparison and **Send standard clock sync**
(`50`, byte 6 `00`) did not turn it light. This does not demonstrate a successful
theme round trip, prove that firmware ignores byte 6, or establish that the
clock uses a fixed internal schedule. The [R16 record](r16-native-clock-test.md)
keeps the experiment separate from normal time synchronization.

Royal Enfield's Tripper Pod FAQ states that its default Night transition is
19:00, but gives no morning transition or native-clock override mechanism.
[Official Tripper FAQ](https://www.royalenfield.com/in/en/motorcycles/tripper/)

The 07:00 Day transition is an explicit policy assumption supported by a Scram
owner's observation, not a manufacturer specification. Manufacturer guidance
also describes app-selected day/night mode without automatic changeover, so
the public material does not establish a uniform native-clock schedule across
firmware versions. The app cannot read the Pod's native theme; this schedule
is intended to align ordinary display use, not to certify a match on every Pod.
[Owner's morning observation](https://www.reddit.com/r/royalenfield/comments/10wyvoo) ·
[Royal Enfield Hunter quick-start guide](https://www.royalenfield.com/in/en/service/quick-start/?motorcycle=Hunter+350) ·
[Full source review and evidence limits](native-clock-appearance-investigation.md)

## Landscape and flat mounted Compass

Assisted calibration now lets the rider select the edge pointing toward the
front of the motorcycle, relative to the displayed screen. This supports
landscape and flat mounts, including phones with screen rotation locked. The
selected physical sensor basis is saved with the alignment and remains fixed
when the interface rotates later. Keep the motorcycle parked upright during
calibration and the selected forward edge below 70 degrees above horizontal.

Recalibrate an existing landscape mount using the correct forward edge.
Existing three-field alignments, including portrait setups, remain saved and
readable with their original natural sensor basis; they do not acquire the new landscape alignment merely
by updating the app. Moving the phone in its mount requires a new alignment.
The current ride still needs confirmation that the phone is secured.

Tilt beyond 15 degrees temporarily pauses Compass and permits recovery when
the mount returns to the calibrated position. A change beyond 75 degrees
revokes the session confirmation. Magnetic interference, sensor quality, source age
and the known-Maps-idle gate remain independent limits; this change cannot
infer motorcycle heading from a loose phone or detect every same-tilt remount.

## Validation status

- Core: 96 tests passed. App and embedded debug/release: 313 tests passed in
  each variant. All four lint checks and APK assemblies passed.
- The production transport host audit passed 728 checks, including automatic
  appearance refresh and the final write guard at a schedule change.
- The isolated Android emulator passed 468 debug acceptance assertions and
  192 optimized release UI assertions, with zero hardware commands. These
  include legacy appearance migration, preserved palettes/Compass settings,
  automatic-only controls, recreation and the existing diagnostics checks.
  Private preference migration cases run only against debug; release checks
  use the actual UI and public host APIs.
- Debug/release payload parity passed. All three final APK embedding audits
  passed against their corresponding R16 contracts. Each new contract changes
  only the frozen payload hash. Baseline hashes, helper scope, factory and
  payload asset were verified; host resources and native libraries are
  unchanged. Evidence is in the APKs' sibling `.contract.json` and `.audit.json`
  files under `.tooling/maps-rootless/output`.

The phone candidate is
`.tooling/maps-rootless/output/maps-integrated-release-identity-r17-arm64.apk`
(109,564,439 bytes; SHA-256
`5adbc9382b57cfee30590c60d922eb848fc4063664089a271032b73875525573`).
R17 was not installed on the physical phone; it was disconnected during final
validation. Landscape calibration and timed appearance on the physical Pod
still need a parked check. The R16 observation above remains the available
native-clock evidence.
