package dev.lazyremote.app.qr

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lazyremote.app.R
import dev.lazyremote.app.ui.AppIcons
import dev.lazyremote.app.ui.ErrorCard
import dev.lazyremote.app.ui.PlainButton
import dev.lazyremote.app.ui.PrimaryButton
import dev.lazyremote.app.ui.ScreenLayout
import dev.lazyremote.app.ui.TonalButton
import dev.lazyremote.client.PermissionRequest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** What the user answered to Android about the camera. */
private enum class CameraAccess { ASKING, GRANTED, REFUSED }

private const val TAG = "LazyRemoteQr"

/** The frames that are read (RES-009). Without this, CameraX gives 640x480 ones, and prefers 4:3 to 16:9. */
private val ANALYSIS_RESOLUTION = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
    .setResolutionStrategy(
        ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
    )
    .build()

/**
 * Reads the computer's `IP:port` from its QR code: CameraX opens the back camera and ZXing reads the code on the phone.
 * [onCode] says whether the content was accepted; when it was not, the reader stays open and says why.
 */
@Composable
fun QrScannerScreen(onCode: (String) -> Boolean, onTypeAddress: () -> Unit) {
    val context = LocalContext.current
    var access by rememberSaveable { mutableStateOf(CameraAccess.ASKING) }
    // Asked once, so turning the phone does not ask again after a refusal.
    var asked by rememberSaveable { mutableStateOf(false) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val request = rememberSaveable(saver = Saver({ it.explainedBefore }, ::PermissionRequest)) { PermissionRequest() }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        access = if (granted) CameraAccess.GRANTED else CameraAccess.REFUSED
        if (request.end(granted, context.explainsCamera())) context.openAppSettings()
    }

    // The answer can also change in Android's settings.
    LifecycleResumeEffect(Unit) {
        if (context.canUseCamera()) {
            access = CameraAccess.GRANTED
        } else if (access == CameraAccess.GRANTED) {
            access = CameraAccess.REFUSED
        }
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        if (!asked && !context.canUseCamera()) {
            asked = true
            launcher.launch(Manifest.permission.CAMERA)
        }
    }

    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Box(Modifier.fillMaxSize().background(colors.background)) {
            if (access == CameraAccess.GRANTED) {
                CameraPreview(onCode = { content -> onCode(content).also { invalid = !it } })
            }
            Box(Modifier.safeDrawingPadding()) {
                ScreenLayout(
                    verticalArrangement = Arrangement.Center,
                    bottom = {
                        val typeAddress = stringResource(R.string.qr_type_address)
                        if (access == CameraAccess.REFUSED) {
                            PrimaryButton(
                                text = stringResource(R.string.qr_allow_camera),
                                onClick = {
                                    if (request.begin(context.explainsCamera())) {
                                        launcher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                            )
                            PlainButton(typeAddress, onTypeAddress, Modifier.padding(top = 4.dp))
                        } else {
                            TonalButton(typeAddress, onTypeAddress, containerColor = colors.background)
                        }
                    },
                ) {
                    when (access) {
                        // Android's question is over this.
                        CameraAccess.ASKING -> Unit
                        CameraAccess.GRANTED -> ScanHint(invalid)
                        CameraAccess.REFUSED -> NoCamera()
                    }
                }
            }
        }
    }
}

private fun Context.canUseCamera(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Context.explainsCamera(): Boolean =
    this is Activity && ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)

/** The page of this app in Android's settings, where the permissions are. A phone without it stays where it is. */
private fun Context.openAppSettings() {
    val page = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    runCatching { startActivity(page) }
}

/** Where the code goes, and what was wrong with the last one. */
@Composable
private fun ScanHint(invalid: Boolean) {
    ScanFrame()
    if (invalid) {
        ErrorCard(stringResource(R.string.qr_invalid), Modifier.padding(top = 24.dp), verticalPadding = 12.dp)
    } else {
        Text(
            text = stringResource(R.string.qr_hint),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(start = 40.dp, end = 40.dp, top = 24.dp),
        )
    }
}

@Composable
private fun NoCamera() {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Icon(AppIcons.NoCamera, contentDescription = null, tint = muted, modifier = Modifier.size(40.dp))
    Text(
        text = stringResource(R.string.qr_camera_denied),
        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp).semantics { heading() },
    )
    Text(
        text = stringResource(R.string.qr_camera_denied_body),
        style = MaterialTheme.typography.bodyMedium,
        color = muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp),
    )
}

/** The four corners where the code goes. */
@Composable
private fun ScanFrame() {
    val color = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.size(240.dp)) {
        val width = 4.dp.toPx()
        val edge = width / 2
        val radius = 24.dp.toPx()
        val arm = 42.dp.toPx()
        val topLeft = Path().apply {
            moveTo(edge, arm)
            lineTo(edge, edge + radius)
            arcTo(Rect(edge, edge, edge + 2 * radius, edge + 2 * radius), 180f, 90f, false)
            lineTo(arm, edge)
        }
        for (quarter in 0 until 4) {
            rotate(quarter * 90f) { drawPath(topLeft, color, style = Stroke(width, cap = StrokeCap.Round)) }
        }
    }
}

@Composable
private fun CameraPreview(onCode: (String) -> Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val providerRef = remember { AtomicReference<ProcessCameraProvider?>(null) }
    val consumed = remember { AtomicBoolean(false) }
    val disposed = remember { AtomicBoolean(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }

    DisposableEffect(Unit) {
        val mainThread = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                // The user may have left the reader before the camera was ready.
                if (disposed.get()) return@addListener
                val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                providerRef.set(provider)
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(ANALYSIS_RESOLUTION)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { frame ->
                    // Closing the frame is what asks for the next one, so they are read one at a time.
                    val content = runCatching { frame.use { it.qrText() } }
                        .onFailure { Log.w(TAG, "a camera frame was not read", it) }
                        .getOrNull()
                    if (!content.isNullOrBlank() && consumed.compareAndSet(false, true)) {
                        mainThread.execute {
                            if (!disposed.get() && !onCode(content)) consumed.set(false)
                        }
                    }
                }
                camera = runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                }.getOrNull()
            },
            mainThread,
        )
        onDispose {
            disposed.set(true)
            providerRef.get()?.unbindAll()
            executor.shutdown()
        }
    }
    camera?.let { MeasuresLightWhereTheCodeGoes(it) }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )
}

/** The text of the QR code in the frame, read from its Y plane, whose pixels are side by side. */
private fun ImageProxy.qrText(): String? {
    val plane = planes[0]
    val buffer = plane.buffer
    val luma = ByteArray(buffer.remaining()).also { buffer.get(it) }
    val area = cropRect
    return decodeQr(luma, plane.rowStride, width, height, Crop(area.left, area.top, area.width(), area.height()))
}
