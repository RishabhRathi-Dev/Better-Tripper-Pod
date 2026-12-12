# Registered Maps symbols, 12 December 2026

For the current r11 candidate, see the [complete signal and evidence inventory](signal-readiness-r11.md).
It distinguishes the 32 software meanings from physical rendering, records the
departure alias and lists remaining unsupported shapes. The r9 validation below
is retained as historical evidence.

Pod remains inside the patched Maps app. The native publisher supplies the main
and following maneuver atomically; moving to the standalone notification reader
would lose the following maneuver because that reader has no such source field.

The rider saw an empty symbols list. Previously, that list displayed only saved
corrections. Built-in recognition existed but was invisible, and it did not cover
numbered roundabouts. The updated settings page shows the actual default catalog
first, with glyphs and labels, followed by a separate saved-corrections section.

## Registration and use

The reviewed Maps profile registers 32 defaults: straight, left/right,
slight/sharp/keep/exit left/right, destination, both U-turn directions, and
clockwise/counterclockwise roundabout exits 1–9. The same rule registry supplies
the settings catalog and both source slots. Its representative samples are not
used as exact-key-only lookup entries: supported ramp/turn artwork aliases still
resolve through the semantic rules.

Defaults are present without capturing each icon, starting a route or saving a
correction. They are shipped with the versioned adapter rather than copied into
the rider's corrections file. Resetting corrections therefore restores the
defaults without deleting their registration. A saved correction or explicit
disabled symbol still takes precedence for its exact source-symbol identity.

The Pod's main and following selector tables both cover these 32 typed maneuvers.
The verified selected Pod uses those defaults after guidance is enabled. This
does not manufacture bench results or authorize an unverified or different Pod.
Only a fresh, usable source cue can be sent; an unavailable following cue leaves
that slot blank.

## Roundabout evidence

For Maps 11.129.0103, the retained `rmn` table relates artwork to type, side,
subtype and mirror. The `rqc`/`oag` code identifies `rpw.h` as the exit number for
complete roundabout type 11. The unmirrored roundabout artwork travels
counterclockwise; `rmn.f` mirrors it for driving-side value 1. Registration
requires a consistent known driving side, mirror/artwork combination and exit
number 1–9. Entry-only/exit-only roundabout states without that full information,
unknown artwork, directionless merge and ferry have no fabricated Pod mapping.

## Updates and stored corrections

R7/R8 included Android's APK update timestamp in the symbol profile, which made
an update to the Pod payload discard saved corrections. The new profile uses
Maps package, version code/name and Android build identity. A same-Maps payload
update preserves enabled corrections and explicit disables. Legacy profiles
migrate only when the reviewed Maps package/version and Android build match;
different Maps or Android profiles do not inherit those corrections.

All of this stays within the [integrated update workflow](maps-updates.md).
New Maps versions still require a reviewed adapter and symbol semantics.

## Validation

The core suite passed 86 tests; app and embedded debug/release each passed 229
tests (1,002 executed unit cases). All four lint tasks and APK assemblies passed,
as did payload parity. The new regressions cover every default through source
recognition, atomic current/following pairing, selected-Pod eligibility, mirror
state, both independent selector bytes and the codec. They also cover profile
migration, retained overrides/disables, reset, native aliases and roundabout
rejection cases. These checks establish software behavior, not physical rendering.

The debug emulator passed 316 synthetic guidance/component assertions with zero
hardware commands. It verified the 32-symbol settings catalog and separately
reachable empty corrections section. Reports are retained under
`.tooling/maps-rootless/validation/r9-*`.

The minified release passed 146 UI/component assertions, including the default
count/glyph labels and visibly reaching the saved-corrections section. Its first
scroll-check run was rejected; the retained v4 harness refreshes stale
accessibility nodes and waits for scroll completion. Production code was unchanged
between these runs. A settled screenshot is retained as
`.tooling/maps-rootless/validation/r9-default-symbols-release-verified.png`.

The signed phone candidate is
`.tooling/maps-rootless/output/maps-integrated-release-identity-r9-arm64.apk`
(109,462,039 bytes), SHA-256
`3b7d5abe00678e82904c4a57b7e8e42904b67128b9d2d5b9994b70287dfecc96`.
Its signature verifies and matches r7. Independent structural audits passed for
debug, release and ARM packages. Install over the existing patched Maps app, open
**Pod → Maps guidance settings**, and check **Built-in Maps symbols (32)** before
starting a route. Individual default-symbol capture is no longer needed.

R9 retains the [r8 guidance recovery fixes](maps-guidance-recovery.md). It was not
installed on the physical phone during this work, and Pod rendering/live Maps
guidance still require the parked follow-up.
