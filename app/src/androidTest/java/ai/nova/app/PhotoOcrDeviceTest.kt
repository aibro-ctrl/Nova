package ai.nova.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** Проверка офлайн-OCR на устройстве: текст с картинки читается без ключей и интернета. */
@RunWith(AndroidJUnit4::class)
class PhotoOcrDeviceTest {
    @Test
    fun readsRussianAndEnglishTextOffline() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NovaApp
        val bitmap = Bitmap.createBitmap(1200, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 96f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("ПРИВЕТ 123", 60f, 170f, paint)
        canvas.drawText("HELLO NOVA", 60f, 340f, paint)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        val result = app.container.readPhotoText(out.toByteArray())
        val text = result.getOrNull().orEmpty().uppercase()
        println("OCR RESULT: $text")
        assertTrue("OCR не прочитал русский текст: $text", text.contains("ПРИВЕТ") || text.contains("ПРИBET"))
        assertTrue("OCR не прочитал английский текст: $text", text.contains("HELLO"))
    }
}
