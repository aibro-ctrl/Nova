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
 *
 * Условия запроса (категория, бренд, рейтинг) храним вместе с отслеживанием: без них проверка
 * приносила бы чужие товары и аксессуары — «часы Samsung» превращались в плёнки на часы.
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
    val category: ShoppingCategory = ShoppingCategory.OTHER,
    val brand: String? = null,
    val minRating: Double? = null,
) {
    /** Как об этом сказать вслух: «часы samsung не дороже 5 000 ₽». */
    fun speech(): String = buildString {
        append(text)
        priceTo?.let { append(" не дороже ").append(ShoppingProduct.formatMoney(it)).append(" ₽") }
    }

    /** Запрос для площадок: те же условия, с которыми человек искал товар. */
    fun searchQuery(): ShoppingQuery = ShoppingQuery(
        text = text,
        category = category,
        brand = brand,
        priceTo = priceTo,
        marketplaces = marketplaces,
        minRating = minRating,
    )

    /**
     * Подходит ли товар под отслеживание. Это не только цена: проверяем бренд, рейтинг
     * и отсекаем аксессуары, если человек просил не их.
     */
    fun matches(product: ShoppingProduct): Boolean {
        if (priceTo != null && (product.price == null || product.price > priceTo)) return false
        if (minRating != null && product.rating != null && product.rating < minRating) return false
        if (!brand.isNullOrBlank() && !mentionsBrand(product, brand)) return false
        if (category == ShoppingCategory.TECH && !asksAccessory() && isAccessory(product.title)) return false
        return true
    }

    private fun mentionsBrand(product: ShoppingProduct, brand: String): Boolean {
        val hay = normalize(product.title + " " + product.brand.orEmpty())
        val b = normalize(brand)
        val aliases = BRAND_ALIASES[b]
            ?: BRAND_ALIASES.entries.firstOrNull { b in it.value }?.value
            ?: listOf(b)
        return aliases.any { it.isNotBlank() && it in hay }
    }

    private fun asksAccessory(): Boolean {
        val t = normalize(text)
        return ACCESSORY_WORDS.any { it in t }
    }

    private fun isAccessory(title: String): Boolean {
        val t = normalize(title)
        if (ACCESSORY_WORDS.none { it in t }) return false
        // Чехол/плёнка на саму технику — аксессуар; чехол как самостоятельный товар («чехол для телефона»)
        // человек получит, только если категория отслеживания не техника или слово есть в запросе.
        return true
    }

    companion object {
        /** Сколько показанных товаров помнить: больше не нужно, а список не должен расти бесконечно. */
        const val SEEN_LIMIT = 400

        /** Сколько товаров храним в истории одного отслеживания. */
        const val HIT_LIMIT = 80

        fun key(product: ShoppingProduct): String = "${product.marketplace.id}:${product.id}"

        fun idOf(text: String, priceTo: Int?): String =
            "watch:" + text.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\d]+"""), "-").trim('-') +
                (priceTo?.let { "-$it" } ?: "")

        private fun normalize(s: String): String = s.lowercase().replace('ё', 'е').replace(Regex("""\s+"""), " ").trim()

        /** Слова-аксессуары: в названии они означают «для часов», а не сами часы. */
        private val ACCESSORY_WORDS = listOf(
            "пленк", "плёнк", "защитн", "чехол", "чехл", "ремешок", "ремешк", "браслет", "кабель", "зарядк",
            "адаптер", "подставк", "док-станц", "докстанци", "кейс", "сумк", "стекл", "набор для чистки",
            "переходник", "держател", "креплени", "накладк", "бампер", "обложк",
        )

        private val BRAND_ALIASES = mapOf(
            "samsung" to listOf("samsung", "самсунг", "galaxy", "галакси"),
            "apple" to listOf("apple", "эпл", "iphone", "айфон", "ipad", "айпад", "watch"),
            "xiaomi" to listOf("xiaomi", "сяоми", "redmi", "poсo", "poco"),
            "huawei" to listOf("huawei", "хуавей"),
            "honor" to listOf("honor", "хонор"),
            "sony" to listOf("sony", "сони"),
            "dyson" to listOf("dyson", "дайсон"),
        )
    }
}

/** Найденный по отслеживанию товар: хранится в истории, пока человек сам не уберёт отслеживание. */
data class ProductWatchHit(
    val id: String,
    val watchId: String,
    val marketplace: String,
    val productId: String,
    val title: String,
    val url: String,
    val imageUrl: String?,
    val price: Int?,
    val oldPrice: Int?,
    val rating: Double?,
    val foundAt: Instant,
) {
    fun marketplaceTitle(): String = Marketplace.entries.firstOrNull { it.id == marketplace }?.title ?: marketplace
}

/** Хранилище отслеживаний: своё на каждом устройстве. */
interface ProductWatchStore {
    suspend fun watches(): List<ProductWatch>
    suspend fun save(watch: ProductWatch)
    suspend fun remove(id: String): Boolean
    suspend fun removeAll(): Int
    suspend fun hits(watchId: String): List<ProductWatchHit>
    suspend fun hit(id: String): ProductWatchHit?
    suspend fun saveHit(hit: ProductWatchHit)
    suspend fun removeHits(watchId: String)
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
                category = watch.category.name,
                brand = watch.brand,
                min_rating = watch.minRating,
            ),
        )
        Unit
    }

    override suspend fun remove(id: String): Boolean = kotlinx.coroutines.withContext(dispatcher) {
        val exists = db.productWatchQueries.selectById(id).executeAsOneOrNull() != null
        if (exists) {
            db.productWatchQueries.deleteById(id)
            db.productWatchQueries.deleteHitsByWatch(id)
        }
        exists
    }

    override suspend fun removeAll(): Int = kotlinx.coroutines.withContext(dispatcher) {
        val count = db.productWatchQueries.selectAll().executeAsList().size
        db.productWatchQueries.deleteAll()
        db.productWatchQueries.deleteAllHits()
        count
    }

    override suspend fun hits(watchId: String): List<ProductWatchHit> = kotlinx.coroutines.withContext(dispatcher) {
        db.productWatchQueries.selectHitsByWatch(watchId).executeAsList().map { it.toHit() }
    }

    override suspend fun hit(id: String): ProductWatchHit? = kotlinx.coroutines.withContext(dispatcher) {
        db.productWatchQueries.selectHitById(id).executeAsOneOrNull()?.toHit()
    }

    override suspend fun saveHit(hit: ProductWatchHit) = kotlinx.coroutines.withContext(dispatcher) {
        db.productWatchQueries.upsertHit(
            ai.nova.core.db.Product_watch_hit(
                id = hit.id,
                watch_id = hit.watchId,
                marketplace = hit.marketplace,
                product_id = hit.productId,
                title = hit.title,
                url = hit.url,
                image_url = hit.imageUrl,
                price = hit.price?.toLong(),
                old_price = hit.oldPrice?.toLong(),
                rating = hit.rating,
                found_at = hit.foundAt.toEpochMilli(),
            ),
        )
        Unit
    }

    override suspend fun removeHits(watchId: String) = kotlinx.coroutines.withContext(dispatcher) {
        db.productWatchQueries.deleteHitsByWatch(watchId)
        Unit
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
            category = ShoppingCategory.entries.firstOrNull { it.name == category } ?: ShoppingCategory.OTHER,
            brand = brand,
            minRating = min_rating,
        )
    }

    private fun ai.nova.core.db.Product_watch_hit.toHit(): ProductWatchHit = ProductWatchHit(
        id = id,
        watchId = watch_id,
        marketplace = marketplace,
        productId = product_id,
        title = title,
        url = url,
        imageUrl = image_url,
        price = price?.toInt(),
        oldPrice = old_price?.toInt(),
        rating = rating,
        foundAt = Instant.ofEpochMilli(found_at),
    )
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
    /** Новинки по одному отслеживанию и товары, которые подешевели (ключ → прежняя цена). */
    data class Found(
        val watch: ProductWatch,
        val products: List<ShoppingProduct>,
        val priceDrops: Map<String, Int> = emptyMap(),
    )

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
        val query = watch.searchQuery()
        val result = host.searchProducts(query)
        // Сначала отсеиваем чужие товары, аксессуары и лишнее по цене/бренду, потом ранжируем как обычный поиск.
        val relevant = ShoppingRanking.best(result.products.filter { watch.matches(it) }, query, limit = HIT_LIMIT)
        val history = store.hits(watch.id).associateBy { it.productId }
        val fresh = relevant
            .distinctBy { ProductWatch.key(it) }
            .filter { ProductWatch.key(it) !in watch.seen }
            .sortedWith(compareBy({ it.price ?: Int.MAX_VALUE }, { -(it.rating ?: 0.0) }))
            .take(limit)
        val drops = relevant.filter { p ->
            val old = history[p.id]?.price
            old != null && p.price != null && p.price < old
        }
        val now = time.now()
        val saved = ArrayList<ShoppingProduct>()
        for (p in (fresh + drops).distinctBy { ProductWatch.key(it) }) {
            val prev = history[p.id]
            val oldPrice = when {
                prev?.price != null && p.price != null && p.price < prev.price -> prev.price
                else -> p.oldPrice
            }
            val hit = ProductWatchHit(
                id = hitId(watch, p),
                watchId = watch.id,
                marketplace = p.marketplace.id,
                productId = p.id,
                title = p.title,
                url = p.url,
                imageUrl = p.imageUrl,
                price = p.price,
                oldPrice = oldPrice,
                rating = p.rating,
                foundAt = now,
            )
            runCatching { store.saveHit(hit) }.onFailure { Logger.w(TAG, "Не удалось сохранить находку", it) }
            saved += p
        }
        val dropsMap = drops.mapNotNull { p -> history[p.id]?.price?.takeIf { p.price != null && p.price < it }?.let { p to it } }
            .associate { (p, old) -> ProductWatch.key(p) to old }
        // Показанное запоминаем всегда — даже когда новинок нет: иначе старые товары всплывут завтра.
        val seen = (watch.seen + relevant.map { ProductWatch.key(it) })
            .toList()
            .takeLast(ProductWatch.SEEN_LIMIT)
            .toSet()
        store.save(watch.copy(seen = seen, lastCheckedAt = now))
        return Found(watch, saved.take(limit + drops.size), dropsMap)
    }

    private fun hitId(watch: ProductWatch, product: ShoppingProduct): String =
        "${watch.id}:${ProductWatch.key(product)}"

    private companion object {
        const val TAG = "ProductWatch"
        const val HIT_LIMIT = ProductWatch.HIT_LIMIT
    }
}
