package ai.nova.app.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ai.nova.app.NovaApp
import ai.nova.core.health.HealthNudges
import ai.nova.core.health.Vitals
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Подсказка по здоровью вечером (19:00): «до цели 6000 осталось 800 шагов — это 8 минут прогулки».
 *
 * До этого всё здоровье было «по запросу»: человек сам должен был вспомнить, что можно спросить.
 * Правила живут в ядре ([HealthNudges]) — те же тексты может сказать и компьютер.
 */
object HealthNudge {
    private const val WORK = "nova-health-nudge"
    private val at = LocalTime.of(19, 0)

    fun schedule(context: Context, enabled: Boolean, replace: Boolean = false) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) { wm.cancelUniqueWork(WORK); return }
        val now = ZonedDateTime.now()
        var next = now.with(at).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val request = PeriodicWorkRequestBuilder<Worker>(24, TimeUnit.HOURS)
            .setInitialDelay(Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS)
            .build()
        val policy = if (replace) ExistingPeriodicWorkPolicy.REPLACE else ExistingPeriodicWorkPolicy.KEEP
        wm.enqueueUniquePeriodicWork(WORK, policy, request)
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val app = applicationContext as NovaApp
            val c = app.container
            val settings = c.settings.current()
            if (!settings.healthNudges || !settings.healthSync) return Result.success()
            c.awaitReady()
            // Свежие шаги за сегодня: без обновления журнал мог остаться со вчерашнего открытия приложения,
            // и вечерняя подсказка говорила «шагов нет», хотя человек прошёл свою норму.
            runCatching { c.refreshHealth() }
            val now = c.time.now()
            val from = c.time.today().minusDays(2).atStartOfDay(c.time.zone()).toInstant()
            val entries = c.store.habits.since(from).filter {
                it.kind == Vitals.STEPS || it.kind == Vitals.SLEEP || it.kind == Vitals.PULSE
            }
            // Больше одной подсказки в пуш не кладём: вечером человеку хватит одного действия.
            val nudge = HealthNudges.of(entries, now, c.time.zone()).firstOrNull() ?: return Result.success()
            SummaryDelivery.deliverOnce(
                applicationContext,
                c,
                Notifications.HEALTH_ID,
                title = "По здоровью",
                text = nudge.text,
                onceKey = "health",
                periodKey = c.time.today().toString(),
            )
            return Result.success()
        }
    }
}
