package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil

/**
 * Flags `AlertDialog` calls whose text slot is not scrollable.
 *
 * Raw [androidx.compose.material3.AlertDialog] never scrolls its text body: content taller
 * than the window hides the lower rows (confirmed by the UI extraction harness — dialogs that
 * fail this check either make helper text unreachable or collapse rows to zero height in
 * short landscape). The fix is the shared [ScrollableAlertDialog] helper in
 * `ui/components/ScrollableAlertDialog.kt` (one-line callee swap) or an explicit
 * `.verticalScroll(...)` on the text container.
 *
 * Calls with no `text =` argument are exempt — there is no text slot to scroll.
 * Calls whose text lambda already contains a `verticalScroll(` call are exempt (the
 * exemplar scrollable dialogs in the repo use an explicit capped container).
 *
 * Calls whose text lambda contains a vetted scroll-capable named composable are exempt
 * — those components scroll internally and deliberately must not sit inside a parent
 * scroll container (a parent scroll handler steals the drags a selection needs).
 * Currently: `SelectableMessageText`.
 */
class ScrollableAlertDialogRule(config: Config = Config.empty) : Rule(config) {

    companion object {
        // Named composables whose own text body scrolls internally — exempt from the
        // text-lambda scroll check. Substring-matched with an opening paren so a call
        // to one of these counts even if it sits under a Column/Surface wrapper.
        private val internalScrollComposables = setOf("SelectableMessageText(")
    }

    override val issue =
        Issue(
            id = "ScrollableAlertDialog",
            severity = Severity.Warning,
            description =
                "AlertDialog text slot must be scrollable. Use ScrollableAlertDialog or add " +
                    "Modifier.verticalScroll(...) to the text container — otherwise content taller " +
                    "than the window is unreachable.",
            debt = Debt.TWENTY_MINS,
        )

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)

        // Callee may be bare (`AlertDialog`) or fully qualified
        // (`androidx.compose.material3.AlertDialog`); match on the last simple name.
        val callee =
            when (val calleeExpr = expression.calleeExpression) {
                null -> return
                is KtNameReferenceExpression -> calleeExpr.text
                else ->
                    PsiTreeUtil.findChildOfType(calleeExpr, KtNameReferenceExpression::class.java)?.text
                        ?: return
            }
        if (callee != "AlertDialog") return

        val textArgument =
            expression.valueArguments.find {
                it.getArgumentName()?.asName?.identifier == "text"
            }
        // No explicit text slot: nothing to scroll.
        if (textArgument == null) return

        val body = textArgument.getArgumentExpression()?.text ?: return
        if (body.contains("verticalScroll")) return
        if (internalScrollComposables.any { body.contains(it) }) return

        report(
            CodeSmell(
                issue = issue,
                entity = Entity.from(expression),
                message =
                    "AlertDialog text slot is not scrollable: content taller than the window is " +
                        "unreachable. Use ScrollableAlertDialog or add Modifier.verticalScroll(...) " +
                        "to the text container.",
            ),
        )
    }
}
