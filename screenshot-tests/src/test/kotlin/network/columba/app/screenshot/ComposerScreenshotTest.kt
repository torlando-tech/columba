package network.columba.app.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import network.columba.app.ui.screens.MessageInputBar
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Rule
import org.junit.Test

/**
 * Renders the conversation composer so layout changes can be eyeballed without a
 * device or emulator.
 *
 * Record: `./gradlew :screenshot-tests:recordPaparazziDebug`
 * Verify: `./gradlew :screenshot-tests:verifyPaparazziDebug`
 */
class ComposerScreenshotTest {
    /** 411 x 891 dp reference phone viewport (1080 px @ 420 dpi). */
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(
            screenWidth = 1080,
            screenHeight = 2340,
            xdpi = 420,
            ydpi = 420,
        ),
    )

    @Test
    fun composerLongDraft_light() {
        snapshotDraft(LONG_DRAFT, darkTheme = false)
    }

    @Test
    fun composerEmpty_light() {
        snapshotDraft("", darkTheme = false)
    }

    @Test
    fun composerLongDraft_dark() {
        snapshotDraft(LONG_DRAFT, darkTheme = true)
    }

    private fun snapshotDraft(
        messageText: String,
        darkTheme: Boolean,
    ) {
        paparazzi.snapshot {
            ColumbaTheme(darkTheme = darkTheme) {
                // Mirror a real screen: background fills the viewport, composer
                // sits at the bottom edge.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    MessageInputBar(
                        messageText = messageText,
                        onMessageTextChange = {},
                        onSendClick = {},
                        onAttachmentPanelToggle = {},
                    )
                }
            }
        }
    }

    private companion object {
        const val LONG_DRAFT =
            "That ridge camp was further than the map suggested, " +
                "but the dawn view made the climb worth it."
    }
}
