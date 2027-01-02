package network.columba.app.viewmodel

import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.BuildConfig
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.ChatPromptPreferences
import network.columba.app.repository.SettingsRepository
import network.columba.app.util.CrashReportManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ChatPromptViewModelTest {
    private val prefs = ChatPromptPreferences(true, NotificationPrivacyLevel.NONE, true, true, true, true)
    private val identity = mockk<LocalIdentityEntity> { every { identityHash } returns "a" }
    private val active = MutableStateFlow<LocalIdentityEntity?>(identity)
    private val identities = mockk<IdentityRepository>()
    private val conversations = mockk<ConversationRepository>()
    private val settings = mockk<SettingsRepository>(relaxUnitFun = true)
    private val helper = mockk<NotificationHelper>(relaxUnitFun = true)
    private val reporting = mockk<CrashReportManager>(relaxUnitFun = true)
    private val used = MutableStateFlow(false)
    private val options = MutableStateFlow(prefs)
    private lateinit var model: ChatPromptViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { identities.activeIdentity } returns active
        coEvery { identities.getActiveIdentitySync() } coAnswers { active.value }
        every { conversations.observeHasOutboundMessage("a") } returns used
        every { settings.chatPromptPreferences("a") } returns options
        model = ChatPromptViewModel(identities, conversations, settings, helper, reporting)
    }

    @After
    fun reset() = Dispatchers.resetMain()

    @Test
    fun existingGrantRecordsLocalHistoryWithoutDismissingTheOffer() =
        runTest {
            val job = model.recordPermissionRequest()
            job.join()
            assertFalse(job.isCancelled)
            coVerify { settings.markNotificationPermissionRequested() }
            coVerify(exactly = 0) { settings.dismissReplyOffer() }
        }

    @Test
    fun requiresSetupAndOutboundHistoryForCurrentIdentity() =
        runTest {
            options.value = prefs.copy(completed = false)
            model.opportunity.test {
                assertNull(awaitItem())
                assertNull(awaitItem())
                options.value = prefs
                assertNull(awaitItem())
                used.value = true
                assertEquals("a", awaitItem()?.hash)
                every { conversations.observeHasOutboundMessage("b") } returns flowOf(false)
                every { settings.chatPromptPreferences("b") } returns flowOf(prefs)
                active.value = mockk { every { identityHash } returns "b" }
                assertNull(awaitItem())
                assertNull(awaitItem())
                used.value = false
                expectNoEvents()
            }
        }

    @Test
    fun failedPreferenceReadOffersNothing() =
        runTest {
            every { settings.chatPromptPreferences("a") } returns flow { throw IOException() }
            model.opportunity.test {
                assertNull(awaitItem())
                assertNull(awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun priorityAccountsForExistingGrantBatteryExemptionAndFlavor() {
        val initial = ChatOpportunity("a", prefs)
        assertEquals(ChatPrompt.REPLIES, initial.select(true, true))
        assertEquals(ChatPrompt.BACKUP, initial.select(false, true))
        val remaining = ChatOpportunity("a", prefs.copy(offerReplies = false, offerBackup = false))
        assertEquals(ChatPrompt.BATTERY, remaining.select(true, true))
        assertEquals(if (BuildConfig.CRASH_REPORTING_AVAILABLE) ChatPrompt.REPORTING else null, remaining.select(true, false))
        assertNull(ChatOpportunity("a", remaining.preferences.copy(offerReporting = false)).select(false, false))
    }

    @Test
    fun privacyIsSavedBeforeRequestAndFailureDoesNotLaunch() =
        runTest {
            assertTrue(model.prepareAlerts("a", NotificationPrivacyLevel.NAME_ONLY))
            coVerify { helper.setMessagePrivacyLevel(NotificationPrivacyLevel.NAME_ONLY) }
            coEvery { helper.setMessagePrivacyLevel(any()) } throws IOException()
            assertFalse(model.prepareAlerts("a", NotificationPrivacyLevel.FULL))
            coVerify(exactly = 0) { settings.markNotificationPermissionRequested() }
        }

    @Test
    fun switchedIdentityCannotLaunchPreviousRequest() =
        runTest {
            coEvery { helper.setMessagePrivacyLevel(any()) } coAnswers { active.value = null }
            assertFalse(model.prepareAlerts("a", NotificationPrivacyLevel.NONE))
            assertFalse(model.prepareAlerts("a", NotificationPrivacyLevel.FULL))
            coVerify(exactly = 1) { helper.setMessagePrivacyLevel(any()) }
            coVerify(exactly = 0) { settings.markNotificationPermissionRequested() }
        }

    @Test
    fun explicitOptInUsesConsentManagerOnlyWhenAvailable() =
        runTest {
            var persisted: Boolean? = null
            coEvery { settings.setCrashReportingConsent(any()) } coAnswers { persisted = firstArg() }
            coEvery { reporting.updateCrashReportingConsent(true, any(), any()) } coAnswers {
                thirdArg<suspend (Boolean) -> Unit>()(true)
            }
            model.enableReporting().join()
            if (BuildConfig.CRASH_REPORTING_AVAILABLE) {
                assertEquals(true, persisted)
            } else {
                assertNull(persisted)
            }
        }

    @Test
    fun failedStartupGrantLeavesTheOfferRetryable() =
        runTest {
            if (!BuildConfig.CRASH_REPORTING_AVAILABLE) return@runTest
            coEvery { reporting.updateCrashReportingConsent(true, any(), any()) } coAnswers {
                val persist = thirdArg<suspend (Boolean) -> Unit>()
                persist(true)
                persist(false)
                throw IOException("Startup preference write failed")
            }
            val attempt = model.enableReporting()
            attempt.join()
            assertFalse(attempt.isCancelled)
            coVerify { settings.clearFailedReportingGrant() }
            coVerify(exactly = 0) { settings.markCrashReportingPromptSeen() }
        }

    @Test
    fun dismissalIsNotConsent() =
        runTest {
            val dismissal = model.dismiss(ChatPrompt.REPORTING, "a")
            dismissal.join()
            assertFalse(dismissal.isCancelled)
            coVerify { settings.markCrashReportingPromptSeen() }
            coVerify(exactly = 0) { reporting.updateCrashReportingConsent(any(), any(), any()) }
            coVerify(exactly = 0) { settings.setCrashReportingConsent(any()) }
        }
}
