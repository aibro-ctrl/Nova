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

    private fun watch(priceTo: Int? = null, seen: Set<String> = emptySet()) = ProductWatch(
        id = "watch:test", text = "часы самсунг", priceTo = priceTo,
        marketplaces = Marketplace.entries.toSet(), createdAt = time.now(), seen = seen,
    )

    /** Отслеживания в памяти: в тесте не нужна база. */
    private class InMemoryWatchStore(initial: List<ProductWatch>) : ProductWatchStore {
        private var items = initial
        override suspend fun watches(): List<ProductWatch> = items
        override suspend fun save(watch: ProductWatch) { items = items.filter { it.id != watch.id } + watch }
        override suspend fun remove(id: String): Boolean {
            val before = items.size
            items = items.filterNot { it.id == id }
            return items.size != before
        }
        override suspend fun removeAll(): Int = items.size.also { items = emptyList() }
        val saved: List<ProductWatch> get() = items
    }
}
