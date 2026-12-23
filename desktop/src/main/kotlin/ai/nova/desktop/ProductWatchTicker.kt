package ai.nova.desktop

import ai.nova.core.shopping.ProductWatch
import ai.nova.core.shopping.ProductWatchRunner
import ai.nova.core.shopping.ShoppingProduct
import ai.nova.core.util.Logger
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration

/**
 * Отслеживание товаров на компьютере: проверяем сохранённые просьбы при запуске и дальше раз в сутки.
 *
 * На телефоне ту же работу делает WorkManager; на компьютере своего планировщика нет, поэтому пока
 * Нова запущена (в том числе в трее) просыпаемся по таймеру. Говорим только о новых товарах.
 */
class ProductWatchTicker(private val c: DesktopContainer, private val notify: (Found) -> Unit) {

    /** Что нашлось по одному отслеживанию. */
    data class Found(
        val watch: String,
        val products: List<ShoppingProduct>,
        val priceDrops: Map<String, Int> = emptyMap(),
    ) {
        val title: String get() = "Новое по отслеживанию: $watch"
        val text: String
            get() = products.joinToString("\n") { p ->
                val old = priceDrops[ProductWatch.key(p)]
                "• ${p.speechTitle} — ${p.priceLabel} (${p.marketplace.title})" +
                    if (old != null) " — было ${ShoppingProduct.formatMoney(old)} ₽" else ""
            }
    }

    fun start() {
        c.scope.launch {
            // После запуска ждём минуту: сначала пусть поднимется окно, база и настройки.
            delay(Duration.ofMinutes(1).toMillis())
            while (isActive) {
                runCatching { check() }.onFailure { Logger.w(TAG, "Проверка отслеживаний не удалась", it) }
                delay(INTERVAL.toMillis())
            }
        }
    }

    private suspend fun check() {
        val watches: List<ProductWatch> = c.store.productWatches.watches()
        if (watches.isEmpty()) return
        val found = ProductWatchRunner(c.store.productWatches, c.skillHost, c.time).check()
        found.forEach { item ->
            Logger.i(TAG, "Новинки по «${item.watch.text}»: ${item.products.size}")
            runCatching { notify(Found(item.watch.speech(), item.products, item.priceDrops)) }
        }
    }

    private companion object {
        const val TAG = "ProductWatch"
        val INTERVAL: Duration = Duration.ofHours(12)
    }
}
