package network.columba.app.security

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.AppLockSettings
import network.columba.app.repository.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides when the UI shows the lock screen (see [network.columba.app.ui.screens.LockScreen]).
 *
 * Lock engages when either:
 *  - App lock is enabled and the app has been backgrounded for at least the
 *    configured re-lock interval (`0` = immediately, `-1` = only on a fresh
 *    process), or
 *  - the active identity is password-protected and its password has not been
 *    supplied in this process. This completes the Reticulum startup gate: for
 *    such identities auto-init is deferred until the key can be decrypted, and
 *    the only way back is a successful password unlock (which resumes the
 *    deferred init).
 */
@Singleton
class AppLockController
    @Inject
    constructor(
        private val identityRepository: IdentityRepository,
        private val settingsRepository: SettingsRepository,
    ) : DefaultLifecycleObserver {
        companion object {
            private const val TAG = "AppLockController"

            /** [SettingsRepository.setAppLockRelockInterval] sentinel: never re-lock while the process is alive. */
            const val RELOCK_NEVER = -1

            /** [SettingsRepository.setAppLockRelockInterval] sentinel: lock as soon as the app is backgrounded. */
            const val RELOCK_IMMEDIATELY = 0
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private val _isLocked = MutableStateFlow(false)

        /** True while the UI must show the lock screen overlay. */
        val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

        private val _decided = MutableStateFlow(false)

        /**
         * False until the first [recomputeLock] finished. The UI must render
         * neither the app content nor the lock screen until then — an unlocked
         * default would flash private content before the decision is read.
         */
        val decided: StateFlow<Boolean> = _decided.asStateFlow()

        /**
         * Last settings snapshot seen by [recomputeLock], kept so [onStop] can
         * engage the lock synchronously — otherwise the previous unlocked state
         * stays visible across a background/foreground round trip until the
         * async recompute finishes reading DataStore.
         */
        @Volatile
        private var cachedSettings: AppLockSettings? = null

        /**
         * Whether the active identity required a password at the last
         * [recomputeLock]. Used by [onStop] for the same synchronous-engage
         * reason as [cachedSettings]; refreshed by the unlock flow when the
         * active identity changes.
         */
        @Volatile
        private var cachedActiveIdentityRequiresPassword: Boolean = false

        /** Active identity hash at the last [recomputeLock]; null when none is active. */
        @Volatile
        private var cachedActiveIdentityHash: String? = null

        /** When the app was last backgrounded; 0 before the first onStop (fresh process). */
        private var backgroundedAtMs: Long = 0

        /** True once the user passed a device-credential (or password) unlock this process. */
        private var credentialUnlockedThisProcess = false

        /**
         * Identity hash whose password was verified this process, if any. Keyed
         * to the identity so unlocking one protected identity cannot dismiss the
         * lock for a different one that becomes active later.
         */
        private var passwordUnlockedForHash: String? = null

        init {
            // Same pattern as IdentityKeyProvider: process-lifecycle callbacks so the
            // lock decision is independent of any single Activity.
            ProcessLifecycleOwner.get().lifecycle.addObserver(this)
            // Keep the settings snapshot continuously fresh: the synchronous
            // foreground-return evaluation reads this cache, and a stale
            // enabled=true -> false (or vice versa) would make the wrong call
            // for the few frames before the async recompute finishes.
            scope.launch {
                settingsRepository.appLockSettings().collect { cachedSettings = it }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
            backgroundedAtMs = System.currentTimeMillis()
        }

        override fun onStart(owner: LifecycleOwner) {
            // Synchronous pre-evaluation from the caches: engaging the lock here
            // (interval expired, or identity password not supplied) means the
            // lock is in effect the moment the content would reappear, with no
            // async window. NOT locking here is equally deliberate: content was
            // never uncomposed while the process was backgrounded, so a short
            // absence under a long interval does not destroy in-progress state
            // (half-filled forms); the async recompute below then confirms with
            // fresh reads.
            if (_decided.value) {
                evaluateLockFromCaches()
            }
            recomputeLock()
        }

        /**
         * Lock-decision logic over the cached settings/identity snapshot. Never
         * unlocks — only [recomputeLock] may, after fresh reads confirm.
         */
        private fun evaluateLockFromCaches() {
            val settings = cachedSettings ?: return
            val appLockDue =
                settings.enabled &&
                    when (val interval = settings.relockIntervalMinutes) {
                        RELOCK_NEVER -> !credentialUnlockedThisProcess
                        RELOCK_IMMEDIATELY -> true
                        else ->
                            System.currentTimeMillis() - backgroundedAtMs >=
                                interval * 60_000L
                    }
            val identityLock =
                cachedActiveIdentityRequiresPassword &&
                    cachedActiveIdentityHash != null &&
                    passwordUnlockedForHash != cachedActiveIdentityHash
            if (appLockDue || identityLock) {
                _isLocked.value = true
            }
        }

        /**
         * Re-evaluate the lock state from persisted settings, the active identity,
         * and this process's unlock flags. Called from process start/stop and from
         * ColumbaApplication.onCreate.
         */
        fun recomputeLock() {
            scope.launch {
                readLockInputs()?.let { inputs ->
                    computeAndApplyLock(inputs.settings, inputs.activeHash, inputs.requiresPassword)
                }
            }
        }

        /** The persisted state [computeAndApplyLock] needs, read together under one guard. */
        private data class LockInputs(
            val settings: AppLockSettings,
            val activeHash: String?,
            val requiresPassword: Boolean,
        )

        /**
         * Read the settings, active identity, and protection flag that decide the
         * lock state. Returns null when a read failed: the caller then keeps the
         * decision it already had (fail closed) rather than letting an uncaught
         * error kill the process-wide scope. Cancellation is rethrown — a scope
         * that is going away must not publish a lock decision.
         */
        private suspend fun readLockInputs(): LockInputs? =
            try {
                val settings = settingsRepository.appLockSettings().first()
                val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                LockInputs(
                    settings = settings,
                    activeHash = activeHash,
                    requiresPassword =
                        activeHash != null && identityRepository.requiresPassword(activeHash),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e(TAG, "recomputeLock failed; keeping previous lock state", e)
                null
            }

        private fun computeAndApplyLock(
            settings: AppLockSettings,
            activeHash: String?,
            requiresPassword: Boolean,
        ) {
            val expiredByInterval =
                when (val interval = settings.relockIntervalMinutes) {
                    RELOCK_NEVER -> !credentialUnlockedThisProcess
                    RELOCK_IMMEDIATELY -> true
                    else -> {
                        // Fresh process (backgroundedAtMs == 0): elapsed is effectively
                        // huge, so a restarted process always starts locked. That is
                        // the safe default — a dead process loses its unlock flags.
                        val elapsedMs = System.currentTimeMillis() - backgroundedAtMs
                        elapsedMs >= interval * 60_000L
                    }
                }

            val appLockEngaged = settings.enabled && expiredByInterval
            val identityLock = requiresPassword && passwordUnlockedForHash != activeHash
            android.util.Log.d(
                TAG,
                "recomputeLock: enabled=${settings.enabled} interval=${settings.relockIntervalMinutes} " +
                    "hasActive=${activeHash != null} requiresPassword=$requiresPassword " +
                    "appLock=$appLockEngaged identityLock=$identityLock -> locked=${appLockEngaged || identityLock}",
            )
            cachedSettings = settings
            cachedActiveIdentityRequiresPassword = requiresPassword
            cachedActiveIdentityHash = activeHash
            _isLocked.value = appLockEngaged || identityLock
            _decided.value = true
        }

        /**
         * Dismiss the lock screen after a successful device-credential
         * authentication. Password verification additionally calls
         * [markPasswordUnlocked] before this.
         */
        fun unlock() {
            _isLocked.value = false
            credentialUnlockedThisProcess = true
        }

        /**
         * Record that the given identity's password was verified this process.
         * Kept separate from [unlock] so a device-credential unlock on a
         * password-protected identity cannot falsely claim the password was
         * supplied (it was not — the key remains undecryptable without it).
         */
        fun markPasswordUnlocked(identityHash: String) {
            passwordUnlockedForHash = identityHash
        }
    }
