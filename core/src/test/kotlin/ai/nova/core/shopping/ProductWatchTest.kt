package ai.nova.core.shopping

import ai.nova.core.skills.SkillCommand
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.SkillPhrases
import ai.nova.core.skills.Skills
import ai.nova.core.util.FixedTimeSource
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Отслеживание товаров: «следи за часами Samsung не дороже 5000». Проверяем то, что нельзя
 * проверять глазами: отбор по цене, отсев уже показанного и разбор фраз.
 */
class ProductWatchTest {

    private val time = FixedTimeSource(Instant.parse("2026-12-08T09:00:00Z"), ZoneId.of("Europe/Moscow"))
    private val today = LocalDate.of(2026, 12, 8)

    /** Площадка, которая отдаёт заданный список товаров при каждом запросе. */
    private class Host(private var items: List<ShoppingProduct>) : SkillHost {
        val saved = mutableListOf<ProductWatch>()
        private val removed = mutableListOf<String>()

        fun replace(new: List<ShoppingProduct>) { items = new }

        override suspend fun searchProducts(query: ShoppingQuery): ShoppingSearchResult =
            ShoppingSearchResult(query, listOf(MarketplaceResult(Marketplace.WB, products = items)), items)

        override suspend fun productWatches(): List<ProductWatch> = saved.toList()
        override suspend fun saveProductWatch(watch: ProductWatch): Boolean { saved.removeAll { it.id == watch.id }; saved += watch; return true }
        override suspend fun removeProductWatch(id: String): Boolean { removed += id; return saved.removeAll { it.id == id } }
        override fun shoppingMarketplaces(): Set<Marketplace> = Marketplace.entries.toSet()
        override val showsProductCards: Boolean get() = true
    }

    private fun product(id: String, price: Int?, title: String = "Часы Samsung $id") = ShoppingProduct(
        id = id, marketplace = Marketplace.WB, title = title, price = price,
        rating = 4.5, url = "https://www.wildberries.ru/catalog/$id/detail.aspx",
    )

    @Test
    fun `новинкой считается только то, чего человек не видел`() = runTest {
        val host = Host(listOf(product("1", 3000), product("2", 4000)))
        val store = InMemoryWatchStore(listOf(watch(seen = setOf("wb:1"))))
        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(1, found.size)
        assertEquals(listOf("2"), found.single().products.map { it.id })
        // Показанное запомнили оба: следующий прогон не повторит и второй товар.
        assertEquals(setOf("wb:1", "wb:2"), store.saved.single().seen)
        assertTrue(store.saved.single().lastCheckedAt != null)
    }

    @Test
    fun `второй прогон по тем же товарам молчит`() = runTest {
        val host = Host(listOf(product("1", 3000)))
        val store = InMemoryWatchStore(listOf(watch()))
        val runner = ProductWatchRunner(store, host, time)

        assertEquals(1, runner.check().size)
        assertTrue(runner.check().isEmpty())
    }

    @Test
    fun `бюджет отсекает дорогие товары`() = runTest {
        val host = Host(listOf(product("1", 9000), product("2", 4500), product("3", null)))
        val store = InMemoryWatchStore(listOf(watch(priceTo = 5000)))

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(listOf("2"), found.single().products.map { it.id })
    }

    @Test
    fun `без бюджета товар без цены не пропадает`() = runTest {
        val host = Host(listOf(product("1", null)))
        val store = InMemoryWatchStore(listOf(watch()))

        assertEquals(1, ProductWatchRunner(store, host, time).check().size)
    }

    @Test
    fun `товар без рейтинга не проходит фильтр минимального рейтинга`() = runTest {
        val noRating = product("1", 3000).copy(rating = null)
        val good = product("2", 3000).copy(rating = 4.8)
        val host = Host(listOf(noRating, good))
        val store = InMemoryWatchStore(listOf(watch().copy(minRating = 4.5)))

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(listOf("2"), found.single().products.map { it.id })
    }

    @Test
    fun `история цены не путает одинаковые id с разных площадок`() = runTest {
        val host = Host(listOf(product("1", 900)))
        val store = InMemoryWatchStore(
            listOf(watch(seen = setOf("wb:1"))),
            listOf(
                ProductWatchHit(
                    id = "watch:test:ozon:1", watchId = "watch:test", marketplace = "ozon", productId = "1",
                    title = "Часы Samsung 1", url = "https://www.ozon.ru/product/1/",
                    imageUrl = null, price = 1000, oldPrice = null, rating = 4.5, foundAt = time.now(),
                ),
            ),
        )

        // Товар WB с тем же id ещё не имел истории: снижения цены относительно Ozon быть не должно.
        val found = ProductWatchRunner(store, host, time).check()

        assertTrue(found.isEmpty(), "цена Ozon не должна считаться прежней ценой товара WB")
    }

    @Test
    fun `дешёвые показываются первыми`() = runTest {
        val host = Host(listOf(product("1", 8000), product("2", 2000), product("3", 5000)))
        val store = InMemoryWatchStore(listOf(watch()))

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(listOf("2", "3", "1"), found.single().products.map { it.id })
    }

    @Test
    fun `просьба следить разбирается до покупки`() {
        val cmd = SkillPhrases.parse("следи за часами самсунг не дороже 5 тысяч", today)
        assertIs<SkillCommand.ProductWatchStart>(cmd)
        assertEquals(5000, cmd.query.priceTo)

        // Просто «следи» — значит за прошлой покупкой.
        val bare = SkillPhrases.parse("следи", today)
        assertIs<SkillCommand.ProductWatchStart>(bare)
        assertEquals("", bare.query.text)

        val ru = assertIs<SkillCommand.ProductWatchStart>(SkillPhrases.parse("следи за часами самсунг не дороже 5 тысяч", today))
        assertEquals(ShoppingCategory.TECH, ru.query.category)
        assertEquals("Самсунг", ru.query.brand)

        assertIs<SkillCommand.ProductWatchList>(SkillPhrases.parse("что отслеживаешь", today))
        assertIs<SkillCommand.ProductWatchStop>(SkillPhrases.parse("хватит следить за часами", today))
        // Обычная покупка остаётся покупкой.
        assertIs<SkillCommand.Shopping>(SkillPhrases.parse("хочу купить часы самсунг не дороже 5 тысяч", today))
        // «Следи за …» без товара всё равно отслеживание: разбирать его как покупку нельзя.
        assertNull(SkillPhrases.parse("следи за дорогой", today)?.let { it as? SkillCommand.Shopping })
    }

    @Test
    fun `слежение за прошлой покупкой и список`() = runTest {
        val host = Host(listOf(product("1", 3000)))
        val skills = Skills(host, null, time)

        val cfg = ai.nova.core.assistant.AssistantSettings(useAI = false)
        suspend fun say(cmd: SkillCommand): String {
            val out = skills.handle("", cfg, null, cmd)
            assertIs<ai.nova.core.skills.SkillOutcome.Say>(out)
            return out.text
        }

        // Товара в просьбе нет — подсказываем, что сказать, и ничего не обещаем.
        val empty = say(SkillCommand.ProductWatchStart(ShoppingQuery(text = "")))
        assertTrue(empty.contains("за чем следить"), empty)

        val started = say(SkillCommand.ProductWatchStart(ShoppingQuery(text = "часы самсунг", priceTo = 5000)))
        assertTrue(started.startsWith("Слежу за"), started)
        assertEquals(1, host.saved.size)
        assertEquals(5000, host.saved.single().priceTo)
        assertEquals(setOf("wb:1"), host.saved.single().seen)

        val listed = say(SkillCommand.ProductWatchList)
        assertTrue(listed.contains("часы самсунг"), listed)
        val stopped = say(SkillCommand.ProductWatchStop("часы"))
        assertTrue(stopped.startsWith("Больше не слежу"), stopped)
        assertTrue(host.saved.isEmpty())
    }

    @Test
    fun `аксессуары не попадают в отслеживание часов`() = runTest {
        val host = Host(
            listOf(
                product("1", 3000, "Умные часы Samsung Galaxy Watch"),
                product("2", 500, "Защитная плёнка на часы Samsung"),
                product("3", 900, "Чехол для часов Samsung"),
                product("4", 3000, "Часы Xiaomi Mi Band"),
            ),
        )
        val store = InMemoryWatchStore(
            listOf(watch(category = ShoppingCategory.TECH, brand = "samsung")),
        )

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(listOf("1"), found.single().products.map { it.id })
        // История сохраняет только подходящее, а не плёнки.
        assertEquals(listOf("1"), store.hitsOf("watch:test").map { it.productId })
    }

    @Test
    fun `снижение цены замеченного товара тоже новость`() = runTest {
        val host = Host(listOf(product("1", 3000)))
        val store = InMemoryWatchStore(
            listOf(watch(seen = setOf("wb:1"))),
            listOf(
                ProductWatchHit(
                    id = "watch:test:wb:1", watchId = "watch:test", marketplace = "wb", productId = "1",
                    title = "Часы Samsung 1", url = "https://www.wildberries.ru/catalog/1/detail.aspx",
                    imageUrl = null, price = 4000, oldPrice = null, rating = 4.5, foundAt = time.now(),
                ),
            ),
        )

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(listOf("1"), found.single().products.map { it.id })
        assertEquals(4000, found.single().priceDrops["wb:1"])
    }


    @Test
    fun `старое отслеживание без категории и бренда тоже не приносит пленки`() = runTest {
        val host = Host(
            listOf(
                product("1", 3500, "Samsung Galaxy Watch 4 44 мм"),
                product("2", 490, "Защитная плёнка для Samsung Galaxy Watch 4"),
                product("3", 700, "Ремешок для часов Samsung Galaxy Watch"),
                product("4", 2500, "Аккумулятор для часов Samsung"),
                product("5", 3500, "Samsung Galaxy S24 256 ГБ"),
                product("6", 4000, "Смарт-часы Samsung Galaxy Watch 6"),
            ),
        )
        // Как у отслеживаний, созданных до появления колонок: категория OTHER, бренд не сохранён.
        val old = ProductWatch(
            id = "watch:old", text = "часы самсунг", priceTo = 5000,
            marketplaces = Marketplace.entries.toSet(), createdAt = time.now(),
        )
        val store = InMemoryWatchStore(listOf(old))

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(setOf("1", "6"), found.single().products.map { it.id }.toSet())
        assertEquals(setOf("1", "6"), store.hitsOf("watch:old").map { it.productId }.toSet())
    }

    @Test
    fun `ссылка на выдачу или главную не считается товаром`() = runTest {
        val host = Host(
            listOf(
                product("1", 3000, "Часы Samsung Galaxy Watch").copy(url = "https://www.wildberries.ru/catalog/0/search.aspx?search=часы"),
                product("2", 3000, "Часы Samsung Galaxy Watch").copy(url = "https://www.wildberries.ru/"),
                product("3", 3000, "Часы Samsung Galaxy Watch"),
            ),
        )
        val store = InMemoryWatchStore(listOf(watch(category = ShoppingCategory.TECH, brand = "samsung")))

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(listOf("3"), found.single().products.map { it.id })
    }

    @Test
    fun `отслеживание пробует несколько формулировок и собирает Ozon и Авито`() = runTest {
        val queries = ArrayList<String>()
        val foundProducts = listOf(
            ShoppingProduct(
                id = "wb1", marketplace = Marketplace.WB, title = "Samsung Galaxy Watch 4",
                price = 3900, url = "https://www.wildberries.ru/catalog/1/detail.aspx",
            ),
            ShoppingProduct(
                id = "oz1", marketplace = Marketplace.OZON, title = "Смарт-часы Samsung Galaxy Watch 5",
                price = 4500, url = "https://www.ozon.ru/product/smart-chasy-samsung-123456789/",
            ),
            ShoppingProduct(
                id = "av1", marketplace = Marketplace.AVITO, title = "Часы Samsung Galaxy Watch 4 б/у",
                price = 3200, url = "https://www.avito.ru/moskva/chasy/samsung_galaxy_watch_4_1234567890",
            ),
        )
        val host = object : SkillHost {
            override suspend fun searchProducts(query: ShoppingQuery): ShoppingSearchResult {
                queries += query.searchText()
                return ShoppingSearchResult(query, foundProducts.map { MarketplaceResult(it.marketplace, products = listOf(it)) }, foundProducts)
            }
            override suspend fun productWatches(): List<ProductWatch> = emptyList()
            override suspend fun saveProductWatch(watch: ProductWatch): Boolean = true
            override val showsProductCards: Boolean get() = true
        }
        val store = InMemoryWatchStore(listOf(watch(category = ShoppingCategory.TECH, brand = "Samsung")))

        val found = ProductWatchRunner(store, host, time).check()

        assertEquals(setOf("wb1", "oz1", "av1"), found.single().products.map { it.id }.toSet())
        assertTrue(queries.any { it.contains("Samsung Galaxy Watch", ignoreCase = true) }, queries.toString())
        assertTrue(queries.all { it.isNotBlank() })
    }

    private fun watch(
        priceTo: Int? = null,
        seen: Set<String> = emptySet(),
        category: ShoppingCategory = ShoppingCategory.OTHER,
        brand: String? = null,
    ) = ProductWatch(
        id = "watch:test", text = "часы самсунг", priceTo = priceTo,
        marketplaces = Marketplace.entries.toSet(), createdAt = time.now(), seen = seen,
        category = category, brand = brand,
    )

    /** Отслеживания в памяти: в тесте не нужна база. */
    private class InMemoryWatchStore(
        initial: List<ProductWatch>,
        initialHits: List<ProductWatchHit> = emptyList(),
    ) : ProductWatchStore {
        private var items = initial
        private val allHits = initialHits.toMutableList()
        override suspend fun watches(): List<ProductWatch> = items
        override suspend fun save(watch: ProductWatch) { items = items.filter { it.id != watch.id } + watch }
        override suspend fun remove(id: String): Boolean {
            val before = items.size
            items = items.filterNot { it.id == id }
            allHits.removeAll { it.watchId == id }
            return items.size != before
        }
        override suspend fun removeAll(): Int = items.size.also { items = emptyList(); allHits.clear() }
        override suspend fun hits(watchId: String): List<ProductWatchHit> = allHits.filter { it.watchId == watchId }
        override suspend fun hit(id: String): ProductWatchHit? = allHits.firstOrNull { it.id == id }
        override suspend fun saveHit(hit: ProductWatchHit) {
            allHits.removeAll { it.id == hit.id }
            allHits += hit
        }
        override suspend fun removeHits(watchId: String) { allHits.removeAll { it.watchId == watchId } }
        fun hitsOf(watchId: String): List<ProductWatchHit> = allHits.filter { it.watchId == watchId }
        val saved: List<ProductWatch> get() = items
    }
}
