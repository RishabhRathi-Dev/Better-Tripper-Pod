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

The automatic symbol sweep checks run all 72 production cases against the fake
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
