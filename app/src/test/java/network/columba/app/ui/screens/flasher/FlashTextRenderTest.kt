package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.rns.host.R
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-B contract tests for [asString], the `@Composable` edge resolver that maps a
 * [FlashText] carried by the `:rns-host` flasher contract to display text.
 *
 * The function has no UI of its own (it returns a `String`), so there is no semantics
 * node tree to snapshot (Layer A) and no font-scale / landscape layout surface to
 * assert (Layer C). The entire contract is the sealed-branch mapping and the
 * positional format-arg forwarding that `@Suppress("SpreadOperator")` guards. It is
 * exercised inside a real composition so `stringResource` resolves against the merged
 * rns-host resource table, exactly as the flasher screens call it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashTextRenderTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Runs [text] through [asString] in a live composition and returns the result. */
    private fun render(text: FlashText): String {
        var result: String? = null
        composeRule.setContent { result = text.asString() }
        composeRule.waitForIdle()
        return result ?: error("asString() produced no result")
    }

    @Test
    fun raw_passesTextThroughUnchanged() {
        assertEquals("exception: link down", render(FlashText.Raw("exception: link down")))
    }

    @Test
    fun raw_passesEmptyStringThroughUnchanged() {
        assertEquals("", render(FlashText.Raw("")))
    }

    @Test
    fun resource_withoutArgs_resolvesPlainString() {
        assertEquals(
            "Parsing firmware package...",
            render(FlashText.Resource(R.string.flash_parsing_package)),
        )
    }

    @Test
    fun resource_forwardsSinglePositionalArg() {
        assertEquals(
            "Configuring 8 MiB flash...",
            render(FlashText.Resource(R.string.esptool_configuring_flash, listOf(8))),
        )
    }

    @Test
    fun resource_forwardsMultipleArgsInDeclaredOrder() {
        // %1$d then %2$s: a single-arg swap or a dropped spread of `args` breaks order,
        // so this pins the whole `args.toTypedArray()` spread, not just its presence.
        assertEquals(
            "Failed to configure 4 MiB SPI flash: timeout",
            render(FlashText.Resource(R.string.esptool_configure_flash_failed, listOf(4, "timeout"))),
        )
    }
}
