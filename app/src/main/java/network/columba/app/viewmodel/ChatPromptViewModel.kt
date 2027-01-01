package network.columba.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import network.columba.app.BuildConfig
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.ChatPromptPreferences
import network.columba.app.repository.SettingsRepository
import network.columba.app.util.CrashReportManager
import java.io.IOException
import javax.inject.Inject

internal enum class ChatPrompt { REPLIES, BACKUP, BATTERY, REPORTING }

internal data class ChatOpportunity(
    val hash: String,
    val preferences: ChatPromptPreferences,
) {
    fun select(
        canRequestAlerts: Boolean,
        batteryRestricted: Boolean,
    ): ChatPrompt? =
        when {
            canRequestAlerts && preferences.offerReplies -> ChatPrompt.REPLIES
            preferences.offerBackup -> ChatPrompt.BACKUP
            batteryRestricted && preferences.offerBattery -> ChatPrompt.BATTERY
            BuildConfig.CRASH_REPORTING_AVAILABLE && preferences.offerReporting -> ChatPrompt.REPORTING
            else -> null
        }
}

@HiltViewModel
class ChatPromptViewModel
    @Inject
    constructor(
        private val identities: IdentityRepository,
        private val conversations: ConversationRepository,
        private val settings: SettingsRepository,
        private val notifications: NotificationHelper,
        private val reporting: CrashReportManager,
    ) : ViewModel() {
        // A sent or queued message counts. Opening Chats, incoming traffic and panel dismissal do not.
        @OptIn(ExperimentalCoroutinesApi::class)
        internal val opportunity: Flow<ChatOpportunity?> =
            identities.activeIdentity
                .map { it?.identityHash }
                .distinctUntilChanged()
                .flatMapLatest { hash ->
                    if (hash == null) return@flatMapLatest flowOf(null)
                    combine(
                        conversations.observeHasOutboundMessage(hash).distinctUntilChanged(),
                        settings.chatPromptPreferences(hash),
                    ) { used, prefs ->
                        if (used && prefs.completed) ChatOpportunity(hash, prefs) else null
                    }.onStart { emit(null) }
                }.catch { error ->
                    if (error !is IOException) throw error
                    emit(null)
                }

        internal suspend fun prepareAlerts(
            hash: String,
            level: NotificationPrivacyLevel,
        ): Boolean =
            try {
                if (identities.getActiveIdentitySync()?.identityHash == hash) {
                    notifications.setMessagePrivacyLevel(level)
                    identities.getActiveIdentitySync()?.identityHash == hash
                } else {
                    false
                }
            } catch (_: IOException) {
                false
            }

        internal fun recordPermissionRequest() =
            viewModelScope.launch {
                try {
                    settings.markNotificationPermissionRequested()
                } catch (_: IOException) {
                    // Recheck the device grant on the next visit.
                }
            }

        internal fun dismiss(
            prompt: ChatPrompt,
            hash: String,
        ) = viewModelScope.launch {
            try {
                when (prompt) {
                    ChatPrompt.REPLIES -> settings.dismissReplyOffer()
                    ChatPrompt.BACKUP -> settings.markBackupHandled(hash)
                    ChatPrompt.BATTERY -> settings.dismissBatteryOffer()
                    ChatPrompt.REPORTING -> settings.markCrashReportingPromptSeen()
                }
            } catch (_: IOException) {
                // The card stays hidden for this visit. A later visit can offer it again.
            }
        }

        internal fun enableReporting() =
            viewModelScope.launch {
                if (BuildConfig.CRASH_REPORTING_AVAILABLE) {
                    try {
                        reporting.updateCrashReportingConsent(true) { granted ->
                            if (granted) settings.setCrashReportingConsent(true) else settings.clearFailedReportingGrant()
                        }
                    } catch (error: IOException) {
                        android.util.Log.w("ChatPromptViewModel", "Could not enable crash reporting", error)
                    }
                }
            }
    }
