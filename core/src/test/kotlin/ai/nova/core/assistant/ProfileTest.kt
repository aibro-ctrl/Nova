package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.model.NoteKind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** «Мой профиль» — одна карточка о человеке: имя, город, память, объём данных и траты за месяц. */
class ProfileTest {

    @Test fun profileTellsWhatNovaKnows() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false, userName = "Лёша", city = "Казань")
        e.store.memories.create("не ем сладкое", "preference")
        e.store.notes.create(NoteKind.NOTE, "Отпуск", "море в июле")
        e.store.tasks.create("Купить хлеб")

        val text = e.engine.handle("мой профиль").text
        assertTrue(text.contains("Лёша"), text)
        assertTrue(text.contains("Казань"), text)
        assertTrue(text.contains("Помню 1 факт"), text)
        assertTrue(text.contains("заметка"), text)
        assertTrue(text.contains("задача в работе"), text)
    }

    @Test fun profileCountsSpendingOfThisMonth() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        e.engine.handle("расход 850 на продукты")
        val text = e.engine.handle("профиль").text
        assertTrue(text.contains("Трат в этом месяце"), text)
        assertTrue(text.contains("850"), text)
    }

    @Test fun emptyProfileSaysHowToStart() = runTest {
        val e = TestEnv()
        e.settings = AssistantSettings(useAI = false)
        val text = e.engine.handle("что ты знаешь обо мне").text
        assertTrue(text.contains("называй меня") || text.contains("Вот что я о вас знаю"), text)
    }

    @Test fun aiProfileActionIsParsed() {
        val plan = ActionParser(java.time.Instant.parse("2026-09-25T09:00:00Z"), java.time.ZoneId.of("Europe/Moscow"))
            .parse("""{"reply":"Вот профиль.","actions":[{"type":"profile"}]}""")
        assertTrue(plan.actions.single() is AssistantAction.ShowProfile)
    }
}
