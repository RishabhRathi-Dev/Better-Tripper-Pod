# Better Tripper Pod

An independent Android hobby project exploring new ways to use the Royal Enfield
**Tripper Pod**: navigation cues, a compass, and practical display controls over
Bluetooth Low Energy.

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

Google Maps provides the route and voice guidance. The companion requires no
Maps API key. There are two development paths:

| Path | Purpose and limits |
| --- | --- |
| Standalone companion (`app/`) | Reads supported Maps notifications after explicit permission and trip attachment. Notification formats and available guidance vary by Maps version. |
| Experimental integration (`embedded/`, `tools/maps_embed/`) | Builds the Pod controls for a version-specific, locally assembled Maps host. Requires separately supplied third-party inputs; they are not included or distributed here. See the [integration guide](tools/maps_embed/README.md). |

Live output requires selecting and verifying your Pod and explicitly enabling
guidance. Implemented maneuvers and passing tests do not establish compatibility
with every phone, Maps version, or Pod firmware. Rendering, reconnect behavior,
audio, offline navigation, and battery use need checks on the actual devices.
Set up and bench-test while parked; see the [phone and Pod checklist](docs/phone-pod-checklist.md).

## Build locally

Install **JDK 17** and Android SDK command-line tools. Set `JAVA_HOME` and
`ANDROID_HOME`, then install these SDK packages:

```sh
sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
```

Build and test the standalone debug companion from the repository root:

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

On Linux or macOS, use `bash ./gradlew` with the same tasks. The local APK is
written to `app/build/outputs/apk/debug/app-debug.apk`. The standalone build does
not require a proprietary Maps APK as a build input. Android Studio is optional.

See [CONTRIBUTING.md](CONTRIBUTING.md) for the full test sequence and development
guidelines. [Android CI](.github/workflows/android.yml) checks both build variants,
the embedded payload, Python tools, lint, and package parity without uploading
binaries. A successful build is software validation, not physical-device acceptance.

## Repository guide

| Location | Contents |
| --- | --- |
| [`app/`](app/) | Android companion, Compose screens, BLE transport, and device diagnostics |
| [`core/`](core/) | Kotlin protocol codec, guidance models, display policy, and session logic |
| [`embedded/`](embedded/) | Build configuration for the shared Pod payload |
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
