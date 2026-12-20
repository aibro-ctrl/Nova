package ai.nova.app.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ai.nova.app.NovaApp
import ai.nova.app.R
import ai.nova.app.ui.MainActivity
import ai.nova.core.shopping.ProductWatchRunner
import ai.nova.core.shopping.ShoppingProduct
import java.util.concurrent.TimeUnit

/**
 * Отслеживание товаров: раз в сутки проверяем сохранённые просьбы («следи за часами Samsung
 * не дороже 5000») и говорим только о новых товарах — тех, которых человек ещё не видел.
 *
 * Проверка идёт через тот же поиск, что и обычная команда: каталог площадки, а если он закрыт —
 * страница поиска. Без сети работа не запускается вовсе, чтобы не будить радио зря.
 */
class ProductWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NovaApp ?: return Result.success()
        val c = app.container
        c.awaitReady()
        val found = runCatching {
            ProductWatchRunner(c.store.productWatches, c.skillHost, c.time).check()
        }.getOrElse { e ->
            ai.nova.core.util.Logger.w(TAG, "Проверка отслеживаний не удалась", e)
            return Result.success()
        }
        found.forEach { item -> notify(applicationContext, item) }
        return Result.success()
    }

    private fun notify(context: Context, item: ProductWatchRunner.Found) {
        val watch = item.watch
        val products = item.products
        val best = products.first()
        val more = if (products.size > 1) " и ещё ${products.size - 1}" else ""
        // Нажатие открывает само отслеживание: историю можно перечитать и после удаления уведомления.
        val open = PendingIntent.getActivity(
            context, Notifications.WATCH_ID + watch.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_WATCH)
                .putExtra(MainActivity.EXTRA_WATCH_ID, watch.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun line(p: ShoppingProduct): String {
            val old = item.priceDrops[ai.nova.core.shopping.ProductWatch.key(p)]
            return "• ${p.title} — ${p.priceLabel}" + if (old != null) " (было ${ShoppingProduct.formatMoney(old)} ₽)" else ""
        }
        val n = NotificationCompat.Builder(context, Notifications.CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle("Новое по отслеживанию: ${watch.speech()}")
            .setContentText("${best.title} — ${best.priceLabel}$more")
            .setStyle(NotificationCompat.BigTextStyle().bigText(products.joinToString("\n") { line(it) }))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        Notifications.notifySafely(context, Notifications.WATCH_ID + watch.id.hashCode(), n)
    }

    companion object {
        private const val TAG = "ProductWatch"
    }
}

/** Расписание проверки: раз в сутки, при сети. */
object ProductWatchScheduler {
    private const val WORK = "nova-product-watch"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<ProductWatchWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(WORK)
}
