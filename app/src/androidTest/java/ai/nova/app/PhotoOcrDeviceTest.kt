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

    @Test
    fun ignoresDarkSidebarFragmentsAndUiGarbage() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NovaApp
        val bitmap = Bitmap.createBitmap(1100, 900, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        // Тёмная боковая панель с обрывками строк — как в скриншоте.
        val sidebar = Paint().apply { color = Color.rgb(45, 45, 48) }
        canvas.drawRect(0f, 0f, 260f, 900f, sidebar)
        val sidebarText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(170, 170, 170)
            textSize = 30f
        }
        listOf("ение меток ...", "пам и папкам", "actor'а для удаления").forEachIndexed { i, line ->
            canvas.drawText(line, 0f, 340f + i * 70f, sidebarText)
        }
        val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val regular = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.DEFAULT
        }
        bold.textSize = 30f
        canvas.drawText("CNN Exclusive", 300f, 230f, bold)
        bold.textSize = 44f
        canvas.drawText("Trump demanded answers for", 300f, 300f, bold)
        canvas.drawText("flailing probes in 'retribution", 300f, 350f, bold)
        canvas.drawText("campaign' during heated call with", 300f, 400f, bold)
        canvas.drawText("AG Blanche and others", 300f, 450f, bold)
        regular.textSize = 30f
        canvas.drawText("Investigation targets include former FBI Director", 300f, 530f, regular)
        canvas.drawText("James Comey, former CIA Director John Brennan", 300f, 570f, regular)
        canvas.drawText("and top officials involved in the 2023 FBI search", 300f, 610f, regular)
        canvas.drawText("of the president's home", 300f, 650f, regular)
        bold.textSize = 34f
        canvas.drawText("Bessent seethes and makes a Mar-a-Lago visit", 300f, 740f, bold)
        canvas.drawText("after Lutnick blames him in Nvidia scandal", 300f, 785f, bold)
        // Мусорные подписи внизу.
        val garbage = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 18f }
        canvas.drawText("нова-3.10.0", 300f, 880f, garbage)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        val text = app.container.readPhotoText(out.toByteArray()).getOrNull().orEmpty()
        println("OCR SCREENSHOT RESULT: $text")
        assertTrue("не прочитан заголовок: $text", text.contains("CNN Exclusive", ignoreCase = true))
        assertTrue("не прочитана статья: $text", text.contains("Trump demanded", ignoreCase = true) && text.contains("Bessent", ignoreCase = true))
        assertTrue("остался обрывок боковой панели: $text", !text.contains("папкам") && !text.contains("удаления"))
        assertTrue("остался мусор версии: $text", !text.contains("3.10.0"))
        assertTrue("абзацы не собраны: $text", text.contains("\n\n"))
    }
}
