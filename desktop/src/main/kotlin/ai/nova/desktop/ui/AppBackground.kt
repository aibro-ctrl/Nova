package ai.nova.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import ai.nova.ui.shared.OrganicBackground
import org.jetbrains.skia.Image
import java.io.File

/**
 * Фон приложения: своё фото или обычные органические формы.
 *
 * Фото ставится «под стекло»: оно размыто и приглушено, поэтому читаемость карточек и текста
 * не страдает — подменяется только фон, все элементы интерфейса остаются на месте.
 * Если файл переехал или не читается, тихо возвращаемся к обычному фону.
 */
@Composable
fun AppBackground(photoPath: String, motif: ai.nova.ui.shared.OrganicMotif = ai.nova.ui.shared.OrganicMotif.ORGANIC) {
    val p = palette
    if (photoPath.isBlank()) {
        OrganicBackground(intensity = 0.6f, motif = motif)
        return
    }
    val file = remember(photoPath) { File(photoPath) }
    val bitmap: ImageBitmap? = remember(photoPath, file.lastModified(), file.length()) {
        runCatching {
            if (!file.isFile) return@runCatching null
            Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        }.getOrNull()
    }
    if (bitmap == null) {
        OrganicBackground(intensity = 0.6f, motif = motif)
        return
    }
    Box(Modifier.fillMaxSize()) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().blur(26.dp),
        )
        // Приглушение: тёмные темы — глубже, светлые — мягче, чтобы текст оставался читаемым.
        Box(
            Modifier.fillMaxSize().background(
                if (p.dark) Color.Black.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.55f),
            ),
        )
    }
}
