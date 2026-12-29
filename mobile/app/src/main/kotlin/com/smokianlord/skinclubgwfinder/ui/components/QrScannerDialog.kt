package com.smokianlord.skinclubgwfinder.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.smokianlord.skinclubgwfinder.sync.QrHelper
import com.smokianlord.skinclubgwfinder.ui.theme.ScColors
import com.smokianlord.skinclubgwfinder.ui.theme.chamferShape
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun QrScannerDialog(
    onDismiss: () -> Unit,
    onQrScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var torchEnabled by remember { mutableStateOf(false) }
    var showPasteBox by remember { mutableStateOf(false) }
    var pastedText by remember { mutableStateOf("") }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    val scannedOnce = remember { AtomicBoolean(false) }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPerm = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraExecutor.shutdown()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(14.dp))
                .background(ScColors.Surface)
                .border(1.2.dp, ScColors.Hot.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "SCAN SYNC QR CODE",
                        color = ScColors.Text,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "Point at the QR code on your PC or another phone",
                        color = ScColors.Muted,
                        fontSize = 11.5.sp
                    )
                }
                if (hasCameraPerm && cameraRef?.cameraInfo?.hasFlashUnit() == true) {
                    Box(
                        modifier = Modifier
                            .clip(chamferShape(6.dp))
                            .background(if (torchEnabled) ScColors.Gold.copy(alpha = 0.25f) else ScColors.Surface2)
                            .border(1.dp, if (torchEnabled) ScColors.Gold else ScColors.LineStrong, chamferShape(6.dp))
                            .clickable {
                                torchEnabled = !torchEnabled
                                cameraRef?.cameraControl?.enableTorch(torchEnabled)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (torchEnabled) "FLASH ON" else "FLASH",
                            color = if (torchEnabled) ScColors.Gold else ScColors.TextSoft,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (hasCameraPerm && !showPasteBox) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                        .border(1.dp, ScColors.LineStrong, RoundedCornerShape(12.dp))
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx).apply {
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                            }
                            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                            cameraProviderFuture.addListener({
                                try {
                                    val cameraProvider = cameraProviderFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.setSurfaceProvider(previewView.surfaceProvider)
                                    }
                                    val analysis = ImageAnalysis.Builder()
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()
                                    analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                                        try {
                                            if (!scannedOnce.get()) {
                                                val plane = imageProxy.planes[0]
                                                val buf = plane.buffer
                                                val w = imageProxy.width
                                                val h = imageProxy.height
                                                val rowStride = plane.rowStride
                                                val yBytes = if (rowStride == w && buf.remaining() >= w * h) {
                                                    ByteArray(w * h).also { buf.get(it) }
                                                } else {
                                                    val out = ByteArray(w * h)
                                                    val rowBuf = ByteArray(rowStride)
                                                    for (y in 0 until h) {
                                                        val rowStart = y * rowStride
                                                        if (rowStart >= buf.limit()) break
                                                        buf.position(rowStart)
                                                        val toRead = minOf(buf.remaining(), if (y == h - 1) w else rowStride)
                                                        buf.get(rowBuf, 0, toRead)
                                                        System.arraycopy(rowBuf, 0, out, y * w, minOf(w, toRead))
                                                    }
                                                    out
                                                }
                                                val decoded = QrHelper.decodeYuvQr(yBytes, w, h)
                                                if (!decoded.isNullOrBlank() && scannedOnce.compareAndSet(false, true)) {
                                                    previewView.post { onQrScanned(decoded) }
                                                }
                                            }
                                        } finally {
                                            imageProxy.close()
                                        }
                                    }
                                    cameraProvider.unbindAll()
                                    cameraRef = cameraProvider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        analysis
                                    )
                                } catch (_: Exception) {
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        }
                    )

                    // Neon viewfinder reticle overlay
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val m = size.minDimension * 0.16f
                        val l = size.minDimension * 0.10f
                        val sw = 4.dp.toPx()
                        val c = ScColors.Cyan
                        // Top-left
                        drawLine(c, Offset(m, m), Offset(m + l, m), sw, StrokeCap.Round)
                        drawLine(c, Offset(m, m), Offset(m, m + l), sw, StrokeCap.Round)
                        // Top-right
                        drawLine(c, Offset(size.width - m, m), Offset(size.width - m - l, m), sw, StrokeCap.Round)
                        drawLine(c, Offset(size.width - m, m), Offset(size.width - m, m + l), sw, StrokeCap.Round)
                        // Bottom-left
                        drawLine(c, Offset(m, size.height - m), Offset(m + l, size.height - m), sw, StrokeCap.Round)
                        drawLine(c, Offset(m, size.height - m), Offset(m, size.height - m - l), sw, StrokeCap.Round)
                        // Bottom-right
                        drawLine(c, Offset(size.width - m, size.height - m), Offset(size.width - m - l, size.height - m), sw, StrokeCap.Round)
                        drawLine(c, Offset(size.width - m, size.height - m), Offset(size.width - m, size.height - m - l), sw, StrokeCap.Round)
                    }
                }
            } else if (!hasCameraPerm) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ScColors.LogsBg, RoundedCornerShape(10.dp))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Camera permission is required to scan the sync QR code.",
                        color = ScColors.TextSoft,
                        fontSize = 12.5.sp
                    )
                    Button(
                        onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot)
                    ) {
                        Text("Allow Camera", color = Color.White)
                    }
                }
            }

            if (showPasteBox) {
                OutlinedTextField(
                    value = pastedText,
                    onValueChange = { pastedText = it },
                    placeholder = { Text("Paste http://192.168.x.x:47821 or QR JSON", color = ScColors.Muted) },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ScColors.Text,
                        unfocusedTextColor = ScColors.Text,
                        focusedContainerColor = ScColors.LogsBg,
                        unfocusedContainerColor = ScColors.LogsBg,
                        focusedBorderColor = ScColors.Pink,
                        unfocusedBorderColor = ScColors.LineStrong
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { if (pastedText.isNotBlank()) onQrScanned(pastedText) },
                    enabled = pastedText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Connect & Sync", color = Color.White)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(onClick = { showPasteBox = !showPasteBox }) {
                    Text(if (showPasteBox) "Use Camera" else "Enter URL / Code", color = ScColors.Cyan, fontSize = 11.5.sp)
                }
                OutlinedButton(onClick = onDismiss) {
                    Text("Cancel", color = ScColors.TextSoft, fontSize = 11.5.sp)
                }
            }
        }
    }
}
