package network.columba.app.ui.components

import android.app.Application
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.micron.MicronDocument
import network.columba.app.micron.MicronElement
import network.columba.app.micron.MicronLine
import network.columba.app.micron.MicronStyle
import network.columba.app.nomadnet.PartialManager
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.RenderingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [MicronPageContent].
 *
 * `MicronPageContentSelectionTest` already pins the selection container, the Enter key in
 * a text field and a link that sits alone on a line (the `ClickableText` string-annotation
 * path). What is untested is the rest of the callback surface:
 *
 * - the link rendered on a line that also carries form fields — a different branch that
 *   builds a `Modifier.clickable` Text, the branch whose absence once deleted the
 *   "Send Message" affordance on real pages;
 * - autolinked bare `https://` URLs, which no callback receives: the component itself
 *   fires `ACTION_VIEW`, so nothing else in the suite proves that path still works;
 * - checkbox and radio semantics plus the comma-joined value algebra they drive;
 * - the state key a partial renders from (`pid:<id>` when it has one, `pos:<line +
 *   lineIndexOffset>` when it does not).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MicronComposablesTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val linkCalls = mutableListOf<Pair<String, List<String>>>()

    private val fieldUpdates = mutableListOf<Pair<String, String>>()

    @Test
    fun formLineLinkClick_firesOnLinkClickWithDestinationAndFieldNames() {
        show(
            MicronDocument(
                lines =
                    listOf(
                        MicronLine(
                            elements =
                                listOf(
                                    MicronElement.Field(
                                        name = "username",
                                        defaultValue = "",
                                        width = 20,
                                        masked = false,
                                        style = MicronStyle(),
                                    ),
                                    MicronElement.Link(
                                        label = "Send",
                                        destination = "/page/submit",
                                        fieldNames = listOf("username"),
                                        style = MicronStyle(),
                                    ),
                                ),
                        ),
                    ),
            ),
        )

        composeRule.onNodeWithText("Send").performClick()

        assertEquals(1, linkCalls.size)
        assertEquals("/page/submit", linkCalls.single().first)
        assertEquals(listOf("username"), linkCalls.single().second)
    }

    @Test
    fun bareUrlInTextLineClick_opensViewIntentForTheUrl() {
        show(documentOfText("https://columba.network"))

        composeRule.onNodeWithText("https://columba.network").performTouchInput {
            down(Offset(2f, 2f))
            up()
        }
        composeRule.waitForIdle()

        val intent = shadowOf(application()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent?.action)
        assertEquals("https://columba.network", intent?.dataString)
    }

    @Test
    fun bareUrlWithNoSchemeClick_opensViewIntentWithTheHttpsScheme() {
        show(documentOfText("columba.network"))

        composeRule.onNodeWithText("columba.network").performTouchInput {
            down(Offset(2f, 2f))
            up()
        }
        composeRule.waitForIdle()

        val intent = shadowOf(application()).nextStartedActivity
        assertEquals("https://columba.network", intent?.dataString)
    }

    @Test
    fun bareUrlWithTrailingSlashClick_opensViewIntentIncludingTheSlash() {
        show(documentOfText("https://columba.network/ more"))

        composeRule.onNodeWithText("https://columba.network/ more").performTouchInput {
            down(Offset(2f, 2f))
            up()
        }
        composeRule.waitForIdle()

        val intent = shadowOf(application()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent?.action)
        assertEquals("https://columba.network/", intent?.dataString)
    }

    @Test
    fun plainTextLineClick_startsNothing() {
        show(documentOfText("nothing clickable here"))

        composeRule.onNodeWithText("nothing clickable here").performTouchInput {
            down(Offset(2f, 2f))
            up()
        }
        composeRule.waitForIdle()

        assertNull("a line with no link must not launch anything", shadowOf(application()).nextStartedActivity)
    }

    @Test
    fun checkbox_checkingAppendsItsValueToTheExistingSelection() {
        show(documentWithCheckbox(value = "yes", prechecked = false), formFields = mapOf("subscribe" to "news"))

        composeRule.onAllNodes(isToggleable())[0].assertIsOff().performClick()

        assertEquals(listOf("subscribe" to "news,yes"), fieldUpdates)
    }

    @Test
    fun checkbox_uncheckingRemovesOnlyItsOwnValue() {
        show(documentWithCheckbox(value = "yes", prechecked = false), formFields = mapOf("subscribe" to "yes,news"))

        composeRule.onAllNodes(isToggleable())[0].assertIsOn().performClick()

        assertEquals(listOf("subscribe" to "news"), fieldUpdates)
    }

    @Test
    fun checkbox_withNoFormStateAndPrechecked_rendersChecked() {
        show(documentWithCheckbox(value = "yes", prechecked = true))

        composeRule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    @Test
    fun radio_clickFiresOnFieldUpdateWithValue() {
        show(documentWithRadio(value = "blue", prechecked = false))

        composeRule.onAllNodes(IS_RADIO)[0].performClick()

        assertEquals(listOf("color" to "blue"), fieldUpdates)
    }

    @Test
    fun radio_withFormStateForAnotherValue_rendersUnselected() {
        show(documentWithRadio(value = "blue", prechecked = true), formFields = mapOf("color" to "green"))

        composeRule.onAllNodes(IS_RADIO)[0].assertIsNotSelected()
    }

    @Test
    fun radio_withFormStateForItsValue_rendersSelected() {
        show(documentWithRadio(value = "blue", prechecked = false), formFields = mapOf("color" to "blue"))

        composeRule.onAllNodes(IS_RADIO)[0].assertIsSelected()
    }

    @Test
    fun fieldWithoutFormState_rendersItsDefaultValue() {
        show(
            MicronDocument(
                lines =
                    listOf(
                        MicronLine(
                            elements =
                                listOf(
                                    MicronElement.Field(
                                        name = "username",
                                        defaultValue = "alice",
                                        width = 20,
                                        masked = false,
                                        style = MicronStyle(),
                                    ),
                                ),
                        ),
                    ),
            ),
            formFields = emptyMap(),
        )

        composeRule.onNodeWithText("alice").assertIsDisplayed()
    }

    @Test
    fun partialWithoutId_rendersFromPositionKeyIncludingLineIndexOffset() {
        show(
            MicronDocument(
                lines =
                    listOf(
                        MicronLine(elements = listOf(MicronElement.Text("Page header", MicronStyle()))),
                        MicronLine(elements = listOf(partial(partialId = null))),
                    ),
            ),
            lineIndexOffset = 5,
            partialStates = mapOf("pos:6" to partialState(PartialManager.PartialState.Status.LOADED)),
        )

        composeRule.onNodeWithText(NESTED_MARKER).assertIsDisplayed()
    }

    @Test
    fun partialWithoutId_ignoresStateKeyedAtTheRawLineIndex() {
        show(
            MicronDocument(
                lines =
                    listOf(
                        MicronLine(elements = listOf(MicronElement.Text("Page header", MicronStyle()))),
                        MicronLine(elements = listOf(partial(partialId = null))),
                    ),
            ),
            lineIndexOffset = 5,
            partialStates = mapOf("pos:1" to partialState(PartialManager.PartialState.Status.LOADED)),
        )

        composeRule.onNodeWithText(NESTED_MARKER).assertDoesNotExist()
    }

    private fun show(
        document: MicronDocument,
        formFields: Map<String, String> = emptyMap(),
        partialStates: Map<String, PartialManager.PartialState> = emptyMap(),
        lineIndexOffset: Int = 0,
    ) {
        composeRule.setContent {
            MaterialTheme {
                MicronPageContent(
                    document = document,
                    formFields = formFields,
                    renderingMode = RenderingMode.PROPORTIONAL_WRAP,
                    onLinkClick = { destination, names -> linkCalls.add(destination to names) },
                    onFieldUpdate = { name, value -> fieldUpdates.add(name to value) },
                    partialStates = partialStates,
                    lineIndexOffset = lineIndexOffset,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun documentOfText(content: String): MicronDocument {
        val line = MicronLine(elements = listOf(MicronElement.Text(content, MicronStyle())))
        return MicronDocument(lines = listOf(line))
    }

    private fun documentWithCheckbox(
        value: String,
        prechecked: Boolean,
    ) = MicronDocument(
        lines =
            listOf(
                MicronLine(
                    elements =
                        listOf(
                            MicronElement.Checkbox(
                                name = "subscribe",
                                value = value,
                                label = "Subscribe",
                                prechecked = prechecked,
                                style = MicronStyle(),
                            ),
                        ),
                ),
            ),
    )

    private fun documentWithRadio(
        value: String,
        prechecked: Boolean,
    ) = MicronDocument(
        lines =
            listOf(
                MicronLine(
                    elements =
                        listOf(
                            MicronElement.Radio(
                                name = "color",
                                value = value,
                                label = "Blue",
                                prechecked = prechecked,
                                style = MicronStyle(),
                            ),
                        ),
                ),
            ),
    )

    private fun partial(partialId: String?) =
        MicronElement.Partial(
            url = ":/page/promo.mu",
            refreshInterval = null,
            fieldNames = emptyList(),
            partialId = partialId,
        )

    private fun partialState(status: PartialManager.PartialState.Status) =
        PartialManager.PartialState(
            url = ":/page/promo.mu",
            partialId = null,
            status = status,
            document =
                MicronDocument(
                    lines = listOf(MicronLine(elements = listOf(MicronElement.Text(NESTED_MARKER, MicronStyle())))),
                ),
            refreshInterval = null,
        )

    private fun application(): Application = ApplicationProvider.getApplicationContext()

    private companion object {
        const val NESTED_MARKER = "Injected partial body"

        /** The component renders radios as a bare `RadioButton` next to a label Text. */
        val IS_RADIO =
            SemanticsMatcher("Role = RadioButton") { node ->
                node.config.contains(SemanticsProperties.Role) &&
                    node.config[SemanticsProperties.Role] == Role.RadioButton
            }
    }
}
