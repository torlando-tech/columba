package network.columba.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import network.columba.app.ui.R
import network.columba.app.domain.util.HexCodec
import kotlinx.coroutines.launch
import network.columba.app.data.model.EnrichedContact
import network.columba.app.ui.components.AddContactConfirmationDialog
import network.columba.app.ui.components.ScrollableAlertDialog
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

private const val TAG = "QrScannerScreen"

/** Shown when CameraX cannot be initialized on this device (see [initializeCameraProvider]). */
internal const val CAMERA_UNAVAILABLE_MESSAGE = "Camera unavailable on this device"

/**
 * Resolves the CameraX provider [future] and hands the result to [bindUseCases].
 *
 * `Future.get()` rethrows any failure from CameraX initialization wrapped in an
 * `ExecutionException`. Some devices and emulators (e.g. BlueStacks) expose a virtual
 * camera whose stream configuration reports a format that is not defined in `ImageFormat`
 * or `PixelFormat`, which makes CameraX throw during camera enumeration (COLUMBA-BA).
 * Catch it here so an unusable camera surfaces an error via [onCameraError] instead of
 * propagating off the main-thread listener and crashing the app.
 *
 * Generic over the provider type purely so the failure handling can be unit-tested
 * without constructing a real (final, privately-constructed) `ProcessCameraProvider`.
 */
internal fun <T> initializeCameraProvider(
    future: Future<T>,
    onCameraError: (String) -> Unit,
    bindUseCases: (T) -> Unit,
) {
    try {
        bindUseCases(future.get())
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        // Covers both future.get() (init) and bindUseCases (binding), so keep the label
        // stage-neutral rather than asserting which stage failed.
        Log.e(TAG, "Camera setup interrupted", e)
        onCameraError(CAMERA_UNAVAILABLE_MESSAGE)
    } catch (e: Exception) {
        Log.e(TAG, "Camera setup failed", e)
        onCameraError(CAMERA_UNAVAILABLE_MESSAGE)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerScreen(
    onBackClick: () -> Unit = {},
    onQrScanned: (qrData: String) -> Unit = {},
    onNavigateToConversation: ((destinationHash: String, name: String?) -> Unit)? = null,
    grantedCameraPermission: Boolean,
    permissionRationaleRes: Int,
    decodeQrPayload: (qrData: String) -> Pair<String, ByteArray>?,
    checkContactExists: suspend (destinationHash: String) -> EnrichedContact?,
    addContactFromQrCode: suspend (qrData: String, nickname: String?) -> Boolean,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hapticFeedback = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(grantedCameraPermission)
    }
    var showPermissionDenied by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var scanSuccess by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Confirmation dialog state (for new contacts)
    var showConfirmationDialog by remember { mutableStateOf(false) }
    var pendingContactHash by remember { mutableStateOf<String?>(null) }
    var pendingContactPubKey by remember { mutableStateOf<ByteArray?>(null) }

    // Contact already exists dialog state
    var showContactExistsDialog by remember { mutableStateOf(false) }
    var existingContactName by remember { mutableStateOf<String?>(null) }

    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { isGranted ->
            hasCameraPermission = isGranted
            if (!isGranted) {
                showPermissionDenied = true
            }
        }

    DisposableEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        onDispose {
            cameraExecutor.shutdown()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.qr_scanner_title)) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    if (hasCameraPermission) {
                        IconButton(onClick = { torchEnabled = !torchEnabled }) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                contentDescription = if (torchEnabled) stringResource(R.string.qr_scanner_turn_off_flash) else stringResource(R.string.qr_scanner_turn_on_flash),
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
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            when {
                !hasCameraPermission -> {
                    PermissionRequiredContent(
                        showDenied = showPermissionDenied,
                        permissionRationaleRes = permissionRationaleRes,
                        onRequestPermission = {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onOpenSettings = {
                            val intent =
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                            context.startActivity(intent)
                        },
                    )
                }
                else -> {
                    CameraPreviewWithOverlay(
                        cameraExecutor = cameraExecutor,
                        torchEnabled = torchEnabled,
                        onCameraError = { message -> errorMessage = message },
                        onQrCodeDetected = { qrData ->
                            if (!scanSuccess && !showConfirmationDialog) { // Only process if not already processing
                                // Decode and validate the QR code
                                val decodedData = decodeQrPayload(qrData)
                                if (decodedData != null) {
                                    val (hashHex, publicKey) = decodedData
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scanSuccess = true

                                    // Check if contact already exists
                                    scope.launch {
                                        pendingContactHash = hashHex
                                        val existingContact = checkContactExists(hashHex)
                                        if (existingContact != null) {
                                            // Contact exists - show info dialog
                                            Log.d(TAG, "Contact already exists: $hashHex")
                                            existingContactName = existingContact.displayName
                                            showContactExistsDialog = true
                                        } else {
                                            // New contact - show confirmation dialog
                                            Log.d(TAG, "New contact detected, showing confirmation dialog: $hashHex")
                                            pendingContactPubKey = publicKey
                                            showConfirmationDialog = true
                                        }
                                    }
                                } else {
                                    errorMessage = "Invalid QR code format"
                                }
                            }
                        },
                    )

                    // Error/Instruction overlay
                    Column(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 16.dp, start = 32.dp, end = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        when {
                            errorMessage != null -> {
                                Card(
                                    colors =
                                        CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                        ),
                                    modifier = Modifier.padding(bottom = 16.dp),
                                ) {
                                    Text(
                                        text = errorMessage!!,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(16.dp),
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            !showConfirmationDialog -> {
                                Card(
                                    colors =
                                        CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                                        ),
                                ) {
                                    Text(
                                        text = stringResource(R.string.qr_scanner_hint),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(16.dp),
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Confirmation dialog
            if (showConfirmationDialog && pendingContactHash != null) {
                AddContactConfirmationDialog(
                    destinationHash = pendingContactHash!!,
                    onDismiss = {
                        showConfirmationDialog = false
                        scanSuccess = false
                        pendingContactHash = null
                        pendingContactPubKey = null
                        errorMessage = null
                    },
                    onConfirm = { nickname ->
                        if (!showConfirmationDialog) return@AddContactConfirmationDialog
                        val hash = pendingContactHash ?: return@AddContactConfirmationDialog
                        val key = pendingContactPubKey ?: return@AddContactConfirmationDialog
                        val payload = "lxma://$hash:${HexCodec.encode(key)}"
                        showConfirmationDialog = false
                        scope.launch {
                            if (addContactFromQrCode(payload, nickname)) {
                                onQrScanned(payload)
                                onNavigateToConversation?.invoke(hash, nickname) ?: onBackClick()
                            } else {
                                errorMessage = context.getString(R.string.contact_toggle_save_failed)
                                scanSuccess = false
                            }
                        }
                    },
                )
            }

            // Contact already exists dialog
            if (showContactExistsDialog) {
                ScrollableAlertDialog(
                    onDismissRequest = {
                        showContactExistsDialog = false
                        scanSuccess = false
                        existingContactName = null
                        errorMessage = null
                        onBackClick()
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = stringResource(R.string.qr_scanner_contact_exists_cd),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.qr_scanner_contact_already_added),
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                        )
                    },
                    text = {
                        Column {
                            Text(
                                text = existingContactName?.let {
                                    stringResource(R.string.qr_scanner_contact_already_added_body_with_name, it)
                                } ?: stringResource(R.string.qr_scanner_contact_already_added_body),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                            )
                            pendingContactHash?.let { hash ->
                                androidx.compose.foundation.text.selection.SelectionContainer {
                                    Text(hash, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showContactExistsDialog = false
                                val address = pendingContactHash
                                if (address != null && onNavigateToConversation != null) {
                                    onNavigateToConversation(address, existingContactName)
                                } else {
                                    onBackClick()
                                }
                            },
                        ) {
                            Text(stringResource(if (onNavigateToConversation == null) android.R.string.ok else R.string.new_message_start_conversation))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PermissionRequiredContent(
    showDenied: Boolean,
    permissionRationaleRes: Int,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (showDenied) stringResource(R.string.qr_scanner_camera_permission_denied) else stringResource(R.string.qr_scanner_camera_permission_required),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = stringResource(permissionRationaleRes),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(24.dp))

        if (showDenied) {
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.qr_scanner_open_settings))
            }
        } else {
            Button(
                onClick = onRequestPermission,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.qr_scanner_grant_permission))
            }
        }
    }
}

@Composable
private fun CameraPreviewWithOverlay(
    cameraExecutor: ExecutorService,
    torchEnabled: Boolean,
    onQrCodeDetected: (String) -> Unit,
    onCameraError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var camera by remember { mutableStateOf<Camera?>(null) }

    // Update torch state when torchEnabled changes
    LaunchedEffect(torchEnabled, camera) {
        camera?.cameraControl?.enableTorch(torchEnabled)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

                cameraProviderFuture.addListener({
                    initializeCameraProvider(
                        future = cameraProviderFuture,
                        onCameraError = onCameraError,
                    ) { cameraProvider ->
                        val preview =
                            Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }

                        val imageAnalyzer =
                            ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .also {
                                    it.setAnalyzer(
                                        cameraExecutor,
                                        QrCodeAnalyzer { qrCode ->
                                            onQrCodeDetected(qrCode)
                                        },
                                    )
                                }

                        cameraProvider.unbindAll()
                        camera =
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                imageAnalyzer,
                            )
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Overlay with viewfinder
        ScannerOverlay()
    }
}

@Composable
private fun ScannerOverlay() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val canvasWidth = size.width
        val canvasHeight = size.height

        // Viewfinder dimensions (square in center)
        val viewfinderSize = minOf(canvasWidth, canvasHeight) * 0.7f
        val left = (canvasWidth - viewfinderSize) / 2f
        val top = (canvasHeight - viewfinderSize) / 2f

        // Draw semi-transparent overlay
        drawRect(
            color = Color.Black.copy(alpha = 0.5f),
            size = size,
        )

        // Cut out the viewfinder area
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(viewfinderSize, viewfinderSize),
            cornerRadius = CornerRadius(16.dp.toPx()),
            blendMode = BlendMode.Clear,
        )

        // Draw viewfinder border
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(left, top),
            size = Size(viewfinderSize, viewfinderSize),
            cornerRadius = CornerRadius(16.dp.toPx()),
            style = Stroke(width = 4.dp.toPx()),
        )

        // Draw corner indicators
        val cornerLength = 30.dp.toPx()
        val cornerStroke = 6.dp.toPx()

        // Top-left corner
        drawLine(
            color = Color.Green,
            start = Offset(left, top),
            end = Offset(left + cornerLength, top),
            strokeWidth = cornerStroke,
        )
        drawLine(
            color = Color.Green,
            start = Offset(left, top),
            end = Offset(left, top + cornerLength),
            strokeWidth = cornerStroke,
        )

        // Top-right corner
        drawLine(
            color = Color.Green,
            start = Offset(left + viewfinderSize, top),
            end = Offset(left + viewfinderSize - cornerLength, top),
            strokeWidth = cornerStroke,
        )
        drawLine(
            color = Color.Green,
            start = Offset(left + viewfinderSize, top),
            end = Offset(left + viewfinderSize, top + cornerLength),
            strokeWidth = cornerStroke,
        )

        // Bottom-left corner
        drawLine(
            color = Color.Green,
            start = Offset(left, top + viewfinderSize),
            end = Offset(left + cornerLength, top + viewfinderSize),
            strokeWidth = cornerStroke,
        )
        drawLine(
            color = Color.Green,
            start = Offset(left, top + viewfinderSize),
            end = Offset(left, top + viewfinderSize - cornerLength),
            strokeWidth = cornerStroke,
        )

        // Bottom-right corner
        drawLine(
            color = Color.Green,
            start = Offset(left + viewfinderSize, top + viewfinderSize),
            end = Offset(left + viewfinderSize - cornerLength, top + viewfinderSize),
            strokeWidth = cornerStroke,
        )
        drawLine(
            color = Color.Green,
            start = Offset(left + viewfinderSize, top + viewfinderSize),
            end = Offset(left + viewfinderSize, top + viewfinderSize - cornerLength),
            strokeWidth = cornerStroke,
        )
    }
}

private class QrCodeAnalyzer(
    private val onQrCodeDetected: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val reader =
        MultiFormatReader().apply {
            val hints =
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                )
            setHints(hints)
        }

    private var lastScannedTime = 0L
    private val scanCooldown = 2000L // 2 seconds between scans

    @androidx.camera.core.ExperimentalGetImage
    override fun analyze(imageProxy: ImageProxy) {
        val currentTime = System.currentTimeMillis()

        // Throttle scanning to avoid multiple detections
        if (currentTime - lastScannedTime < scanCooldown) {
            imageProxy.close()
            return
        }

        val image = imageProxy.image
        if (image != null) {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val data = ByteArray(buffer.remaining())
            buffer.get(data)

            // Use rowStride as dataWidth — on some devices (e.g. LineageOS/Xperia)
            // the row stride includes padding bytes beyond the image width, and using
            // imageProxy.width would misalign every row after the first.
            val rowStride = plane.rowStride

            val source =
                PlanarYUVLuminanceSource(
                    data,
                    rowStride,
                    imageProxy.height,
                    0,
                    0,
                    imageProxy.width,
                    imageProxy.height,
                    false,
                )

            val binaryBitmap = BinaryBitmap(HybridBinarizer(source))

            try {
                val result = reader.decode(binaryBitmap)
                result?.text?.let { qrText ->
                    lastScannedTime = currentTime
                    onQrCodeDetected(qrText)
                    Log.d(TAG, "QR Code detected: $qrText")
                }
            } catch (e: Exception) {
                // No QR code found in this frame
            } finally {
                reader.reset()
            }
        }

        imageProxy.close()
    }
}
