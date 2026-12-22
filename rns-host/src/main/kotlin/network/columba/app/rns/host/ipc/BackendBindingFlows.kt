package network.columba.app.rns.host.ipc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import network.columba.app.rns.api.RnsBackend

/**
 * Rebinding helpers for UI-process backend proxies.
 *
 * The binding [StateFlow] emits `null` while the `:reticulum` service is
 * disconnected (binder death or `onServiceDisconnected`). Mapping `null` to a
 * concrete reset/default flow inside `flatMapLatest` is load-bearing: filtering
 * `null` out first would keep the previous provider subscription alive and let
 * pre-disconnect state leak across backend generations. [NullableBackendFlow]
 * enforces this shape in CI.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> StateFlow<RnsBackend?>.backendStateFlow(
    defaultValue: T,
    select: (RnsBackend) -> StateFlow<T>,
): Flow<T> = flatMapLatest { backend ->
    backend?.let(select) ?: flowOf(defaultValue)
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> StateFlow<RnsBackend?>.backendEventFlow(
    select: (RnsBackend) -> Flow<T>,
): Flow<T> = flatMapLatest { backend ->
    backend?.let(select) ?: emptyFlow<T>()
}

/**
 * Rebinds a replayable provider stream while scoping the proxy replay cache to
 * the active backend generation.
 *
 * Null bindings cancel the previous provider subscription immediately, clear
 * the proxy replay cache, and wait for the next backend. Switching to another
 * backend also clears the cache so A's payload cannot be replayed as B's
 * current state. The provider for a fresh backend still replays its own latest
 * payload (the [network.columba.app.rns.api.RnsTransportAdmin] contract).
 *
 * If the same provider instance is reattached after a null disconnect, its
 * first replay emission is dropped: that value was emitted while the provider
 * had no live binding and would otherwise reach consumers after rebind. New
 * live emissions after reattach are forwarded normally.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> StateFlow<RnsBackend?>.backendReplaySharedFlow(
    scope: CoroutineScope,
    replay: Int,
    stopTimeoutMillis: Long,
    select: (RnsBackend) -> SharedFlow<T>,
): SharedFlow<T> =
    BackendReplaySharedFlow(scope, this, replay, stopTimeoutMillis, select).flow

private data class BackendReplayBinding<T>(
    val backend: RnsBackend?,
    val provider: SharedFlow<T>?,
    val generation: Long,
    val dropReplay: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
private class BackendReplaySharedFlow<T>(
    private val scope: CoroutineScope,
    private val backendFlow: StateFlow<RnsBackend?>,
    replay: Int,
    private val stopTimeoutMillis: Long,
    private val select: (RnsBackend) -> SharedFlow<T>,
) {
    private val relay = MutableSharedFlow<T>(
        replay = replay,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val flow: SharedFlow<T> = relay.asSharedFlow()

    private val stateLock = Any()
    private var currentGeneration = 0L
    private val latestBinding = MutableStateFlow(BackendReplayBinding<T>(null, null, 0L, false))

    init {
        scope.launch { observeBindings() }
        scope.launch { manageProviderSubscription() }
    }

    private suspend fun observeBindings(): Unit {
        var initialized = false
        var lastBackend: RnsBackend? = null
        var lastProvider: SharedFlow<T>? = null
        var disconnectedProvider: SharedFlow<T>? = null
        var generation = 0L
        backendFlow.collect { backend ->
            val provider = backend?.let(select)
            synchronized(stateLock) {
                val changed = !initialized || backend !== lastBackend
                if (changed) {
                    val dropReplay =
                        if (backend == null) {
                            if (lastProvider != null) disconnectedProvider = lastProvider
                            false
                        } else {
                            val reattachedDisconnectedProvider =
                                disconnectedProvider != null && provider === disconnectedProvider
                            disconnectedProvider = null
                            reattachedDisconnectedProvider
                        }
                    relay.resetReplayCache()
                    generation += 1L
                    currentGeneration = generation
                    initialized = true
                    lastBackend = backend
                    lastProvider = provider
                    latestBinding.value =
                        BackendReplayBinding(backend, provider, generation, dropReplay)
                }
            }
        }
    }

    private suspend fun manageProviderSubscription(): Unit {
        var collectorJob: Job? = null
        var stopJob: Job? = null
        relay.subscriptionCount.collect { subscribers ->
            if (subscribers > 0) {
                val pendingStop = stopJob
                stopJob = null
                // Await the timer: it may already have cancelled collectorJob and
                // be about to clear it, so checking collectorJob before it settles
                // can skip restarting live updates for the returning subscriber.
                pendingStop?.cancelAndJoin()
                if (collectorJob == null) {
                    collectorJob = scope.launch { collectProviders() }
                }
            } else if (collectorJob != null && stopJob == null) {
                stopJob = scope.launch {
                    delay(stopTimeoutMillis)
                    collectorJob?.cancel()
                    collectorJob = null
                    synchronized(stateLock) { relay.resetReplayCache() }
                }
            }
        }
    }

    private suspend fun collectProviders(): Unit = coroutineScope {
        latestBinding.collectLatest { binding ->
            synchronized(stateLock) { relay.resetReplayCache() }
            val provider = binding.provider ?: return@collectLatest
            val source =
                if (binding.dropReplay && provider !is StateFlow<*>) {
                    provider.drop(1)
                } else {
                    provider
                }
            source.collect { value ->
                synchronized(stateLock) {
                    if (binding.generation == currentGeneration) {
                        relay.tryEmit(value)
                    }
                }
            }
        }
    }
}
