# Updating Maps with the integrated Pod payload

**Better Tripper Pod** opens Maps and exposes the Pod controls through its
**Pod** button. For a Pod code update, follow the [local build guide](../README.md)
and install the signed ARM release APK over `app.bettertripper.android.apps.maps`.
The [assembler](../tools/maps_embed/README.md) packages the private Pod code in
that APK. Stock Google Maps can remain installed and update independently.
Changing the Maps version also requires a reviewed native bridge.

A stock Play Store update cannot update this separately signed clone. Android
checks the signing certificate when updating an installed package. The clone must
keep its package name and signing key across updates to retain its app data and
Pod setup. Do not uninstall the working clone as an update step. The current local
assembler uses the retained lab key, including for the r7 phone build; this is
development signing material, not a newly introduced production key.
[Android app signing and updates](https://developer.android.com/studio/publish/app-signing#considerations)

Pod pairing and preferences live in the retained app data. Custom Maps symbol
corrections survive a Pod payload update to the same Maps/Android profile.
Changes to the Maps package/version or Android build require fresh corrections.
See [default registration and legacy-profile migration](maps-default-symbols.md).

## Check an incoming baseline before building

```powershell
.tooling/maps-hook-research/venv/Scripts/python.exe tools/maps_embed/compatibility.py `
  --baseline .tooling/maps-rootless/packaging/output/official-maps-identity-arm64-baseline.apk `
  --output .tooling/maps-rootless/output/maps-update-preflight.json
```

The command performs no installation or device access. Exit code `0` means the
baseline matches an existing assembly profile; `2` means it needs work. The report
includes the observed version, ABI, matching compatibility variant, APK hash and
specific code/resource differences. `build.py` now runs the same check before
compiling or signing. It still checks the caller's expected whole-APK hash, the
manifest merge contract and the exact injected publisher instruction shape.

The profile fingerprints cover every root DEX and the resource table, so a new
version, added DEX, changed field implementation or changed resource identity
cannot silently inherit the old profile merely by retaining the old version label.
Native libraries, signature authenticity and live behavior need their existing
separate provenance and device checks. Preflight is not proof of those properties.

Currently **only Maps 11.129.0103 / 1067529190 is supported**. Its original official
GMS control and later identity-corrected baselines are distinguished in the report.
Use the identity-corrected baseline for current builds. ARM and x86 variants share
the reviewed code/resource fingerprint; their native libraries stay in their
original APK. No newer Maps adapter has been validated by this change.

## Adding the next Maps version

1. Preserve the working patched APK and its signing key. Keep the new original APK
   and compatibility baseline separately, with source, signer and SHA-256 records.
   Prepare compatibility changes for that version; the existing ARM transfer tool
   deliberately accepts only the recorded, equivalent 11.129 inputs.
2. Review the new publisher, application initializer, current/following step
   fields, lifecycle flags and idle-manager path. Update the version-specific
   parts of `NativeTurnBridge`, `NativeIdleBootstrap`, `InjectBridge`, and the
   host/parser version checks. Do not search for similarly named obfuscated fields
   and assume their meaning. Retain the atomic-pair and callback ordering contract.
3. Add the reviewed profile under `tools/maps_embed/profiles/`, update the manifest
   version contract and changed-DEX expectations, then run the compatibility check.
   Pin each reviewed baseline filename and SHA-256 in `tools/maps_embed/assemble.py`.
   Adding fingerprints alone does not port the bridge. Pod UI, BLE, codec and
   settings stay in the private payload built by `:app` unless that version requires a
   demonstrated platform adjustment.
4. Run host/unit tests and the embedded emulator acceptance harness against that
   version: guidance advancement, rerouting, direct route replacement, source
   loss, cancellation, screen-off operation and both arrows. Check search,
   routing, voice and official Google Play services behavior independently.
5. Assemble a new patched APK with the same package and signing key, retain its
   provenance, and compare its certificate with the previous APK using
   `apksigner verify --print-certs`. Install it as an update after acceptance;
   Android must accept the version code and signer. Recheck the remembered Pod,
   permissions, clock and a parked guidance cue on the phone.

This keeps the Pod functionality modular and reusable across Maps releases. It
does not make undocumented Maps internals stable or remove the need to port and
test the small adapter for each changed release.
