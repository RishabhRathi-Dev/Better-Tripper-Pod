# Better Tripper Pod

**One Android app for Maps and the Royal Enfield Tripper Pod.** Open the map,
tap **Pod** to pair your device or adjust its display, and use Back to return
to the map. Navigation, compass and Bluetooth controls share one installation.

Built in Kotlin and Jetpack Compose, this is a personal software engineering
project focused on learning, interoperability, and making more use of hardware
you own. It targets the Tripper Pod (`RE_DISP`); the Tripper Dash is outside scope.

**Experimental · Android 12+ · Source only**

This project does not distribute APKs or other compiled application binaries and
will not be published on the Google Play Store. Build locally for your own
development and testing. CI builds packages only to validate the source.

> **Independent and unofficial.** I do not own the Tripper Pod protocol, its
> firmware, Google Maps, or any map data. Rights in those materials and their
> names and trademarks remain with their respective owners. This project is not
> affiliated with, endorsed by, or sponsored by Royal Enfield or Google. It is
> undertaken in the spirit of fair use, research, and interoperability, with the
> aim of exploring uses beyond the hardware's original intended workflow. That
> intent is not a legal determination or permission to use third-party material.
> See the [ownership and third-party rights notice](docs/legal-and-attribution.md).

## What it does

- Mirrors supported navigation maneuvers and distances to a selected Pod over BLE.
- Provides GPS Compass, with optional calibrated magnetic heading for a mounted phone.
- Adds clock synchronization, automatic day/night appearance, and connection recovery.
- Includes pairing and display checks, route simulation, and exportable diagnostics.
- Keeps protocol encoding and session logic in a testable Kotlin module, with
  Android transport and UI kept separate.

Google Maps provides the route and voice guidance. The Pod reads navigation
updates directly inside Maps. It needs no Maps API key, notification listener,
or separate companion. The current adapter supports Maps **11.129.0103**.

When Maps is idle, tap **Pod → Attach the next Maps trip** to preview the
next route you start on the map or from Pod controls. You can return to
the map and cancel from **Pod** before starting. If you're already navigating,
use **Attach current Maps trip** to preview it. With a verified Pod connected,
the button offers **Send current Maps trip to Pod** instead.

Live output requires selecting and verifying your Pod and explicitly enabling
guidance. Implemented maneuvers and passing tests do not establish compatibility
with every phone, Maps version, or Pod firmware. Rendering, reconnect behavior,
audio, offline navigation, and battery use need checks on the actual devices.
Set up and bench-test while parked; see the [phone and Pod checklist](docs/phone-pod-checklist.md).

## Build locally

The integrated build uses the [local Windows setup](tools/maps_embed/README.md#build),
including a reviewed Maps input and a local signing key. These files are
excluded from Git. From the configured repository root, build the phone app with

```powershell
.\gradlew.bat :app:assembleRelease
```

Install **only** `app/build/outputs/apk/release/app-release.apk` on an ARM phone.
The [installer](tools/maps_embed/README.md#install-on-a-phone) verifies the
transferred APK. The package is `app.bettertripper.android.apps.maps`. It updates
a matching signed integrated install in place and leaves stock Google Maps and
any old companion installation untouched. For the x86-64 lab emulator use
`:app:assembleDebug` instead.

The [source checks](CONTRIBUTING.md#checks) run without Maps inputs.
[Android CI](.github/workflows/android.yml) tests both variants, lint, tooling
and feature parity without uploading binaries.

## Repository guide

| Location | Contents |
| --- | --- |
| [`app/`](app/) | Integrated Maps build, Compose screens, BLE transport, and device diagnostics |
| [`core/`](core/) | Kotlin protocol codec, guidance models, display policy, and session logic |
| [`tools/`](tools/) | Local development, integration, and verification utilities |
| [`docs/`](docs/README.md) | Setup guides, architecture, protocol references, and dated validation records |

Start with the [documentation index](docs/README.md),
[engineering reference](docs/engineering-reference.md), or
[feature roadmap](docs/feature-roadmap.md). The original detailed README and
development history are preserved in the engineering reference.

## Contributing and credits

Small fixes, useful device observations, and clearer documentation are welcome.
Read the [contribution guide](CONTRIBUTING.md) before opening a pull request, and
remove private device and location data from reports. This is maintained as a
hobby project, without a promised release or support schedule.

Thanks to [WazeTripper](https://github.com/jnsdias/wazetripper) and
[WazeTripper India](https://github.com/Fahrudeen/wazetripper-india) for the protocol
research and reference implementations that informed this work. The
[upstream comparison](docs/upstream-comparison.md) records the reviewed revisions
and implementation decisions.

See [NOTICE.md](NOTICE.md) for attribution and ownership. No project-wide source
license has been selected; upstream licenses apply to their respective material
and do not automatically license this repository or any third-party software.
