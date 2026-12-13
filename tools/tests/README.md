# Production Pod transport host checks

Build current debug bytecode before running:

```powershell
.\gradlew.bat :app:compileDebugKotlin
python tools/tests/run_pod_transport_host.py
```

The runner uses `JAVA_HOME`, `ANDROID_HOME` and `GRADLE_USER_HOME`, with this
checkout's `.tooling` installations as defaults. Generated classes and fixed
dummy Pod records stay under `.tooling/transport-host-tests`.

It executes the production `PodBenchTransport`, write scope, mirror state,
codec, connection policy and wake lease. Android scheduling, Bluetooth GATT,
power management, preferences and diagnostic storage are deterministic host
fakes. It does not connect to a phone or Pod, test Android's BLE stack, or prove
physical rendering. The service's coroutine collection and native Maps capture
require separate integration checks.

Scenarios cover continuous equal frames, rapid replacements with slow callbacks,
atomic main/following replacement, following withdrawal, source revocation at
dispatch, callback timeout, reconnect with current guidance, late old-link
callbacks, deferred clock writes, and an in-flight bench-to-navigation handoff.
Power assertions cover real-link setup, active display refresh, immediate
withdrawal/stop/disconnect release, scan/retry idle behavior, and the independent
15-second timeout if the owner stops running.

Manual native clock comparison checks cover the standard `0x50` payload with
only byte 6 and its checksum varied, explicit Day/Night requests, callback-only
completion, the 200 ms write gap, a clean physical link before any display,
bench visibility and competing operations. Pause, handoff, Stop, disconnect,
old callbacks and timeout recovery cannot replay an experimental request.
Ordinary setup clock writes keep byte 6 at zero; no custom clock display is sent.

Automatic appearance checks change the fake preference inside the final write
guard, between command construction and dispatch. Navigation and Compass retry
the new appearance on the same link, and still honor simultaneous source or
Compass withdrawal. Watchdog refreshes also update appearance without a new cue.

Normal main/following samples and every library template are checked in automatic
Night mode, including re-theming their refreshes while preserving selected slots
and explicit rider review. Named fixed reference frames stay fixed. Mounted
Compass checks cover the first fresh confirmed bearing reaching GATT from native
clock idle, navigation takeover, withdrawal and post-reconnect freshness.
Independent rigid-mount vectors also cover a phone pitched 40 degrees, motorcycle
banks through 60 degrees, road pitch and all four saved edge bases. The real
transport must send the corrected heading and retain its existing bounded wake
lease through those fresh samples, while explicit withdrawal still releases it.

The automatic symbol sweep checks run all 54 production cases against the fake
GATT stack, including exact main/following/Compass selectors, checksums, frozen
appearance and first-callback dwell. They exercise slow refresh failures, stale
callbacks/marks after restart, pause, connection handoff, disconnect/reconnect,
missing/wrong-target callbacks and an earlier manual write failing before the
sweep sends its first case. None of these tests records hardware approval or
establishes that a physical glyph rendered. The report store's asynchronous I/O
is replaced by a deterministic fake; checkpoint/restore behavior has JVM tests.

The pre-fix audit reproduced a six-second CPU suspension causing 6,020 ms of
display silence while the link was still `READY` and its cue was fresh. That
demonstrates the handler-clock gap; it does not establish the cause of the
December 6 physical ride failure. The fixed check models the partial wake lease
preventing that suspension while eligible display refresh is required.

After the same debug compilation, `python tools/tests/run_mounted_compass_host.py`
executes production `MountedCompassSource` and magnetic fusion against deterministic
sensor registrations, callbacks and elapsed-time scheduling. It covers a backend
that never emits its first sample, a silent member of a raw sensor pair, bounded
fallback through magnetic sources, preservation of the landscape basis, unsupported
heading-accuracy format, low-quality rejection/recovery, original observation age,
late callbacks and Stop. Generated artifacts stay under
`.tooling/mounted-compass-host-tests`. No hardware record, GPS or Bluetooth is used.
This validates source lifecycle and gates, not the phone's sensor quality or a
physical Compass rendering; the retained ride log does not prove a silent backend
caused its missing Compass.
