package network.columba.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.ui.screens.callHistoryIdenticonBytes
import network.columba.app.viewmodel.NewCallRecentDestination

/**
 * Recent call destinations offered for one-tap redial above the New call
 * search field; selecting a chip feeds its hash into the shared field.
 */
@Composable
fun RecentCallChips(
    destinations: List<NewCallRecentDestination>,
    onSelect: (NewCallRecentDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (destinations.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.new_call_recent),
            style = MaterialTheme.typography.labelLarge,
        )
        destinations.forEach { recent ->
            AssistChip(
                onClick = { onSelect(recent) },
                label = {
                    Text(
                        text = recent.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    ProfileIcon(
                        iconName = recent.iconName,
                        foregroundColor = recent.iconForegroundColor,
                        backgroundColor = recent.iconBackgroundColor,
                        size = 24.dp,
                        fallbackHash = recent.hash.callHistoryIdenticonBytes(),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
