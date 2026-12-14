package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.MyIdentityState
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C fixture for [MyIdentityScreen] (issue 086): renders the real screen over both
 * ViewModel seams in the default shape (custom name set, no custom icon, hashes present, QR
 * generated, advanced collapsed) and pins the reachability contract: the top-bar back arrow
 * sits inside the harness window without scrolling, and the screen's two primary actions —
 * `View QR Code` in the first card and, as the last content row, the advanced-section toggle —
 * become window-intersecting after scrolling to them.
 */
abstract class MyIdentityScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun defaultState(): MyIdentityState =
        MyIdentityState(
            displayName = "Node-42",
            defaultDisplayName = "Node-42",
            identityHash = "7f3a9c11d0e4b28a",
            destinationHash = "lxa5demo0lxdst0000000000000000000000000000",
            publicKey = byteArrayOf(0x0d, 0x2b),
            qrCodeData = "columba://add?hash=7f3a9c11d0e4b28a",
        )

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        val viewQr = composeRule.onNodeWithText(resText(R.string.identity_view_qr))
        viewQr.performScrollTo()
        assertWithinWindow(viewQr)
        val advancedToggle = composeRule.onNodeWithText(resText(R.string.identity_show_advanced))
        advancedToggle.performScrollTo()
        assertWithinWindow(advancedToggle)
    }
}
