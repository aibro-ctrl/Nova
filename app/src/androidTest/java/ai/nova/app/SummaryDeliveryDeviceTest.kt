package ai.nova.app

import ai.nova.app.reminders.SummaryDelivery
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Повторный запуск сводки в тот же день не должен дублировать её в истории:
 * WorkManager может перезапустить Worker после остановки системы.
 */
@RunWith(AndroidJUnit4::class)
class SummaryDeliveryDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val container get() = (context.applicationContext as NovaApp).container

    @Test
    fun sameBriefIsDeliveredOncePerPeriod() = runBlocking {
        val c = container
        c.awaitReady()
        val oldTts = c.settings.current().ttsEnabled
        c.settings.setTts(false)
        try {
            val key = "test-${System.nanoTime()}"
            val period = "2026-12-15"
            val before = c.store.conversations.recent(1000).size

            val first = SummaryDelivery.deliverOnce(context, c, 990001, "Тест", "Тестовая сводка", key, period)
            val second = SummaryDelivery.deliverOnce(context, c, 990001, "Тест", "Тестовая сводка", key, period)

            assertNotNull("первая доставка должна пройти", first)
            assertNull("повторная доставка в тот же период пропускается", second)
            assertEquals("в истории ровно одна запись", before + 1, c.store.conversations.recent(1000).size)
        } finally {
            c.settings.setTts(oldTts)
        }
    }
}
