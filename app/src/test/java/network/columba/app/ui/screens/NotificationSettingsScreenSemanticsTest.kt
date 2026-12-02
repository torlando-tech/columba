package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.SettingsRepository
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NotificationSettingsViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [NotificationSettingsScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 091): the merged accessibility tree of the real screen in the three shapes it can take —
 *  - everything switched on with the announce sub-options expanded (the `if (heardAnnounce)` branch
 *    adds the two indented rows),
 *  - master off with announce off (every row rendered disabled, the hint line swapped, the indented
 *    rows gone),
 *  - `isLoading` (only the progress indicator; none of the cards exist yet).
 *
 * The screen is rendered over the production [NotificationSettingsViewModel] with `SettingsRepository`
 * faked at the flow boundary, exactly as `NotificationSettingsScreenPermissionTest` does, so the
 * state→tree mapping is characterized rather than stubbed. `POST_NOTIFICATIONS` is granted so the
 * TOR-31 warning card (already characterized in issue 026) is not part of these trees. The loading
 * state keeps the combine silent by handing it one flow that never emits.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationSettingsScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val notificationsEnabled = MutableStateFlow(true)
    private val receivedMessage = MutableStateFlow(true)
    private val receivedMessageFavorite = MutableStateFlow(true)
    private val heardAnnounce = MutableStateFlow(true)
    private val privacyLevel = MutableStateFlow(NotificationPrivacyLevel.NAME_ONLY)
    private val announceDirectOnly = MutableStateFlow(true)
    private val announceExcludeTcp = MutableStateFlow(false)
    private val bleConnected = MutableStateFlow(false)
    private val bleDisconnected = MutableStateFlow(true)
    private val permissionRequested = MutableStateFlow(false)

    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun grantNotificationPermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        settingsRepository = strictRepository()
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    @Test
    fun allTypesEnabledWithAnnounceSubOptions_matchesSemanticsSnapshot() {
        showScreen(viewModel())
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationSettingsScreen-allTypesWithSubOptions",
            state =
                "POST_NOTIFICATIONS granted, master on, received message + saved peer + heard " +
                    "announce on (so the two indented announce sub-options render), BLE connect " +
                    "off / disconnect on, privacy level NAME_ONLY",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.settings_notifications_title),
            resText(R.string.back),
            resText(R.string.settings_notifications_enable),
            resText(R.string.settings_notifications_enabled_hint),
            resText(R.string.message_privacy_title),
            resText(NotificationPrivacyLevel.NAME_ONLY.displayNameRes),
            resText(R.string.settings_notification_types_title),
            resText(R.string.settings_notif_type_received_message),
            resText(R.string.settings_notif_type_saved_peer),
            resText(R.string.settings_notif_type_heard_announce),
            resText(R.string.settings_notif_type_direct_only),
            resText(R.string.settings_notif_type_exclude_tcp),
            resText(R.string.settings_notif_type_ble_connected),
            resText(R.string.settings_notif_type_ble_disconnected),
        )
    }

    @Test
    fun masterDisabledWithAnnounceOff_matchesSemanticsSnapshot() {
        notificationsEnabled.value = false
        heardAnnounce.value = false
        privacyLevel.value = NotificationPrivacyLevel.FULL
        showScreen(viewModel())
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationSettingsScreen-masterDisabled",
            state =
                "master off: enabled-hint line swapped to the disabled wording, every preference row " +
                    "and every privacy radio rendered disabled, heard announce off so the indented " +
                    "announce sub-options are absent, privacy level FULL",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.settings_notifications_disabled_hint),
            resText(NotificationPrivacyLevel.FULL.displayNameRes),
            resText(R.string.settings_notif_type_ble_disconnected),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_notifications_enabled_hint),
            resText(R.string.settings_notif_type_direct_only),
            resText(R.string.settings_notif_type_exclude_tcp),
        )
    }

    @Test
    fun loadingState_matchesSemanticsSnapshot() {
        showScreen(loadingViewModel())
        val tree = rootTree()
        assertSnapshot(
            name = "NotificationSettingsScreen-loading",
            state =
                "isLoading: the Scaffold title and back action plus a single indeterminate progress " +
                    "indicator, with no master card, privacy card or notification-type rows",
            tree = tree,
        )
        assertTreeHasContent(tree, resText(R.string.settings_notifications_title), resText(R.string.back))
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_notifications_enable),
            resText(R.string.message_privacy_title),
            resText(R.string.settings_notification_types_title),
        )
    }

    /** The flow boundary the existing screen tests already fake; save calls are inert here. */
    private fun strictRepository(): SettingsRepository =
        mockk<SettingsRepository>().apply {
            every { notificationsEnabledFlow } returns this@NotificationSettingsScreenSemanticsTest.notificationsEnabled
            every { notificationReceivedMessageFlow } returns receivedMessage
            every { notificationReceivedMessageFavoriteFlow } returns receivedMessageFavorite
            every { notificationHeardAnnounceFlow } returns heardAnnounce
            every { notificationPrivacyLevelFlow } returns privacyLevel
            every { notificationAnnounceDirectOnlyFlow } returns announceDirectOnly
            every { notificationAnnounceExcludeTcpFlow } returns announceExcludeTcp
            every { notificationBleConnectedFlow } returns bleConnected
            every { notificationBleDisconnectedFlow } returns bleDisconnected
            every { hasRequestedNotificationPermissionFlow } returns permissionRequested
            coEvery { saveNotificationsEnabled(any()) } just Runs
            coEvery { saveNotificationReceivedMessage(any()) } just Runs
            coEvery { saveNotificationReceivedMessageFavorite(any()) } just Runs
            coEvery { saveNotificationHeardAnnounce(any()) } just Runs
            coEvery { saveNotificationAnnounceDirectOnly(any()) } just Runs
            coEvery { saveNotificationAnnounceExcludeTcp(any()) } just Runs
            coEvery { saveNotificationBleConnected(any()) } just Runs
            coEvery { saveNotificationBleDisconnected(any()) } just Runs
            coEvery { markNotificationPermissionRequested() } just Runs
        }

    private fun viewModel(): NotificationSettingsViewModel =
        NotificationSettingsViewModel(settingsRepository, mockk<NotificationHelper>())

    /** Same screen, same ViewModel: one source flow that never emits keeps `isLoading` true. */
    private fun loadingViewModel(): NotificationSettingsViewModel {
        val never: Flow<Boolean> = MutableSharedFlow()
        every { settingsRepository.notificationsEnabledFlow } returns never
        return NotificationSettingsViewModel(settingsRepository, mockk<NotificationHelper>())
    }

    private fun showScreen(viewModel: NotificationSettingsViewModel) {
        composeRule.setContent {
            NotificationSettingsScreen(
                onNavigateBack = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
        )
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
