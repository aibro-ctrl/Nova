package ai.nova.app.camera

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.nova.app.NovaApp
import ai.nova.app.ui.theme.NovaTheme
import ai.nova.core.translate.PhotoText
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Фото за человека: Нова сама открывает нужную камеру, отсчитывает пару секунд и снимает —
 * нажимать ничего не нужно. Так работает «сделай селфи» (фронтальная камера) и «сделай фото» (основная).
 * Снимок кладётся в галерею, в папку Pictures/Nova.
 *
 * Режим [intent]`(ocr = true)` — «прочитай текст с фото»: камера не снимает сама, человек наводит
 * телефон и нажимает «Прочитать». Текст распознаётся, иностранный — переводится на русский;
 * результат можно скопировать или сохранить заметкой.
 */
class PhotoSnapActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_FRONT = "front"
        private const val EXTRA_OCR = "ocr"

        fun intent(context: Context, front: Boolean, ocr: Boolean = false): Intent =
            Intent(context, PhotoSnapActivity::class.java)
                .putExtra(EXTRA_FRONT, front)
                .putExtra(EXTRA_OCR, ocr)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val front = intent?.getBooleanExtra(EXTRA_FRONT, false) == true
        val ocr = intent?.getBooleanExtra(EXTRA_OCR, false) == true
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        setContent {
            NovaTheme {
                if (granted) {
                    SnapScreen(front = front, ocr = ocr, onFinish = { message -> finishWith(message) })
                } else {
                    NeedPermission(front = front, ocr = ocr, onFinish = { message -> finishWith(message) })
                }
            }
        }
    }

    private fun finishWith(message: String) {
        if (message.isNotBlank()) {
            runCatching {
                android.widget.Toast.makeText(applicationContext, message, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

/** Что происходит с распознаванием: ждём модель, показываем текст или объясняем, почему не вышло. */
private sealed interface OcrState {
    data object Working : OcrState
    data class Text(
        val original: String,
        val translated: String? = null,
        val translationFailed: Boolean = false,
    ) : OcrState
    data class Failed(val message: String) : OcrState
}

@Composable
private fun NeedPermission(front: Boolean, ocr: Boolean, onFinish: (String) -> Unit) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) onFinish("Без разрешения на камеру фото не получится: Настройки → Разрешения → Камера.")
    }
    LaunchedEffect(Unit) { ask.launch(Manifest.permission.CAMERA) }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (ocr) "Разрешите камеру — наведите телефон на текст и нажмите «Прочитать»"
                else "Разрешите камеру — и я сниму сама",
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
            )
            TextButton(onClick = { onFinish("") }) { Text("Закрыть") }
        }
    }
}

@Composable
private fun SnapScreen(front: Boolean, ocr: Boolean, onFinish: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var bound by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(3) }
    var capturing by remember { mutableStateOf(false) }
    // Номер попытки: после «Ещё раз» обычная съёмка начинается заново.
    var shot by remember { mutableIntStateOf(0) }
    var ocrState by remember { mutableStateOf<OcrState?>(null) }

    // Фото и селфи по-прежнему снимаются сами по отсчёту; текст — только по кнопке «Прочитать».
    LaunchedEffect(capture, bound, shot) {
        if (ocr) return@LaunchedEffect
        val imageCapture = capture?.takeIf { bound } ?: return@LaunchedEffect
        // Даём камере время на фокус и экспозицию: резкое фото важнее мгновенного.
        delay(700)
        for (i in 3 downTo 1) {
            countdown = i
            delay(600)
        }
        countdown = 0
        snap(context, imageCapture) { message, _ -> onFinish(message) }
    }

    fun captureOcr() {
        val imageCapture = capture?.takeIf { bound } ?: return
        if (capturing) return
        capturing = true
        snap(context, imageCapture) { message, bytes ->
            capturing = false
            if (bytes == null) {
                ocrState = OcrState.Failed(if (message.isNotBlank()) message else "Сняла, но прочитать текст не удалось.")
                return@snap
            }
            ocrState = OcrState.Working
            scope.launch {
                val container = (context.applicationContext as? NovaApp)?.container
                val result = container?.readPhotoText(bytes) ?: Result.failure(IllegalStateException("Приложение не готово"))
                ocrState = result.fold(
                    onSuccess = { text ->
                        if (PhotoText.needsRussianTranslation(text)) {
                            val translated = container?.translatePhotoText(text)?.getOrNull()
                            OcrState.Text(original = text, translated = translated, translationFailed = translated == null)
                        } else {
                            OcrState.Text(original = text)
                        }
                    },
                    onFailure = { OcrState.Failed(it.message ?: "Не получилось прочитать текст.") },
                )
            }
        }
    }

    fun retryOcr() {
        ocrState = null
        capturing = false
        countdown = 3
        shot += 1
    }

    fun translateAgain(original: String) {
        ocrState = OcrState.Working
        scope.launch {
            val container = (context.applicationContext as? NovaApp)?.container
            val translated = container?.translatePhotoText(original)?.getOrNull()
            ocrState = OcrState.Text(original = original, translated = translated, translationFailed = translated == null)
        }
    }

    val state = ocrState
    if (state != null) {
        OcrScreen(
            state = state,
            onCopy = { text ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Нова", text))
            },
            onSaveNote = { text ->
                scope.launch {
                    val container = (context.applicationContext as? NovaApp)?.container
                    val saved = container?.savePhotoText(text) == true
                    onFinish(if (saved) "Сохранила текст заметкой." else "Не получилось сохранить заметку.")
                }
            },
            onTranslate = { original -> translateAgain(original) },
            onRetry = { retryOcr() },
            onClose = { onFinish("") },
        )
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener({
                        val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                        val selector = if (front && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        } else {
                            CameraSelector.DEFAULT_BACK_CAMERA
                        }
                        val preview = Preview.Builder().build().also { it.surfaceProvider = surfaceProvider }
                        val imageCapture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        val result = runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(owner, selector, preview, imageCapture)
                        }
                        if (result.isSuccess) {
                            capture = imageCapture
                            bound = true
                        } else {
                            ai.nova.core.util.Logger.w("PhotoSnap", "Камера не открылась", result.exceptionOrNull())
                            onFinish("Камера не открылась: " + (result.exceptionOrNull()?.message ?: "нет доступа к камере"))
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                }
            },
        )
        if (ocr) {
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp),
            ) {
                Text(
                    "Наведите камеру на текст",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(20.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(
                        "Иностранный текст Нова переведёт на русский",
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = { captureOcr() }, enabled = bound && !capturing) {
                        Text("Прочитать")
                    }
                    TextButton(onClick = { onFinish("") }) { Text("Закрыть", color = Color.White) }
                }
            }
        } else {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp),
            ) {
                Text(
                    if (countdown > 0) "Снимаю через $countdown…" else "Снимаю…",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
            Text(
                if (front) "Селфи — фронтальная камера" else "Фото — основная камера",
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 48.dp),
            )
        }
    }
}

/** Результат распознавания: текст (или перевод), копирование, заметка и повторный снимок. */
@Composable
private fun OcrScreen(
    state: OcrState,
    onCopy: (String) -> Unit,
    onSaveNote: (String) -> Unit,
    onTranslate: (String) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp)) {
        when (state) {
            OcrState.Working -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(14.dp))
                Text("Читаю текст с фото…", style = MaterialTheme.typography.bodyLarge)
            }

            is OcrState.Failed -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(state.message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onRetry) { Text("Снять ещё раз") }
                    TextButton(onClick = onClose) { Text("Закрыть") }
                }
            }

            is OcrState.Text -> {
                val shown = state.translated ?: state.original
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (state.translated != null) "Перевод на русский" else "Текст с фото",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (state.translated != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        ) {
                            Text(
                                state.translated,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                            )
                        }
                        Text("Оригинал", style = MaterialTheme.typography.titleSmall)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                        ) {
                            Text(
                                state.original,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                            )
                        }
                    } else {
                        if (state.translationFailed) {
                            Text(
                                "Не удалось перевести — показываю оригинал.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        ) {
                            Text(
                                state.original,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { onCopy(shown) }) {
                            Text(if (state.translated != null) "Скопировать перевод" else "Скопировать")
                        }
                        TextButton(onClick = { onSaveNote(shown) }) { Text("В заметку") }
                        if (state.translated == null) {
                            TextButton(onClick = { onTranslate(state.original) }) { Text("Перевести") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onRetry) { Text("Ещё раз") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onClose) { Text("Готово") }
                    }
                }
            }
        }
    }
}

/** Снимает и сохраняет в галерею; вместе с сообщением отдаёт байты снимка — для распознавания текста. */
private fun snap(context: Context, imageCapture: ImageCapture, done: (String, ByteArray?) -> Unit) {
    val file = File(context.cacheDir, "nova-photo-${System.currentTimeMillis()}.jpg")
    val options = ImageCapture.OutputFileOptions.Builder(file).build()
    imageCapture.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
        override fun onImageSaved(output: ImageCapture.OutputFileResults) {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            val message = runCatching { publish(context, file) }
                .map { "Готово: фото в галерее, папка Pictures/Nova." }
                .getOrElse { "Сняла, но сохранить в галерею не удалось." }
            file.delete()
            done(message, bytes)
        }

        override fun onError(exception: ImageCaptureException) {
            ai.nova.core.util.Logger.w("PhotoSnap", "Снимок не получился", exception)
            file.delete()
            done("Камера не сработала: ${exception.message ?: "неизвестная ошибка"}. Попробуйте ещё раз.", null)
        }
    })
}

private fun publish(context: Context, file: File): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nova")
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
    return true
}
