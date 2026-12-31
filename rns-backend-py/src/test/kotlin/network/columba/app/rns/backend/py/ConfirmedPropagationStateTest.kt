package network.columba.app.rns.backend.py

import network.columba.app.rns.api.model.PropagationState
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfirmedPropagationStateTest {
    @Test
    fun `missing count is pending while a real zero completes retrieval`() {
        val complete = PropagationState.STATE_COMPLETE
        assertEquals(PropagationState.STATE_RESPONSE_RECEIVED, confirmedPropagationState(complete, null))
        assertEquals(complete, confirmedPropagationState(complete, 0))
        assertEquals(complete, confirmedPropagationState(complete, 5))
    }

    @Test
    fun `raw failure codes and idle survive a missing count`() {
        for (code in listOf(0, 0xf0, 0xf1, 0xf2, 0xf3, 0xf4, 0xfe)) {
            assertEquals(code, confirmedPropagationState(code, null))
        }
    }
}
