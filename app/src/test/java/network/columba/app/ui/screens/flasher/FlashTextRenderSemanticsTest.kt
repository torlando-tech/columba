package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.rns.host.R
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Golden of [asString] — the seam that turns a [FlashText] carried by the flasher contract into the
 * text the flasher screens show.
 *
 * `FlashTextRender` is a `@Composable` extension returning a `String`, so it has no node tree of its
 * own: the golden renders one row per variant, which is exactly how the flasher screens put it on
 * screen (`Text(state.flashMessage?.asString() ?: "")` in `RNodeFlasherScreen` / `PyxisUpdaterScreen`).
 * That pins both halves of the contract at once: the `Resource` row is resolved through the merged
 * resources with its format args applied, the `Raw` row appears character-for-character.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashTextRenderSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun resourceAndRawVariants() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    Text(
                        FlashText
                            .Resource(
                                R.string.esptool_configure_flash_failed,
                                listOf(16, "device busy"),
                            ).asString(),
                    )
                    Text(FlashText.Raw("esptool: invalid magic byte 0xE9").asString())
                }
            }
        }
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "FlashTextRender-resourceAndRaw",
            state = "one row resolved from a two-arg resource, one row of raw exception text",
            tree = tree,
        )
        composeRule.onNodeWithText("Failed to configure 16 MiB SPI flash: device busy").assertIsDisplayed()
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }
}
