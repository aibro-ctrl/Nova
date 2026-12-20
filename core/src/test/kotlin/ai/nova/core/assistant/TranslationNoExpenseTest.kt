package ai.nova.core.assistant

import ai.nova.core.TestEnv
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** Переведённый текст с фото — не команда записывать расходы, даже если в нём есть числа. */
class TranslationNoExpenseTest {
    private val historyText = """
        папе! на карте. ro-ctrl 23 АЛЯ ОТКЛ ля удаленн Насмешки в адрес Вэнса на мероприятии Turning Point были координируется крайне правым Ником Фуэнтесом
        сторонники Посмотрите, как Вэнс ответил критикам ©) 2:26 Анализ Покинув свой пост, Нетаньяху берет на себя
        кампания против новой партии Айзенкота
        правительство на улицы Всего через 10 дней после потери власти Бенджамин
        Нетаньяху начал борьбу с
        правительство, которое заменило его на улицы Посмотрите на места протестов
        @©1:15
    """.trimIndent()

    @Test fun translatedArticleDoesNotCreateExpenses() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        val reply = e.engine.handle(historyText)
        assertTrue(e.store.expenses.all().isEmpty(), "из перевода записались расходы: ${e.store.expenses.all()} | ответ: ${reply.text}")
        assertTrue(!reply.text.contains("Записал расход"), reply.text)
    }

    @Test fun longForeignNewsSentenceDoesNotCreateExpense() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        e.engine.handle("Бенджамин Нетаньяху потратил 10 дней на борьбу с правительством, которое заменило его, и вышел на улицы.")
        assertTrue(e.store.expenses.all().isEmpty(), e.store.expenses.all().toString())
    }

    @Test fun shortRealExpensesStillWork() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        e.engine.handle("такси 380")
        e.engine.handle("потратила 500 на кофе")
        assertTrue(e.store.expenses.all().size == 2, e.store.expenses.all().toString())
    }
}
