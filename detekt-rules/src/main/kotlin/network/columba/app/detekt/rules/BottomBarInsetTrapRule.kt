package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * Bans the two shapes of the recurring bottom-bar occlusion bug (fixed in
 * `app/src/main/java/network/columba/app/ui/screens/BottomBarClearance.kt`).
 *
 * 1. `NavigationBarDefaults.windowInsets` — in material3 1.4.0 this is *only*
 *    the system bars, so `windowInsets − systemBars` is always 0. No supported
 *    use remains in this repo; clearance math goes through [bottomBarClearance].
 * 2. Any subtraction between Compose `WindowInsets` values
 *    (e.g. `WindowInsets.navigationBars - WindowInsets.systemBars`). Inside a
 *    screen the host Scaffold has already consumed the system-bar insets, so
 *    Compose-side inset reads (and differences of them) return 0 — the list
 *    then ends ~135px behind the bar and short screens report `scrollable=false`.
 *
 * Correct pattern: `contentPadding = PaddingValues(bottom = bottomBarClearance())`
 * for scroll containers; the helper reads the raw inset from
 * `ViewCompat.getRootWindowInsets(LocalView.current)`, which the Scaffold cannot
 * have consumed.
 */
class BottomBarInsetTrapRule(
    config: Config = Config.empty,
) : Rule(config) {
    override val issue =
        Issue(
            id = "BottomBarInsetTrap",
            severity = Severity.Defect,
            description =
                "Compose-side WindowInsets math silently resolves to 0 inside screens " +
                    "(the host Scaffold consumes the insets; NavigationBarDefaults.windowInsets " +
                    "is just the system bars in material3 1.4.0). Use bottomBarClearance() for " +
                    "content that must clear the app bottom NavigationBar.",
            debt = Debt.FIVE_MINS,
        )

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        if (expression.text == "NavigationBarDefaults.windowInsets" ||
            expression.text.endsWith(".NavigationBarDefaults.windowInsets")
        ) {
            report(
                CodeSmell(
                    issue = issue,
                    entity = Entity.from(expression),
                    message =
                        "NavigationBarDefaults.windowInsets is the system bars verbatim in " +
                            "material3 1.4.0; differences built from it are always 0. Use " +
                            "bottomBarClearance() (raw root-window-inset read) instead.",
                ),
            )
        }
    }

    override fun visitBinaryExpression(expression: KtBinaryExpression) {
        super.visitBinaryExpression(expression)
        if (expression.operationToken != KtTokens.MINUS) return
        val left = expression.left?.text.orEmpty()
        val right = expression.right?.text.orEmpty()
        if (looksLikeInsets(left) && looksLikeInsets(right)) {
            report(
                CodeSmell(
                    issue = issue,
                    entity = Entity.from(expression),
                    message =
                        "WindowInsets subtraction inside a screen resolves to 0 (the host " +
                            "Scaffold consumed the insets before this reads them). Use " +
                            "bottomBarClearance(), which reads ViewCompat.getRootWindowInsets.",
                ),
            )
        }
    }

    private fun looksLikeInsets(text: String): Boolean =
        WINDOW_INSETS_PATTERN.containsMatchIn(text)

    companion object {
        private val WINDOW_INSETS_PATTERN =
            Regex("WindowInsets|windowInsets|navigationBars\\(|systemBars\\(")
    }
}
