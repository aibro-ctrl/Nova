package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.model.NoteKind
import ai.nova.core.skills.Skills
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Общее «ещё»: поиск, рассказ, запись — с продолжением контекста и уточнением при неясности. */
class MoreContextTest {
    private suspend fun env() = TestEnv(skillsFactory = { t -> Skills(time = t) }).apply {
        settings = AssistantSettings(useAI = false)
    }

    @Test fun searchMoreReturnsNextDifferentResults() = runTest {
        val e = env()
        repeat(12) { i -> e.store.notes.create(NoteKind.NOTE, "Кофейная заметка ${i + 1}", "Про кофе и завтрак номер ${i + 1}") }
        val first = e.engine.handle("найди заметки про кофе").text
        assertTrue(first.startsWith("Нашла 8 записей"), first)
        val second = e.engine.handle("найди ещё").text
        assertTrue(second.startsWith("Нашла ещё 4 записи"), second)
        val firstTitles = Regex("""«([^»]+)»""").findAll(first).map { it.groupValues[1] }.toSet()
        val secondTitles = Regex("""«([^»]+)»""").findAll(second).map { it.groupValues[1] }.toSet()
        assertTrue(secondTitles.isNotEmpty())
        assertTrue(secondTitles.none { it in firstTitles }, "повтор результатов: $secondTitles ∩ $firstTitles")
        // Следующее «ещё» честно говорит, что больше ничего нет.
        assertTrue(e.engine.handle("найди ещё").text.contains("Больше ничего не нашла"))
    }

    @Test fun searchMoreWithoutContextClarifies() = runTest {
        val e = env()
        val r = e.engine.handle("найди ещё")
        assertTrue(r.text.contains("Уточните"), r.text)
        assertTrue(r.awaitingAnswer)
    }

    @Test fun storyMoreContinuesTopicAndGivesNewTale() = runTest {
        val e = env()
        val first = e.engine.handle("расскажи сказку про колобка").text
        val next = e.engine.handle("расскажи ещё").text
        assertFalse(next.contains("ещё не умею"), next)
        assertNotEquals(first, next)
        assertTrue(next.contains("«") && next.length > 40, next)
    }

    @Test fun storyMoreAfterFactGivesNewFact() = runTest {
        val e = env()
        val first = e.engine.handle("расскажи интересный факт").text
        val next = e.engine.handle("расскажи ещё").text
        assertFalse(next.contains("ещё не умею"), next)
        assertNotEquals(first, next)
        assertTrue(next.length > 20, next)
    }

    @Test fun storyMoreWithoutContextClarifies() = runTest {
        val e = env()
        val r = e.engine.handle("расскажи ещё")
        assertTrue(r.text.contains("Уточните"), r.text)
        assertTrue(r.awaitingAnswer)
    }

    @Test fun writeMoreCreatesAdditionalNoteOfSameKind() = runTest {
        val e = env()
        e.engine.handle("запиши заметку купить хлеб")
        assertEquals(1, e.store.notes.all().size)
        val r = e.engine.handle("запиши ещё позвонить маме")
        assertFalse(r.text.contains("Уточните"), r.text)
        val notes = e.store.notes.all()
        assertEquals(2, notes.size)
        assertTrue(notes.any { it.title.contains("Позвонить маме", ignoreCase = true) }, notes.toString())
    }

    @Test fun writeMoreAsksForTextWhenNoneGiven() = runTest {
        val e = env()
        e.engine.handle("запиши заметку первая")
        val ask = e.engine.handle("запиши ещё")
        assertTrue(ask.text.contains("Что ещё записать"), ask.text)
        assertTrue(ask.awaitingAnswer)
        val done = e.engine.handle("купить билеты")
        assertTrue(done.changedData, done.text)
        assertEquals(2, e.store.notes.all().size)
    }

    @Test fun writeMoreClarifiesWithoutContextAndAcceptsAnswer() = runTest {
        val e = env()
        val ask = e.engine.handle("запиши ещё купить молоко")
        assertTrue(ask.text.contains("Уточните"), ask.text)
        assertTrue(ask.awaitingAnswer)
        assertEquals(0, e.store.notes.all().size)
        val done = e.engine.handle("заметку")
        assertTrue(done.changedData, done.text)
        val notes = e.store.notes.all()
        assertEquals(1, notes.size)
        assertTrue(notes.single().title.contains("Купить молоко", ignoreCase = true), notes.toString())
    }

    @Test fun writeMoreAfterReminderAddsAnotherEvent() = runTest {
        val e = env()
        e.engine.handle("напомни завтра в 10 позвонить врачу")
        assertEquals(1, e.store.reminders.active().size)
        val r = e.engine.handle("запиши ещё завтра в 12 обед")
        assertFalse(r.text.contains("Уточните"), r.text)
        val active = e.store.reminders.active()
        assertEquals(2, active.size, active.toString())
        assertTrue(active.any { it.text.contains("Обед", ignoreCase = true) }, active.toString())
    }
}
