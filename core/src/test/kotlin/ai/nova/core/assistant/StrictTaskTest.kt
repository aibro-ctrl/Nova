package ai.nova.core.assistant

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Задача создаётся только по явной просьбе. Проверяем и локальные правила, и страховку от AI:
 * модель любит превращать в задачу любой разговор, поэтому её ответ без явной просьбы отклоняется.
 */
class StrictTaskTest {
    private val now = Instant.parse("2026-09-25T09:00:00Z")
    private val zone = ZoneId.of("Europe/Moscow")
    private val parser = LocalCommandParser()

    @Test fun explicitTaskCommandsCreateImmediately() {
        for (phrase in listOf(
            "добавь задачу позвонить маме",
            "поставь задачу купить молоко",
            "запиши в задачи сдать отчёт",
            "новая задача: оплатить интернет",
            "запланируй сходить к врачу",
        )) {
            val plan = parser.parse(phrase, now, zone)!!
            val task = assertIs<AssistantAction.CreateTask>(plan.actions.single(), phrase)
            assertTrue(task.title.isNotBlank(), phrase)
        }
    }

    @Test fun implicitPhrasesAskBeforeWriting() {
        for (phrase in listOf(
            "надо позвонить маме",
            "мне нужно купить лекарства",
            "завтра встреча с клиентом",
            "купить билеты",
        )) {
            val plan = parser.parse(phrase, now, zone)!!
            assertTrue(plan.actions.none { it is AssistantAction.CreateTask }, "$phrase не должна создавать задачу молча")
            val slot = assertIs<SlotRequest.SaveAsTask>(plan.slot, phrase)
            assertEquals(1, slot.actions.size, phrase)
            assertTrue(slot.question.startsWith("Записать задачу"), slot.question)
            assertEquals(slot.actions, parser.fillSlot(slot, "да", now, zone)!!.actions, phrase)
            assertTrue(parser.fillSlot(slot, "нет", now, zone)!!.actions.isEmpty(), phrase)
        }
    }

    @Test fun questionNeverBecomesTask() {
        for (phrase in listOf("Купить билеты?", "Что приготовить на ужин?", "Позвонить врачу?")) {
            val plan = parser.parse(phrase, now, zone)
            assertTrue(plan == null || plan.actions.none { it is AssistantAction.CreateTask }, "$phrase → $plan")
        }
    }

    @Test fun aiCreateTaskWithoutExplicitRequestIsRejected() {
        val raw = """{"reply":"Записала.","actions":[{"type":"create_task","title":"Позвонить маме"}],"expect_followup":false,"topic":null}"""
        val implicit = ActionParser(now, zone, userText = "надо бы позвонить маме").parse(raw)
        assertTrue(implicit.actions.isEmpty())
        assertTrue(implicit.rejected.any { it.contains("явной просьбы") }, implicit.rejected.toString())

        val explicit = ActionParser(now, zone, userText = "добавь задачу позвонить маме").parse(raw)
        assertEquals("Позвонить маме", assertIs<AssistantAction.CreateTask>(explicit.actions.single()).title)
    }
}
