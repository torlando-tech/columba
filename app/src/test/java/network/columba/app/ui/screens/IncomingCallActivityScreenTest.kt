package network.columba.app.ui.screens

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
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

/**
 * Layer B for [IncomingCallActivityScreen] (issue 048): the whole callback
 * contract of the callback-driven variant the lightweight `IncomingCallActivity`
 * hosts — Decline passes straight through to `onDecline`; Answer is gated on
 * `RECORD_AUDIO` (granted → `onAnswer`, denied → the system permission request
 * starts with nothing answered, a granted result then answers, a denied result
 * leaves the screen ringing).
 *
 * Clicks use `performSemanticsAction(OnClick)`: with the fixed-padding layout
 * defect (see `findings/incoming-call-screen.md`) the squashed action row makes
 * touch injection land nowhere on short windows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingCallActivityScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun decline_invokesOnDecline() {
        var declined = 0
        render(onDecline = { declined++ })

        composeRule.onNodeWithContentDescription("Decline call").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals("Decline must invoke onDecline exactly once", 1, declined)
    }

    @Test
    fun answer_withMicPermissionInvokesOnAnswer() {
        grantMicPermission()
        var answered = 0
        render(onAnswer = { answered++ })

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals("Answer with RECORD_AUDIO granted must invoke onAnswer exactly once", 1, answered)
    }

    @Test
    fun answer_withoutMicPermissionRequestsRecordAudioAndDoesNotAnswer() {
        var answered = 0
        render(onAnswer = { answered++ })

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(
            "Answer with RECORD_AUDIO denied must not answer the call yet",
            0,
            answered,
        )
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("Answer with RECORD_AUDIO denied must launch the permission request", started)
        assertEquals(
            "android.content.pm.action.REQUEST_PERMISSIONS",
            started.intent.action,
        )
        val requested = started.intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")
        assertTrue(
            "the request must ask for RECORD_AUDIO, got ${requested?.contentToString()}",
            requested?.contentEquals(arrayOf(Manifest.permission.RECORD_AUDIO)) == true,
        )
    }

    @Test
    fun permissionGrantResult_answersCall() {
        var answered = 0
        render(onAnswer = { answered++ })

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)

        shadowOf(composeRule.activity)
            .callOnActivityResult(started.requestCode, Activity.RESULT_OK, permissionGrantResult())
        composeRule.waitForIdle()

        assertEquals("a granted permission result must complete the deferred answer", 1, answered)
    }

    @Test
    fun permissionDenyResult_leavesCallRinging() {
        var answered = 0
        var declined = 0
        render(onAnswer = { answered++ }, onDecline = { declined++ })

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull(started)

        shadowOf(composeRule.activity)
            .callOnActivityResult(started.requestCode, Activity.RESULT_CANCELED, Intent())
        composeRule.waitForIdle()

        assertEquals("a denied permission result must not answer the call", 0, answered)
        assertEquals("a denied permission result must not end the call either", 0, declined)
        composeRule.onNodeWithContentDescription("Answer call").assertExists()
    }

    private fun grantMicPermission() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    /**
     * Result data the platform permission dialog returns for a granted
     * RequestPermission (parseResult reads the grant-results extra).
     */
    private fun permissionGrantResult() =
        Intent().putExtra(
            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )

    private fun render(
        onAnswer: () -> Unit = {},
        onDecline: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                IncomingCallActivityScreen(
                    identityHash = IDENTITY_HASH,
                    callerName = "Alice",
                    onAnswer = onAnswer,
                    onDecline = onDecline,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}
