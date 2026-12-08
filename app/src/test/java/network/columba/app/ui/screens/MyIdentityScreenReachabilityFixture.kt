package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel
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

    protected fun viewModelPair(): Pair<SettingsViewModel, DebugViewModel> {
        val settingsViewModel = mockk<SettingsViewModel>()
        every { settingsViewModel.state } returns MutableStateFlow(SettingsState(displayName = "Node-42", defaultDisplayName = "Node-42"))
        val debugViewModel = mockk<DebugViewModel>()
        every { debugViewModel.identityHash } returns MutableStateFlow<String?>("7f3a9c11d0e4b28a")
        every { debugViewModel.destinationHash } returns MutableStateFlow<String?>("lxa5demo0lxdst0000000000000000000000000000")
        every { debugViewModel.publicKey } returns MutableStateFlow<ByteArray?>(byteArrayOf(0x0d, 0x2b))
        every { debugViewModel.qrCodeData } returns MutableStateFlow<String?>("columba://add?hash=7f3a9c11d0e4b28a")
        return settingsViewModel to debugViewModel
    }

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
