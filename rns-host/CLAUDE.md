# `:rns-host` — Reticulum host service + UI-side AIDL proxy

Owns the `:reticulum` foreground service (live RNS stack) and the UI-side glue
that talks to it over AIDL (`:rns-ipc`).

## Process topology — RNS runs in `:reticulum` only

| Process | Hilt-provided `RnsBackend` | Owns |
|---|---|---|
| UI (`network.columba.app[.debug]`) | `BoundRnsBackend` (AIDL proxy) | UI, ViewModels, Room writes, DataStore |
| `:reticulum` FGS | flavor-local backend (`ChaquopyRnsBackend` / `NativeRnsBackend`) | Python/kt runtime, `RNS.Reticulum()`, `LXMRouter`, BLE bridge, interface sockets, LXST audio |

Hilt's `SingletonComponent` is **per-process**: each process runs every
`@Provides` once. The canonical `RnsBackend` binding comes from
`di/ProcessAwareBackendModule.kt`, branching on `ProcessDetector.detect(context)`
— `:reticulum` gets the `@LocalBackend` flavor impl (ctor pre-warm is
intentional); UI/TEST gets `BoundRnsBackend`. The `@LocalBackend` provider must
never resolve on the UI side: no Python load, no socket bind in the UI pid.
That isolation is the point of the topology — swiping the app away keeps the
mesh node alive.

Both local backends assert in `init {}` (DEBUG only) that the process name
contains `:reticulum`, so a Hilt mis-wire trips instantly instead of silently
double-binding multicast in the UI pid. Release builds skip the check so a
defensive bug can never crash the FGS.

## `BoundRns*` republishing pattern (follow when adding wrappers)

Each wrapper holds the `StateFlow<RnsBackend?>` from
`ReticulumServiceConnection.bind(context, scope).stateIn(...)` and delegates
per shape:

- Suspend methods → `backendFlow.filterNotNull().first().<sub>.m(args)`
- `Flow<T>` accessors → `flatMapLatest` (rebinds resubscribe, no terminal
  completion reaching UI collectors)
- `StateFlow`/`SharedFlow` vals → same `flatMapLatest` fed into `stateIn`/
  `shareIn` with a sensible seed
- Non-suspend mutators → `scope.launch { awaitBound().m(args) }`
- Non-suspend getters → `backendFlow.value?.` + documented sentinel
  (`-100` / `"[]"`); the `ClientRns*` impl already caches these, so don't add a
  second cache here.

`SharingStarted.Eagerly` is deliberate throughout: lazy sharing would make the
first observer pay bind latency.

## `:reticulum` self-init from persisted snapshot

`START_STICKY` restarts the FGS in a new pid after OOM/kill; the UI's
`BoundRnsBackend` detects binder death and rebinds, and `flatMapLatest`
resubscribes observers. To bring the stack back **without a live UI process**,
`persistence/ReticulumConfigSnapshot.kt` + `BackendInitializer.kt`:

1. Every successful UI `rnsCore.initialize(config)` writes a sanitized
   snapshot to `filesDir/rns_config_snapshot.bin` — identity key stripped,
   hash only; the plaintext key never hits disk.
2. `ReticulumService.onCreate` runs `initializeFromSnapshot`: read snapshot →
   look up active identity in Room → decrypt delivery key via Keystore-backed
   `IdentityKeyProvider` → compose `ReticulumConfig` → `core.initialize(...)`.
3. Idempotent under UI races: the local backend early-returns when
   `running.get()`; both paths converge to READY.

Wire format: Android `Parcel` bytes with a leading version int (format change
discards stale snapshots instead of crashing). Use `writeParcelable` /
`readParcelable` so the classloader prefix round-trips. No snapshot (first
launch) → wait for UI-driven initialize, which then writes the first one.
