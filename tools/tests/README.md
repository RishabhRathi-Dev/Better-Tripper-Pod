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

The pre-fix audit reproduced a six-second CPU suspension causing 6,020 ms of
display silence while the link was still `READY` and its cue was fresh. That
demonstrates the handler-clock gap; it does not establish the cause of the
December 6 physical ride failure. The fixed check models the partial wake lease
preventing that suspension while eligible display refresh is required.
