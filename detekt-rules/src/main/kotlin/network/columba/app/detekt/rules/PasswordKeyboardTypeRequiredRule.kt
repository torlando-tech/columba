package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * A password field without the password keyboard type is an error.
 *
 * `PasswordVisualTransformation` only masks the glyphs; without
 * `KeyboardOptions(keyboardType = KeyboardType.Password)` the IME still runs
 * with autocorrect/suggestions and a full alphabetic layout, which is wrong
 * for the digit-heavy passwords this app generates and lets suggestion bars
 * leak masked characters.
 *
 * Two shapes report:
 * 1. A `TextField`/`OutlinedTextField` call whose arguments apply
 *    `PasswordVisualTransformation` but never mention `KeyboardType.Password`.
 * 2. A composable function with a parameter defaulting to
 *    `PasswordVisualTransformation` whose body never mentions
 *    `KeyboardType.Password` (the parameter is the field's transformation, so
 *    the keyboard type must be baked in alongside it).
 *
 * Sanctioned alternative: the shared `PasswordTextField` composable in `:ui`,
 * which bakes in both.
 */
class PasswordKeyboardTypeRequiredRule(
    config: Config = Config.empty,
) : Rule(config) {
    override val issue =
        Issue(
            id = "PasswordKeyboardTypeRequired",
            severity = Severity.Defect,
            description =
                "PasswordVisualTransformation without KeyboardType.Password leaves the IME " +
                    "in text mode (autocorrect, suggestions, no number row). Set " +
                    "keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password) " +
                    "or use the shared PasswordTextField composable.",
            debt = Debt.FIVE_MINS,
        )

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val callee = expression.calleeExpression?.text.orEmpty()
        if (callee != "TextField" && callee != "OutlinedTextField" && !callee.endsWith(".TextField")) {
            return
        }
        // Match on named arguments only, with comments stripped: the
        // transformation must actually be applied as
        // `visualTransformation = ...` and the keyboard type must actually be
        // set as `keyboardOptions = ...`, so a comment mentioning either name
        // cannot satisfy the rule.
        val transformation =
            expression.valueArguments
                .firstOrNull { it.getArgumentName()?.asName?.identifier == "visualTransformation" }
                ?.getArgumentExpression()?.text.orEmpty()
        if (!withoutComments(transformation).contains("PasswordVisualTransformation")) return
        val keyboardOptions =
            expression.valueArguments
                .firstOrNull { it.getArgumentName()?.asName?.identifier == "keyboardOptions" }
                ?.getArgumentExpression()?.text.orEmpty()
        if (withoutComments(keyboardOptions).contains("KeyboardType.Password")) return
        report(
            CodeSmell(
                issue = issue,
                entity = Entity.from(expression),
                message =
                    "TextField applies PasswordVisualTransformation but never sets " +
                        "KeyboardType.Password; the IME stays in text mode with " +
                        "autocorrect and suggestions. Add keyboardOptions = " +
                        "KeyboardOptions(keyboardType = KeyboardType.Password) or use " +
                        "the shared PasswordTextField composable.",
            ),
        )
    }

    override fun visitNamedFunction(function: KtNamedFunction) {
        super.visitNamedFunction(function)
        val defaults =
            function.valueParameters
                .mapNotNull { it.defaultValue }
                .joinToString("\n") { it.text }
        if (!defaults.contains("PasswordVisualTransformation")) return
        val body = withoutComments(function.bodyExpression?.text.orEmpty() + function.bodyBlockExpression?.text.orEmpty())
        if (body.contains("KeyboardType.Password")) return
        report(
            CodeSmell(
                issue = issue,
                entity = Entity.from(function),
                message =
                    "Function takes a PasswordVisualTransformation parameter but never sets " +
                        "KeyboardType.Password for the field it configures; the IME stays " +
                        "in text mode with autocorrect and suggestions. Bake " +
                        "KeyboardOptions(keyboardType = KeyboardType.Password) into the " +
                        "composable or use the shared PasswordTextField composable.",
            ),
        )
    }

    private fun withoutComments(text: String): String =
        text
            .replace(Regex("//.*?$", RegexOption.MULTILINE), "")
            .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
}
