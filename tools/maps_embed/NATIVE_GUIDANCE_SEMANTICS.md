# Native guidance semantics audit

This audit is pinned to Maps 11.129.0103 (1067529190), using the retained original
decompilation in `.tooling/maps-hook-research/static/jadx/sources`. It explains
why raw transport flags cannot independently define whether Maps has a usable
turn banner. It does not establish physical Pod behavior.

## Active banner predicate

`bdei.h()` returns `(!d().l || d().c == null) && e`. Its raw `e` rerouting flag
therefore suppresses the turn banner only when the current selected route is
off-route or lacks a current step. It may remain true while an on-route step
is still visible. `bdmr.b(bdei)` combines `f` (new route requested), `h()` and
its private location-wait predicate `c()`.

The location predicate is `(!gpsReady && selectedRoute.j) ||
(!destinationReached && current == null && !rerouting)`. An isolated false
`onRoute` flag is not a suppression condition when no reroute is pending.

Consumers of this same predicate include `bdli.c` (active header), `bdlp.o`
(navigation message), and `bdfm.a` (notification summary). The bridge now
invokes the actual `bdmr.b` method rather than reproducing an approximate
rerouting rule. It publishes optional `nativeGuidanceVisible` alongside the
original `rerouting`, `newRouteRequested`, `onRoute`, GPS and distance fields.
The consumer uses the new predicate when present and preserves the old strict
gate for older publications. Explicit new-route requests, location wait,
completion, destination reached, extraction failures, missing/unsupported
current steps, source age, authorization and numeric distance constraints still
withdraw guidance. Negative native distance is never replaced with zero.

## Nullable driving-side metadata

`rpw` assigns `I = rpv.v` without a nonnull constraint. `rpn` creates a
destination step without setting `v`; `oag` and `bddx` explicitly handle a null
`I`. The old serializer emitted the string `"null"`, which is not one of the
parser's permitted serialized driving-side enum values. That rejected otherwise
usable ordinary steps or destinations. The bridge now emits JSON null.
Ordinary maneuvers and destinations can be recognized without driving side;
numbered roundabouts still require verified side/rotation/exit evidence.

## Departure cue from the 12 December parked session

The r10 log has a fresh `ic_depart`, type `1`, side `3`, subtype `0`, unmirrored
cue with a valid distance after guidance was armed. The local registry omitted
that cue and reported `PHONE_APPROVAL_REQUIRED`, so it never reached a display
write. The original pinned APK's `raw/ic_depart` (`0x7f130205`, `res/at_.svg`)
and `drawable/maneuver_depart` (`res/FLR.xml`) contain an upward arrow with a
dashed lower stem. Its arrowhead matches `raw/ic_straight` (`res/FUq.svg`).
`rmn` selects that artwork for native departure type `1`.

This exact observed shape now uses the Pod's existing straight/forward glyph
(`09`). This represents Maps' displayed departure arrow; it does not infer a
cardinal heading or replace the current cue with its following turn. Other
departure side/subtype/mirror combinations remain unregistered. Explicit saved
corrections and disable preferences still take precedence. Native negative
distance remains unavailable, including for departure; no zero or previous
distance is fabricated. Parser-to-write regression coverage includes valid
departure recovery after negative distance and rerouting, following-pair
encoding, and revocation of a prepared write when the source changes.

## Publication ordering and recovery

`bdei.d()` selects the current selected route via `bdem.c()`; `bdei.c()` instead
returns the proposed better route. The bridge's use of `d()` is correct.
`bctc.c` is the native current step and `bctc.f` is the native distance from
`nativeBuildTripGuidanceState`. The native producer builds the new immutable
`bcpd`/`bdei`/`bctc` graph before dispatch. `bcen` case 7 updates the cached
manager and emits observers, rather than mutating that graph. Route step links
are established during route construction. This audit found no evidence that
moving capture after the manager callback would repair the reported stream.

An extraction failure and delivery overflow now clear duplicate-comparison
state, so a subsequent identical usable cue is eligible immediately instead
of being coalesced against the cue before the withdrawal. Original observation
timestamps remain unchanged; there is no republishing timer.

## Validation boundary

`NativeGuidedFixtures` creates detached instances through the actual native
`rpv/rpw`, `bctb/bctc`, `bdel/bdem`, `bdeh/bdei` and `bcpd` constructors around
a real cached selected route. It calls the production `NativeTurnBridge.Profile.read`,
actual `rmn.g` artwork mapping and actual `bdmr.b/c` predicates, then passes the
extracted result through the production parser and a detached consumer.
It tests nullable metadata in both slots, background refresh, off-route flags,
true reroutes, new requests, missing current, GPS gating, negative distance,
completion and destination state. It never calls `PodHost.publish`, changes
the live graph, creates hardware approval, or invokes a Bluetooth transport.
The fresh extraction Profile owns separate route-generation state.

These are constructed native-object fixtures, not proof that every state occurs
on a particular real route. `native-stream-audit` independently observes real
native publications after a public route intent. Physical stream/clock behavior,
real turn progression, phone background restrictions and Pod rendering require
their own observed results. A Java compilation or synthetic consumer test alone
is not evidence that the native guided fixtures or real stream passed.
