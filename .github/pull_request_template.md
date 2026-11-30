## Summary

<!-- What changed and why. Link issues: Fixes #N / Fixes COLUMBA-XX -->

## Verification

<!-- Command run + result. Device/emulator checks must name serial and build variant. -->

## Recurring P1 classes in this repo (self-check)

- [ ] **Cancellation/lifecycle** — work that must finish after the page closes (stop/send/answer/save) is not in `viewModelScope`; `CancellationException` is rethrown by every catch around suspending code.
- [ ] **Stale async** — an in-flight result cannot overwrite a newer user action (epoch/request-id guard, or the previous job is cancelled first).
- [ ] **UI reachability** — sheets/lists scroll; primary actions stay visible at `fontScale 2.0` and in a short landscape window.
- [ ] **PII** — no message content, file paths, peer names, hashes, or tokens in `Log.*`, errors, or crash reports.
- [ ] **User paths don't crash** — every `launch` on a user action catches service/backend failures and maps them to UI state.
- [ ] **Service death** — after rebind the state is re-read; "unknown" is distinct from zero/empty.
- [ ] **Tests** — behavior under test runs against the pinned RNS/LXMF where it matters; fakes replace only clock/UI. Retry/timeout and state-reset paths covered.

## Duplication

- [ ] New code extracts the second copy instead of pasting it. `cpdCheck` runs in CI with a frozen budget (`scripts/ci/check_cpd_budget.py`).
