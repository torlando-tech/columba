package network.columba.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch
import network.columba.app.ui.R
import network.columba.app.ui.components.PasswordTextField
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.util.runExportCredentialPrompt
import network.columba.app.util.launchSafely
import network.columba.app.viewmodel.IdentityManagerUiState
import network.columba.app.viewmodel.ManagedIdentity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Identity Manager screen for creating, managing, and switching identities.
 *
 * @param prefilledBase32Key Optional Base32-encoded identity key from a share intent
 *        (e.g., Sideband "Send key to other app"). When provided, the paste key dialog
 *        is shown immediately with the key pre-populated.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdentityManagerScreen(
    onNavigateBack: () -> Unit,
    prefilledBase32Key: String? = null,
    // Precomputed state: the ViewModel stays :app-resident and is collected at
    // the navigation call site (plan §2 commit 1 — state+callbacks seam). It maps
    // LocalIdentityEntity rows to ManagedIdentity; Room never crosses into :ui.
    identities: List<ManagedIdentity>,
    activeIdentity: ManagedIdentity?,
    uiState: IdentityManagerUiState,
    onCreateIdentity: (displayName: String) -> Unit,
    onSwitchToIdentity: (identityHash: String, password: CharArray?) -> Unit,
    onDeleteIdentity: (identityHash: String) -> Unit,
    onRenameIdentity: (identityHash: String, newName: String) -> Unit,
    onImportIdentity: (uri: Uri, displayName: String) -> Unit,
    onImportIdentityFromBase32: (base32Text: String, displayName: String) -> Unit,
    onImportIdentityFromBackup: (uri: Uri, displayName: String) -> Unit,
    onRequestExport: (identityHash: String, filePath: String, asText: Boolean) -> Unit,
    onContinueExport: (identityHash: String, filePath: String, asText: Boolean, password: CharArray?) -> Unit,
    onContinueEncryptedImport: (portableBlob: ByteArray, displayName: String, password: CharArray) -> Unit,
    onSetPasswordProtection: (identityHash: String, password: CharArray) -> Unit,
    onChangeProtectionPassword: (identityHash: String, old: CharArray, new: CharArray) -> Unit,
    onRemovePasswordProtection: (identityHash: String, old: CharArray) -> Unit,
    onIsIdentityPasswordProtected: suspend (identityHash: String) -> Boolean,
    onSaveExportedIdentityToFile: (destinationUri: Uri) -> Unit,
    onResetUiState: () -> Unit,
) {
    val context = LocalContext.current

    // Dialog states
    var showCreateDialog by remember { mutableStateOf(false) }
    var showSwitchDialog by remember { mutableStateOf<ManagedIdentity?>(null) }
    var showDeleteDialog by remember { mutableStateOf<ManagedIdentity?>(null) }
    var showRenameDialog by remember { mutableStateOf<ManagedIdentity?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var selectedImportUri by remember { mutableStateOf<Uri?>(null) }
    var showPasteKeyDialog by remember { mutableStateOf(false) }
    var pasteKeyInitialValue by remember { mutableStateOf("") }
    var showExportTextDialog by remember { mutableStateOf<String?>(null) }
    var showImportTypeDialog by remember { mutableStateOf(false) }
    var showBackupImportDialog by remember { mutableStateOf(false) }
    var selectedBackupUri by remember { mutableStateOf<Uri?>(null) }
    var showPasswordProtectionDialog by remember { mutableStateOf<ManagedIdentity?>(null) }
    var showExportPasswordDialog by remember { mutableStateOf<IdentityManagerUiState.ExportAuthRequired?>(null) }

    // File picker for raw identity import
    val importLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent(),
        ) { uri: Uri? ->
            uri?.let {
                selectedImportUri = it
                showImportDialog = true
            }
        }

    // File picker for Sideband backup import
    val backupImportLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent(),
        ) { uri: Uri? ->
            uri?.let {
                selectedBackupUri = it
                showBackupImportDialog = true
            }
        }

    // SAF file save launcher for identity export
    val exportSaveLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
        ) { destinationUri: Uri? ->
            destinationUri?.let { onSaveExportedIdentityToFile(it) }
        }

    // Auto-show paste dialog when navigated with a pre-filled key
    LaunchedEffect(prefilledBase32Key) {
        if (prefilledBase32Key != null) {
            pasteKeyInitialValue = prefilledBase32Key
            showPasteKeyDialog = true
        }
    }

    // Snackbar
    val snackbarHostState = remember { SnackbarHostState() }

    // Surfaces the "no file manager" snackbar from picker callbacks
    val snackbarScope = rememberCoroutineScope()

    // Handle UI state changes
    LaunchedEffect(uiState) {
        when (val state = uiState) {
            is IdentityManagerUiState.Success -> {
                snackbarHostState.showSnackbar(state.message.resolve(context))
                onResetUiState()
            }
            is IdentityManagerUiState.Error -> {
                snackbarHostState.showSnackbar(state.message.resolve(context))
                onResetUiState()
            }
            is IdentityManagerUiState.RequiresRestart -> {
                // No longer used - identity switch now restarts service without app restart
            }
            is IdentityManagerUiState.ExportReady -> {
                // Launch SAF file save dialog for binary export
                if (!exportSaveLauncher.launchSafely("identity.rnsidentity")) {
                    snackbarScope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.error_no_file_manager))
                    }
                }
                onResetUiState()
            }
            is IdentityManagerUiState.ExportTextReady -> {
                // Show the Base32 text export dialog
                showExportTextDialog = state.base32String
                onResetUiState()
            }
            is IdentityManagerUiState.ExportAuthRequired -> {
                if (state.needsPassword) {
                    // Password-protected identity: ask for the identity password.
                    showExportPasswordDialog = state
                } else {
                    // Everything else: device credential (biometric or PIN).
                    val activity = context as? FragmentActivity
                    val granted =
                        activity != null && runExportCredentialPrompt(activity)
                    if (granted) {
                        onContinueExport(state.identityHash, state.filePath, state.asText, null)
                    } else {
                        onResetUiState()
                    }
                }
            }
            else -> {}
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.identity_manager_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.identity_navigate_back))
                    }
                },
                actions = {
                    // Paste key button
                    IconButton(onClick = {
                        pasteKeyInitialValue = ""
                        showPasteKeyDialog = true
                    }) {
                        Icon(Icons.Default.ContentPaste, contentDescription = stringResource(R.string.identity_paste_key_cd))
                    }
                    // Import identity button
                    IconButton(onClick = { showImportTypeDialog = true }) {
                        Icon(Icons.Default.Download, contentDescription = stringResource(R.string.identity_import_identity_cd))
                    }
                },
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
            )
        },
    ) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            // Always show content (don't replace with loading state)
            if (identities.isEmpty()) {
                EmptyState(
                    onCreateClick = { showCreateDialog = true },
                    onImportClick = { showImportTypeDialog = true },
                    onPasteKeyClick = {
                        pasteKeyInitialValue = ""
                        showPasteKeyDialog = true
                    },
                )
            } else {
                IdentityList(
                    identities = identities,
                    activeIdentity = activeIdentity,
                    onSwitchClick = { showSwitchDialog = it },
                    onRenameClick = { showRenameDialog = it },
                    onExportFileClick = { onRequestExport(it.identityHash, it.filePath, false) },
                    onExportTextClick = {
                        onRequestExport(it.identityHash, it.filePath, true)
                    },
                    onPasswordProtectionClick = { showPasswordProtectionDialog = it },
                    onDeleteClick = { showDeleteDialog = it },
                )
            }

            // Floating Action Button above the list; the NavHost inset ends at
            // the bottom bar's top edge, so only the gap remains.
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 8.dp),
                containerColor = MaterialTheme.colorScheme.primary,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.identity_create_identity_cd), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }

    // Show blocking dialog when loading (similar to interface changes dialog)
    if (uiState is IdentityManagerUiState.Loading) {
        ApplyingChangesDialog((uiState as IdentityManagerUiState.Loading).message.resolve(context))
    }

    // Dialogs
    if (showCreateDialog) {
        CreateIdentityDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { displayName ->
                onCreateIdentity(displayName)
                showCreateDialog = false
            },
        )
    }

    showSwitchDialog?.let { identity ->
        SwitchIdentityDialog(
            identity = identity,
            currentIdentity = activeIdentity,
            onDismiss = { showSwitchDialog = null },
            onConfirm = {
                onSwitchToIdentity(identity.identityHash, null)
                showSwitchDialog = null
            },
        )
    }

    showDeleteDialog?.let { identity ->
        DeleteIdentityDialog(
            identity = identity,
            onDismiss = { showDeleteDialog = null },
            onConfirm = {
                onDeleteIdentity(identity.identityHash)
                showDeleteDialog = null
            },
        )
    }

    showRenameDialog?.let { identity ->
        RenameIdentityDialog(
            identity = identity,
            onDismiss = { showRenameDialog = null },
            onRename = { newName ->
                onRenameIdentity(identity.identityHash, newName)
                showRenameDialog = null
            },
        )
    }

    if (showImportDialog && selectedImportUri != null) {
        ImportIdentityDialog(
            onDismiss = {
                showImportDialog = false
                selectedImportUri = null
            },
            onImport = { displayName ->
                selectedImportUri?.let { uri ->
                    onImportIdentity(uri, displayName)
                }
                showImportDialog = false
                selectedImportUri = null
            },
        )
    }

    if (showPasteKeyDialog) {
        PasteKeyDialog(
            initialKey = pasteKeyInitialValue,
            onDismiss = {
                showPasteKeyDialog = false
                pasteKeyInitialValue = ""
            },
            onImport = { base32Text, displayName ->
                onImportIdentityFromBase32(base32Text, displayName)
                showPasteKeyDialog = false
                pasteKeyInitialValue = ""
            },
        )
    }

    showExportTextDialog?.let { base32String ->
        ExportTextDialog(
            base32String = base32String,
            onDismiss = { showExportTextDialog = null },
        )
    }

    showPasswordProtectionDialog?.let { identity ->
        PasswordProtectionDialog(
            identityHash = identity.identityHash,
            isProtected = onIsIdentityPasswordProtected,
            onDismiss = { showPasswordProtectionDialog = null },
            onSet = { password ->
                onSetPasswordProtection(identity.identityHash, password)
                showPasswordProtectionDialog = null
            },
            onChange = { old, new ->
                onChangeProtectionPassword(identity.identityHash, old, new)
                showPasswordProtectionDialog = null
            },
            onRemove = { old ->
                onRemovePasswordProtection(identity.identityHash, old)
                showPasswordProtectionDialog = null
            },
        )
    }

    showExportPasswordDialog?.let { auth ->
        ExportPasswordDialog(
            onDismiss = {
                showExportPasswordDialog = null
                onResetUiState()
            },
            onConfirm = { password ->
                onContinueExport(auth.identityHash, auth.filePath, auth.asText, password)
                showExportPasswordDialog = null
            },
        )
    }

    when (val importAuth = uiState) {
        is IdentityManagerUiState.ImportPasswordRequired -> {
            ExportPasswordDialog(
                onDismiss = { onResetUiState() },
                onConfirm = { password ->
                    onContinueEncryptedImport(
                        importAuth.portableBlob,
                        importAuth.displayName,
                        password,
                    )
                },
            )
        }
        is IdentityManagerUiState.SwitchPasswordRequired -> {
            SwitchPasswordDialog(
                onDismiss = { onResetUiState() },
                onConfirm = { password ->
                    onSwitchToIdentity(importAuth.identityHash, password)
                },
            )
        }
        else -> {}
    }

    if (showImportTypeDialog) {
        ImportTypeDialog(
            onDismiss = { showImportTypeDialog = false },
            onImportFromFile = {
                showImportTypeDialog = false
                if (!importLauncher.launchSafely("*/*")) {
                    snackbarScope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.error_no_file_manager))
                    }
                }
            },
            onImportFromBackup = {
                showImportTypeDialog = false
                if (!backupImportLauncher.launchSafely("*/*")) {
                    snackbarScope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.error_no_file_manager))
                    }
                }
            },
            onPasteKey = {
                showImportTypeDialog = false
                pasteKeyInitialValue = ""
                showPasteKeyDialog = true
            },
        )
    }

    if (showBackupImportDialog && selectedBackupUri != null) {
        ImportIdentityDialog(
            title = stringResource(R.string.identity_import_backup_title),
            description = stringResource(R.string.identity_import_backup_enter_name),
            onDismiss = {
                showBackupImportDialog = false
                selectedBackupUri = null
            },
            onImport = { displayName ->
                selectedBackupUri?.let { uri ->
                    onImportIdentityFromBackup(uri, displayName)
                }
                showBackupImportDialog = false
                selectedBackupUri = null
            },
        )
    }
}
internal fun formatIdentityTimestamp(context: Context, timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp

    return when {
        diff < 60_000 -> context.getString(R.string.time_relative_just_now)
        diff < 3600_000 -> {
            val minutes = (diff / 60_000).toInt()
            context.resources.getQuantityString(R.plurals.identity_time_minutes_ago, minutes, minutes)
        }
        diff < 86400_000 -> {
            val hours = (diff / 3600_000).toInt()
            context.resources.getQuantityString(R.plurals.identity_time_hours_ago, hours, hours)
        }
        diff < 604800_000 -> {
            val days = (diff / 86400_000).toInt()
            context.resources.getQuantityString(R.plurals.identity_time_days_ago, days, days)
        }
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestamp))
    }
}

@Composable
internal fun ApplyingChangesDialog(message: String) {
    ScrollableAlertDialog(
        onDismissRequest = { /* Cannot dismiss - blocking */ },
        icon = {
            CircularProgressIndicator(modifier = Modifier.size(48.dp))
        },
        title = { Text(message) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.identity_restarting_network_service),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.identity_may_take_few_seconds),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { /* No buttons - blocking */ },
    )
}

