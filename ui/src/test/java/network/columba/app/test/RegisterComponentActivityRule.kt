// MIGRATED-COPY of app/src/test/java/network/columba/app/test/RegisterComponentActivityRule.kt; dedupe in cleanup wave
package network.columba.app.test

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.robolectric.Shadows.shadowOf

/**
 * JUnit Rule that registers ComponentActivity with Robolectric's ShadowPackageManager.
 *
 * This is required for Compose UI tests using `createComposeRule()` with Robolectric,
 * as the activity must be registered before the Compose test rule tries to launch it.
 *
 * Usage:
 * ```
 * private val registerActivityRule = RegisterComponentActivityRule()
 * private val composeRule = createComposeRule()
 *
 * @get:Rule
 * val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)
 *
 * // Access composeRule via a getter
 * val composeTestRule get() = composeRule
 * ```
 */
class RegisterComponentActivityRule : TestWatcher() {
    override fun starting(description: Description?) {
        resetComposeAndroidUiDispatcher()
        val application = ApplicationProvider.getApplicationContext<Application>()
        val shadowPackageManager = shadowOf(application.packageManager)
        val activityInfo =
            ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = application.packageName
            }
        shadowPackageManager.addOrUpdateActivity(activityInfo)
    }
}

/**
 * Compose UI's `AndroidUiDispatcher.Main` is a process-wide singleton created on first
 * use and never reset. Robolectric rebuilds the main looper's message queue between
 * tests, so a dispatch posted near a test's end is silently dropped while the
 * dispatcher's `scheduledTrampolineDispatch` flag stays `true`. Every later test in the
 * same fork then finds `dispatch()` queueing runnables without ever posting them, and
 * anything collecting on this dispatcher stalls forever. The visible victim is
 * paging-compose: `collectAsLazyPagingItems` collects on this dispatcher, so the
 * initial `PagingSource.load` never runs and the list renders permanently empty —
 * MessagingScreenFontScaleTest/MessagingScreenLandscapeTest fail with
 * "could not find any node that satisfies: (CollectionInfo is defined)" whenever they
 * share a fork with a test that leaves a dispatch pending (wave B screen 3 findings).
 *
 * The singleton is bound to the one main `Looper` Robolectric reuses for the whole
 * fork, so instead of replacing it, clear its stuck scheduling state: unschedule the
 * trampoline and frame dispatches and drop the orphaned runnables of the finished
 * test. The next `dispatch()` posts normally again.
 */
private fun resetComposeAndroidUiDispatcher() {
    runCatching {
        val dispatcherClass = Class.forName("androidx.compose.ui.platform.AndroidUiDispatcher")
        val mainDelegate = dispatcherClass.getDeclaredField("Main\$delegate").apply { isAccessible = true }
        val lazyMain = mainDelegate.get(null)
        val valueField = lazyMain.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        var ctx: Any? = valueField.get(lazyMain)
        var dispatcher: Any? = null
        while (ctx != null) {
            val fields = ctx.javaClass.declaredFields.apply { forEach { it.isAccessible = true } }
            val left = fields.firstOrNull { it.name == "left" }?.get(ctx)
            val element = fields.firstOrNull { it.name == "element" }?.get(ctx)
            if (element != null && element.javaClass.name == dispatcherClass.name) { dispatcher = element; break }
            ctx = if (ctx.javaClass.name == "kotlin.coroutines.CombinedContext") left else null
        }
        if (dispatcher != null) {
            for (flagName in listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch")) {
                dispatcherClass
                    .getDeclaredField(flagName)
                    .apply { isAccessible = true }
                    .set(dispatcher, false)
            }
            val pending =
                dispatcherClass
                    .getDeclaredField("toRunTrampolined")
                    .apply { isAccessible = true }
                    .get(dispatcher) as kotlin.collections.ArrayDeque<*>
            pending.clear()
        }
    }
}
