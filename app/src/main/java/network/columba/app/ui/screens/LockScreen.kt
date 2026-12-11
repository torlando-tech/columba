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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import network.columba.app.R
import network.columba.app.viewmodel.AppUnlockViewModel
import network.columba.app.viewmodel.IdentityProtection

/**
 * Full-screen lock overlay shown while [network.columba.app.security.AppLockController.isLocked]
 * is true.
 *
 * Auto-launches a BiometricPrompt (device credential with biometric fallback)
 * for device-credential-only identities. When the active identity is
 * password-protected, only the password field is offered: the credential
 * cannot decrypt a password-wrapped key, so the password is the sole path and
 * a successful unlock resumes the deferred Reticulum auto-init.
 */
@Composable
fun LockScreen(
    viewModel: AppUnlockViewModel = hiltViewModel(),
    onRecover: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val protection by viewModel.protection.collectAsState()

    var password by remember { mutableStateOf("") }
    var wrongPassword by remember { mutableStateOf(false) }
    var unlockAttempt by remember { mutableIntStateOf(0) }
    var biometricAttempt by remember { mutableIntStateOf(0) }
    // Key decryption takes a second or three: show progress on the Unlock
    // button between tap and verdict (success swaps the lock for the app,
    // failure re-enables the button and shows the wrong-password error).
    var isVerifying by remember { mutableStateOf(false) }

    // Re-read protection on every lock-screen composition: it is cached from the
    // previous lock engagement and may have changed while the app was unlocked
    // (password removed, active identity switched).
    LaunchedEffect(Unit) {
        viewModel.refreshProtection()
    }

    // Re-check credential availability whenever the activity resumes: the user
    // may have been sent to Security Settings to add a screen lock after App
    // Lock was enabled, and a value remembered once would keep the unlock
    // button hidden after they return.
    var credentialCheck by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        credentialCheck++
    }
    val canUseCredential =
        remember(credentialCheck) {
            BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            ) == BiometricManager.BIOMETRIC_SUCCESS
        }

    // Auto-launch the device-credential prompt on first composition, but only
    // once protection is known AND the identity is not password-protected: a
    // password-protected key cannot be decrypted by device credential, so the
    // prompt must never unlock it (the password field is the only path).
    // [biometricAttempt] lets the button below re-launch it after a
    // cancel/failure without recomposing tricks.
    LaunchedEffect(biometricAttempt, protection) {
        if (protection != IdentityProtection.NOT_PROTECTED) return@LaunchedEffect
        val activity = context as? FragmentActivity ?: return@LaunchedEffect
        if (!canUseCredential) return@LaunchedEffect
        showCredentialUnlockPrompt(activity) { viewModel.onCredentialUnlocked() }
    }

    // Verify the supplied password when the Unlock button is pressed.
    LaunchedEffect(unlockAttempt) {
        if (unlockAttempt == 0) return@LaunchedEffect
        val chars = password.toCharArray()
        isVerifying = true
        try {
            val ok = viewModel.unlockWithPassword(chars)
            if (!ok) wrongPassword = true
        } finally {
            chars.fill(' ')
            isVerifying = false
        }
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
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

            if (protection == IdentityProtection.PROTECTED) {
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
                    // Match the migration password dialogs: password input
                    // type disables suggestions and gives the IME's number
                    // row for digits.
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { unlockAttempt++ },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isVerifying,
                ) {
                    if (isVerifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.app_lock_unlock_button))
                }

                // Escape hatch for a key the password can't open anymore: an
                // Auto Backup restore moved the row to a device whose Keystore
                // key is gone, so decryption fails even on the correct
                // password. Routes to the identity-recovery screen (import the
                // saved .identity file or start fresh) without ever leaving
                // the locked surface.
                if (onRecover != null) {
                    TextButton(
                        onClick = onRecover,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.app_lock_recover_identity))
                    }
                }
            }

            if (canUseCredential && protection == IdentityProtection.NOT_PROTECTED) {
                // Re-prompt for identities that unlock with device credential
                // alone. Password-protected identities don't show this: the
                // prompt auto-launches on first composition, and the password
                // field above is the manual path — a second "Unlock" button
                // would be redundant with it. A still-loading verdict must not
                // show it either: the prompt effect below refuses to launch
                // without a NOT_PROTECTED verdict, so the button would be a
                // dead control exactly when the key's protection is unknown.
                OutlinedButton(
                    onClick = { biometricAttempt++ },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.app_lock_unlock_button))
                }
            } else if (protection == IdentityProtection.NOT_PROTECTED) {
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
