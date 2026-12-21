package network.columba.app.viewmodel

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** A retained ViewModel may have overlapping navigation entries during a transition. */
internal class PresentationLifetime {
    private val owners = MutableStateFlow<Set<Any>>(emptySet())

    val visible = owners.map { it.isNotEmpty() }.distinctUntilChanged()

    fun setResumed(
        owner: Any,
        resumed: Boolean,
    ) {
        owners.update { if (resumed) it + owner else it - owner }
    }

    @Composable
    fun Bind() {
        LifecycleResumeEffect(this) {
            val token = Any()
            setResumed(token, true)
            onPauseOrDispose { setResumed(token, false) }
        }
    }

    /** Background demand is reserved for shared-instance failure recovery. */
    suspend fun repeatWhileVisible(
        sharedInstanceState: StateFlow<SettingsState>? = null,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        val recoveryRequired = sharedInstanceState?.map { it.isSharedInstance } ?: flowOf(false)
        owners
            .combine(recoveryRequired) { active, recovery -> active.isNotEmpty() || recovery }
            .distinctUntilChanged()
            .collectLatest { needed ->
                if (needed) coroutineScope(block)
            }
    }
}
