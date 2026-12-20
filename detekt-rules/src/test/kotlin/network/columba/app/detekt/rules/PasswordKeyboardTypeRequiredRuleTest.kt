package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PasswordKeyboardTypeRequiredRuleTest {

    private val rule = PasswordKeyboardTypeRequiredRule(Config.empty)

    @Test
    fun `password field without keyboard type reports`() {
        val code = """
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.ui.text.input.PasswordVisualTransformation

            fun Field(value: String, onValueChange: (String) -> Unit) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "PasswordVisualTransformation without KeyboardType.Password must report")
    }

    @Test
    fun `password field with password keyboard type passes`() {
        val code = """
            import androidx.compose.foundation.text.KeyboardOptions
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.ui.text.input.KeyboardType
            import androidx.compose.ui.text.input.PasswordVisualTransformation

            fun Field(value: String, onValueChange: (String) -> Unit) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        """.trimIndent()

        assertEquals(0, rule.lint(code).size, "Complete password field must pass")
    }

    @Test
    fun `comment mentioning password keyboard type does not satisfy the rule`() {
        val code = """
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.ui.text.input.PasswordVisualTransformation

            fun Field(value: String, onValueChange: (String) -> Unit) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    // KeyboardOptions(keyboardType = KeyboardType.Password) is
                    // what this field ought to set, but it does not set it.
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "A comment must not count as setting the keyboard type")
    }

    @Test
    fun `comment inside the keyboardOptions argument does not satisfy the rule`() {
        val code = """
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.ui.text.input.KeyboardType
            import androidx.compose.ui.text.input.PasswordVisualTransformation

            fun Field(value: String, onValueChange: (String) -> Unit) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        // TODO switch to KeyboardType.Password
                        keyboardType = KeyboardType.Text,
                    ),
                    singleLine = true,
                )
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(
            1,
            findings.size,
            "A comment inside the keyboardOptions argument must not count as setting the keyboard type",
        )
    }

    @Test
    fun `plain text field passes`() {
        val code = """
            import androidx.compose.material3.OutlinedTextField

            fun Field(value: String, onValueChange: (String) -> Unit) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                )
            }
        """.trimIndent()

        assertEquals(0, rule.lint(code).size, "Non-password fields must pass")
    }

    @Test
    fun `function parameter defaulting to password transformation without password keyboard reports`() {
        val code = """
            import androidx.compose.ui.text.input.PasswordVisualTransformation
            import androidx.compose.material3.OutlinedTextField

            fun PasswordField(
                value: String,
                onValueChange: (String) -> Unit,
                visualTransformation: androidx.compose.ui.text.input.VisualTransformation = PasswordVisualTransformation(),
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    visualTransformation = visualTransformation,
                    singleLine = true,
                )
            }
        """.trimIndent()

        val findings = rule.lint(code)
        assertEquals(1, findings.size, "Transformation parameter without KeyboardType.Password in the body must report")
    }

    @Test
    fun `shared composable baking in password keyboard passes`() {
        val code = """
            import androidx.compose.foundation.text.KeyboardOptions
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.ui.text.input.KeyboardType
            import androidx.compose.ui.text.input.PasswordVisualTransformation
            import androidx.compose.ui.text.input.VisualTransformation

            fun PasswordTextField(
                value: String,
                onValueChange: (String) -> Unit,
                visible: Boolean = false,
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        """.trimIndent()

        assertEquals(0, rule.lint(code).size, "The shared PasswordTextField pattern must pass")
    }
}
