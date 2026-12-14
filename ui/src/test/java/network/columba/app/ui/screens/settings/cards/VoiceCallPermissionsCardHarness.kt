package network.columba.app.ui.screens.settings.cards

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertTrue
import network.columba.app.ui.R

/**
 * The permission flags [VoiceCallPermissionsCard] renders, spelled as a state
 * object shared by the characterization layers of issue 134 (plan
 * `.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * After the platform-access hoist the card is pure state + callbacks: it no
 * longer reads the OS or `CallNotificationHelper` itself. This object is what
 * the :app binding would poll and pass in; tests flip its flags and re-render.
 * The poll timing and the settings intents the binding starts are pinned by
 * `VoiceCallPermissionsCardBindingTest`, which owns the real helper seam.
 *
 * Named without a `Test` suffix on purpose (plan §0 rule 11): CI derives shard
 * membership from the file name pattern, so a rig in a test-suffixed file would
 * never run.
 */
class VoiceCallPermissionsCardState {
    var micGranted: Boolean = false
    var overlayGranted: Boolean = false
    var fullScreenGranted: Boolean = false

    companion object {
        /**
         * Distinct actions rather than the framework's, so a binding-layer
         * assertion that "the overlay row's intent was started" cannot be
         * satisfied by the app-details intent the binding builds itself.
         */
        val OVERLAY_SETTINGS_INTENT =
            Intent("network.columba.harness.OVERLAY_SETTINGS").apply {
                data = Uri.parse("package:harness-overlay")
            }

        val FULL_SCREEN_SETTINGS_INTENT =
            Intent("network.columba.harness.FULL_SCREEN_INTENT_SETTINGS").apply {
                data = Uri.parse("package:harness-fullscreen")
            }
    }
}

/**
 * [VoiceCallPermissionsCard]'s callbacks, each recording the argument it was
 * given, so a wrong value fails as loudly as a missing call (the house fixture
 * idiom, `LocationSharingCardHarness.kt:60-123`).
 */
class VoiceCallPermissionsCardRecorder {
    val expansionRequests = mutableListOf<Boolean>()
    val allowVoiceCallsRequests = mutableListOf<Boolean>()
    val microphoneGrants = mutableListOf<Unit>()
    val overlayGrants = mutableListOf<Unit>()
    val fullScreenGrants = mutableListOf<Unit>()

    @Composable
    fun Card(
        isExpanded: Boolean = true,
        allowVoiceCalls: Boolean = true,
        permissions: VoiceCallPermissionsCardState = VoiceCallPermissionsCardState(),
        isCheckingStatus: Boolean = false,
    ) {
        VoiceCallPermissionsCard(
            isExpanded = isExpanded,
            onExpandedChange = { expansionRequests += it },
            allowVoiceCalls = allowVoiceCalls,
            onAllowVoiceCallsChange = { allowVoiceCallsRequests += it },
            micGranted = permissions.micGranted,
            overlayGranted = permissions.overlayGranted,
            fullScreenGranted = permissions.fullScreenGranted,
            isCheckingStatus = isCheckingStatus,
            onGrantMicrophone = { microphoneGrants += Unit },
            onGrantOverlay = { overlayGrants += Unit },
            onGrantFullScreen = { fullScreenGrants += Unit },
        )
    }
}

/** Any of the card's per-row `Open Settings` buttons — all three rows share one label. */
fun voiceCallPermActionButton(): SemanticsMatcher =
    hasClickAction() and hasText(harnessResText(R.string.settings_voice_open_settings), substring = false)

/**
 * The card's `Open Settings` buttons, topmost first.
 *
 * Position rather than label is the only way to address them: microphone, overlay and full-screen rows all
 * carry the same button text (`VoiceCallPermissionsCard.kt:312-321`), and the row order is production
 * order — mic, overlay, full-screen (`:242-279`). A row that moved or disappeared shows up as a mismatched
 * action on the index, which is a behavior change, not a false alarm.
 */
fun voiceCallPermActionButtonsByPosition(provider: SemanticsNodeInteractionsProvider): List<SemanticsNodeInteraction> {
    val matches = provider.onAllNodes(voiceCallPermActionButton())
    val found = matches.fetchSemanticsNodes().size
    return (0 until found)
        .map { index -> matches[index] to matches[index].getUnclippedBoundsInRoot().top }
        .sortedBy { (_, top) -> top }
        .map { (interaction, _) -> interaction }
}

// MIGRATED-COPY of app/src/test/java/network/columba/app/ui/screens/settings/cards/LocationSharingCardHarness.kt
// (assertSemanticsSnapshot / harnessRecordRequested / semanticsSnapshotFile);
// dedupe in cleanup wave. The path below resolves the :ui module's semantics dir.

/**
 * Record-or-compare against `ui/src/test/resources/semantics/<name>.txt`, header line
 * included — the `# <state>` line is part of the golden, so a re-record that changes the
 * described state changes the file byte-for-byte and shows up in review.
 */
fun assertSemanticsSnapshot(
    name: String,
    state: String,
    tree: String,
) {
    val file = semanticsSnapshotFile(name)
    val contents = "# $state\n${tree.trimEnd()}\n"
    if (harnessRecordRequested()) {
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
    org.junit.Assert.assertEquals(
        "Semantics tree differs from snapshot '$name' " +
            "(re-record with -PrecordTexts if the change is intentional)",
        file.readText(Charsets.UTF_8).trim(),
        contents.trim(),
    )
}

/** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
fun harnessRecordRequested(): Boolean {
    val value = System.getProperty("recordTexts").orEmpty()
    return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
}

/** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
fun semanticsSnapshotFile(name: String): File {
    var dir = File("").absoluteFile
    while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
        dir = dir.parentFile
    }
    listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
        .map { File(dir, it) }
        .firstOrNull { it.isDirectory }
        ?.let { return File(it, "$name.txt") }
    return File(dir, "ui/src/test/resources/semantics/$name.txt")
}

/** Application string, so tests name string resources instead of copying prose. */
fun harnessResText(
    id: Int,
    vararg args: Any,
): String =
    ApplicationProvider
        .getApplicationContext<Application>()
        .getString(id, *args)

/**
 * Guards against a snapshot that captured the wrong root: the tree must still name the
 * [expected] strings the state is supposed to expose, not just an empty scaffold.
 */
fun assertTreeHasContent(
    tree: String,
    vararg expected: String,
) {
    val missing = expected.filterNot { tree.contains(it) }
    assertTrue(
        "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
        missing.isEmpty(),
    )
}

fun assertTreeLacksContent(
    tree: String,
    vararg forbidden: String,
) {
    val present = forbidden.filter { tree.contains(it) }
    assertTrue(
        "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
        present.isEmpty(),
    )
}
