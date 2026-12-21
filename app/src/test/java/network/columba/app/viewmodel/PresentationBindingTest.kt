package network.columba.app.viewmodel

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PresentationBindingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private class Entry : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @Test
    fun retainedAndReplacedEntryOnlyOwnsWorkWhileResumed() {
        val lifetime = PresentationLifetime()
        val entry = mutableStateOf<Entry?>(Entry())
        var starts = 0
        var active = 0
        compose.setContent {
            LaunchedEffect(lifetime) {
                lifetime.repeatWhileVisible {
                    starts++
                    active++
                    try {
                        awaitCancellation()
                    } finally {
                        active--
                    }
                }
            }
            entry.value?.let {
                CompositionLocalProvider(LocalLifecycleOwner provides it) {
                    lifetime.Bind()
                }
            }
        }

        fun move(state: Lifecycle.State) {
            compose.runOnIdle { entry.value!!.lifecycle.currentState = state }
            compose.waitForIdle()
        }

        move(Lifecycle.State.RESUMED)
        assertEquals(1, active)
        move(Lifecycle.State.STARTED)
        assertEquals(0, active)
        move(Lifecycle.State.RESUMED)
        assertEquals(2, starts)
        move(Lifecycle.State.DESTROYED)
        assertEquals(0, active)
        compose.runOnIdle { entry.value = Entry() }
        move(Lifecycle.State.RESUMED)
        assertEquals(1, active)
        compose.runOnIdle { entry.value = null }
        compose.waitForIdle()
        assertEquals(0, active)
    }
}
