package network.columba.app.ui.screens

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Bottom clearance a scrollable list reserves under a Scaffold's floating action button.
 *
 * Scaffold deliberately excludes the FAB from the contentPadding it hands down (material3
 * `Scaffold.kt`: bottom = bottomBarHeight ?: insets.calculateBottomPadding()) — the button
 * floats over the content, so without reserved clearance the last row's trailing action comes
 * to rest underneath it (ThemeManagementScreen: device-reported; PropagationNodesScreen:
 * reserved nothing at all).
 *
 * The button's footprint from the content area's bottom edge is the 56dp button plus Scaffold's
 * private 16dp FabSpacing = 72dp, and that band is inset-independent: the system bottom inset
 * lifts the FAB (its offset adds the inset) and the content area (contentPadding bottom = the
 * same inset) by the same amount — unlike bottomBarClearance(), which must read the live inset,
 * this needs no Compose context and no inset read.
 *
 * 88dp = 72dp + 16dp of slack, the value ContactsScreen and InterfaceManagementScreen already
 * reserve for this shape. Lazy lists reserve it through
 * `contentPadding = PaddingValues(..., bottom = fabClearance())`; a plain `verticalScroll`
 * column has no contentPadding, so a trailing `Spacer(Modifier.height(fabClearance()))` is the
 * equivalent. A FAB stacked over the app bottom bar needs bottomBarClearance() on top of this.
 */
internal fun fabClearance(): Dp = 88.dp
