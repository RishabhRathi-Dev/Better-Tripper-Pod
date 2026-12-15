# Same-APK Maps and Pod assembly

This is experimental tooling for local research. The project is source only:
no standalone or integrated APKs are distributed, and there is no Play Store
publication. Supply only third-party inputs you are entitled to use; this guide
does not grant permission to modify or redistribute Google Maps. Read the
[ownership and third-party rights notice](../../docs/legal-and-attribution.md).

This assembler packages the existing Kotlin Pod application inside the pinned
official-Play-services Maps clone. It performs no emulator, phone or Pod actions.
The user-facing Pod entry is a button in Maps; the payload is never installed as
a separate application. Build success is not runtime or physical-Pod acceptance.

For Maps updates, use the [compatibility preflight and update workflow](../../docs/maps-updates.md).
The Pod payload is reusable, but each changed Maps version needs a reviewed
native adapter. The assembler checks the complete reviewed DEX/resource
fingerprint before building; it cannot accept an arbitrary newer APK by changing
the expected hash. The current supported Maps version remains 11.129.0103.

## Boundaries

- Maps retains its original DEX classes, native library, resource table, assets,
  Google Play services routes and original AndroidX component factory behavior.
  Only the reviewed `jkl.onCreate` and `bcpt.e(bcpd)` call sites are injected.
  Publisher submission and observation are atomic under the source lock; the
  original executor/runnable and observation age are preserved. See the
  [pinned ordering proof](PUBLISHER_ORDER.md) for the multi-thread caller trace,
  nonblocking FIFO executor evidence, exact register edit and rejection behavior.
- The `:embedded` module builds from the same Kotlin/resources/assets as `:app`
  with resource package `0x80`. Its frozen donor APK is the byte-exact private asset
  `assets/better-tripper-pod/payload.apk`; its DEX is never appended to Maps' DEX.
- A public `AppComponentFactory` routes an explicit generated whitelist of Pod
  activities/services to a `DelegateLastClassLoader`, preserving the payload's
  AndroidX, Kotlin, Compose, coroutine service resources and native JNI class
  identities. Maps' components delegate to its original factory and loader.
  Android boot classes remain shared. These are documented Android APIs, not
  hidden framework reflection or runtime instrumentation.
  [AppComponentFactory](https://developer.android.com/reference/android/app/AppComponentFactory),
  [DelegateLastClassLoader](https://developer.android.com/reference/dalvik/system/DelegateLastClassLoader)
- The payload is extracted from this installed APK into private code cache,
  with its generated SHA-256 and size checked before loading. New code files are
  marked read-only before writing, as required by Android 14's code-loading rules.
  No network or external-storage payload is accepted.
  [Android 14 code-loading requirements](https://developer.android.com/about/versions/14/behavior-changes-14#safer-dynamic-code-loading)
- A `ResourcesLoader` adds package `0x80` to Application and Pod component
  resources. The build forbids asset paths overlapping Maps. Pod context wrappers
  supply the isolated loader, resources/assets and a cloned inflater, including
  configuration contexts. Actual Application identity stays intact for Android
  services and shared ownership.
  [ResourcesLoader](https://developer.android.com/reference/android/content/res/loader/ResourcesLoader),
  [ResourcesProvider](https://developer.android.com/reference/android/content/res/loader/ResourcesProvider)
- The payload's uncompressed native libraries remain within its APK. The loader
  selects a supported ABI and supplies the APK native-library search path. The
  lab Maps input is x86-64. For a phone, `prepare_arm_host.py` takes the pinned
  original ARM and x86-64 APKs and the verified x86-64 compatibility baseline.
  It verifies both original signers and all three hashes, confirms equality of
  non-native stock contents outside signatures, and verifies the reviewed
  changes and original ARM libraries in the signed output. Pass its APK and
  reported SHA-256 to `build.py` with the prepared release donor.

The host loads the Pod payload on first Pod entry or a declared Pod component
start. Before that, the compiled publisher retains one bounded latest JSON
snapshot with its original observation and receipt timestamps. Loading replays
that same observation; it never refreshes its age. Source callbacks alone cannot
connect hardware or arm output.

Maps may initialize its navigation manager in OFF without publishing a change.
After Pod loads, ordinary component entry/resume can request one authoritative
OFF-only observation from that **existing** manager. The pinned cached field path
is `jsr.d -> byii.a -> jqj.aG -> byja.c -> bcpt`; it never calls a provider getter,
constructs a manager, starts navigation, or changes notice/consent state. A missing
component or uninitialized provider leaves the source unknown. The one-shot task
uses the manager's existing executor, then rechecks all owner identities, both
mode fields, and absent guided/free payloads. Every attempted native callback
invalidates a queued read; active captures, capture failures and final delivery
overflow block OFF seeding. A failed delivery cannot retry from cache until a
fresh real OFF restores eligibility. One successful seed is allowed per process,
with no timer, polling or guidance-copy path. Accepted fresh OFF remains valid
until a later source transition/loss, so sustained Compass needs no heartbeat.

## Manifest policy

The integrated manifest exposes ten Pod activities and three services. The
standalone notification listener is replaced by the internal source, and the
payload's AndroidX startup provider is not merged. The original Maps launcher
stays the only launcher; Pod MainActivity keeps bounded text-share review.
The presence service keeps `BIND_COMPANION_DEVICE_SERVICE`; hardware/replay
services remain private with their foreground-service declarations.

Existing Maps permission declarations are retained across both `uses-permission`
and `uses-permission-sdk-23`. Only missing Pod permissions are added. In
particular, the assembler does not add `neverForLocation` to Maps' existing BLE
scan permission. Backup is disabled for the integrated package, and minimum SDK
is 31. Debuggability follows the payload variant; the component whitelist does
not depend on it.

OS-facing Pod labels are literals and themes use a platform resource. No package
`0x80` reference is permitted in an emitted component or nested property because
system processes cannot see this app's runtime resource loader. Shared Pod
activities apply the payload theme after their context wrapper attaches.
Notification icons must likewise use a platform/host resource or a bitmap icon.

## Build

Build `:embedded:assembleDebug` or `:embedded:assembleRelease` first, then run:

```powershell
.tooling/maps-hook-research/venv/Scripts/python.exe tools/maps_embed/build.py `
  --baseline .tooling/maps-rootless/packaging/output/official-maps-lab-baseline.apk `
  --baseline-sha256 8f910e9a172a3ba4af28b968691d93663c96fb16d492122ccebc004931921679 `
  --payload embedded/build/outputs/apk/debug/embedded-debug.apk `
  --output .tooling/maps-rootless/output/maps-integrated-debug.apk
```

Release builds contain generated ART profile assets at paths already owned by
Maps. Prepare the unsigned release donor before assembly:

```powershell
.tooling/maps-hook-research/venv/Scripts/python.exe tools/maps_embed/prepare_payload.py `
  --payload embedded/build/outputs/apk/release/embedded-release-unsigned.apk
```

The command archives the original and produces a distinct `payload.apk` under
`.tooling/maps-rootless/prepared-payloads/`. It removes only
`assets/dexopt/baseline.prof` and `assets/dexopt/baseline.profm`, realigns the APK,
and verifies every remaining entry's bytes and compression against the original.
DEX, manifest, resources and native libraries stay identical. Its adjacent
`preparation.json` records both full APK hashes and per-entry preservation proof;
the host provenance records that report and its hash. Pass this prepared donor
to `build.py` with the non-debuggable `official-maps-baseline.apk` and SHA
`3bc9b52c1cc301b8e6ca4ccbc2f89f17a9c8ef5b84e1e6a1a00bdc03d3958826`.
Debug donors require no preparation. The omitted payload ART profiles avoid
shadowing Maps' profile assets; ART can still compile payload code normally.

Each assembly freezes its payload before parsing or compiling, preserving the
exact donor under a unique `.tooling/maps-rootless/integration-build/` directory.
The output's sibling `.provenance.json` records that path, hashes, source hashes,
manifest inventory, changed DEX files, preserved entries and evidence limitations.
Previous builds are not removed. Lab signing material remains ignored and is
not production release signing material.

When a baseline has an adjacent `.provenance.json`, the assembler verifies its
APK hash and records the report hash and parent provenance. This preserves the
request-identity control chain when using the separate official-GMS compatibility
baseline. Existing baseline DEX files are retained; the helper uses the next
available DEX number (for example `classes10.dex` when `classes9.dex` already
contains the identity helper).

Structural checks require the exact Maps profile and baseline hash, public
reflection entrypoints in the payload, every declared Pod component, a disjoint
host helper namespace, unchanged host resources/native libraries/assets, exact
nested payload bytes, signature verification and 16 KiB APK alignment. The
independent `tools/maps_embedding_inventory.py` auditor should additionally
inspect the emitted APK against the frozen donor and both payload variants.

```powershell
.tooling/maps-hook-research/venv/Scripts/python.exe tools/maps_embed/test_packaging.py
```

These six local-APK regressions cover permission-shape preservation, component
protection/launcher rules, an unknown host factory, malformed/separate resource
tables and exact profile-only preparation with invalid-input rejection.
Public API linkage is compiled against SDK 36. Loader execution, resource
configuration changes, JNI loading, Android component lifecycle and all product
flows still require the subsequent guarded emulator acceptance run.

`python tools/maps_embed/test_native_idle.py` separately compiles the actual
framework-free bootstrap helper with deterministic Java fixtures and runs 41
assertions for no provider initialization, active/free/inconsistent state
rejection, callback/error ordering, identity replacement, executor rejection,
delivery-failure recovery and once-per-process publication. The synthetic
fixtures are not included in the application or runtime DEX.
The same discoverable unittest module runs 22 production-dispatch assertions
for two-caller enqueue ordering, unchanged observation age, exact runnable
identity and enqueue rejection/exception behavior. It uses a local JDK when
available, otherwise `JAVA_HOME` or `PATH`, and needs no proprietary APK or SDK.

## Install on a phone

Connect the phone with USB debugging enabled and run this from the repository
root with Python 3.11 or newer. Pass the signed APK produced by the assembler.

```powershell
python tools/maps_embed/install_on_phone.py .tooling/maps-rootless/output/maps-integrated-release-identity-r19-arm64.apk
```

The script transfers the APK without ADB compression, verifies its SHA-256
on the device, installs it in place to preserve app data, verifies the installed
APK, and removes the temporary copy. Use `--serial` with a serial from
`adb devices -l` to choose a device, `--adb` to specify the ADB executable, or
`--sha256` to pin an audited APK hash.

## Cross-loader API

The host API is `dev.bettertripperpod.host.PodHost.wrap(Context)` for payload
context attachment. Kotlin calls it through the original context's loader;
standalone builds have no host class and keep their normal context.

The payload keeps this exact public static façade:

```text
dev.bettertripperpod.integration.EmbeddedRuntime.install(android.app.Application)
dev.bettertripperpod.integration.EmbeddedRuntime.onSnapshot(java.lang.String, long)
dev.bettertripperpod.integration.EmbeddedRuntime.isInterested() -> boolean
```

Only Android framework values, JSON strings and primitives cross this boundary.
The payload owns parsing, freshness, source transitions, explicit attachment,
physical approval and the existing Pod transport. Host cache/delivery does not
authorize a maneuver. Following-turn and roundabout fields remain typed source
evidence; physical slot authorization is still independent.
