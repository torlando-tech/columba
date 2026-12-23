# 20 · Prevent overdue telemetry loops and schedule work by deadline

**Priority.** Start the offline reproduction immediately. Ship a confirmed busy-loop fix independently of location-provider changes. Start on current main including 952dcf3c3. Work entirely in Columba. Use fake clocks, locations, synthetic collectors and private peers. No real location, transmissions to personal contacts, new permissions, wake locks, exact alarms, retention changes or protocol changes.

## A. First test for a possible busy loop

Inspect TelemetryCollectorManager.restartPeriodicSend, restartPeriodicRequest, executePeriodicSendIteration, executePeriodicRequestIteration and delayUntil. Each worker waits for READY once before its loop. If it subsequently becomes offline when due, it can skip the operation without updating lastAttemptAt. The returned deadline is then in the past. delayUntil clamps the wait to zero. A zero delay may not suspend. The same issue could affect other paths that never advance a deadline. This is a source-based hypothesis, not a measured explanation of the original phone results.

1. Inject wall time, elapsed time and a controlled wait or test the single-step scheduling decision. Start online, allow one successful send, go offline before the next deadline, advance just past it and observe the next two decisions. Repeat for request only and both. Also test starting offline. A READY-at-start test alone misses the failure.
2. Bound the reproducer with a counting fake that aborts after a small number of consecutive immediate iterations. Do not call advanceUntilIdle on a potentially non-suspending infinite loop. A coroutine timeout on that same thread may never run. If necessary use an isolated test process with an external timeout. Capture decision counts, not log floods.
3. Fix both paths with one explicit scheduling decision model. When disabled, stopped, invalid or without a collector, there is no periodic job. When overdue and offline, suspend on a readiness/configuration change that can actually unblock progress. Recheck conditions after wake, before sending, and after any concurrent manual operation. Do not fabricate a send or change the successful timestamp to avoid spinning. Avoid a lost wakeup if READY changes just before registration. Reject invalid intervals according to the existing settings contract.
4. Keep one owner per send/request direction. Preserve last successful and attempted timestamps, manual send/request semantics, local/self collector handling, migration of legacy addresses, host mode, allowlist synchronization on READY and retry after real exceptions. Do not cancel an in-flight send merely because its own timestamp update emitted. Propagate cancellation. A stale retry cannot resurrect a stopped job or contact an old collector. No catch-up burst.

**A passes** when no due/offline path can execute repeated immediate iterations, an hour offline has constant decision count after parking, and one overdue operation per enabled direction resumes promptly when READY without another packet. An offline transition during a send, permanent failure, rapidly changing readiness and stop/restart must not duplicate work.

## B. Eliminate intermediate timer wakes

Replace repeated 30 s capped sleep with the next actual deadline plus reactive rescheduling when prerequisites change. Preserve interval semantics and persisted epoch timestamps across process restart. Use an injected clock. Account for wall-clock jumps, elapsed time during suspend, longer and shorter interval edits, change of identity, last-success updates and network return. Do not assume a monotonic delay observes a wall-clock change. Use existing process/time signals or retain a justified safety bound if required for correctness. Verify current defaults, minimum intervals and overflow handling. The five-second delay after exceptions is not the normal periodic cadence. Keep error recovery independently bounded.

Test two hours at 30-minute intervals, starting with a known most recent success. Four due operations at the expected boundaries under stable conditions, with no intermediate 30-second scheduler ticks. Test a five-minute interval changed at minute four, a manual operation just before due, downtime spanning many intervals, cancellation during suspension, a failed operation that must not spin and two independent directions with different schedules. Count waits and operations separately. No extra network traffic or delivery delays.

## C. Audit location ownership separately

Inspect TelemetryLocationTracker.update, cache freshness and stop, LocationSharingManager.startSessionCheck, checkExpiredSessions, startMaintenanceLoop and cleanupExpiredLocations. Inventory registrations and actual consumers. The tracker already adapts its interval. Prove whether any redundant registrations exist. Keep incoming location listening and cleanup independent of outgoing location tracking. No blanket shutdown when a screen hides.

- No periodic-only location subscription when telemetry is disabled, request-only or missing a collector. Preserve explicit one-shot, active sharing and any other legitimate consumers. Test revoked permissions, foreground/background transition, stop during registration and overlapping owners. No sharing of a more precise fix than allowed.
- If useful, replace 30 s session polling with earliest finite expiry and re-arm on session edits. Preserve exact expiry boundary and avoid a zero wait at equality. Stop after the last owner, maintain indefinite sessions, and revalidate authorization before sending. Preserve explicit cease and expiry events. Never send a location after expiry.
- The five-minute maintenance loop also handles received locations while no sharing session exists. Only change it with proof that late inbound rows, cross-process writes, grace windows, restarts and expiry still work. Do not introduce a new expensive Room subscription. Otherwise leave cleanup unchanged and report costs.

## Enforcement and handoff

Use [12A](12a-architecture-checks.md) to inventory periodic jobs waiting on a computed delay that can reach zero or gating readiness only at startup. Avoid a blanket ban on delay(0) or all loops. Require recurring deadline workers to use a tested scheduler abstraction with explicit wait-for-change, positive delay, execute-and-advance or stop outcomes. Prove each branch can make progress with parameterized virtual-time tests. Use a module-boundary rule and runtime fixtures when static arithmetic cannot establish behavior. Migrate all equivalent unsafe loops as part of the gate. No baseline or suppression.

~~~bash
for b in Python Kotlin; do
  ./gradlew ":app:testNoSentry${b}BackendDebugUnitTest" --tests '*TelemetryCollectorManagerTest' --tests '*Location*Test'
done
./gradlew :data:testDebugUnitTest --tests '*ReceivedLocationRepositoryTest'
~~~

Add and run new scheduling, tracker and sharing suites explicitly. Return failing-before evidence, both-flavor results, observed work counts, device limitations and independent decisions for A, B and C. Do not hold A for C.

