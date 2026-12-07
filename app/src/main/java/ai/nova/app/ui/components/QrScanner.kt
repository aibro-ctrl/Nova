package ai.nova.app.ui.components

import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.nova.core.qr.QrCodes
import java.util.concurrent.Executors

/**
 * Поток с камеры: превью для наведения и каждый кадр — распознавателю QR.
 * Один и тот же сканер читает и код связки компьютера, и код передачи здоровья.
 */
@Composable
fun QrCameraScanner(enabled: Boolean, onCode: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    val active = rememberUpdatedState(enabled)
    val analyzer = remember { QrAnalyzer { text -> if (active.value) onCode(text) } }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                    val preview = Preview.Builder().build().also { it.surfaceProvider = surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(executor, analyzer) }
                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    }.onFailure { ai.nova.core.util.Logger.w("QrLink", "Камера не открылась", it) }
                }, ContextCompat.getMainExecutor(ctx))
            }
        },
    )
}

/** Разбор кадров в фоне; ошибки не должны ронять превью. */
private class QrAnalyzer(private val onDecoded: (String) -> Unit) : ImageAnalysis.Analyzer {

    override fun analyze(image: ImageProxy) {
        try {
            val bitmap = runCatching { image.toBitmap() }.getOrNull() ?: return
            val scaled = downscale(bitmap)
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            if (scaled !== bitmap) scaled.recycle()
            QrCodes.decode(pixels, scaled.width, scaled.height)?.let(onDecoded)
        } catch (e: Exception) {
            ai.nova.core.util.Logger.w("QrLink", "Кадр не разобран", e)
        } finally {
            image.close()
        }
    }

    /** Крупные кадры распознаются так же, но разбираются в разы дольше. */
    private fun downscale(src: Bitmap): Bitmap {
        val max = maxOf(src.width, src.height)
        if (max <= MAX_SIDE) return src
        val k = MAX_SIDE.toFloat() / max
        return Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), false)
            .also { src.recycle() }
    }

    private companion object { const val MAX_SIDE = 1080 }
}
