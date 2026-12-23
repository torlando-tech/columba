package network.columba.app.ui.screens.settings.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.ui.R
import network.columba.app.ui.components.NotificationPrivacyChooser

/**
 * Message privacy section shown inside the expanded [NotificationSettingsCard] body.
 *
 * Rendered as a flat column rather than a nested `Card`: the body of a
 * `CollapsibleSettingsCard` is already a `surfaceVariant` container, so a nested card
 * would be invisible chrome. `enabled` reaches the chooser so the privacy level
 * cannot be changed while the master notification switch is off.
 */
@Composable
fun MessagePrivacyCard(
    enabled: Boolean,
    privacyLevel: NotificationPrivacyLevel,
    onPrivacyLevelChange: (NotificationPrivacyLevel) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = stringResource(R.string.message_privacy_cd),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.message_privacy_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }

        Text(
            text = stringResource(R.string.message_privacy_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Divider(modifier = Modifier.padding(vertical = 4.dp))

        NotificationPrivacyChooser(
            selected = privacyLevel,
            onSelect = onPrivacyLevelChange,
            enabled = enabled,
        )
    }
}
