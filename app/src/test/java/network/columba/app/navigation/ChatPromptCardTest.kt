package network.columba.app.navigation

import android.Manifest
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.repository.ChatPromptPreferences
import network.columba.app.test.RecordingActivityResultRegistry
import network.columba.app.test.RecordingActivityResultRegistryOwner
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.viewmodel.ChatOpportunity
import network.columba.app.viewmodel.ChatPrompt
import network.columba.app.viewmodel.ChatPromptViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatPromptCardTest {
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(compose)

    private fun showReplyPrompt(
        model: ChatPromptViewModel,
        registry: RecordingActivityResultRegistry,
        owner: LifecycleOwner? = null,
    ) {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val options = ChatPromptPreferences(true, NotificationPrivacyLevel.FULL, true, true, true, true)
        every { model.opportunity } returns MutableStateFlow(ChatOpportunity("a", options))
        compose.setContent {
            ColumbaTheme {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides RecordingActivityResultRegistryOwner(registry),
                    LocalLifecycleOwner provides (owner ?: LocalLifecycleOwner.current),
                ) {
                    rememberChatPrompt(model) { error("Unexpected backup navigation") }?.invoke()
                }
            }
        }
    }

    @Test
    fun cancellingReviewAndDismissingAlertsDoesNotStackBackup() {
        val options = ChatPromptPreferences(true, NotificationPrivacyLevel.NONE, true, true, true, true)
        val opportunity = MutableStateFlow(ChatOpportunity("a", options))
        val model = mockk<ChatPromptViewModel>()
        every { model.opportunity } returns opportunity
        every { model.dismiss(ChatPrompt.REPLIES, "a") } answers {
            opportunity.value = ChatOpportunity("a", options.copy(offerReplies = false))
            Job().also { it.complete() }
        }
        compose.setContent {
            ColumbaTheme {
                rememberChatPrompt(model) { error("Unexpected backup navigation") }?.invoke()
            }
        }
        compose.onNodeWithText("Choose previews").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Dismiss").performClick()
        compose.onNodeWithText("Choose previews").assertDoesNotExist()
        compose.onNodeWithText("Back up your identity").assertDoesNotExist()
        compose.runOnIdle { opportunity.value = ChatOpportunity("b", options.copy(offerReplies = false)) }
        compose.onNodeWithText("Back up your identity").assertExists()
    }

    @Test
    fun backupActionsRemainReachableAtLargeScaleInRtl() {
        val events = mutableListOf<String>()
        compose.setContent {
            ColumbaTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalDensity provides Density(LocalDensity.current.density, 2f),
                ) {
                    Column(Modifier.width(288.dp).verticalScroll(rememberScrollState())) {
                        PromptCard(ChatPrompt.BACKUP, { events.add("dismiss") }, { events.add("backup") })
                    }
                }
            }
        }
        compose.onNodeWithText("Manage Identities").performScrollTo().performClick()
        compose.onNodeWithText("Dismiss").performScrollTo().performClick()
        assertEquals(listOf("backup", "dismiss"), events)
    }

    @Test
    @Config(qualifiers = "land")
    fun alertChoiceNeedsExplicitConfirmation() {
        var confirmed: NotificationPrivacyLevel? = null
        compose.setContent {
            ColumbaTheme(darkTheme = false) {
                AlertPrivacyDialog(NotificationPrivacyLevel.NONE, {}) { confirmed = it }
            }
        }
        compose.onNodeWithText("notification history", substring = true).assertExists()
        compose.onNodeWithText("Name only").performScrollTo().performClick()
        assertNull(confirmed)
        compose.onNodeWithText("Continue").performClick()
        assertEquals(NotificationPrivacyLevel.NAME_ONLY, confirmed)
    }

    @Test
    fun confirmingReviewSavesPrivacyAndRequestsPermissionOnce() {
        val registry = RecordingActivityResultRegistry()
        val model = mockk<ChatPromptViewModel>()
        every { model.recordPermissionRequest() } answers {
            assertEquals(1, registry.launchCount)
            Job().also { it.complete() }
        }
        coEvery { model.prepareAlerts("a", NotificationPrivacyLevel.NAME_ONLY) } returns true
        showReplyPrompt(model, registry)

        compose.onNodeWithText("Choose previews").performClick()
        compose.onNodeWithText("Name only").performScrollTo().performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()

        coVerify(exactly = 1) { model.prepareAlerts("a", NotificationPrivacyLevel.NAME_ONLY) }
        assertEquals(1, registry.launchCount)
        verify(exactly = 1) { model.recordPermissionRequest() }
        assertEquals(Manifest.permission.POST_NOTIFICATIONS, registry.launchedInput)
    }

    @Test
    fun destroyingPausedScreenBeforeLaunchLeavesPermissionUnrequested() {
        val registry = RecordingActivityResultRegistry()
        val owner =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val model = mockk<ChatPromptViewModel>()
        coEvery { model.prepareAlerts("a", any()) } coAnswers {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            true
        }
        showReplyPrompt(model, registry, owner)
        compose.onNodeWithText("Choose previews").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
        compose.waitForIdle()
        coVerify(exactly = 1) { model.prepareAlerts("a", any()) }
        verify(exactly = 0) { model.recordPermissionRequest() }
        assertEquals(0, registry.launchCount)
    }

    @Test
    fun failedAlertPreparationDoesNotRequestPermission() {
        val registry = RecordingActivityResultRegistry()
        val model = mockk<ChatPromptViewModel>()
        coEvery { model.prepareAlerts("a", NotificationPrivacyLevel.NAME_ONLY) } returns false
        showReplyPrompt(model, registry)

        compose.onNodeWithText("Choose previews").performClick()
        compose.onNodeWithText("Name only").performScrollTo().performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()

        coVerify(exactly = 1) { model.prepareAlerts("a", NotificationPrivacyLevel.NAME_ONLY) }
        verify(exactly = 0) { model.recordPermissionRequest() }
        assertEquals(0, registry.launchCount)
        assertNull(registry.launchedInput)
    }
}
