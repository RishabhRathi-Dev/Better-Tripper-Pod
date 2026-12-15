# Contributing

Better Tripper Pod is an independent hobby project exploring new uses for the
Tripper Pod. Small fixes, clearer documentation, reproducible bug reports, and
carefully documented device observations are useful contributions. Start with
the [README](README.md) and [ownership and attribution notice](docs/legal-and-attribution.md).

This is a **source-only project**. Contributors build locally for their own
development and testing. Do not upload or distribute APKs or other compiled
packages, including standalone builds, embedded payloads, or patched Maps hosts.
The project does not publish binaries or publish to the Google Play Store.

## Development setup

- JDK 17, with `JAVA_HOME` pointing to the installation.
- Android SDK command-line tools, with `ANDROID_HOME` set. Install
  `platforms;android-36`, `build-tools;35.0.0`, and `platform-tools`.
- Python 3 for fixtures and tooling checks. Android Studio is optional.

Use the checked-in Gradle wrapper. Keep SDK paths in your environment or the
ignored `local.properties`; keep downloaded tools and local test inputs outside
tracked source. A phone or emulator is unnecessary for JVM unit tests. Device
checks require Android 12 or newer; Pod rendering checks require physical hardware.

## Checks

Run the checks relevant to your change. Documentation-only changes need a review
of links, commands, and claims; behavioral changes should include a focused
regression test where practical. The [Android workflow](.github/workflows/android.yml)
is the source of truth for the complete CI sequence.

Fixture and Python tooling checks, from the repository root:

```sh
python3 -B core/src/test/resources/protocol/generate_crc_fixtures.py --check
python3 -B -m unittest discover -s tools -p 'test_*.py'
python3 -B -m unittest discover -s tools/maps_embed -p 'test_*.py'
```

On Windows, use `python` if that is the name of your Python 3 executable.
To run the Gradle tests, lint, and builds used by CI on Linux or macOS:

```sh
bash ./gradlew --no-daemon --dependency-verification strict \
  :core:test :app:testDebugUnitTest :app:testReleaseUnitTest \
  :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease \
  :embedded:testDebugUnitTest :embedded:testReleaseUnitTest \
  :embedded:lintDebug :embedded:lintRelease :embedded:assembleDebug :embedded:assembleRelease
```

In PowerShell, invoke `.\gradlew.bat` with the same arguments on one line, or use
PowerShell backticks for continuation. CI additionally verifies wrapper inputs,
APK feature parity, and the embedded payload inventory. Consult the workflow for
those commands. CI builds are validation only; no APK artifacts are published.
The `:embedded` build compiles this project's payload; it does not supply Google
Maps or build a patched Maps host.

Lint keeps SDK, toolchain, and dependency update notices informational under the
shared [lint policy](lint.xml). Review those notices when planning upgrades;
all other warnings remain errors. Full lint reports are printed in CI logs.

For transport or compass changes, see the focused
[production host checks](tools/tests/README.md). For device validation, follow
the [phone and Pod checklist](docs/phone-pod-checklist.md). Keep unit-test,
emulator, and physical-device results separate: successful BLE writes do not
prove that a Pod displayed the expected symbol.

## Preparing a change

- Keep each pull request focused. Explain the problem, resulting behavior, and
  checks run, including any checks you could not run.
- Preserve the [security and hardware safety boundaries](docs/security-and-pod-safety.md),
  including explicit device selection and guidance arming, bounded BLE writes,
  and withdrawal of stale guidance.
- Update the relevant guide when behavior changes. For Maps adapters, follow
  the [version review workflow](docs/maps-updates.md) and record the exact Maps
  version and validation environment.
- Describe device observations with the app revision, Android/Maps versions,
  phone model, Pod model or firmware when known, reproduction steps, and actual
  versus expected behavior. Perform setup and bench checks while parked.

Before posting logs, screenshots, or recordings, remove PINs, Bluetooth
addresses, device serials, account details, home/work locations, destinations,
and route history. Prefer minimal synthetic fixtures over personal ride data.

## Third-party material

Submit code and documentation you have permission to contribute. Identify the
source, revision, applicable license, and required notices for any third-party
code or material; do not assume a public repository permits copying. Preserve
existing attribution. The [upstream comparison](docs/upstream-comparison.md)
records the protocol reference projects.

Do not submit binaries, Google Maps APKs, patched Maps hosts, extracted
proprietary code, map data, branding assets, firmware dumps, signing keys, or
private device data.
References to Maps and the Tripper Pod describe interoperability and do not
transfer rights in their software, protocol, or trademarks. A fair-use statement
does not replace applicable permissions or license obligations; see the
[ownership and attribution notice](docs/legal-and-attribution.md).
