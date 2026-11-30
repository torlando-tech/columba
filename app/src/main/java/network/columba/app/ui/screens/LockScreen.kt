package network.columba.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import network.columba.app.R
import network.columba.app.security.AppLockController
import network.columba.app.viewmodel.AppUnlockViewModel

/**
 * Full-screen lock overlay shown while [AppLockController.isLocked] is true.
 *
 * Auto-launches a BiometricPrompt (device credential with biometric fallback)
 * on first composition. When the active identity is password-protected, a
 * password field is also offered: the password verifies against the encrypted
 * key and resumes the Reticulum auto-init that startup deferred for the
 * password gate — device credential alone cannot do that.
 */
@Composable
fun LockScreen(
    appLockController: AppLockController,
    viewModel: AppUnlockViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val requiresPassword by viewModel.requiresPassword.collectAsState()

    var password by remember { mutableStateOf("") }
    var wrongPassword by remember { mutableStateOf(false) }
    var unlockAttempt by remember { mutableIntStateOf(0) }
    var biometricAttempt by remember { mutableIntStateOf(0) }

    val canUseCredential =
        remember {
            BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            ) == BiometricManager.BIOMETRIC_SUCCESS
        }

    // Auto-launch the device-credential prompt on first composition; the
    // [biometricAttempt] counter lets the button below re-launch it after a
    // cancel/failure without recomposing tricks.
    LaunchedEffect(biometricAttempt) {
        val activity = context as? FragmentActivity ?: return@LaunchedEffect
        if (!canUseCredential) return@LaunchedEffect
        showCredentialUnlockPrompt(activity) { appLockController.unlock() }
    }

    // Verify the supplied password when the Unlock button is pressed.
    LaunchedEffect(unlockAttempt) {
        if (unlockAttempt == 0) return@LaunchedEffect
        val chars = password.toCharArray()
        try {
            val ok = viewModel.unlockWithPassword(chars)
            if (!ok) wrongPassword = true
        } finally {
            chars.fill(' ')
        }
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.app_lock_title),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = stringResource(R.string.app_lock_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(32.dp))

            if (requiresPassword) {
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        wrongPassword = false
                    },
                    label = { Text(stringResource(R.string.identity_password_old)) },
                    isError = wrongPassword,
                    supportingText = {
                        if (wrongPassword) {
                            Text(stringResource(R.string.app_lock_wrong_password))
                        }
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { unlockAttempt++ },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.app_lock_unlock_button))
                }
            }

            if (canUseCredential && !requiresPassword) {
                // Re-prompt for identities that unlock with device credential
                // alone. Password-protected identities don't show this: the
                // prompt auto-launches on first composition, and the password
                // field above is the manual path — a second "Unlock" button
                // would be redundant with it.
                OutlinedButton(
                    onClick = { biometricAttempt++ },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.app_lock_unlock_button))
                }
            } else if (!requiresPassword) {
                // Degenerate state: app lock was enabled (or the identity is
                // password-gated) but the device credential was since removed.
                // Never auto-unlock here — send the user to security settings.
                Text(
                    text = stringResource(R.string.app_lock_no_credential),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    },
                ) {
                    Text(stringResource(R.string.app_lock_open_security_settings))
                }
            }
        }
    }
}

/**
 * Launch the androidx BiometricPrompt against [activity] with device-credential
 * fallback. Failures and cancellations simply leave the caller locked.
 */
private fun showCredentialUnlockPrompt(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
) {
    val prompt =
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
            },
        )
    val info =
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.app_lock_title))
            .setSubtitle(activity.getString(R.string.app_lock_subtitle))
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
    prompt.authenticate(info)
}
