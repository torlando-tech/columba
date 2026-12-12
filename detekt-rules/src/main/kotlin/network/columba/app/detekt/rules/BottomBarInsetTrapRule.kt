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
import org.jetbrains.kotlin.psi.KtCallExpression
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
 * 3. A hardcoded `bottom = N.dp` of clearance size (N >= 64) in `padding(...)`
 *    or `PaddingValues(...)` — the signature of guessing the NavigationBar
 *    height; real clearance varies with the system inset and must be read.
 *
 * 4. `Modifier.imePadding()` in main sources — MainActivity's NavHost is the
 *    single owner of the bottom edge (`max(ime, navClearance)` applied to the
 *    NavHost). A screen-local `imePadding` double-pads on nav-visible screens
 *    (whose NavHost already reserves the edge) and under-pads when the bar's
 *    consumed insets are subtracted; it is the recurring shape of the
 *    keyboard black-band bug. The keyboard clearance must come from the
 *    single owner at the NavHost, never from inside a destination.
 *
 * Correct pattern: `contentPadding = PaddingValues(bottom = bottomBarClearance())`
 * for scroll containers; the helper reads the raw inset from
 * `ViewCompat.getRootWindowInsets(LocalView.current)`, which the Scaffold cannot
 * have consumed. Ordinary small paddings (gaps, separators) pass.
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

    private var testSource = false

    /** Import aliases that resolve to `androidx.compose.foundation.layout.imePadding` in the current file. */
    private var imePaddingAliases: Set<String> = emptySet()

    override fun visitKtFile(file: org.jetbrains.kotlin.psi.KtFile) {
        val path = file.virtualFilePath.replace('\\', '/')
        testSource = "/src/test/" in path || "/src/androidTest/" in path
        imePaddingAliases = file.importDirectives
            .mapNotNull { directive ->
                directive.aliasName?.takeIf {
                    directive.importedFqName?.asString().orEmpty().endsWith(".imePadding")
                }
            }
            .toSet()
        super.visitKtFile(file)
    }

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        if (testSource) return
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
        if (testSource) return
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

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (testSource) return
        val callee = expression.calleeExpression?.text.orEmpty()
        if (callee == "imePadding" || callee.endsWith(".imePadding") || callee in imePaddingAliases) {
            report(
                CodeSmell(
                    issue = issue,
                    entity = Entity.from(expression),
                    message =
                        "Modifier.imePadding() double-pads inside a screen: MainActivity's " +
                            "NavHost is the single owner of the bottom edge and already applies " +
                            "max(ime, navClearance) to every destination. Remove the screen-local " +
                            "IME padding; the composer/content sits flush above the keyboard " +
                            "through the NavHost inset.",
                ),
            )
            return
        }
        if (callee != "padding" && callee != "PaddingValues" &&
            !callee.endsWith(".padding") && !callee.endsWith(".PaddingValues")
        ) {
            return
        }
        val arg = expression.valueArguments
            .firstOrNull { it.getArgumentName()?.asName?.identifier == "bottom" }
            ?: return
        val value = arg.getArgumentExpression() as? KtDotQualifiedExpression ?: return
        val number = value.receiverExpression.text.toIntOrNull() ?: return
        if (number >= MIN_CLEARANCE_DP) {
            report(
                CodeSmell(
                    issue = issue,
                    entity = Entity.from(expression),
                    message =
                        "Hardcoded bottom = $number.dp looks like a NavigationBar " +
                            "clearance guess and misses the system inset. Content " +
                            "behind the app bar must use bottomBarClearance(), which " +
                            "reads the live inset.",
                ),
            )
        }
    }

    private fun looksLikeInsets(text: String): Boolean =
        WINDOW_INSETS_PATTERN.containsMatchIn(text)

    companion object {
        private const val MIN_CLEARANCE_DP = 64
        private val WINDOW_INSETS_PATTERN =
            Regex("WindowInsets|windowInsets|navigationBars\\(|systemBars\\(")
    }
}
