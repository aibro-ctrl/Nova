package ai.nova.core.shopping

import ai.nova.core.skills.SkillHost
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * Отслеживание товара: «следи за часами Samsung не дороже 5000».
 *
 * Проверка идёт по тем же площадкам, что и обычный поиск, но человеку показываются только товары,
 * которых он ещё не видел, — иначе каждое утро приходил бы один и тот же список.
 */
data class ProductWatch(
    val id: String,
    /** Что искать — те же слова, что человек сказал про покупку. */
    val text: String,
    /** Потолок цены в рублях; null — без ограничения. */
    val priceTo: Int? = null,
    val marketplaces: Set<Marketplace> = emptySet(),
    val createdAt: Instant = Instant.EPOCH,
    val lastCheckedAt: Instant? = null,
    /** Ключи уже показанных товаров: [ShoppingProduct] без цены и рейтинга, только «площадка:номер». */
    val seen: Set<String> = emptySet(),
) {
    /** Как об этом сказать вслух: «часы samsung не дороже 5 000 ₽». */
    fun speech(): String = buildString {
        append(text)
        priceTo?.let { append(" не дороже ").append(ShoppingProduct.formatMoney(it)).append(" ₽") }
    }

    fun matches(product: ShoppingProduct): Boolean =
        priceTo == null || (product.price != null && product.price <= priceTo)

    companion object {
        /** Сколько показанных товаров помнить: больше не нужно, а список не должен расти бесконечно. */
        const val SEEN_LIMIT = 400

        fun key(product: ShoppingProduct): String = "${product.marketplace.id}:${product.id}"

        fun idOf(text: String, priceTo: Int?): String =
            "watch:" + text.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\d]+"""), "-").trim('-') +
                (priceTo?.let { "-$it" } ?: "")
    }
}

/** Хранилище отслеживаний: своё на каждом устройстве. */
interface ProductWatchStore {
    suspend fun watches(): List<ProductWatch>
    suspend fun save(watch: ProductWatch)
    suspend fun remove(id: String): Boolean
    suspend fun removeAll(): Int
}

/** Отслеживания в локальной базе устройства. */
class SqlProductWatchStore(
    private val db: ai.nova.core.db.NovaDatabase,
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) : ProductWatchStore {

    override suspend fun watches(): List<ProductWatch> = kotlinx.coroutines.withContext(dispatcher) {
        db.productWatchQueries.selectAll().executeAsList().mapNotNull { it.toWatch() }
    }

    override suspend fun save(watch: ProductWatch) = kotlinx.coroutines.withContext(dispatcher) {
        db.productWatchQueries.upsert(
            ai.nova.core.db.Product_watch(
                id = watch.id,
                text = watch.text,
                price_to = watch.priceTo?.toLong(),
                marketplaces = watch.marketplaces.joinToString(",") { it.id },
                seen = watch.seen.joinToString("\n"),
                created_at = watch.createdAt.toEpochMilli(),
                last_checked_at = watch.lastCheckedAt?.toEpochMilli(),
            ),
        )
        Unit
    }

    override suspend fun remove(id: String): Boolean = kotlinx.coroutines.withContext(dispatcher) {
        val exists = db.productWatchQueries.selectById(id).executeAsOneOrNull() != null
        if (exists) db.productWatchQueries.deleteById(id)
        exists
    }

    override suspend fun removeAll(): Int = kotlinx.coroutines.withContext(dispatcher) {
        val count = db.productWatchQueries.selectAll().executeAsList().size
        db.productWatchQueries.deleteAll()
        count
    }

    private fun ai.nova.core.db.Product_watch.toWatch(): ProductWatch? {
        if (text.isBlank()) return null
        return ProductWatch(
            id = id,
            text = text,
            priceTo = price_to?.toInt(),
            marketplaces = marketplaces.split(',').mapNotNull { id -> Marketplace.entries.firstOrNull { it.id == id } }.toSet(),
            createdAt = Instant.ofEpochMilli(created_at),
            lastCheckedAt = last_checked_at?.let(Instant::ofEpochMilli),
            seen = seen.split('\n').filter { it.isNotBlank() }.toSet(),
        )
    }
}

/**
 * Проверка отслеживаний. Идёт по очереди и на каждое тратит не больше обычного поиска:
 * одна молчащая площадка не должна останавливать остальные.
 */
class ProductWatchRunner(
    private val store: ProductWatchStore,
    private val host: SkillHost,
    private val time: TimeSource,
) {
    /** Новинки по одному отслеживанию. */
    data class Found(val watch: ProductWatch, val products: List<ShoppingProduct>)

    suspend fun check(limitPerWatch: Int = 5): List<Found> {
        val found = ArrayList<Found>()
        for (watch in store.watches()) {
            val result = runCatching { checkOne(watch, limitPerWatch) }
                .getOrElse { e ->
                    if (e is CancellationException) throw e
                    Logger.w(TAG, "Отслеживание «${watch.text}» не удалось", e)
                    null
                }
            if (result != null && result.products.isNotEmpty()) found += result
        }
        return found
    }

    private suspend fun checkOne(watch: ProductWatch, limit: Int): Found {
        val query = ShoppingQuery(text = watch.text, priceTo = watch.priceTo, marketplaces = watch.marketplaces)
        val result = host.searchProducts(query)
        val fresh = result.products
            .filter { watch.matches(it) }
            .distinctBy { ProductWatch.key(it) }
            .filter { ProductWatch.key(it) !in watch.seen }
            .sortedWith(compareBy({ it.price ?: Int.MAX_VALUE }, { -(it.rating ?: 0.0) }))
            .take(limit)
        // Показанное запоминаем всегда — даже когда новинок нет: иначе старые товары всплывут завтра.
        val seen = (watch.seen + result.products.map { ProductWatch.key(it) })
            .toList()
            .takeLast(ProductWatch.SEEN_LIMIT)
            .toSet()
        store.save(watch.copy(seen = seen, lastCheckedAt = time.now()))
        return Found(watch, fresh)
    }

    private companion object {
        const val TAG = "ProductWatch"
    }
}
