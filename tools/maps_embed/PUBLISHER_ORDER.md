# Pinned publisher ordering proof

This proof applies only to Maps 11.129.0103 / version code 1067529190 and the
retained original APK SHA-256
`94b7ee50c7902f3a5dbf13fcfb01a3871631d93e560254f32db87223a42e8c90`.
It is a static ordering argument, not live navigation acceptance.

## Why an entry-prefix capture was insufficient

The original APK DEX call graph contains both paths:

- `NavigationService.onStartCommand` (abort-current-session) and `onTaskRemoved`
  call `bcxq.c(true)` directly from Android service lifecycle callbacks.
  `bcxt.c` queues a stop task, then calls `bcpt.b` synchronously on its caller.
- `bcpw.call` asserts the NavInternal thread with `aola.q.b()`, then calls
  `bdad.j`, which publishes through `bcpt.b`.

Both reach `bcpt.e`. Its original body constructs `bcen`, loads its executor and
calls `Executor.execute`. A capture at method entry can run before another
caller captures, yet enqueue after that caller. The independent `bcxt` and
`bdad` monitors do not serialize the two paths together.

Retained local evidence is under
`.tooling/maps-rootless/validation/publisher-order/`:
`PublisherCallsites.java` is the read-only dexlib2 enumerator;
`callsites-with-stop.txt` lists actual original-APK references, and
`callsites-and-publisher-body.txt` also prints the exact seven-instruction body.
`executor-dex-proof.txt` preserves method metadata and exact instruction-level
canonical forms for the executor selection/construction/submission classes,
including `aokv.d`, so its imperfect Java control-flow reconstruction is not the
sole evidence. SHA-256:
`be187349684a5bfa10fab4437323c2d93c40ed6c716ece051355bb366d010905`.
Decompiled evidence under `.tooling/maps-hook-research/static/jadx/sources/`:
`NavigationService.java` (full package path) lines 85–92 and 131–139;
`bcxt.java` lines 41–50; `bcpw.java` lines 24–45; `bdad.java` lines 15–24.

## Why holding the source lock through submission is bounded

The pinned dependency graph is:

`jqj.aG -> jqi case96 -> bcpt(jqj.aF) -> jqi case97 -> aokv.b(aola.q)`.

- `jqj.java:2418–2419` supplies the providers; `jqi.java:450–453` selects
  NavInternal. `jqj.java:2308` and `jqi.java:94–95` construct the `aokv` owner.
- `aola.java:28,58–60,175–187` gives NavInternal exactly one worker, flags zero,
  and no parent executor. `aola.f()` at 127–145 retains that null parent.
- `aokv.d()` constructs `aoks` for this configuration. `aoks.java:16–22` creates
  a `ThreadPoolExecutor` with equal core/maximum count and an unbounded
  `LinkedBlockingQueue`; the one worker does not time out.
- `aojv.execute` at 76–80 checks shutdown and delegates submission to `k`;
  `aoks.k` at 36–38 calls `ThreadPoolExecutor.execute` and updates queue metrics.
  `aokr` only overrides `beforeExecute` and `terminated`. There is no inline-run,
  caller-runs rejection handler, blocking `put`, future wait, or latch wait in
  the submission path. Tasks execute on the same single FIFO worker.

The bridge preserves this exact executor and runnable. It records observation
time, submits the original runnable once, and only after successful submission
copies/publishes the state, all under the shared source lock. Another caller and
the delivery worker cannot interleave that interval. Thus accepted submission
order and publication order match, while the original pre-submission timestamp
remains the freshness clock. No wrapper task or new executor is introduced.

## Exact DEX edit and rejection behavior

The injector verifies the complete original seven-instruction/register shape.
After the original `bcen` constructor, it saves state register v4 in v1 (whose
integer constructor argument is now dead). It retains the original executor
load and replaces only its execute invocation with
`dispatch(executor=v4, originalRunnable=v0, state=v1)`. The separate existing
application initializer edit is unchanged. No early capture prefix remains.

A rejected enqueue never reaches capture. The rejection callback invalidates
the pending idle-read epoch, clears duplicate-comparison eligibility and appends
a mode0 `enqueue-rejected` withdrawal while still holding the lock. Earlier
queued events, including OFF, remain ordered before that withdrawal. If the
existing bounded queue actually overflows, its existing delivery-overflow path
retires authorization. The original exception/error is rethrown unchanged;
even a withdrawal-handler failure cannot replace it.

The framework-free production `NativePublisherDispatch` is exercised by a
deterministic two-caller test which pauses the first executor submission, proves
the second caller blocks, and compares exact runnable/state/order/timestamp
identity. Rejection tests check no capture, preserved prior terminal history,
withdrawal under lock, original exception identity and handler-failure behavior.
These 22 assertions run in CI alongside the 41 native-idle bootstrap assertions.
