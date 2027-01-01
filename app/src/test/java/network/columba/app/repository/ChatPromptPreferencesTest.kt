package network.columba.app.repository

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.repository.CustomThemeRepository
import network.columba.app.migration.LegacySettingsImporter
import network.columba.app.migration.PreferenceEntry
import network.columba.app.migration.SettingsExport
import network.columba.app.rns.api.notify.MessageNotificationBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatPromptPreferencesTest {
    private fun newStore() =
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = transform(data.value).also { data.value = it }
        }

    private val store = newStore()
    private val devicePermissions = newStore()

    private fun reopen(
        store: DataStore<Preferences> = this.store,
        device: DataStore<Preferences> = devicePermissions,
    ): SettingsRepository {
        val themes = mockk<CustomThemeRepository>()
        every { themes.getAllThemes() } returns flowOf(emptyList())
        every { themes.getThemeByIdFlow(any()) } returns flowOf(null)
        return SettingsRepository(ApplicationProvider.getApplicationContext(), themes, store, device)
    }

    @Test
    fun failedHistoryCopyPreservesPriorDenialAndRetriesOnReopen() =
        runTest {
            val key = booleanPreferencesKey("has_requested_notification_permission")
            store.edit { it[key] = true }
            val fullDevice =
                object : DataStore<Preferences> by devicePermissions {
                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                        throw java.io.IOException("Storage full")
                }
            val repository = reopen(device = fullDevice)
            assertTrue(repository.hasRequestedNotificationPermissionFlow.first())
            assertFalse(repository.chatPromptPreferences("a").first().offerReplies)
            assertEquals(true, store.data.value[key])
            assertTrue(reopen().hasRequestedNotificationPermissionFlow.first())
            assertFalse(store.data.value.contains(key))
        }

    @Test
    fun upgradeKeepsPriorDenialButTransferringSettingsDoesNot() =
        runTest {
            val key = booleanPreferencesKey("has_requested_notification_permission")
            store.edit { it[key] = true }
            assertTrue(reopen().hasRequestedNotificationPermissionFlow.first())
            assertFalse(store.data.value.contains(key))
            assertFalse(reopen().chatPromptPreferences("a").first().offerReplies)

            val restored = reopen(device = newStore())
            assertTrue(restored.chatPromptPreferences("a").first().offerReplies)
            restored.markNotificationPermissionRequested()
            restored.importAllPreferences(listOf(PreferenceEntry(key.name, "boolean", "false")))
            assertTrue(restored.hasRequestedNotificationPermissionFlow.first())
        }

    @Test
    fun legacyBackupCannotEnablePreviewsBeforeOrAfterSetupCompletion() =
        runTest {
            val repository = reopen()
            val completed = PreferenceEntry("has_completed_onboarding", "boolean", "true")
            repository.importAllPreferences(listOf(completed))
            val mirror =
                ApplicationProvider
                    .getApplicationContext<Context>()
                    .getSharedPreferences(MessageNotificationBridge.CROSS_PROCESS_PREFS_NAME, Context.MODE_PRIVATE)
            assertFalse(mirror.getBoolean(MessageNotificationBridge.KEY_REVEAL_PREVIEW, true))
            assertFalse(mirror.getBoolean(MessageNotificationBridge.KEY_REVEAL_SENDER, true))
            assertEquals(NotificationPrivacyLevel.NONE, repository.notificationPrivacyLevelFlow.first())
            repository.markOnboardingCompleted()
            assertEquals(NotificationPrivacyLevel.NONE, reopen().notificationPrivacyLevelFlow.first())

            repository.importAllPreferences(listOf(completed, PreferenceEntry("notification_privacy_level", "string", "NAME_ONLY")))
            assertEquals(NotificationPrivacyLevel.NAME_ONLY, reopen().notificationPrivacyLevelFlow.first())
            assertTrue(mirror.getBoolean(MessageNotificationBridge.KEY_REVEAL_SENDER, false))
            assertFalse(mirror.getBoolean(MessageNotificationBridge.KEY_REVEAL_PREVIEW, true))
        }

    @Test
    fun freshInstallAndSkipKeepBothNotificationPathsPrivate() =
        runTest {
            val repository = reopen()
            assertEquals(NotificationPrivacyLevel.NONE, repository.notificationPrivacyLevelFlow.first())
            repository.markOnboardingCompleted()
            assertEquals(NotificationPrivacyLevel.NONE, reopen().notificationPrivacyLevelFlow.first())
            repository.syncNotificationMirror()
            val mirror =
                ApplicationProvider
                    .getApplicationContext<Context>()
                    .getSharedPreferences(MessageNotificationBridge.CROSS_PROCESS_PREFS_NAME, Context.MODE_PRIVATE)
            assertFalse(mirror.getBoolean(MessageNotificationBridge.KEY_REVEAL_PREVIEW, true))
            assertFalse(mirror.getBoolean(MessageNotificationBridge.KEY_REVEAL_SENDER, true))
        }

    @Test
    fun upgradesKeepPreviousDefaultAndExplicitChoicesAcrossSetup() =
        runTest {
            store.edit { it[booleanPreferencesKey("has_completed_onboarding")] = true }
            val repository = reopen()
            assertEquals(NotificationPrivacyLevel.FULL, repository.notificationPrivacyLevelFlow.first())
            repository.clearOnboardingCompleted()
            assertEquals(NotificationPrivacyLevel.FULL, reopen().notificationPrivacyLevelFlow.first())
            repository.saveNotificationPrivacyLevel(NotificationPrivacyLevel.NAME_ONLY)
            repository.markOnboardingCompleted()
            assertEquals(NotificationPrivacyLevel.NAME_ONLY, reopen().notificationPrivacyLevelFlow.first())
        }

    @Test
    fun onlyBackupIsIdentityScopedAndDeclineNeverMeansConsent() =
        runTest {
            val repository = reopen()
            assertTrue(repository.chatPromptPreferences("a").first().offerReporting)
            repository.markBackupHandled("a")
            repository.dismissReplyOffer()
            repository.dismissBatteryOffer()
            repository.markCrashReportingPromptSeen()
            assertFalse(reopen().chatPromptPreferences("a").first().offerBackup)
            val other = reopen().chatPromptPreferences("b").first()
            assertTrue(other.offerBackup)
            assertFalse(other.offerBattery)
            assertFalse(other.offerReplies)
            assertFalse(other.offerReporting)
            assertFalse(store.data.value.contains(booleanPreferencesKey("crash_reporting_consent")))
        }

    @Test
    fun priorDenialRevocationAndExplicitReportingDecisionsAreRespected() =
        runTest {
            val repository = reopen()
            repository.saveNotificationsEnabled(false)
            assertFalse(repository.chatPromptPreferences("a").first().offerReplies)
            repository.saveNotificationsEnabled(true)
            assertTrue(repository.chatPromptPreferences("a").first().offerReplies)
            repository.markNotificationPermissionRequested()
            assertFalse(reopen().chatPromptPreferences("a").first().offerReplies)
            for (enabled in listOf(false, true)) {
                repository.setCrashReportingConsent(enabled)
                assertFalse(reopen().chatPromptPreferences("a").first().offerReporting)
            }
        }

    @Test
    fun exportKeepsNotificationPermissionHistoryOnThisInstall() =
        runTest {
            val repository = reopen()
            repository.markNotificationPermissionRequested()

            assertTrue(repository.exportAllPreferences().none { it.key == "has_requested_notification_permission" })
        }

    @Test
    fun restoredInstallCanStillOfferAlertPermission() =
        runTest {
            val repository = reopen(newStore())
            repository.importAllPreferences(
                listOf(
                    PreferenceEntry(key = "notifications_enabled", type = "boolean", value = "true"),
                    PreferenceEntry(
                        key = "has_requested_notification_permission",
                        type = "boolean",
                        value = "true",
                    ),
                ),
            )

            assertFalse(repository.hasRequestedNotificationPermissionFlow.first())
            assertTrue(repository.chatPromptPreferences("a").first().offerReplies)
        }

    @Test
    fun legacyImportKeepsNotificationPermissionHistoryDeviceLocal() =
        runTest {
            val repository = reopen(newStore())

            @Suppress("DEPRECATION")
            val settings = SettingsExport(hasRequestedNotificationPermission = true)

            LegacySettingsImporter(repository).importAll(settings, emptyMap())

            assertFalse(repository.hasRequestedNotificationPermissionFlow.first())
        }
}
