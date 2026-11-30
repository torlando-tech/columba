package network.columba.app.security

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import network.columba.app.data.repository.IdentityRepository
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

        /** When the app was last backgrounded; 0 before the first onStop (fresh process). */
        private var backgroundedAtMs: Long = 0

        /** True once the user passed a device-credential (or password) unlock this process. */
        private var credentialUnlockedThisProcess = false

        /** True once the user supplied the active identity's correct password this process. */
        private var passwordUnlockedThisSession = false

        init {
            // Same pattern as IdentityKeyProvider: process-lifecycle callbacks so the
            // lock decision is independent of any single Activity.
            ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        }

        override fun onStop(owner: LifecycleOwner) {
            backgroundedAtMs = System.currentTimeMillis()
        }

        override fun onStart(owner: LifecycleOwner) {
            recomputeLock()
        }

        /**
         * Re-evaluate the lock state from persisted settings, the active identity,
         * and this process's unlock flags. Called from process start/stop and from
         * ColumbaApplication.onCreate.
         */
        fun recomputeLock() {
            scope.launch {
                val settings = settingsRepository.appLockSettings().first()
                val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                val requiresPassword =
                    activeHash != null && identityRepository.requiresPassword(activeHash)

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
                val identityLock = requiresPassword && !passwordUnlockedThisSession
                android.util.Log.d(
                    TAG,
                    "recomputeLock: enabled=${settings.enabled} interval=${settings.relockIntervalMinutes} " +
                        "activeHash=${activeHash?.take(8)} requiresPassword=$requiresPassword " +
                        "appLock=$appLockEngaged identityLock=$identityLock -> locked=${appLockEngaged || identityLock}",
                )
                _isLocked.value = appLockEngaged || identityLock
            }
        }

        /**
         * Dismiss the lock screen after a successful device-credential
         * authentication (or a verified identity password — callers that resume
         * RNS init additionally call [markPasswordUnlocked]).
         */
        fun unlock() {
            _isLocked.value = false
            credentialUnlockedThisProcess = true
        }

        /**
         * Record that the active identity's password was verified this process.
         * Kept separate from [unlock] so a device-credential unlock on a
         * password-protected identity cannot falsely claim the password was
         * supplied (it was not — the key remains undecryptable without it).
         */
        fun markPasswordUnlocked() {
            passwordUnlockedThisSession = true
        }
    }
