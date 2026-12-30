package ai.nova.core.shopping

import ai.nova.core.skills.SkillHost
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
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

    /** Категория запроса: у старых отслеживаний колонка пустая — определяем по словам. */
    fun effectiveCategory(): ShoppingCategory =
        if (category != ShoppingCategory.OTHER) category else ShoppingIntent.category(text) ?: ShoppingCategory.OTHER

    /** Бренд запроса: у старых отслеживаний его не сохраняли — берём из текста. */
    fun effectiveBrand(): String? = brand?.trim()?.takeIf { it.isNotEmpty() } ?: ShoppingIntent.brand(text)

    /** Запрос для площадок: те же условия, с которыми человек искал товар. */
    fun searchQuery(): ShoppingQuery = ShoppingQuery(
        text = text,
        category = effectiveCategory(),
        brand = effectiveBrand(),
        priceTo = priceTo,
        marketplaces = marketplaces,
        minRating = minRating,
    )

    /** Несколько формулировок для площадок: «часы Samsung» ищется и как «Samsung Galaxy Watch», и как «смарт-часы Samsung». */
    fun searchQueries(): List<ShoppingQuery> {
        val base = searchQuery()
        val variants = LinkedHashSet<String>()
        base.searchText().takeIf { it.isNotBlank() }?.let(variants::add)
        if (ProductRelevance.wantsWatch(text)) {
            val brand = effectiveBrand()?.let(ProductRelevance::canonicalBrand)
            if (!brand.isNullOrBlank()) {
                if (brand.equals("Samsung", ignoreCase = true)) variants += "Samsung Galaxy Watch"
                variants += "$brand смарт-часы"
                variants += "наручные часы $brand"
            } else {
                variants += "смарт-часы"
                variants += "наручные часы"
            }
        }
        return variants.map { t ->
            if (t == base.searchText()) base
            else base.copy(text = t, brand = null)
        }.distinctBy { it.searchText().lowercase() }
    }

    /**
     * Подходит ли товар под отслеживание. Отсекаем не только цену, рейтинг и чужой бренд,
     * но и аксессуары/услуги/запчасти, а для часов — товары другой категории вроде телефона или планшета.
     */
    fun matches(product: ShoppingProduct): Boolean = ProductRelevance.matches(this, product)

    companion object {
        /** Сколько показанных товаров помнить: больше не нужно, а список не должен расти бесконечно. */
        const val SEEN_LIMIT = 400

        /** Сколько товаров храним в истории одного отслеживания. */
        const val HIT_LIMIT = 80

        fun key(product: ShoppingProduct): String = "${product.marketplace.id}:${product.id}"

        fun idOf(text: String, priceTo: Int?): String =
            "watch:" + text.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\d]+"""), "-").trim('-') +
                (priceTo?.let { "-$it" } ?: "")

        internal fun normalize(s: String): String = s.lowercase().replace('ё', 'е').replace(Regex("""\s+"""), " ").trim()

        internal val ACCESSORY_WORDS = listOf(
            "пленк", "защитн", "чехол", "чехл", "ремеш", "браслет", "кабель", "зарядк", "зарядн", "адаптер",
            "блок питани", "подставк", "док-станц", "докстанци", "кейс", "сумк", "стекло для", "защитное стекло",
            "набор для чистки", "переходник", "держател", "креплени", "накладк", "бампер", "обложк", "крышк",
            "шлейф", "разъем", "разъём", "запчаст", "комплектующ", "аксессуар", "инструкц", "руководств",
            "документац", "ремонт", "замен", "услуг", "наклейк", "стикер", "органайзер", "корпус для",
            "корпус часов", "дисплей для", "аккумулятор для", "батарея для",
        )

        internal val BRAND_ALIASES = mapOf(
            "samsung" to listOf("samsung", "самсунг", "galaxy", "галакси"),
            "apple" to listOf("apple", "эпл", "iphone", "айфон", "ipad", "айпад", "apple watch", "macbook", "airpods"),
            "xiaomi" to listOf("xiaomi", "сяоми", "redmi", "poco", "поко"),
            "huawei" to listOf("huawei", "хуавей"),
            "honor" to listOf("honor", "хонор"),
            "sony" to listOf("sony", "сони"),
            "dyson" to listOf("dyson", "дайсон"),
            "realme" to listOf("realme", "реалми"),
            "oppo" to listOf("oppo", "оппо"),
            "vivo" to listOf("vivo", "виво"),
            "oneplus" to listOf("oneplus", "one plus", "ванплас"),
            "garmin" to listOf("garmin", "гармин"),
            "amazfit" to listOf("amazfit", "амазфит"),
        )
    }
}

/**
 * Строгая проверка товара под запрос отслеживания.
 *
 * Главный принцип: лучше не показать ничего, чем показать плёнку, чехол или ремешок вместо часов.
 * Аксессуары и услуги отсекаются, если человек не просил именно их; ссылка обязана вести на карточку,
 * а не на выдачу поиска; для часов в названии должен быть сам товар, а не похожий по слову телефон.
 */
internal object ProductRelevance {

    fun matches(watch: ProductWatch, product: ShoppingProduct): Boolean {
        if (product.title.isBlank()) return false
        if (product.available == false) return false
        if (watch.priceTo != null && (product.price == null || product.price > watch.priceTo)) return false
        // Если площадка рейтинг не сообщила, он не может подтвердить требование «не ниже …».
        if (watch.minRating != null && (product.rating == null || product.rating < watch.minRating)) return false
        if (!isDirectProductUrl(product)) return false

        val brand = watch.effectiveBrand()
        if (!brand.isNullOrBlank() && !mentionsBrand(product, brand)) return false

        val title = ProductWatch.normalize(product.title + " " + product.brand.orEmpty())
        val asksAccessory = asksAccessory(watch.text)
        if (!asksAccessory && isAccessoryOrService(title)) return false
        if (wantsWatch(watch.text) && !containsWatch(title)) return false
        // Запрос «телефон Samsung» не должен приносить часы, и наоборот — категория обязана совпадать.
        val category = watch.effectiveCategory()
        if (category != ShoppingCategory.OTHER &&
            (category == ShoppingCategory.TECH || wantsWatch(watch.text)) &&
            !ShoppingIntent.mentionsCategory(product.title, category) &&
            !containsWatch(title)
        ) return false
        return true
    }

    fun wantsWatch(text: String): Boolean {
        val t = ProductWatch.normalize(text)
        return Regex("""(?:^|[^\p{L}])(?:час(?:ы|ов|ами|ах|ам|о|и)?|смарт[\s-]?час\w*|smart[\s-]?watch|watch)(?=$|[^\p{L}])""")
            .containsMatchIn(t)
    }

    private fun containsWatch(title: String): Boolean =
        Regex("""(?:^|[^\p{L}])(?:час(?:ы|ов|ами|ах|ам|о|и)?|смарт[\s-]?час\w*|smart[\s-]?watch|watch)(?=$|[^\p{L}])""")
            .containsMatchIn(title)

    private fun asksAccessory(text: String): Boolean {
        val t = ProductWatch.normalize(text)
        return ProductWatch.ACCESSORY_WORDS.any { it in t } || "аксессуар" in t || "запчаст" in t
    }

    private fun isAccessoryOrService(title: String): Boolean =
        ProductWatch.ACCESSORY_WORDS.any { it in title }

    private fun mentionsBrand(product: ShoppingProduct, brand: String): Boolean {
        val hay = ProductWatch.normalize(product.title + " " + product.brand.orEmpty())
        val b = ProductWatch.normalize(brand)
        val aliases = ProductWatch.BRAND_ALIASES[b]
            ?: ProductWatch.BRAND_ALIASES.entries.firstOrNull { b in it.value }?.value
            ?: listOf(b)
        return aliases.any { it.isNotBlank() && it in hay }
    }

    fun canonicalBrand(brand: String): String {
        val b = ProductWatch.normalize(brand)
        return when {
            b in setOf("samsung", "самсунг", "galaxy", "галакси") -> "Samsung"
            b in setOf("apple", "эпл", "iphone", "айфон", "ipad", "айпад") -> "Apple"
            b in setOf("xiaomi", "сяоми", "redmi", "poco") -> "Xiaomi"
            b in setOf("huawei", "хуавей") -> "Huawei"
            b in setOf("honor", "хонор") -> "Honor"
            else -> brand.trim().replaceFirstChar { it.uppercase() }
        }
    }

    /** Ссылка должна вести на конкретную карточку товара, а не на поиск или главную площадки. */
    fun isDirectProductUrl(product: ShoppingProduct): Boolean {
        val url = product.url.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val lower = url.lowercase()
        if (!lower.contains(product.marketplace.host)) return false
        if (Regex("""/(?:search|all)(?:[/?#]|$)|[?&](?:q|text|search|query)=""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) return false
        return when (product.marketplace) {
            Marketplace.WB -> Regex("""/catalog/\d+/""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
            Marketplace.OZON -> Regex("""/product/""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
            Marketplace.AVITO -> Regex("""/items/|_\d{6,}""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
        }
    }
}

/** Поиск по отслеживанию: пробует несколько формулировок и оставляет только подходящие карточки. */
internal object ProductWatchSearch {
    private const val TAG = "ProductWatch"
    private const val GOOD_ENOUGH = 5
    /** Хотя бы две формулировки, даже если первая уже что-то нашла: так подборка полнее. */
    private const val MIN_QUERIES = 2
    private const val QUERY_TIMEOUT_MS = 45_000L

    suspend fun find(host: SkillHost, watch: ProductWatch, limit: Int = ProductWatch.HIT_LIMIT): List<ShoppingProduct> {
        val all = LinkedHashMap<String, ShoppingProduct>()
        val queries = watch.searchQueries()
        for ((index, query) in queries.withIndex()) {
            val result = try {
                withTimeoutOrNull(QUERY_TIMEOUT_MS) { host.searchProducts(query) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Поиск «${query.searchText()}» не удался", e)
                null
            }
            result?.products.orEmpty().filter { watch.matches(it) }.forEach { all.putIfAbsent(ProductWatch.key(it), it) }
            val ranked = ShoppingRanking.best(
                all.values.distinctBy { p -> Triple(p.marketplace, ProductWatch.normalize(p.title), p.price) },
                watch.searchQuery(),
                limit = limit,
            )
            if ((index + 1 >= MIN_QUERIES && ranked.size >= GOOD_ENOUGH) || index == queries.lastIndex) return ranked
        }
        return emptyList()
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

    /** Старые находки тоже проверяем: плёнки и чехлы, сохранённые до строгого фильтра, не показываем. */
    fun isRelevantFor(watch: ProductWatch): Boolean {
        val market = Marketplace.entries.firstOrNull { it.id == marketplace } ?: return false
        val product = ShoppingProduct(
            id = productId,
            marketplace = market,
            title = title,
            price = price,
            rating = rating,
            imageUrl = imageUrl,
            url = url,
        )
        return watch.matches(product)
    }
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
        val relevant = ProductWatchSearch.find(host, watch, limit = HIT_LIMIT)
        // История хранится по паре «площадка + id товара»: одинаковые id с разных площадок не путаются.
        val history = store.hits(watch.id).associateBy { "${it.marketplace}:${it.productId}" }
        val fresh = relevant
            .distinctBy { ProductWatch.key(it) }
            .filter { ProductWatch.key(it) !in watch.seen }
            .take(limit)
        val drops = relevant.filter { p ->
            val old = history[ProductWatch.key(p)]?.price
            old != null && p.price != null && p.price < old
        }
        val now = time.now()
        val saved = ArrayList<ShoppingProduct>()
        for (p in (fresh + drops).distinctBy { ProductWatch.key(it) }) {
            val prev = history[ProductWatch.key(p)]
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
        val dropsMap = drops.mapNotNull { p -> history[ProductWatch.key(p)]?.price?.takeIf { p.price != null && p.price < it }?.let { p to it } }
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
