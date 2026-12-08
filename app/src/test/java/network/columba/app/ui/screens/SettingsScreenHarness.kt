package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.test.RecordingActivityResultRegistry
import network.columba.app.test.RecordingActivityResultRegistryOwner
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.util.CrashReportManager
import network.columba.app.viewmodel.BlockedUsersViewModel
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.repository.AppLockSettings
import network.columba.app.viewmodel.SettingsCardId
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel
import network.columba.app.viewmodel.SharedInstanceAccessEvent
import network.columba.app.viewmodel.UiMessage

/**
 * Shared rig for the SettingsScreen harness layers (issue 094): the real
 * [SettingsScreen] over a strict-mocked [SettingsViewModel], with everything the
 * screen calls recorded so a test can name what happened instead of only that it
 * did not crash.
 *
 * Nothing here is relaxed: every flow the screen collects is pinned and so is
 * every preference call a test exercises — anything else the screen reaches for
 * fails the test with a missing-answer error rather than a default value.
 * `toggleCardExpanded` is deliberately the one *stateful* stub: it writes through
 * to the same state flow the screen renders, so "tap the header, the card opens"
 * is exercised through the real state→UI mapping and not asserted on the callback
 * alone.
 *
 * The one thing a mocked parameter cannot cover is `SettingsScreen`'s own
 * `hiltViewModel()` call for [BlockedUsersViewModel], which is inside the body.
 * [HarnessViewModelStoreOwner] satisfies it without a Hilt graph.
 */
class SettingsScreenHarness(
    private val composeRule: ComposeContentTestRule,
    initialState: SettingsState = SettingsState(isLoading = false),
) {
    val state = MutableStateFlow(initialState)

    /** Navigation callbacks that fired, in tap order. */
    val navigations = mutableListOf<String>()

    /** `toggleCardExpanded` calls as `CARD=true|false`, in call order. */
    val expansionCalls = mutableListOf<String>()

    /** `setNotificationsEnabled` arguments, in call order. */
    val notificationPersistence = mutableListOf<Boolean>()

    /** Actions taken on the shared-instance-available notice: `switch` or `dismiss`. */
    val sharedInstanceActions = mutableListOf<String>()

    /** What the screen asked the system for (the TOR-31 permission request). */
    val permissionLaunches = RecordingActivityResultRegistry()

    val viewModel: SettingsViewModel = mockk(name = "settingsViewModel")
    val blockedUsersViewModel: BlockedUsersViewModel = mockk(name = "blockedUsersViewModel")
    val debugViewModel: DebugViewModel = mockk(name = "debugViewModel")
    val crashReportManager: CrashReportManager = mockk(name = "crashReportManager")

    private val blockedPeerCount = MutableStateFlow(0)
    private val storeOwner =
        HarnessViewModelStoreOwner(
            mapOf(defaultStoreKey(BlockedUsersViewModel::class.java) to blockedUsersViewModel),
        )

    init {
        every { viewModel.state } returns state
        every { viewModel.threadsEnabled } returns MutableStateFlow(false)
        every { viewModel.appLockSettings } returns MutableStateFlow(
            AppLockSettings(enabled = false, relockIntervalMinutes = 0),
        )
        every { viewModel.telemetryCollectorMessage } returns MutableSharedFlow<UiMessage>()
        every { viewModel.sharedInstanceAccessEvents } returns MutableSharedFlow<SharedInstanceAccessEvent>()
        every { viewModel.toggleCardExpanded(any(), any()) } answers {
            val card: SettingsCardId = firstArg()
            val expanded: Boolean = secondArg()
            expansionCalls += "${card.name}=$expanded"
            state.value =
                state.value.copy(
                    cardExpansionStates = state.value.cardExpansionStates + (card.name to expanded),
                )
        }
        every { viewModel.setNotificationsEnabled(any()) } answers { notificationPersistence += firstArg<Boolean>() }
        every { viewModel.switchToSharedInstance() } answers { sharedInstanceActions += "switch" }
        every { viewModel.dismissSharedInstanceAvailable() } answers { sharedInstanceActions += "dismiss" }
        every { blockedUsersViewModel.blockedPeerCount } returns blockedPeerCount
        every { debugViewModel.qrCodeData } returns MutableStateFlow<String?>(null)
        every { crashReportManager.hasPendingCrashReport() } returns false
    }

    /** The screen exactly as this rig wires it: fakes at the DI seams, recording callbacks. */
    @Composable
    fun Screen() {
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides storeOwner,
            LocalActivityResultRegistryOwner provides RecordingActivityResultRegistryOwner(permissionLaunches),
            LocalCapabilities provides HARNESS_CAPABILITIES,
        ) {
            SettingsScreen(
                viewModel = viewModel,
                crashReportManager = crashReportManager,
                debugViewModel = debugViewModel,
                onNavigateToInterfaces = { navigations += "interfaces" },
                onNavigateToBleConnections = { navigations += "bleConnections" },
                onNavigateToIdentity = { navigations += "identity" },
                onNavigateToNetworkStatus = { navigations += "networkStatus" },
                onNavigateToIdentityManager = { navigations += "identityManager" },
                onNavigateToNotifications = { navigations += "notifications" },
                onNavigateToCustomThemes = { navigations += "customThemes" },
                onNavigateToPropagationNodes = { navigations += "propagationNodes" },
                onNavigateToMigration = { navigations += "migration" },
                onNavigateToAnnounces = { filterType -> navigations += "announces:$filterType" },
                onNavigateToFlasher = { navigations += "flasher" },
                onNavigateToPyxisUpdater = { navigations += "pyxisUpdater" },
                onNavigateToApkSharing = { navigations += "apkSharing" },
                onNavigateToBlockedUsers = { navigations += "blockedUsers" },
                onNavigateToAnnounceFilter = { navigations += "announceFilter" },
            )
        }
    }

    /** Render at the host viewport and settle, as every layer-A/B test starts. */
    fun show() {
        composeRule.setContent { MaterialTheme { Screen() } }
        composeRule.waitForIdle()
    }

    /**
     * Scroll [text] into this window, then tap it. `performClick()` on a node
     * outside the host window silently no-ops, so long settings content always
     * scrolls first (see `findings/robolectric-verticalscroll-scroll-execution.md`).
     */
    fun tapText(text: String) {
        composeRule.onNodeWithText(text).apply {
            performScrollTo()
            performClick()
        }
        composeRule.waitForIdle()
    }

    /** [tapText] for controls addressed by `testTag` instead of label. */
    fun tapTag(tag: String) {
        composeRule.onNodeWithTag(tag).apply {
            performScrollTo()
            performClick()
        }
        composeRule.waitForIdle()
    }

    fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * A [ViewModelStoreOwner] seeded with this rig's fakes and deliberately NOT a
     * `HasDefaultViewModelProviderFactory`.
     *
     * `hiltViewModel()` builds its own factory only when the store owner is a
     * `HasDefaultViewModelProviderFactory`; that branch asks Dagger for entry
     * points on the activity and aborts under Robolectric's plain `Application`,
     * so a Hilt-resolvable owner is not an option here. For any other owner
     * `createHiltViewModelFactory` hands Compose a null factory and
     * `viewModel()` falls back to the owner's store — seeded under the key
     * `ViewModelProvider` computes for a keyless lookup, that store returns the
     * fake and no Hilt machinery runs at all.
     */
    private class HarnessViewModelStoreOwner(
        seeded: Map<String, ViewModel>,
    ) : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore =
            ViewModelStore().apply {
                seeded.forEach { (key, fake) -> put(key, fake) }
            }
    }

    companion object {
        /**
         * The announce-filter section of the Advanced card — the only on-screen route to
         * `onNavigateToAnnounceFilter` — is gated on `performance.announceIngressFilter`, which the
         * composition local's `BackendCapabilities.UNKNOWN` default reports as unsupported. That one
         * flag is the only difference from the default: this is what makes the route reachable, not a
         * simulated backend.
         */
        private val HARNESS_CAPABILITIES: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(announceIngressFilter = true),
            )

        /** `androidx.lifecycle`'s key prefix for a keyless `viewModel<T>()` lookup. */
        private const val DEFAULT_VIEW_MODEL_KEY_PREFIX = "androidx.lifecycle.ViewModelProvider.DefaultKey:"

        /** The card layout every expanded-card test starts from: everything collapsed but [cards]. */
        fun stateWithCardsExpanded(vararg cards: SettingsCardId): SettingsState {
            val collapsed = SettingsState(isLoading = false)
            return cards.fold(collapsed) { acc, card ->
                acc.copy(cardExpansionStates = acc.cardExpansionStates + (card.name to true))
            }
        }

        private fun defaultStoreKey(clazz: Class<out ViewModel>): String =
            DEFAULT_VIEW_MODEL_KEY_PREFIX +
                requireNotNull(clazz.canonicalName) { "$clazz has no canonical name to key it by" }
    }
}
