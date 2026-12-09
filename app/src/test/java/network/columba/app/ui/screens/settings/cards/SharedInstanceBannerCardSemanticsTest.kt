package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [SharedInstanceBannerCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its whole seam — the expansion flag, the four instance-state
 * flags, the optional RPC key and the four callbacks — in every shape `SettingsScreen` can put it in.
 *
 * The card reads no ViewModel, no ambient capability and no navigation host: everything it renders is a
 * parameter or a string resource (`SharedInstanceBannerCard.kt:101-125`), and the only derived values are
 * `toggleEnabled` (`:126` ← `isSharedInstanceToggleEnabled`) and `isInformationalState` (`:131`). Plan §8
 * triage therefore finds nothing to seed, and the tree is worth recording in full: an extraction could swap
 * one branch of the header `when` (`:193-201`) for another, drop the third bullet, invert the `Switch`
 * polarity at `:311`, or render the RPC row in the informational state, and each of those drifts here.
 *
 * Eight states, one per distinct tree the seam produces: the two client shapes (RPC key absent / present),
 * the two own-instance shapes (shared online / the guarded offline pair), collapsed, and the three
 * specialisation branches. The informational recording sets `isUsingSharedInstance = true` on purpose — the
 * gone branch is selected by `wasUsingSharedInstance && !sharedInstanceOnline` (`:131`) before the
 * client/own split at `:260`, so this golden is also the proof that the branch order survives: the client
 * body, the bullets and the RPC row are all absent from it. The conflict recording sets every flag true,
 * which pins the whole precedence chain of `:138-151` and `:232-260` in one tree.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is captured
 * inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame and the recorded
 * tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite the
 * files under `app/src/test/resources/semantics/` instead of asserting; compare runs must omit the flag
 * entirely (a `-PrecordTexts=false` compare records too — plan §7.0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SharedInstanceBannerCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The plainest state the seam has: Columba on its own instance with a shared instance available, so the
     * toggle is live and the hint promises a restart.
     */
    @Test
    fun ownInstanceWithSharedOnline_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, isUsingSharedInstance = false, sharedInstanceOnline = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_own),
            resText(R.string.settings_shared_cd_mode),
            resText(R.string.settings_shared_own_body),
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_hint_restart),
            resText(R.string.collapsible_card_collapse),
            ROLE_SWITCH,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_shared_client_body),
            resText(R.string.settings_shared_bullet_interfaces),
            resText(R.string.settings_shared_rpc_key_label),
            resText(R.string.settings_shared_save),
            resText(R.string.settings_shared_hint_none),
            resText(R.string.collapsible_card_expand),
        )
        assertSnapshot(
            "SharedInstanceBannerCard-ownInstanceWithSharedOnline",
            "expanded banner on Columba's own instance with a shared instance online: 'Using Columba's Own " +
                "Instance' header with the mode icon and collapse chevron, the own-instance body, the 'Use " +
                "Columba's own instance' row with a live (enabled) Switch, and the restart hint — no bullets, " +
                "no RPC key row",
            tree,
        )
    }

    /**
     * The guarded pair: own instance, no shared instance in sight. `isSharedInstanceToggleEnabled` returns
     * false here (`:73-78`), so the Switch must appear `[Disabled]` in the tree and the hint must change —
     * the only two differences from the golden above.
     */
    @Test
    fun ownInstanceWithSharedOffline_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, isUsingSharedInstance = false, sharedInstanceOnline = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_own),
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_hint_none),
            ROLE_SWITCH,
            "[Disabled]",
        )
        assertTreeLacksContent(tree, resText(R.string.settings_shared_hint_restart))
        assertSnapshot(
            "SharedInstanceBannerCard-ownInstanceWithSharedOffline",
            "expanded banner on Columba's own instance with no shared instance available: same layout as " +
                "SharedInstanceBannerCard-ownInstanceWithSharedOnline but the Switch is disabled " +
                "(isSharedInstanceToggleEnabled is false) and the hint reads 'No shared instance available'",
            tree,
        )
    }

    /**
     * The client state: another app hosts the network. Three bullets join the body, the `Switch` polarity
     * inverts (`checked = !isUsingSharedInstance` at `:311` → off), and the RPC key row appears.
     */
    @Test
    fun clientInstance_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, isUsingSharedInstance = true, sharedInstanceOnline = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_connected),
            resText(R.string.settings_shared_client_body),
            resText(R.string.settings_shared_bullet_interfaces),
            resText(R.string.settings_shared_bullet_privacy),
            resText(R.string.settings_shared_bullet_ble),
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_hint_restart),
            resText(R.string.settings_shared_rpc_key_label),
            resText(R.string.settings_shared_rpc_key_placeholder),
            resText(R.string.settings_shared_save),
            resText(R.string.settings_shared_rpc_key_hint),
            ROLE_SWITCH,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_shared_own_body),
            resText(R.string.settings_shared_header_hosting),
            resText(R.string.settings_shared_copy_config),
        )
        assertSnapshot(
            "SharedInstanceBannerCard-clientInstance",
            "expanded banner while connected to a shared instance with that instance online: 'Connected to " +
                "Shared Instance' header, the client body, the three bullets, the 'Use Columba's own " +
                "instance' row (Switch present, unchecked, enabled), the restart hint, and the RPC key label " +
                "with an empty field (placeholder text), a disabled 'Save' button and the paste hint",
            tree,
        )
    }

    /**
     * The only path `rpcKey` has into the UI: the field's initial value (`:331` seeds
     * `remember { mutableStateOf(rpcKey.orEmpty()) }`). Recording it as a second golden — rather than
     * asserting the label is present — is what pins that the saved key really reaches the field, and that
     * 'Save' stays disabled at parity with it (`:362`).
     */
    @Test
    fun clientInstanceWithStoredRpcKey_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = true,
            isUsingSharedInstance = true,
            sharedInstanceOnline = true,
            rpcKey = RPC_KEY_VALUE,
        )

        val tree = tree()
        assertTreeHasContent(tree, RPC_KEY_VALUE, resText(R.string.settings_shared_save))
        assertTreeLacksContent(tree, resText(R.string.settings_shared_rpc_key_placeholder))
        assertSnapshot(
            "SharedInstanceBannerCard-clientInstanceWithStoredRpcKey",
            "expanded client banner with rpcKey preloaded (the value on screen is the harness constant): the " +
                "field carries the stored key instead of its placeholder, and 'Save' is still disabled " +
                "because the edit buffer equals it",
            tree,
        )
    }

    /**
     * Collapsed is what a user meets before touching the banner (`SettingsViewModel.kt:160` defaults
     * `isSharedInstanceBannerExpanded` to false). The body lives inside the `AnimatedVisibility` at `:220`
     * that is not composed when hidden, so the client body, bullets, Switch and RPC row are absent from the
     * tree rather than merely off-screen.
     */
    @Test
    fun collapsedClientInstance_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false, isUsingSharedInstance = true, sharedInstanceOnline = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_connected),
            resText(R.string.settings_shared_cd_mode),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_shared_client_body),
            resText(R.string.settings_shared_bullet_interfaces),
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_rpc_key_label),
            resText(R.string.settings_shared_save),
            resText(R.string.collapsible_card_collapse),
            ROLE_SWITCH,
        )
        assertSnapshot(
            "SharedInstanceBannerCard-collapsedClientInstance",
            "collapsed client banner: the 'Connected to Shared Instance' header, its mode icon and the " +
                "expand chevron only — body, bullets, toggle row and RPC key row uncomposed inside the " +
                "AnimatedVisibility",
            tree,
        )
    }

    /**
     * The informational state, and the branch-order proof in the same tree: `wasUsingSharedInstance` with
     * the shared instance offline selects the gone copy at `:247` even though `isUsingSharedInstance` is
     * still true, so the client body, the bullets and the RPC row — everything the client branch would have
     * drawn — must be missing.
     */
    @Test
    fun informationalState_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = true,
            isUsingSharedInstance = true,
            sharedInstanceOnline = false,
            wasUsingSharedInstance = true,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_gone),
            resText(R.string.settings_shared_gone_body),
            resText(R.string.settings_shared_gone_note),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_shared_client_body),
            resText(R.string.settings_shared_own_body),
            resText(R.string.settings_shared_bullet_interfaces),
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_rpc_key_label),
            resText(R.string.settings_shared_save),
            ROLE_SWITCH,
        )
        assertSnapshot(
            "SharedInstanceBannerCard-informationalState",
            "expanded banner in the informational state (wasUsingSharedInstance true, shared instance " +
                "offline, isUsingSharedInstance still true): 'Shared Instance No Longer Available' header " +
                "plus the gone body and note, with no toggle row and no RPC key row — the informational " +
                "branch wins over the client branch",
            tree,
        )
    }

    /**
     * The hosting state (python backend acting as the shared master): a different header, its own body, and
     * a 'Copy access configuration' button instead of the toggle row.
     */
    @Test
    fun hostingInstance_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, isHostingSharedInstance = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_hosting),
            resText(R.string.settings_shared_hosting_body),
            resText(R.string.settings_shared_copy_config),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_rpc_key_label),
            resText(R.string.settings_shared_client_body),
            resText(R.string.settings_shared_conflict_body),
            ROLE_SWITCH,
        )
        assertSnapshot(
            "SharedInstanceBannerCard-hostingInstance",
            "expanded banner while Columba hosts the shared instance: 'Hosting Shared Instance' header, the " +
                "hosting body and the 'Copy access configuration' button, with no toggle row and no RPC key " +
                "row",
            tree,
        )
    }

    /**
     * The precedence extreme: every flag the seam has set at once, including the two the Settings screen
     * would never report together. `isHostingShareInstanceConflict` is first in both `when` chains
     * (`:140`, `:232`), so this records the conflict copy and nothing else — a re-ordered chain in an
     * extracted `:ui` module lands here.
     */
    @Test
    fun conflictWinsEveryOtherState_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = true,
            isUsingSharedInstance = true,
            sharedInstanceOnline = true,
            wasUsingSharedInstance = true,
            isHostingSharedInstance = true,
            isHostingShareInstanceConflict = true,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_conflict),
            resText(R.string.settings_shared_conflict_body),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_shared_header_hosting),
            resText(R.string.settings_shared_header_gone),
            resText(R.string.settings_shared_header_connected),
            resText(R.string.settings_shared_header_own),
            resText(R.string.settings_shared_hosting_body),
            resText(R.string.settings_shared_gone_body),
            resText(R.string.settings_shared_client_body),
            resText(R.string.settings_shared_copy_config),
            resText(R.string.settings_shared_use_own),
            resText(R.string.settings_shared_save),
            ROLE_SWITCH,
        )
        assertSnapshot(
            "SharedInstanceBannerCard-conflictWinsEveryOtherState",
            "expanded banner with every state flag true (conflict + hosting + client + wasUsing + shared " +
                "online): only the 'Sharing Conflict' header and its body are drawn, proving the conflict " +
                "branch is first in the header and body chains",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean,
        isUsingSharedInstance: Boolean = false,
        rpcKey: String? = null,
        wasUsingSharedInstance: Boolean = false,
        sharedInstanceOnline: Boolean = false,
        isHostingSharedInstance: Boolean = false,
        isHostingShareInstanceConflict: Boolean = false,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    SharedInstanceBannerCard(
                        isExpanded = isExpanded,
                        isUsingSharedInstance = isUsingSharedInstance,
                        rpcKey = rpcKey,
                        wasUsingSharedInstance = wasUsingSharedInstance,
                        sharedInstanceOnline = sharedInstanceOnline,
                        isHostingSharedInstance = isHostingSharedInstance,
                        isHostingShareInstanceConflict = isHostingShareInstanceConflict,
                        onExpandToggle = {},
                        onTogglePreferOwnInstance = {},
                        onRpcKeyChange = {},
                        onCopyAccessConfiguration = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the [expected]
     * strings the state is supposed to expose, not just an empty scaffold.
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

    /**
     * The other half of that guard: a state whose branch did not run must be named by what it lacks, or the
     * golden would accept a tree that renders every branch at once.
     */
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

    /**
     * Record-or-compare against `app/src/test/resources/semantics/<name>.txt`, header line included — the
     * `# <state>` line is part of the golden, so a re-record that changes the described state changes the
     * file byte-for-byte and shows up in review.
     */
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
        assertTrue(
            "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
                "against nothing and passes vacuously. Delete the file and re-record.",
            file.length() > 0L,
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** The literal the printer emits for the card's `Switch`, used to pin its presence structurally. */
        private const val ROLE_SWITCH = "Role = 'Switch'"

        /** Stands in for a Sideband RPC key; only its presence in the field is characterized. */
        private const val RPC_KEY_VALUE = "harness-rpc-key-0123456789abcdef"
    }
}
