package ai.nova.core.shopping

import ai.nova.core.web.WebHit
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Поиск товаров через интернет: площадки закрыли каталог для приложений, поэтому карточки берутся
 * из обычной выдачи. Проверяем то, что видит человек: список ссылок, цену из подписи и чистые названия.
 */
class ShoppingWebTest {

    private fun fallback(vararg hits: WebHit): ShoppingWebFallback =
        ShoppingWebFallback { _, _ -> hits.toList() }

    @Test fun priceIsReadFromSnippetOnlyWithCurrency() {
        val web = fallback()
        assertEquals(4990, web.price("Наручные часы Samsung — от 4 990 ₽"))
        assertEquals(12345, web.price("Цена: 12 345 руб."))
        // Число без валюты — это отзывы и рейтинг, а не цена.
        assertNull(web.price("2 000 отзывов, рейтинг 4,8"))
        assertEquals(7999, web.price("Купить за 7999 рублей"))
    }

    @Test fun titleLosesShopTail() {
        val web = fallback()
        assertEquals("Кроссовки Nike Air", web.title("Кроссовки Nike Air — купить в интернет-магазине"))
        assertEquals("Худи oversize", web.title("Худи oversize | Wildberries"))
        assertEquals("Часы Samsung", web.title(" Часы Samsung  "))
    }

    @Test fun productsComeOnlyFromTheirMarketplace() = runTest {
        val web = fallback(
            WebHit("Часы Samsung Galaxy Fit", "https://www.wildberries.ru/catalog/180140269/detail.aspx", "от 4 990 ₽"),
            WebHit("Часы Samsung на Ozon", "https://www.ozon.ru/product/chasy-samsung-123456789/", "5 200 ₽"),
            WebHit("Обзор часов", "https://example.com/watch", "1 000 ₽"),
        )
        val results = web.search(ShoppingQuery(text = "часы samsung"), setOf(Marketplace.WB, Marketplace.OZON))
        val wb = results.first { it.marketplace == Marketplace.WB }.products
        val ozon = results.first { it.marketplace == Marketplace.OZON }.products
        assertEquals(1, wb.size)
        assertEquals(4990, wb.single().price)
        assertEquals("180140269", wb.single().id, "идентификатор берётся из адреса товара")
        assertEquals(1, ozon.size)
        assertEquals(5200, ozon.single().price)
        assertTrue(results.all { r -> r.products.none { it.url.contains("example.com") } }, "чужие ссылки не товары")
    }

    @Test fun emptySearchGivesNoProducts() = runTest {
        val web = ShoppingWebFallback { _, _ -> emptyList() }
        val results = web.search(ShoppingQuery(text = "кеды"), setOf(Marketplace.WB))
        assertTrue(results.single().products.isEmpty())
    }

    @Test fun profileSizesChooseRightSizeForClothes() {
        val facts = ShoppingFacts(shoeSize = "42", topSize = "M", bottomSize = "48")
        assertEquals("42", facts.sizeFor(ShoppingCategory.SHOES, "кеды"))
        assertEquals("M", facts.sizeFor(ShoppingCategory.CLOTHES, "худи oversize"))
        assertEquals("48", facts.sizeFor(ShoppingCategory.CLOTHES, "джинсы прямые"))
        assertEquals("M", facts.sizeFor(ShoppingCategory.OUTERWEAR, "куртка зимняя"))
        assertNull(facts.sizeFor(ShoppingCategory.TECH, "часы"))
    }

    @Test fun profileSizesBeatMemory() {
        val memory = ShoppingFacts(shoeSize = "44", clothesSize = "L")
        val merged = memory.withProfile(BodySizes.of("42", "M", ""))
        assertEquals("42", merged.shoeSize)
        assertEquals("M", merged.topSize)
        // Незаполненное поле профиля не затирает то, что помним: общий размер одежды остаётся L.
        assertEquals("L", merged.clothesSize)
        assertEquals("L", memory.withProfile(BodySizes(shoeSize = "42")).sizeFor(ShoppingCategory.CLOTHES, "куртка"))
    }

    @Test fun questionSuggestsProfileSizeInsteadOfAsking() {
        val query = ShoppingQuery(text = "джинсы", category = ShoppingCategory.CLOTHES)
        val question = query.questions(ShoppingFacts(bottomSize = "48")).first()
        assertEquals("48", question.suggestion, "размер из профиля предлагаем, а не спрашиваем вслепую")
    }

    @Test fun searchPagesAreNotProductsAndAvitoIsSupported() = runTest {
        val web = fallback(
            WebHit("Samsung Galaxy Watch 4", "https://www.wildberries.ru/catalog/0/search.aspx?search=часы", "3 000 ₽"),
            WebHit("Часы Samsung Galaxy Watch 4", "https://www.avito.ru/moskva/chasy/samsung_galaxy_watch_4_1234567890", "3 500 ₽"),
            WebHit("Выдача Авито", "https://www.avito.ru/all?q=часы+samsung", "3 000 ₽"),
        )
        val results = web.search(ShoppingQuery(text = "часы samsung"), setOf(Marketplace.WB, Marketplace.AVITO))
        val wb = results.first { it.marketplace == Marketplace.WB }.products
        val avito = results.first { it.marketplace == Marketplace.AVITO }.products
        assertTrue(wb.isEmpty(), "страница поиска не должна становиться товаром: $wb")
        assertEquals(1, avito.size)
        assertEquals("1234567890", avito.single().id)
        assertEquals(3500, avito.single().price)
    }
}
