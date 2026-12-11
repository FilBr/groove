package dev.filippo.groove.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.filippo.groove.sync.PairingQr
import dev.filippo.groove.sync.QrDecoder
import java.util.concurrent.atomic.AtomicBoolean

class QrScannerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_QR_PAYLOAD = "qr_payload"
    }

    private var hasPermission by mutableStateOf(false)
    private var unavailableReason by mutableStateOf<String?>(null)
    private var hintMessage by mutableStateOf("Point at the QR code shown on your other Groove device")

    private var textureView: TextureView? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSize = Size(1280, 720)
    private var sensorOrientation = 90
    private val finished = AtomicBoolean(false)
    private var lastAnalyzeMs = 0L

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (!granted) {
            unavailableReason = "Camera permission is required to scan a QR code. Enter the 6-digit code instead."
        } else {
            openCameraIfReady()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        hasPermission = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            askCamera.launch(Manifest.permission.CAMERA)
        }

        setContent {
            ScannerContent(
                hasPermission = hasPermission,
                unavailableReason = unavailableReason,
                hint = hintMessage,
                onTextureReady = { view ->
                    textureView = view
                    openCameraIfReady()
                },
                onCancel = { finish() },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        startCameraThread()
        if (hasPermission) openCameraIfReady()
    }

    override fun onPause() {
        closeCamera()
        stopCameraThread()
        super.onPause()
    }

    private fun startCameraThread() {
        if (cameraThread != null) return
        cameraThread = HandlerThread("GrooveQrCamera").also {
            it.start()
            cameraHandler = Handler(it.looper)
        }
    }

    private fun stopCameraThread() {
        cameraThread?.quitSafely()
        runCatching { cameraThread?.join(500) }
        cameraThread = null
        cameraHandler = null
    }

    @SuppressLint("MissingPermission")
    private fun openCameraIfReady() {
        val view = textureView ?: return
        if (!hasPermission || !view.isAvailable || cameraDevice != null) return
        val manager = getSystemService(CameraManager::class.java) ?: run {
            unavailableReason = "Camera unavailable on this device. Enter the 6-digit code instead."
            return
        }
        val cameraId = selectCameraId(manager) ?: run {
            unavailableReason = "Camera unavailable on this device. Enter the 6-digit code instead."
            return
        }
        try {
            val chars = manager.getCameraCharacteristics(cameraId)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888)
            val analysisSize = pickBestSize(yuvSizes, 960, 720)
            val previewChoices = map?.getOutputSizes(SurfaceTexture::class.java)
            previewSize = pickBestSize(previewChoices, 1280, 720)

            configureTransform(view.width, view.height)

            imageReader?.close()
            imageReader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        analyzeImage(image)
                    } finally {
                        image.close()
                    }
                }, cameraHandler)
            }

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    startPreview(camera, view)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    runOnUiThread {
                        unavailableReason = "Camera unavailable on this device. Enter the 6-digit code instead."
                    }
                }
            }, cameraHandler)
        } catch (_: Exception) {
            unavailableReason = "Camera unavailable on this device. Enter the 6-digit code instead."
        }
    }

    private fun startPreview(camera: CameraDevice, view: TextureView) {
        val texture = view.surfaceTexture ?: return
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val previewSurface = Surface(texture)
        val readerSurface = imageReader?.surface ?: return
        try {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                addTarget(readerSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(previewSurface, readerSurface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice == null) return
                    captureSession = session
                    runCatching { session.setRepeatingRequest(request.build(), null, cameraHandler) }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    runOnUiThread {
                        unavailableReason = "Camera unavailable on this device. Enter the 6-digit code instead."
                    }
                }
            }, cameraHandler)
        } catch (_: Exception) {
            runOnUiThread {
                unavailableReason = "Camera unavailable on this device. Enter the 6-digit code instead."
            }
        }
    }

    private fun closeCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
    }

    private fun selectCameraId(manager: CameraManager): String? {
        val ids = manager.cameraIdList
        return ids.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
    }

    private fun pickBestSize(choices: Array<out Size>?, targetW: Int, targetH: Int): Size {
        if (choices.isNullOrEmpty()) return Size(targetW, targetH)
        return choices.minByOrNull { size ->
            val dw = size.width - targetW
            val dh = size.height - targetH
            dw * dw + dh * dh
        } ?: Size(targetW, targetH)
    }

    private fun configureTransform(viewWidth: Int, viewHeight: Int) {
        val view = textureView ?: return
        if (viewWidth == 0 || viewHeight == 0) return
        @Suppress("DEPRECATION")
        val rotation = windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_0
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        val bufferRect = RectF(0f, 0f, previewSize.height.toFloat(), previewSize.width.toFloat())
        val cx = viewRect.centerX()
        val cy = viewRect.centerY()
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(
                viewHeight.toFloat() / previewSize.height,
                viewWidth.toFloat() / previewSize.width,
            )
            matrix.postScale(scale, scale, cx, cy)
            matrix.postRotate(90f * (rotation - 2), cx, cy)
        } else {
            val scale = maxOf(
                viewWidth.toFloat() / previewSize.height,
                viewHeight.toFloat() / previewSize.width,
            )
            val scaledW = previewSize.height * scale
            val scaledH = previewSize.width * scale
            matrix.setScale(scaledW / viewWidth, scaledH / viewHeight, cx, cy)
            if (rotation == Surface.ROTATION_180) matrix.postRotate(180f, cx, cy)
        }
        view.setTransform(matrix)
    }

    private fun analyzeImage(image: Image) {
        if (finished.get()) return
        val now = System.currentTimeMillis()
        if (now - lastAnalyzeMs < 150L) return
        lastAnalyzeMs = now

        val yPlane = image.planes[0]
        val w = image.width
        val h = image.height
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride
        val buf = yPlane.buffer
        val lum = ByteArray(w * h)
        if (pixelStride == 1 && rowStride == w) {
            buf.get(lum)
        } else {
            val row = ByteArray(rowStride)
            for (y in 0 until h) {
                val len = minOf(rowStride, buf.remaining())
                buf.get(row, 0, len)
                if (pixelStride == 1) {
                    System.arraycopy(row, 0, lum, y * w, w)
                } else {
                    for (x in 0 until w) lum[y * w + x] = row[x * pixelStride]
                }
            }
        }

        val decoded = QrDecoder.decodeGrayscale(lum, w, h) ?: return
        if (PairingQr.parse(decoded) != null) {
            if (finished.compareAndSet(false, true)) {
                runOnUiThread {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_QR_PAYLOAD, decoded))
                    finish()
                }
            }
        } else {
            runOnUiThread { hintMessage = "Not a Groove pairing QR code" }
        }
    }

    @Composable
    private fun ScannerContent(
        hasPermission: Boolean,
        unavailableReason: String?,
        hint: String,
        onTextureReady: (TextureView) -> Unit,
        onCancel: () -> Unit,
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (hasPermission && unavailableReason == null) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                                    onTextureReady(this@apply)
                                }

                                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                                    configureTransform(width, height)
                                }

                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                Canvas(Modifier.fillMaxSize()) {
                    val frameSize = minOf(size.width, size.height) * 0.65f
                    val left = (size.width - frameSize) / 2f
                    val top = (size.height - frameSize) / 2f
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(left, top),
                        size = androidx.compose.ui.geometry.Size(frameSize, frameSize),
                        cornerRadius = CornerRadius(24f, 24f),
                        style = Stroke(width = 6f),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .safeDrawingPadding()
                        .padding(12.dp),
                ) {
                    TextButton(onClick = onCancel) {
                        Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .safeDrawingPadding()
                        .padding(horizontal = 24.dp, vertical = 32.dp)
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(hint, color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
            } else {
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        unavailableReason ?: "Requesting camera access…",
                        color = Color.White,
                        fontSize = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onCancel) {
                        Text("Close")
                    }
                }
            }
        }
    }
}
