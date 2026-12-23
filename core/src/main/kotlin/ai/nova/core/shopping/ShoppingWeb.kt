package ai.nova.core.shopping

import ai.nova.core.web.WebHit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Поиск товаров через интернет — для площадок, которые закрыли каталог для приложений.
 *
 * Wildberries и Ozon не отдают сторонним программам список товаров: их поиск отвечает отказом
 * (на компьютере — всегда, на телефоне — иногда). Раньше в этом случае Нова открывала страницу
 * поиска в браузере, и человек видел непонятное окно вместо ответа. Теперь Нова ищет карточки
 * товаров обычным поиском в интернете и показывает список — как на телефоне, только без фото.
 *
 * Цены берутся из подписи к ссылке: если площадка написала «от 4 990 ₽», товар попадает под бюджет.
 * Чего в подписи нет — остаётся неизвестным: придумывать цену нельзя.
 */
class ShoppingWebFallback(
    /** Обычный поиск в интернете: запрос → ссылки. */
    private val web: suspend (query: String, limit: Int) -> List<WebHit>,
) {

    /** Карточки товаров с площадок, которые нашлись поиском. Пусто — интернет молчит или ничего не нашлось. */
    suspend fun search(query: ShoppingQuery, marketplaces: Set<Marketplace>, perMarketplace: Int = PER_MARKETPLACE): List<MarketplaceResult> {
        val text = query.searchText()
        if (text.isBlank() || marketplaces.isEmpty()) return emptyList()
        return coroutineScope {
            marketplaces.map { marketplace ->
                async {
                    val hits = runCatching { hitsFor(text, marketplace, perMarketplace) }.getOrDefault(emptyList())
                    val found = products(marketplace, hits)
                    MarketplaceResult(
                        marketplace = marketplace,
                        products = found,
                        // Ошибку не повторяем: раз товары нашлись, площадка ответила.
                        error = if (found.isEmpty()) "ничего не нашлось" else null,
                        status = IntegrationStatus.SEARCH_ONLY,
                    )
                }
            }.awaitAll()
        }
    }

    /**
     * Сначала запрос с ограничением по площадке, потом обычный: поисковики по-разному относятся
     * к `site:`, и терять из-за этого весь ответ незачем.
     */
    private suspend fun hitsFor(text: String, marketplace: Marketplace, limit: Int): List<WebHit> {
        val strict = runCatching { web("$text site:${marketplace.host}", limit) }.getOrDefault(emptyList())
        val suitable = strict.filter { it.url.contains(marketplace.host) }
        if (suitable.size >= MIN_HITS) return suitable
        val loose = runCatching { web("$text ${marketplace.host}", limit) }.getOrDefault(emptyList())
        return (suitable + loose.filter { it.url.contains(marketplace.host) })
            .distinctBy { it.url }
            .take(limit)
    }

    /** Карточки товаров из ссылок: адрес, название и цена, если она названа в подписи. */
    fun products(marketplace: Marketplace, hits: List<WebHit>): List<ShoppingProduct> = hits.mapNotNull { hit ->
        if (!isProductUrl(hit.url, marketplace)) return@mapNotNull null
        val title = title(hit.title) ?: return@mapNotNull null
        ShoppingProduct(
            id = id(hit.url),
            marketplace = marketplace,
            title = title,
            price = price(hit.snippet) ?: price(hit.title),
            imageUrl = null,
            url = hit.url,
            // Со страницы выдачи размеров нет: «наличие неизвестно» — честнее, чем «нет в наличии».
            available = null,
        )
    }

    /** Только прямая ссылка на карточку/объявление, не поиск и не главная страница площадки. */
    fun isProductUrl(url: String, marketplace: Marketplace): Boolean {
        if (!url.contains(marketplace.host)) return false
        val lower = url.lowercase()
        if (Regex("""/(?:search|all)(?:[/?#]|$)|[?&](?:q|text|search|query)=""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) return false
        return when (marketplace) {
            Marketplace.WB -> Regex("""/catalog/\d+/""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
            Marketplace.OZON -> Regex("""/product/""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
            Marketplace.AVITO -> Regex("""/items/|_\d{6,}""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
        }
    }

    /** Название без рекламных хвостов площадки: «Кроссовки Nike — купить в интернет-магазине». */
    fun title(raw: String): String? {
        var t = raw.replace(Regex("""\s+"""), " ").trim()
        TAILS.forEach { tail -> t = t.replace(tail, " ") }
        t = t.replace(Regex("""\s*[|—–-]\s*$"""), " ").replace(Regex("""\s+"""), " ").trim()
        return t.ifBlank { null }
    }

    /**
     * Цена из подписи: «от 4 990 ₽», «Цена: 12 345 руб.», «4990 рублей». Берём первое число с валютой:
     * «2 000 отзывов» ценой не считается.
     */
    fun price(text: String): Int? {
        val t = text.replace('\u00A0', ' ').replace('\u202F', ' ')
        for (match in PRICE.findAll(t)) {
            val digits = match.groupValues[1].filter { it.isDigit() }
            val value = digits.toIntOrNull() ?: continue
            if (value in 1..99) continue // «1 ₽» — почти всегда обрывок, а не цена
            if (value > MAX_PRICE) continue
            return value
        }
        return null
    }

    /** Идентификатор товара — из адреса: он же ключ для «не показывать одно и то же дважды». */
    private fun id(url: String): String =
        Regex("""/catalog/(\d+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""/product/[^/]*?(\d{5,})""").find(url)?.groupValues?.get(1)
            ?: Regex("""_(\d{6,})(?:[?#]|$)""").find(url)?.groupValues?.get(1)
            ?: url.hashCode().toString()

    companion object {
        private const val PER_MARKETPLACE = 12
        private const val MIN_HITS = 3
        /** Дороже миллиона в подписи к ссылке — это уже не тот товар, который человек искал. */
        private const val MAX_PRICE = 1_000_000

        private val TAILS = listOf(
            Regex("""\s*[—–-]\s*купить.*$""", RegexOption.IGNORE_CASE),
            Regex("""\s*\|?\s*(Wildberries|Ozon|OZON|Вайлдберриз|Авито|Avito|AVITO).*$""", RegexOption.IGNORE_CASE),
            Regex("""\s*купить (в|на).*$""", RegexOption.IGNORE_CASE),
            Regex("""\s*интернет-магазин.*$""", RegexOption.IGNORE_CASE),
            Regex("""\s*цена,? (отзывы|фото|характеристики).*$""", RegexOption.IGNORE_CASE),
        )

        /** Число с разделителями разрядов и валютой рядом. */
        private val PRICE = Regex("""(\d{1,3}(?:[ \u00A0]\d{3})+|\d{3,7})\s*(?:₽|руб|р\.|rub)""", RegexOption.IGNORE_CASE)
    }
}
