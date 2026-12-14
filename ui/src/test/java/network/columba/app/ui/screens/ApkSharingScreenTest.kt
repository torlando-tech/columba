package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.ApkSharingSeam
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.ApkSharingState
import network.columba.app.viewmodel.SharingMode
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ApkSharingScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun createMockViewModel(state: ApkSharingState = ApkSharingState()): ApkSharingSeam = ApkSharingSeam(state)

    private fun resText(id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    // ========== Top Bar Tests ==========

    @Test
    fun `displays Share Columba title in top bar`() {
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.settings_share_columba_title)).assertIsDisplayed()
    }

    @Test
    fun `back button invokes navigation callback`() {
        var navigatedBack = false
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = { navigatedBack = true },
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.back)).assertDoesNotExist()
        // Back button is an icon button with content description
        composeTestRule.onNodeWithText(resText(R.string.settings_share_columba_title)).assertIsDisplayed()
    }

    // ========== Loading State Tests ==========

    @Test
    fun `shows starting message when server is not running and no error`() {
        val viewModel = createMockViewModel(ApkSharingState())

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_starting_server)).assertIsDisplayed()
    }

    @Test
    fun `displays Share via WiFi header`() {
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_via_wifi)).assertIsDisplayed()
    }

    // ========== Error State Tests ==========

    @Test
    fun `displays error message when present`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(errorMessage = UiMessage.Raw("No WiFi connection detected.")),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText("No WiFi connection detected.").assertIsDisplayed()
    }

    @Test
    fun `does not show QR code when error is present`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(errorMessage = UiMessage.Raw("Some error")),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_scan_qr)).assertDoesNotExist()
    }

    // ========== Server Running State Tests ==========

    @Test
    fun `displays QR code instructions when server is running`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.1.100:8080",
                    localIp = "192.168.1.100",
                    apkSizeBytes = 10_000_000,
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_scan_qr)).assertIsDisplayed()
    }

    @Test
    fun `displays download URL when server is running`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.1.100:8080",
                    localIp = "192.168.1.100",
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText("http://192.168.1.100:8080").assertExists()
    }

    @Test
    fun `displays APK size when server is running`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.1.100:8080",
                    localIp = "192.168.1.100",
                    apkSizeBytes = 15_728_640, // 15 MB
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_apk_size, 15.0)).assertExists()
    }

    @Test
    fun `does not display APK size when zero`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.1.100:8080",
                    localIp = "192.168.1.100",
                    apkSizeBytes = 0,
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule
            .onNodeWithText(resText(R.string.apk_sharing_apk_size, 1.0).substringBefore(" 1.0"), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `displays instructions section when server is running`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.1.100:8080",
                    localIp = "192.168.1.100",
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_instructions)).assertExists()
        composeTestRule
            .onNodeWithText(resText(R.string.apk_sharing_instr_wifi_1), substring = true)
            .assertExists()
    }

    @Test
    fun `displays all four instruction steps`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.1.100:8080",
                    localIp = "192.168.1.100",
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_instruction_step, 1, resText(R.string.apk_sharing_instr_wifi_1)), substring = true).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_instruction_step, 2, resText(R.string.apk_sharing_instr_wifi_2)), substring = true).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_instruction_step, 3, resText(R.string.apk_sharing_instr_wifi_3)), substring = true).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_instruction_step, 4, resText(R.string.apk_sharing_instr_download_install)), substring = true).assertExists()
    }

    // ========== Alternative Sharing Section Tests ==========

    @Test
    fun `displays alternative sharing section`() {
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_or_share)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_share_via)).assertIsDisplayed()
    }

    @Test
    fun `displays sharing method description`() {
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule
            .onNodeWithText(resText(R.string.apk_sharing_alt_share_desc))
            .assertIsDisplayed()
    }

    @Test
    fun `share button click does not crash when intent is null`() {
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        // Clicking share when createShareIntent returns null should not crash
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_share_via)).performClick()
        // UI should remain intact after the click
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_share_via)).assertIsDisplayed()
    }

    // ========== Harness Layer B additions (plan §1): callbacks and guarded branches ==========
    //
    // Every assertion above reads text out of the tree; none of them drives the screen's own
    // callbacks. `onNavigateBack` was never invoked, the whole hotspot branch (fallback button,
    // permission card, disclosure sheet, starting spinner, two-step QR rendering) was untested,
    // and the share button was only exercised on its null-intent path.

    @Test
    fun `back arrow invokes navigation callback`() {
        var navigatedBack = false
        val viewModel = createMockViewModel()

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = { navigatedBack = true },
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.back))
            .performClick()

        assertTrue(
            "the top bar back arrow must drive onNavigateBack; without it the user cannot leave the screen",
            navigatedBack,
        )
    }

    @Test
    fun `share button with a real intent opens the chooser`() {
        val apkUri = Uri.parse("content://provider/apk/network.columba.app.apk")
        val shareIntent =
            Intent(Intent.ACTION_SEND)
                .setType("application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_STREAM, apkUri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val viewModel = createMockViewModel().apply {
            shareIntentToReturn = shareIntent
        }

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_share_via)).performClick()

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("the share button must start the chooser when the VM supplies an intent", started)
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        // `Intent.createChooser(target, title)` parks the payload in EXTRA_INTENT
        // (EXTRA_INITIAL_INTENTS is only for the three-argument overload), so this is the
        // assertion that proves the chooser carries the APK share rather than being empty.
        val payload = started.getParcelableExtra(Intent.EXTRA_INTENT) as Intent?
        assertNotNull("the chooser must carry the share intent, not just an empty chooser", payload)
        assertEquals(Intent.ACTION_SEND, payload?.action)
        assertEquals("application/vnd.android.package-archive", payload?.type)
        // The APK payload and the transient read grant must survive into the chooser's inner
        // intent — a screen that dropped the uri or the flag would leave every receiver unable
        // to open the APK even though the action/type above still match.
        assertEquals(apkUri, payload?.getParcelableExtra(Intent.EXTRA_STREAM))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, payload?.flags?.and(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        // The chooser title constant is not in the public SDK; the extra name is stable.
        assertEquals(
            resText(R.string.settings_share_columba_apk),
            started.getStringExtra("android.intent.extra.TITLE"),
        )
    }

    @Test
    fun `hotspot starting state shows its own progress message`() {
        val viewModel = createMockViewModel(ApkSharingState(isHotspotStarting = true))

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        // The spinner branch must win over the plain "starting server" text: the hotspot path
        // is a different wait, and a user told to wait for the wrong thing cannot tell a stuck
        // hotspot from a stuck server.
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_starting_hotspot)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_starting_server)).assertDoesNotExist()
    }

    @Test
    fun `no-wifi error offers the hotspot fallback`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(errorMessage = UiMessage.Raw("No WiFi connection detected.")),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_no_wifi_hint)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_start_hotspot)).assertIsDisplayed()
    }

    @Test
    fun `start hotspot button starts sharing directly when no permission is required`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(errorMessage = UiMessage.Raw("No WiFi connection detected.")),
            ).apply {
                permissions = emptyArray()
                }

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_start_hotspot)).performClick()

        assertEquals(1, viewModel.startHotspotCalls)
        composeTestRule
            .onNodeWithText(resText(R.string.location_hotspot_title))
            .assertDoesNotExist()
    }

    @Test
    fun `start hotspot button discloses the location rationale before asking`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(errorMessage = UiMessage.Raw("No WiFi connection detected.")),
            ).apply {
                permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_start_hotspot)).performClick()

        // On 11-12 hotspot creation implies location permission; the disclosure must come
        // before the system dialog, so the user is never asked for a permission the app
        // says it does not use.
        composeTestRule.onNodeWithText(resText(R.string.location_hotspot_title)).assertIsDisplayed()
        assertEquals(0, viewModel.startHotspotCalls)
    }

    @Test
    fun `permission card grant button runs the same disclosure path`() {
        val viewModel =
            createMockViewModel(ApkSharingState(needsHotspotPermission = true)).apply {
                permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_permission_needed)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_grant_permission)).performClick()

        composeTestRule.onNodeWithText(resText(R.string.location_hotspot_title)).assertIsDisplayed()
        assertEquals(1, viewModel.permissionQueries)
    }

    @Test
    fun `hotspot mode renders two-step qr labels credentials and hotspot instructions`() {
        val viewModel =
            createMockViewModel(
                ApkSharingState(
                    isServerRunning = true,
                    downloadUrl = "http://192.168.43:8080",
                    sharingMode = SharingMode.HOTSPOT,
                    hotspotSsid = "ColumbaShare",
                    hotspotPassword = "hunter2hunter2",
                ),
            )

        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                state = viewModel.state,
                hotspotSupported = true,
                getRequiredHotspotPermissions = viewModel::requiredPermissions,
                createShareIntent = viewModel::createIntent,
                onStartHotspotSharing = viewModel::startHotspot,
                onHotspotPermissionGranted = viewModel::permissionGranted,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.apk_sharing_via_hotspot)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(
                resText(R.string.apk_sharing_step, 1, resText(R.string.apk_sharing_step_connect_hotspot)),
                substring = true,
            ).assertExists()
        composeTestRule
            .onNodeWithText(
                resText(R.string.apk_sharing_step, 2, resText(R.string.apk_sharing_step_download)),
                substring = true,
            ).assertExists()
        // Manual-entry fallback: a phone that cannot scan still needs the credentials.
        composeTestRule
            .onNodeWithText(
                resText(R.string.apk_sharing_network_password, "ColumbaShare", "hunter2hunter2"),
                substring = true,
            ).assertExists()
        composeTestRule
            .onNodeWithText(
                resText(R.string.apk_sharing_instruction_step, 1, resText(R.string.apk_sharing_instr_hotspot_1)),
                substring = true,
            ).assertExists()
        // WiFi-only step 3 (join the network) must not leak into the hotspot instruction list.
        composeTestRule
            .onNodeWithText(resText(R.string.apk_sharing_instr_wifi_3), substring = true)
            .assertDoesNotExist()
    }
}
