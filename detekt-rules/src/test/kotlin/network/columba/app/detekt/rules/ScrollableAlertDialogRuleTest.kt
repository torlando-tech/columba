package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScrollableAlertDialogRuleTest {
    private val rule = ScrollableAlertDialogRule(Config.empty)

    @Test
    fun `flags AlertDialog with a non-scrollable text slot`() {
        val code =
            """
            package com.example

            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.material3.AlertDialog
            import androidx.compose.material3.Text

            @Composable
            fun Dialog() {
                AlertDialog(
                    onDismissRequest = {},
                    text = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("hello")
                        }
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "should flag the non-scrollable text slot")
        assertTrue(findings[0].message.contains("not scrollable"))
    }

    @Test
    fun `does not flag AlertDialog with verticalScroll in the text lambda`() {
        val code =
            """
            package com.example

            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.verticalScroll
            import androidx.compose.material3.AlertDialog

            @Composable
            fun Dialog() {
                val scrollState = rememberScrollState()
                AlertDialog(
                    onDismissRequest = {},
                    text = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState),
                        ) {
                            Text("hello")
                        }
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "explicit verticalScroll should be allowed")
    }

    @Test
    fun `does not flag AlertDialog without a text argument`() {
        val code =
            """
            package com.example

            import androidx.compose.material3.AlertDialog

            @Composable
            fun Dialog() {
                AlertDialog(
                    onDismissRequest = {},
                    title = { Text("hello") },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "text-less dialogs have nothing to scroll")
    }

    @Test
    fun `does not flag non-AlertDialog calls with text lambdas`() {
        val code =
            """
            package com.example

            class SomeDialog {
                fun render() {
                    DropdownMenu(
                        onDismissRequest = {},
                        text = { Text("hello") },
                    )
                }
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size)
    }

    @Test
    fun `does not flag ScrollableAlertDialog wrapper calls`() {
        val code =
            """
            package com.example

            import network.columba.app.ui.components.ScrollableAlertDialog

            @Composable
            fun Dialog() {
                ScrollableAlertDialog(
                    onDismissRequest = {},
                    text = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("hello")
                        }
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "the shared helper wraps its own scroll container")
    }

    @Test
    fun `does not flag AlertDialog whose text lambda contains a vetted internal-scroll composable`() {
        // SelectableMessageText scrolls its own text internally and deliberately must not
        // sit inside a parent scroll container (the parent would steal selection drags).
        val code =
            """
            package com.example

            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.layout.heightIn
            import androidx.compose.material3.AlertDialog
            import androidx.compose.material3.Text
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Modifier

            @Composable
            fun Dialog(message: String) {
                AlertDialog(
                    onDismissRequest = {},
                    text = {
                        SelectableMessageText(
                            text = message,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 400.dp),
                        )
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(0, findings.size, "internal-scroll composable must be exempt")
    }

    @Test
    fun `does not silence on a comment containing verticalScroll`() {
        val code =
            """
            package com.example

            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.material3.AlertDialog
            import androidx.compose.material3.Text

            @Composable
            fun Dialog() {
                AlertDialog(
                    onDismissRequest = {},
                    text = {
                        // TODO: add verticalScroll here
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("hello")
                        }
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "a comment is not a scroll call")
    }

    @Test
    fun `does not silence on a string literal containing verticalScroll`() {
        val code =
            """
            package com.example

            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.material3.AlertDialog
            import androidx.compose.material3.Text

            @Composable
            fun Dialog() {
                AlertDialog(
                    onDismissRequest = {},
                    text = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("call verticalScroll here")
                        }
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "a string literal is not a scroll call")
    }

    @Test
    fun `does not silence on a variable name containing verticalScroll`() {
        val code =
            """
            package com.example

            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.material3.AlertDialog
            import androidx.compose.material3.Text

            @Composable
            fun Dialog() {
                val verticalScrollHint = "nope"
                AlertDialog(
                    onDismissRequest = {},
                    text = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(verticalScrollHint)
                        }
                    },
                )
            }
            """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "a variable name is not a scroll call")
    }
}
