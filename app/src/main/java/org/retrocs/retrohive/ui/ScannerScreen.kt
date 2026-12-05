package org.retrocs.retrohive.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * Reading a barcode with the camera.
 *
 * CameraX for the preview and the frame stream, ML Kit for the decoding. The
 * formats are the ones printed on the things this catalogues: EAN-13 and UPC-A
 * cover almost every boxed release since the mid-eighties, EAN-8 is the short
 * form on small packaging, and Code 128 and 39 are what somebody's own inventory
 * labels are printed in.
 *
 * The permission is asked for here rather than at launch. An app that wants the
 * camera before it has shown anything is one people refuse, and the answer is
 * only needed by somebody who has just tapped a scan button.
 */
@Composable
fun ScannerScreen(
    title: String,
    onFound: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var manual by remember { mutableStateOf(false) }
    var barcode by remember { mutableStateOf("") }
    if (manual) {
        AlertDialog(
            onDismissRequest = { manual = false },
            title = { Text("Enter barcode") },
            text = {
                OutlinedTextField(barcode, { barcode = it }, label = { Text("Barcode") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = { onFound(barcode.trim()) }, enabled = barcode.isNotBlank()) {
                    Text("Use barcode")
                }
            },
            dismissButton = { TextButton(onClick = { manual = false }) { Text("Cancel") } },
        )
    }

    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok -> granted = ok; asked = true }

    LaunchedEffect(Unit) {
        if (!granted) ask.launch(Manifest.permission.CAMERA)
    }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { TextButton(onClick = onCancel) { Text("Cancel") } },
                actions = { TextButton(onClick = { manual = true }) { Text("Type code") } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            when {
                granted && !manual -> CameraPreview(onFound)
                granted -> Unit
                asked -> Text(
                    // Refused, which is a decision rather than an error. Said
                    // plainly, with the way forward that does not need a camera.
                    "The camera is not available to this app. You can still type " +
                        "the number by hand.",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(28.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> CircularProgressIndicator()
            }
            if (granted) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                    Text(
                        "Point the camera at the barcode",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 40.dp),
                    )
                }
            }
        }
    }
}

@Composable
@androidx.annotation.OptIn(ExperimentalGetImage::class)
private fun CameraPreview(onFound: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    // One code per presentation. A barcode in view is decoded many times a
    // second, and without this the screen would try to close on every frame.
    val handled = remember { mutableStateOf(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    val latestOnFound by rememberUpdatedState(onFound)
    val lifecycle = remember { CameraPreviewLifecycle() }
    DisposableEffect(Unit) {
        onDispose {
            lifecycle.active = false
            lifecycle.release?.invoke()
            executor.shutdown()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val view = PreviewView(ctx)
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                if (!lifecycle.active) return@addListener
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(view.surfaceProvider)
                }
                val scanner = BarcodeScanning.getClient()
                val analysis = ImageAnalysis.Builder()
                    // The latest frame rather than a queue: a scanner that works
                    // through a backlog is one that reads a box already put down.
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { proxy: ImageProxy ->
                    val media = proxy.image
                    if (media == null || handled.value) {
                        proxy.close()
                        return@setAnalyzer
                    }
                    val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                    scanner.process(image)
                        .addOnSuccessListener { codes ->
                            val value = codes.firstOrNull { wanted(it) }?.rawValue?.trim()
                            if (lifecycle.active && !value.isNullOrEmpty() && !handled.value) {
                                handled.value = true
                                latestOnFound(value)
                            }
                        }
                        // Closed in a completion listener rather than after the
                        // call: ML Kit reads the frame asynchronously, and
                        // closing it first gives it nothing to read.
                        .addOnCompleteListener { proxy.close() }
                }
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                lifecycle.release = {
                    analysis.clearAnalyzer()
                    provider.unbind(preview, analysis)
                    scanner.close()
                }
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
}

private class CameraPreviewLifecycle {
    var active = true
    var release: (() -> Unit)? = null
}

/** The formats printed on the things this catalogues. */
private fun wanted(code: Barcode): Boolean = when (code.format) {
    Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8,
    Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
    Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39 -> true
    else -> false
}
