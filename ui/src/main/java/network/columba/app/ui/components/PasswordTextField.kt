package network.columba.app.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Outlined text field for password entry with the password ergonomics baked
 * in: [KeyboardType.Password] (disables suggestions, gives the IME's number
 * row for digit passwords) and [PasswordVisualTransformation] for masking.
 *
 * Set [visible] to true (typically from a show/hide trailing icon) to reveal
 * the characters; the keyboard type stays [KeyboardType.Password] either way.
 *
 * @param value Current text
 * @param onValueChange Called with the updated text
 * @param modifier Modifier for the field
 * @param label Optional label slot
 * @param isError Whether to render the error state
 * @param supportingText Optional supporting/error text below the field
 * @param trailingIcon Optional trailing slot (e.g. a show/hide toggle)
 * @param visible Whether the password characters are shown in clear text
 */
@Composable
fun PasswordTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    visible: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        isError = isError,
        supportingText = supportingText,
        trailingIcon = trailingIcon,
        singleLine = true,
        visualTransformation =
            if (visible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
