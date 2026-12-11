package ai.nova.core.assistant

import ai.nova.core.ScriptedAI
import ai.nova.core.TestEnv
import ai.nova.core.model.Recurrence
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Новые функции 1.7.0: покупки, сценарии, дни рождения, секретные заметки, перевод. */
class FeaturesV17Test {
    private fun env() = TestEnv().apply { settings = AssistantSettings(useAI = false) }

    @Test fun shoppingList() = runTest {
        val env = env()
        env.engine.handle("добавь в покупки молоко, хлеб и яйца")
        assertEquals(listOf("Молоко", "Хлеб", "Яйца"), env.store.shopping.all().map { it.text })
        env.engine.handle("Нова, запиши сыр в список покупок")
        assertEquals(4, env.store.shopping.all().size)
        val what = env.engine.handle("что купить?")
        assertTrue("Сыр" in what.text && "Молоко" in what.text, what.text)
        env.engine.handle("купила молоко и хлеб")
        assertEquals(setOf("Молоко", "Хлеб"), env.store.shopping.all().filter { it.done }.map { it.text }.toSet())
        assertTrue(env.store.expenses.all().isEmpty(), "покупка из списка — не расход")
        env.engine.handle("вычеркни яйца из покупок")
        env.engine.handle("убери купленное")
        assertEquals(listOf("Сыр"), env.store.shopping.all().map { it.text })
        // Дубликат не создаётся
        env.engine.handle("добавь в покупки сыр")
        assertEquals(1, env.store.shopping.all().size)
    }

    @Test fun marketplaceProductKeepsDetails() = runTest {
        // Товар с площадки хранится карточкой: цена, магазин и ссылка отдельными полями.
        val env = env()
        val product = ai.nova.core.shopping.ShoppingProduct(
            id = "1", marketplace = ai.nova.core.shopping.Marketplace.WB, title = "Кеды Puma",
            price = 4599, rating = 4.8, reviews = 150,
            url = "https://www.wildberries.ru/catalog/1/detail.aspx",
            imageUrl = "https://basket-01.wbbasket.ru/vol1/part1/1/images/big/1.webp",
        )
        val saved = env.store.shopping.addProduct("Покупки", product)
        assertTrue(saved != null)
        assertEquals("Кеды Puma", saved!!.text)
        assertEquals(4599, saved.price)
        assertEquals(ai.nova.core.shopping.Marketplace.WB.id, saved.marketplace)
        assertEquals(product.url, saved.url)
        assertEquals(product.imageUrl, saved.imageUrl)
        assertTrue(saved.isProduct)
        // Повторная просьба не создаёт вторую строку.
        env.store.shopping.addProduct("Покупки", product)
        assertEquals(1, env.store.shopping.all().size)
    }

    @Test fun boughtWithAmountIsExpense() = runTest {
        val env = env()
        env.engine.handle("добавь в покупки молоко")
        env.engine.handle("купила молоко за 90 рублей")
        assertEquals(1, env.store.expenses.all().size)
    }

    @Test fun routines() = runTest {
        val env = env()
        val r = env.engine.handle("когда я говорю спокойной ночи, добавь задачу проверить почту и напомни через 10 минут выпить воды")
        assertTrue(r.changedData, r.text)
        val saved = env.store.routines.all().single()
        assertEquals("Спокойной ночи", saved.trigger)
        assertEquals(2, saved.commands.size, saved.commands.toString())
        env.engine.handle("Спокойной ночи!")
        assertEquals(listOf("Проверить почту"), env.store.tasks.all().map { it.title })
        assertEquals(listOf("Выпить воды"), env.store.reminders.all().map { it.text })
        assertTrue("спокойной ночи" in env.engine.handle("какие у меня сценарии").text.lowercase())
        env.engine.handle("удали сценарий спокойной ночи")
        assertTrue(env.store.routines.all().isEmpty())
    }

    @Test fun birthdays() = runTest {
        val env = env()
        env.engine.handle("день рождения мамы 5 мая")
        val yearly = env.store.reminders.all().filter { it.recurrence?.frequency == Recurrence.Frequency.YEARLY }
        assertEquals(2, yearly.size)
        assertTrue(env.engine.handle("когда день рождения у мамы?").text.contains("5 мая"))
        env.engine.handle("запомни, что у Саши день рождения 3 октября")
        assertTrue(env.engine.handle("у кого дни рождения в этом месяце").text.let { "Саши" !in it })
        assertTrue(env.engine.handle("покажи все дни рождения").text.contains("Саши"))
        // повторная запись не плодит напоминания
        env.engine.handle("день рождения мамы 6 мая")
        assertEquals(4, env.store.reminders.all().size)
    }

    @Test fun birthdayWithOrdinalDateAndYearlyRequest() = runTest {
        val env = env()
        val reply = env.engine.handle("запомни день рождения брата двадцать пятое октября напоминай каждый год")
        assertEquals("Записала День рождения брата, 25 октября. Напоминать буду каждый год.", reply.text)
        assertTrue(env.store.notes.all().isEmpty(), "день рождения не должен становиться заметкой")
        val yearly = env.store.reminders.all().filter { it.recurrence?.frequency == Recurrence.Frequency.YEARLY }
        assertEquals(2, yearly.size)
        assertTrue(yearly.all { it.recurrence?.month == 10 })
        assertEquals(setOf(24, 25), yearly.mapNotNull { it.recurrence?.dayOfMonth }.toSet())
        assertTrue(env.engine.handle("когда день рождения у брата?").text.contains("25 октября"))
    }

    @Test fun genericWriteDoesNotBecomeNote() = runTest {
        val env = env()
        val reply = env.engine.handle("запиши купить хлеб")
        assertTrue(env.store.notes.all().isEmpty(), "без явной просьбы заметка не создаётся")
        assertTrue(env.store.tasks.all().isEmpty(), "покупка — не задача")
        assertEquals(listOf("Хлеб"), env.store.shopping.all().map { it.text })
        assertTrue(reply.text.contains("покупк", ignoreCase = true), reply.text)
        env.engine.handle("запиши в заметки купить хлеб")
        assertEquals(1, env.store.notes.all().size)
    }

    @Test fun purchasesGoToShoppingNotNotes() = runTest {
        val env = env()
        env.engine.handle("купи молоко, яйца и хлеб")
        assertEquals(listOf("Молоко", "Яйца", "Хлеб"), env.store.shopping.all().map { it.text })
        assertTrue(env.store.notes.all().isEmpty(), "покупки не должны становиться заметкой")
        assertEquals("Покупки", env.store.shopping.all().first().listName)
        env.engine.handle("список покупок: сыр, масло")
        assertEquals(5, env.store.shopping.all().size)
        assertTrue(env.store.notes.all().isEmpty())
    }

    @Test fun secretNotes() = runTest {
        val env = env()
        env.engine.handle("запиши секретную заметку код от сейфа 1234")
        assertEquals(1, env.store.secrets.all().size)
        assertTrue(env.store.notes.all().isEmpty(), "секретная заметка не попадает в обычные")
    }

    @Test fun translationOfflineAndAI() = runTest {
        val env = env()
        val off = env.engine.handle("как по-английски спасибо")
        assertEquals("Thank you", off.text)
        assertEquals("en", off.speakLanguage)
        val env2 = TestEnv()
        env2.ai = ScriptedAI { "Where is the train station?" }
        val on = env2.engine.handle("переведи на английский где вокзал")
        assertEquals("Where is the train station?", on.text)
        assertEquals("en", on.speakLanguage)
        assertNull(SpecialCommands().translation("добавь задачу купить хлеб"))
        assertEquals("где вокзал", SpecialCommands().translation("переведи на немецкий где вокзал")?.phrase)
    }

    @Test fun translationUsesConfiguredModelWhenGeneralAiOff() = runTest {
        val env = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        // Общий AI выключен и недоступен, но для явного перевода ключ настроен.
        env.ai = null
        env.translationAi = ScriptedAI { "Where is the station?" }
        val reply = env.engine.handle("переведи на английский где вокзал")
        assertEquals("Where is the station?", reply.text)
        assertEquals("en", reply.speakLanguage)
    }

    @Test fun translationUsesLocalModelWithoutCloud() = runTest {
        val phone = object : ai.nova.core.ai.LocalChat {
            override val available = true
            override suspend fun reply(
                system: String,
                history: List<ai.nova.core.ai.ChatMessage>,
                maxTokens: Int,
                onChunk: ((String) -> Unit)?,
            ): String? = "Привет"
        }
        val env = TestEnv(localChat = phone).apply {
            settings = AssistantSettings(useAI = false)
            ai = null
        }
        val reply = env.engine.handle("переведи на русский hello")
        assertEquals("Привет", reply.text)
        assertEquals("ru", reply.speakLanguage)
    }
}

class DictationTest {
    @Test fun dictation() = kotlinx.coroutines.test.runTest {
        val env = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        assertTrue(env.engine.handle("надиктую заметку", InputSource.VOICE).dictation)
        assertTrue(!env.engine.handle("надиктую заметку", InputSource.TEXT).dictation)
        assertTrue(SpecialCommands.endsDictation("и не забыть купить краску. Готово"))
        // Распознавание часто пишет «готова» вместо «готово» — диктовка всё равно должна закончиться.
        assertTrue(SpecialCommands.endsDictation("купить молоко и хлеб готова"))
        val r = env.engine.saveDictation("идеи для ремонта кухни поменять плитку и не забыть купить краску готово")
        assertTrue(r.changedData)
        val note = env.store.notes.all().single()
        assertEquals("Идеи для ремонта кухни поменять плитку", note.title)
        assertEquals("Идеи для ремонта кухни поменять плитку и не забыть купить краску.", note.content)
    }
}

class RoutineLoopTest {
    @Test fun selfReferencingRoutineDoesNotLoop() = kotlinx.coroutines.test.runTest {
        val env = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        env.store.routines.save("Поехали", listOf("поехали", "добавь задачу проверить шины"))
        env.engine.handle("поехали")
        assertEquals(listOf("Проверить шины"), env.store.tasks.all().map { it.title })
    }
}
