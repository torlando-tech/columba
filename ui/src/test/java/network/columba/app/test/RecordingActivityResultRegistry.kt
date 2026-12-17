// MIGRATED-COPY of app/src/test/java/network/columba/app/test/RecordingActivityResultRegistry.kt; dedupe in cleanup wave
package network.columba.app.test

import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.core.app.ActivityOptionsCompat

/**
 * An [ActivityResultRegistry] that records what a composable tried to launch instead of handing it
 * to an activity, so a UI test can name the contract and the input a screen sends to the system.
 *
 * A launcher callback never runs under Robolectric - there is no system dialog to answer - so the
 * observable half of a permission flow is what the screen *asks for*. Without this, a test can only
 * note the absence of a result, which a mutation that deletes the request entirely also satisfies.
 *
 * Provide it through
 * [androidx.activity.compose.LocalActivityResultRegistryOwner](https://developer.android.com/reference/kotlin/androidx/activity/compose/package-summary),
 * which is what `rememberLauncherForActivityResult` reads.
 */
class RecordingActivityResultRegistry : ActivityResultRegistry() {
    var launchedContract: ActivityResultContract<*, *>? = null
    var launchedInput: Any? = null

    override fun <I, O> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: ActivityOptionsCompat?,
    ) {
        launchedContract = contract
        launchedInput = input
    }
}

/** Hands a [RecordingActivityResultRegistry] to [androidx.activity.compose.LocalActivityResultRegistryOwner]. */
class RecordingActivityResultRegistryOwner(
    override val activityResultRegistry: RecordingActivityResultRegistry,
) : ActivityResultRegistryOwner
