package network.columba.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.ui.screens.PeerSearchResultRow
import network.columba.app.ui.screens.callHistoryIdenticonBytes
import network.columba.app.viewmodel.NewCallRecentDestination

/**
 * Recent call destinations offered for one-tap redial below the New call
 * search field, styled as peer-search result rows so both lists read alike;
 * selecting a row feeds its hash into the shared field. The shared screen
 * hides the slot while the field has a query.
 */
@Composable
fun RecentCallRows(
    destinations: List<NewCallRecentDestination>,
    onSelect: (NewCallRecentDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (destinations.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.new_call_recent),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        destinations.forEach { recent ->
            PeerSearchResultRow(
                iconName = recent.iconName,
                iconForegroundColor = recent.iconForegroundColor,
                iconBackgroundColor = recent.iconBackgroundColor,
                fallbackHash = recent.hash.callHistoryIdenticonBytes(),
                title = recent.label,
                subtitle = null,
                onClick = { onSelect(recent) },
            )
        }
    }
}
