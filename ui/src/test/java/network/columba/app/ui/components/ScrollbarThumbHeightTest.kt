package network.columba.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollbarThumbHeightTest {
    @Test
    fun `short viewports cap the minimum at 90 percent of the available height`() {
        assertEquals(54.9f, scrollbarThumbHeight(0.1f, 61f, 60f), 0.001f)
        assertEquals(0f, scrollbarThumbHeight(0.1f, 0f, 60f), 0f)
    }

    @Test
    fun `normal viewports retain minimum proportional and maximum thumb heights`() {
        assertEquals(60f, scrollbarThumbHeight(0.1f, 200f, 60f), 0f)
        assertEquals(100f, scrollbarThumbHeight(0.5f, 200f, 60f), 0f)
        assertEquals(180f, scrollbarThumbHeight(0.95f, 200f, 60f), 0f)
    }
}
