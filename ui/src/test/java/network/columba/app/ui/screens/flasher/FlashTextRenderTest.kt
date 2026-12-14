package network.columba.app.ui.screens.flasher

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.rns.host.R
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Contract of [asString] — the seam every flasher screen relies on to display a [FlashText].
 *
 * The flashers never embed English display text (i18n ticket 04): they emit a `@StringRes` id plus
 * positional args, or [FlashText.Raw] for exception text passed through from an app-side catch
 * block. So the seam has exactly two behaviors, and each is pinned as it surfaces in the UI rather
 * than as a returned string:
 * - a resource resolves to its text **with the format args applied in order** — dropping them would
 *   leave the user with "Failed to configure MiB SPI flash" and no size or cause;
 * - raw text appears character-for-character and is never reinterpreted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class FlashTextRenderTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun rawTextIsRenderedVerbatim() {
        assertRendered(
            FlashText.Raw("Traceback (most recent call last): bootloader hung"),
            "Traceback (most recent call last): bootloader hung",
        )
    }

    @Test
    fun rawTextIsNeverTreatedAsAResourceId() {
        assertRendered(FlashText.Raw("42"), "42")
    }

    @Test
    fun resourceWithoutArgsResolvesToItsText() {
        assertRendered(FlashText.Resource(R.string.flash_connecting_device), "Connecting to device...")
    }

    @Test
    fun resourceFormatArgsAreAppliedInOrder() {
        assertRendered(
            FlashText.Resource(R.string.esptool_configure_flash_failed, listOf(16, "device busy")),
            "Failed to configure 16 MiB SPI flash: device busy",
        )
    }

    private fun assertRendered(
        flash: FlashText,
        expected: String,
    ) {
        composeRule.setContent {
            MaterialTheme {
                Text(flash.asString())
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(expected).assertIsDisplayed()
    }
}
