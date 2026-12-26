package network.columba.app.ui.screens

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import network.columba.app.ui.R
import network.columba.app.nomadnet.ImageLoadingMode
import network.columba.app.nomadnet.NomadNetSavedSites
import network.columba.app.nomadnet.NomadNetShortcutSpec
import network.columba.app.nomadnet.NomadNetShortcuts
import network.columba.app.nomadnet.PageImageState
import network.columba.app.nomadnet.PartialManager
import network.columba.app.nomadnet.buildNomadNetPersistPath
import network.columba.app.ui.components.MicronPageContent
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.viewmodel.BrowserState
import kotlinx.coroutines.flow.Flow
import network.columba.app.viewmodel.DownloadState
import network.columba.app.viewmodel.NavigationEvent
import network.columba.app.viewmodel.RenderingMode
import network.columba.app.viewmodel.UiMessage
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NomadNetBrowserScreen(
    destinationHash: String,
    initialPath: String = "/page/index.mu",
    restoreSession: Boolean = false,
    /** Request data (JSON) a saved page / pinned shortcut recorded for this page; null for plain pages. */
    initialRequestData: String? = null,
    onBackClick: () -> Unit,
    onCloseSite: (() -> Unit)? = null,
    onOpenConversation: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    // ---- state (collected from the :app ViewModels at the call site) ----
    browserState: BrowserState,
    formFields: Map<String, String>,
    renderingMode: RenderingMode,
    isIdentified: Boolean,
    identifyInProgress: Boolean,
    identifyError: UiMessage?,
    /** Destination hashes opted into "Always identify to this node". */
    autoIdentifyNodes: Set<String>,
    imageLoadingMode: ImageLoadingMode,
    isPullRefreshing: Boolean,
    /** Key set of the saved-pages store, driving the bookmark icon. */
    savedPageKeys: Set<String>,
    canGoBack: Boolean,
    downloadState: DownloadState,
    /** Per-partial render state (loading/loaded/error + document). */
    partialStates: Map<String, PartialManager.PartialState>,
    /** Per-image render state (gates the bulk image menu items via its size). */
    imageStates: Map<String, PageImageState>,
    /** The browser ViewModel's navigation events (lxmf@ links, http/https URLs). */
    navigationEvents: Flow<NavigationEvent>,
    // ---- actions (the call site forwards to the ViewModels) ----
    onLoadPage: (nodeHash: String, path: String, restoreSession: Boolean, requestData: String?) -> Unit,
    onGoBack: () -> Boolean,
    onRefresh: () -> Unit,
    onCancelLoading: () -> Unit,
    onRetry: () -> Unit,
    onNavigateToUrl: (String) -> Unit,
    onNavigateToLink: (destination: String, fieldNames: List<String>) -> Unit,
    onUpdateField: (name: String, value: String) -> Unit,
    onRetryPageImage: (String) -> Unit,
    onIdentifyToNode: () -> Unit,
    onClearIdentifyError: () -> Unit,
    onSetAutoIdentifyForNode: (nodeHash: String, enabled: Boolean) -> Unit,
    onSetRenderingMode: (RenderingMode) -> Unit,
    onSetImageLoadingMode: (ImageLoadingMode) -> Unit,
    onLoadPageImages: (forceReload: Boolean) -> Unit,
    onClearImageCache: () -> Unit,
    onCloseSiteAction: () -> Unit,
    onClearDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onToggleSaved: (nodeHash: String, persistPath: String, label: String?, requestData: String?) -> Unit,
    /** Pin a launcher shortcut for a page; false when the launcher cannot pin. */
    onPinShortcut: (NomadNetShortcutSpec) -> Boolean,
) {
    var showMenu by remember { mutableStateOf(false) }
    var showIdentifyConfirm by remember { mutableStateOf(false) }
    val currentPage =
        (browserState as? BrowserState.PageLoaded)
            ?.let { "${it.nodeHash}:${it.path}" }
    var zoomScale by remember(currentPage) { mutableFloatStateOf(1f) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current

    // URL bar state
    var isEditingUrl by remember { mutableStateOf(false) }
    var urlFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    val urlFocusRequester = remember { FocusRequester() }

    // Load the page this browser entry was opened for. [restoreSession] is set
    // only by the tab home's Continue row, which reopens the page the user was
    // on - drafts and in-page history included - from the in-memory session
    // snapshot instead of re-fetching it. Every other entry point is ordinary
    // navigation and honours the site's freshness directive.
    LaunchedEffect(destinationHash, initialPath, restoreSession, initialRequestData) {
        if (browserState is BrowserState.Initial && destinationHash.isNotEmpty()) {
            onLoadPage(destinationHash, initialPath, restoreSession, initialRequestData)
        }
    }

    // Focus the address bar when editing starts (e.g. from the home entry
    // prompt). The TextField only composes while editing, so give it a frame
    // before requesting focus; swallow the case where editing already ended.
    LaunchedEffect(isEditingUrl) {
        if (isEditingUrl) {
            delay(100)
            runCatching { urlFocusRequester.requestFocus() }
        }
    }

    // Collect navigation events (e.g., lxmf@ links, http/https URLs)
    LaunchedEffect(navigationEvents) {
        navigationEvents.collect { event ->
            when (event) {
                is NavigationEvent.OpenConversation -> onOpenConversation(event.destinationHash)
                is NavigationEvent.OpenUrl -> onOpenUrl(event.url)
            }
        }
    }

    // Show identify errors via snackbar
    LaunchedEffect(identifyError) {
        identifyError?.let {
            snackbarHostState.showSnackbar(it.resolve(context))
            onClearIdentifyError()
        }
    }

    // Handle system back — cancel URL editing first, then browser history
    BackHandler(enabled = isEditingUrl || canGoBack) {
        if (isEditingUrl) {
            isEditingUrl = false
            focusManager.clearFocus()
        } else {
            onGoBack()
        }
    }

    // Show download dialog when download is active or completed
    if (downloadState.isActive || downloadState.filePath != null || downloadState.error != null) {
        NomadNetDownloadDialog(
            downloadState = downloadState,
            onDismiss = { onClearDownload() },
            onCancel = { onCancelDownload() },
            onOpen = { path ->
                openDownloadedFile(context, path)
                onClearDownload()
            },
            onShare = { path ->
                shareDownloadedFile(context, path)
                onClearDownload()
            },
        )
    }

    if (showIdentifyConfirm) {
        // Derive the "always identify" toggle from the persisted set for the
        // current node; the Switch reflects (and writes) that state via
        // setAutoIdentifyForNode, so it stays in sync with recomposition.
        val loadedNodeHash =
            (browserState as? BrowserState.PageLoaded)?.nodeHash.orEmpty()
        val autoIdentifyOn = loadedNodeHash.isNotEmpty() && loadedNodeHash in autoIdentifyNodes
        // Resolve the toggle snackbar labels here (composable context) so the
        // non-suspend switch handler can hand them to the suspend snackbar.
        val autoIdentifyEnabledMsg = stringResource(R.string.nomadnet_auto_identify_enabled_snackbar)
        val autoIdentifyDisabledMsg = stringResource(R.string.nomadnet_auto_identify_disabled_snackbar)
        ScrollableAlertDialog(
            onDismissRequest = { showIdentifyConfirm = false },
            icon = {
                Icon(
                    Icons.Default.Fingerprint,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = {
                Text(
                    if (isIdentified) {
                        stringResource(R.string.nomadnet_identify_dialog_title_identified)
                    } else {
                        stringResource(R.string.nomadnet_identify_dialog_title)
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (isIdentified) {
                            stringResource(R.string.nomadnet_identify_dialog_body_identified)
                        } else {
                            stringResource(R.string.nomadnet_identify_dialog_body)
                        },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.nomadnet_identify_always_toggle),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(R.string.nomadnet_identify_always_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = autoIdentifyOn,
                            onCheckedChange = { newValue ->
                                if (loadedNodeHash.isNotEmpty()) {
                                    onSetAutoIdentifyForNode(loadedNodeHash, newValue)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (newValue) autoIdentifyEnabledMsg else autoIdentifyDisabledMsg,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showIdentifyConfirm = false
                        if (!isIdentified) {
                            // Only trigger the identification request. The
                            // "always identify" opt-in is owned solely by the
                            // toggle above; re-persisting it from here with the
                            // (possibly stale) snapshot raced a just-made
                            // toggle-off and could restore the node.
                            onIdentifyToNode()
                        }
                    },
                ) {
                    Text(
                        if (isIdentified) {
                            stringResource(R.string.nomadnet_identify_done_button)
                        } else {
                            stringResource(R.string.nomadnet_identify_button)
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showIdentifyConfirm = false }) {
                    Text(stringResource(R.string.nomadnet_identify_cancel_button))
                }
            },
        )
    }

    Scaffold(
        // MainActivity's NavHost owns the bottom edge (max(ime, navClearance)
        // padding), so snackbars clear the keyboard/bar without screen-local
        // clearance.
        snackbarHost = {
            Box(
                modifier = Modifier.fillMaxWidth(),
            ) {
                SnackbarHost(snackbarHostState)
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    // Derive URL from compose state (not viewModel.getCurrentUrl())
                    // so Compose tracks the dependency and recomposes the title
                    val currentUrl =
                        (browserState as? BrowserState.PageLoaded)?.let {
                            "${it.nodeHash}:${buildNomadNetPersistPath(it.path, it.fieldTokens)}"
                        }
                    if (currentUrl != null || isEditingUrl) {
                        // Address bar — rounded container with contrasting background
                        BasicTextField(
                            value = urlFieldValue,
                            onValueChange = { urlFieldValue = it },
                            singleLine = true,
                            textStyle =
                                TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions =
                                KeyboardActions(
                                    onGo = {
                                        onNavigateToUrl(urlFieldValue.text)
                                        isEditingUrl = false
                                        focusManager.clearFocus()
                                    },
                                ),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .focusRequester(urlFocusRequester)
                                    // onFocusEvent (not onFocusChanged): fires only on real
                                    // focus transitions. onFocusChanged also re-fires the
                                    // initial unfocused state when this field composes,
                                    // which used to immediately cancel edit mode the moment
                                    // the "Enter address" prompt turned it on.
                                    .onFocusEvent { focusState ->
                                        if (focusState.isFocused && !isEditingUrl) {
                                            isEditingUrl = true
                                            val text = currentUrl ?: ""
                                            urlFieldValue =
                                                TextFieldValue(
                                                    text = text,
                                                    selection = TextRange(0, text.length),
                                                )
                                        } else if (!focusState.isFocused && isEditingUrl) {
                                            isEditingUrl = false
                                        }
                                    },
                            decorationBox = { innerTextField ->
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .background(
                                                MaterialTheme.colorScheme.surface,
                                                RoundedCornerShape(20.dp),
                                            ).padding(horizontal = 12.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    innerTextField()
                                }
                            },
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.nomadnet_browser_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (isEditingUrl) {
                            isEditingUrl = false
                            focusManager.clearFocus()
                        } else if (!onGoBack()) {
                            onBackClick()
                        }
                    }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    val loadedForBookmark = browserState as? BrowserState.PageLoaded
                    if (loadedForBookmark != null) {
                        // Saved pages are keyed by node + persist path (field
                        // block included), so a saved forum thread is its own
                        // entry rather than collapsing onto the node's index.
                        val bookmarkPath =
                            buildNomadNetPersistPath(loadedForBookmark.path, loadedForBookmark.fieldTokens)
                        val saved =
                            NomadNetSavedSites.key(
                                loadedForBookmark.nodeHash,
                                bookmarkPath,
                                loadedForBookmark.requestData,
                            ) in savedPageKeys
                        IconButton(
                            onClick = {
                                onToggleSaved(
                                    loadedForBookmark.nodeHash,
                                    bookmarkPath,
                                    NomadNetShortcuts.pageTitle(loadedForBookmark.document),
                                    // Form-result pages record the request that
                                    // produced them, so reopening replays it.
                                    loadedForBookmark.requestData,
                                )
                            },
                        ) {
                            Icon(
                                imageVector =
                                    if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription =
                                    stringResource(
                                        if (saved) R.string.nomadnet_bookmark_remove_cd else R.string.nomadnet_bookmark_add_cd,
                                    ),
                                tint =
                                    if (saved) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                            )
                        }
                    }
                    if (browserState is BrowserState.PageLoaded) {
                        // Tappable even when already identified: re-opening the
                        // dialog then shows manage mode (toggle state + Done).
                        IconButton(
                            onClick = { showIdentifyConfirm = true },
                            enabled = !identifyInProgress,
                        ) {
                            Icon(
                                Icons.Default.Fingerprint,
                                contentDescription =
                                    if (isIdentified) {
                                        stringResource(R.string.nomadnet_identify_manage_cd)
                                    } else {
                                        stringResource(R.string.nomadnet_identify_cd)
                                    },
                                tint =
                                    if (isIdentified) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                            )
                        }
                        IconButton(onClick = { onRefresh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.nomadnet_refresh_cd))
                        }
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.nomadnet_menu_cd))
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                        ) {
                            // Copy URL / Share / home-screen shortcut — derive from compose state
                            val loadedPage = browserState as? BrowserState.PageLoaded
                            val shareableUrl =
                                loadedPage?.let {
                                    NomadNetShortcuts.deepLink(
                                        it.nodeHash,
                                        buildNomadNetPersistPath(it.path, it.fieldTokens),
                                    )
                                }
                            if (shareableUrl != null) {
                                val shareChooserTitle = stringResource(R.string.nomadnet_share_chooser_title)
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nomadnet_copy_url)) },
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(shareableUrl))
                                        showMenu = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nomadnet_share)) },
                                    onClick = {
                                        val intent =
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareableUrl)
                                            }
                                        context.startActivity(Intent.createChooser(intent, shareChooserTitle))
                                        showMenu = false
                                    },
                                )
                                NomadNetAddToHomeScreenMenuItem(
                                    page = loadedPage,
                                    onAddToHomeScreen = { spec -> onPinShortcut(spec) },
                                    onUnsupportedLauncher = {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(
                                                context.getString(R.string.nomadnet_add_to_home_screen_unsupported),
                                            )
                                        }
                                    },
                                    onDismissMenu = { showMenu = false },
                                )
                                HorizontalDivider()
                            }

                            RenderingMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        val labelRes =
                                            when (mode) {
                                                RenderingMode.MONOSPACE_SCROLL -> R.string.nomadnet_rendering_monospace_scroll
                                                RenderingMode.MONOSPACE_ZOOM -> R.string.nomadnet_rendering_monospace_zoom
                                                RenderingMode.PROPORTIONAL_WRAP -> R.string.nomadnet_rendering_proportional_wrap
                                            }
                                        Text(stringResource(labelRes))
                                    },
                                    leadingIcon = {
                                        RadioButton(
                                            selected = renderingMode == mode,
                                            onClick = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    },
                                    onClick = {
                                        onSetRenderingMode(mode)
                                        showMenu = false
                                    },
                                )
                            }
                            HorizontalDivider()

                            // Image loading (upstream `image_loading`: "How, or
                            // if at all, to load page images").
                            ImageLoadingMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        val labelRes =
                                            when (mode) {
                                                ImageLoadingMode.NEVER -> R.string.nomadnet_images_never
                                                ImageLoadingMode.MANUAL -> R.string.nomadnet_images_manual
                                                ImageLoadingMode.AUTO -> R.string.nomadnet_images_auto
                                                ImageLoadingMode.ALWAYS -> R.string.nomadnet_images_always
                                            }
                                        Text(stringResource(labelRes))
                                    },
                                    leadingIcon = {
                                        RadioButton(
                                            selected = imageLoadingMode == mode,
                                            onClick = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    },
                                    onClick = {
                                        onSetImageLoadingMode(mode)
                                        showMenu = false
                                    },
                                )
                            }
                            HorizontalDivider()

                            // Upstream Ctrl+L / Ctrl+X: explicit bulk load.
                            // Visible only in manual mode (auto/always load on
                            // their own; never blocks even explicit loads).
                            if (imageLoadingMode == ImageLoadingMode.MANUAL) {
                                if (imageStates.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.nomadnet_load_all_images)) },
                                        leadingIcon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                                        onClick = {
                                            onLoadPageImages(false)
                                            showMenu = false
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.nomadnet_reload_all_images)) },
                                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                        onClick = {
                                            onLoadPageImages(true)
                                            showMenu = false
                                        },
                                    )
                                }
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.nomadnet_clear_image_cache)) },
                                leadingIcon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
                                onClick = {
                                    onClearImageCache()
                                    showMenu = false
                                },
                            )
                            HorizontalDivider()
                            BrowserCloseSiteMenuItem(
                                onCloseSite = {
                                    showMenu = false
                                    // Close Site is more than Back: it clears the
                                    // session and forgets the persisted last-node
                                    // binding. The caller decides navigation: the
                                    // standalone browser pops, the tab home stays
                                    // put and swaps to the address prompt.
                                    onCloseSiteAction()
                                    if (onCloseSite != null) onCloseSite() else onBackClick()
                                },
                            )
                        }
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
            )
        },
    ) { paddingValues ->
        when (val state = browserState) {
            is BrowserState.Initial -> {
                // Nothing to show yet
            }

            is BrowserState.Loading -> {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = state.statusMessage.resolve(context),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(16.dp))
                    TextButton(onClick = { onCancelLoading() }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }

            is BrowserState.PageLoaded -> {
                // Update URL field when page changes (only if not editing)
                LaunchedEffect(state.nodeHash, state.path, state.fieldTokens) {
                    if (!isEditingUrl) {
                        val url = "${state.nodeHash}:${buildNomadNetPersistPath(state.path, state.fieldTokens)}"
                        urlFieldValue = TextFieldValue(url)
                    }
                }

                PullToRefreshBox(
                    isRefreshing = isPullRefreshing,
                    onRefresh = { onRefresh() },
                    // Keyboard and bottom-bar clearance is owned by MainActivity's
                    // NavHost inset (max(ime, navClearance)); no screen-local
                    // imePadding or clearance band here.
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                ) {
                    if (renderingMode == RenderingMode.MONOSPACE_SCROLL) {
                        // BoxWithConstraints captures viewport width before
                        // horizontalScroll unbounds it — needed for text centering
                        BoxWithConstraints(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .clipToBounds()
                                    .pointerInput(Unit) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            do {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                if (event.changes.size >= 2) {
                                                    val zoom = event.calculateZoom()
                                                    if (zoom != 1f) {
                                                        zoomScale = (zoomScale * zoom).coerceIn(0.5f, 3f)
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                }
                                            } while (event.changes.any { it.pressed })
                                        }
                                    },
                        ) {
                            // Subtract horizontal padding (8.dp * 2) so lines fill viewport
                            val viewportLineWidth = maxWidth - 16.dp
                            // Viewport size in px, captured here before verticalScroll /
                            // horizontalScroll unbound the constraints to Infinity.
                            val viewportWidthPx = constraints.maxWidth
                            val viewportHeightPx = constraints.maxHeight
                            Column(
                                modifier =
                                    Modifier
                                        .verticalScroll(rememberScrollState())
                                        .horizontalScroll(rememberScrollState())
                                        .layout { measurable, constraints ->
                                            val placeable = measurable.measure(constraints)
                                            // Report a scrollable area no smaller than the
                                            // viewport so the whole screen catches pan gestures
                                            // even when the page is shorter than the screen
                                            // (issue #681). Clamping the reported size — rather
                                            // than forcing the content to fill via fillMaxSize —
                                            // keeps the scroll extent tied to the real (scaled)
                                            // content height, so a short page is neither
                                            // scrollable into blank space when zoomed in nor
                                            // dead-zoned when zoomed out.
                                            val scaledWidth =
                                                (placeable.width * zoomScale)
                                                    .roundToInt()
                                                    .coerceAtLeast(viewportWidthPx)
                                            val scaledHeight =
                                                (placeable.height * zoomScale)
                                                    .roundToInt()
                                                    .coerceAtLeast(viewportHeightPx)
                                            layout(scaledWidth, scaledHeight) {
                                                placeable.placeRelativeWithLayer(0, 0) {
                                                    scaleX = zoomScale
                                                    scaleY = zoomScale
                                                    transformOrigin = TransformOrigin(0f, 0f)
                                                }
                                            }
                                        }.padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                MicronPageContent(
                                    document = state.document,
                                    formFields = formFields,
                                    renderingMode = renderingMode,
                                    onLinkClick = { destination, fieldNames ->
                                        onNavigateToLink(destination, fieldNames)
                                    },
                                    onFieldUpdate = { name, value ->
                                        onUpdateField(name, value)
                                    },
                                    minLineWidth = viewportLineWidth,
                                    partialStates = partialStates,
                                    imageStates = imageStates,
                                    onImageTapToLoad = { key -> onRetryPageImage(key) },
                                    onImageReload = { key -> onRetryPageImage(key) },
                                    onCopyImageLink = { url -> clipboardManager.setText(AnnotatedString(url)) },
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            val lines = state.document.lines
                            items(
                                count = lines.size,
                            ) { index ->
                                MicronPageContent(
                                    document =
                                        network.columba.app.micron
                                            .MicronDocument(
                                                lines = listOf(lines[index]),
                                                pageBackground = state.document.pageBackground,
                                                pageForeground = state.document.pageForeground,
                                            ),
                                    formFields = formFields,
                                    renderingMode = renderingMode,
                                    onLinkClick = { destination, fieldNames ->
                                        onNavigateToLink(destination, fieldNames)
                                    },
                                    onFieldUpdate = { name, value ->
                                        onUpdateField(name, value)
                                    },
                                    partialStates = partialStates,
                                    imageStates = imageStates,
                                    onImageTapToLoad = { key -> onRetryPageImage(key) },
                                    onImageReload = { key -> onRetryPageImage(key) },
                                    onCopyImageLink = { url -> clipboardManager.setText(AnnotatedString(url)) },
                                    lineIndexOffset = index,
                                )
                            }
                        }
                    }
                }
            }

            is BrowserState.Error -> {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.nomadnet_failed_to_load_page),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.message.resolve(context),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { onRetry() }) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.nomadnet_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun NomadNetDownloadDialog(
    downloadState: DownloadState,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
) {
    val context = LocalContext.current
    ScrollableAlertDialog(
        onDismissRequest = { if (!downloadState.isActive) onDismiss() },
        title = {
            Text(
                if (downloadState.isActive) {
                    stringResource(R.string.nomadnet_status_downloading)
                } else if (downloadState.error != null) {
                    stringResource(R.string.nomadnet_download_failed_title)
                } else {
                    stringResource(R.string.nomadnet_download_complete_title)
                },
            )
        },
        text = {
            Column {
                if (downloadState.isActive) {
                    Text(downloadState.fileName, style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { downloadState.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "${(downloadState.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (downloadState.error != null) {
                    Text(
                        downloadState.error.resolve(context),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(downloadState.fileName, style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        formatFileSize(downloadState.fileSize),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (downloadState.isActive) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            } else if (downloadState.filePath != null) {
                TextButton(onClick = { onOpen(downloadState.filePath) }) { Text(stringResource(R.string.nomadnet_open)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.nomadnet_ok)) }
            }
        },
        dismissButton = {
            if (!downloadState.isActive && downloadState.filePath != null) {
                TextButton(onClick = { onShare(downloadState.filePath) }) { Text(stringResource(R.string.nomadnet_share)) }
            } else if (!downloadState.isActive) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.nomadnet_close)) }
            }
        },
    )
}

private fun openDownloadedFile(
    context: android.content.Context,
    filePath: String,
) {
    try {
        val file = File(filePath)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mimeType = getMimeTypeFromFileName(file.name)
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.nomadnet_open_with)))
    } catch (_: Exception) {
        // No app available to handle this file type
    }
}

private fun shareDownloadedFile(
    context: android.content.Context,
    filePath: String,
) {
    try {
        val file = File(filePath)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mimeType = getMimeTypeFromFileName(file.name)
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.nomadnet_share_file)))
    } catch (_: Exception) {
        // No app available to share
    }
}

private fun getMimeTypeFromFileName(fileName: String): String {
    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
}

private fun formatFileSize(bytes: Long): String =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }

@Composable
internal fun BrowserCloseSiteMenuItem(onCloseSite: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.nomadnet_close_site)) },
        leadingIcon = {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
            )
        },
        onClick = onCloseSite,
    )
}

/**
 * "Add to home screen" action for the displayed NomadNet page.
 *
 * Extracted so the shortcut's label/deep-link derivation and the
 * unsupported-launcher fallback are testable on their own — the full screen
 * needs the browser ViewModels. [onAddToHomeScreen] returns whether the
 * launcher accepted the pin request; a launcher without pin support returns
 * false and reports through [onUnsupportedLauncher] rather than failing
 * silently.
 */
@Composable
internal fun NomadNetAddToHomeScreenMenuItem(
    page: BrowserState.PageLoaded,
    onAddToHomeScreen: (NomadNetShortcutSpec) -> Boolean,
    onUnsupportedLauncher: () -> Unit,
    onDismissMenu: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.nomadnet_add_to_home_screen)) },
        leadingIcon = { Icon(Icons.Default.Home, contentDescription = null) },
        onClick = {
            onDismissMenu()
            val spec =
                NomadNetShortcuts.spec(
                    nodeHash = page.nodeHash,
                    persistPath = buildNomadNetPersistPath(page.path, page.fieldTokens),
                    pageTitle = NomadNetShortcuts.pageTitle(page.document),
                    // A form-result page's request is replayed from the
                    // shortcut's intent extra; without it the pin re-fetches
                    // with empty form values.
                    requestData = page.requestData,
                )
            if (!onAddToHomeScreen(spec)) onUnsupportedLauncher()
        },
    )
}
