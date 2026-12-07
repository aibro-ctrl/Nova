package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.skills.ActiveTimer
import ai.nova.core.skills.CalendarItem
import ai.nova.core.skills.ContactInfo
import ai.nova.core.skills.IncomingMessage
import ai.nova.core.skills.PlaceReminder
import ai.nova.core.skills.RadioStation
import ai.nova.core.skills.SavedPlace
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.Skills
import ai.nova.core.model.userVisibleReminders
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Аудит конструктора сценариев: каждая галочка — обычная фраза, и она обязана работать сама по себе.
 *
 * Проверяем три вещи, на которых ломается сценарий: фраза молчит, фраза понимается как «не знаю»,
 * и (самое неприятное) блок конструктора создаёт напоминание вместо того, чтобы просто ответить.
 */
class SkillsAuditTest {

    private class Recorder : SkillHost, DeviceController {
        val calls = ArrayList<String>()
        override suspend fun perform(command: DeviceCommand): DeviceResult { calls += "device:" + command::class.simpleName; return DeviceResult("Готово") }
        override suspend fun location() = null
        override suspend fun messages(): List<IncomingMessage> { calls += "skill:messages"; return emptyList() }
        override suspend fun reply(message: IncomingMessage, text: String): Boolean { calls += "skill:reply"; return true }
        override suspend fun screenText(): String = "Текст на экране"
        override suspend fun contact(name: String): ContactInfo { calls += "skill:contact"; return ContactInfo(name, listOf("+79160000000")) }
        override suspend fun calendar(from: Instant, to: Instant): List<CalendarItem> { calls += "skill:calendar"; return emptyList() }
        override suspend fun playRadio(station: RadioStation): Boolean { calls += "skill:radio"; return true }
        override fun stopRadio(): Boolean { calls += "skill:radio"; return true }
        override suspend fun ringPhone(): Boolean { calls += "skill:find"; return true }
        override fun timers(): List<ActiveTimer> = emptyList()
        override fun cancelTimers(label: String?): Int = 0
        override suspend fun savePlace(name: String): SavedPlace { calls += "skill:place"; return SavedPlace(name, 1.0, 1.0) }
        override fun places(): List<SavedPlace> = emptyList()
        override suspend fun addPlaceReminder(text: String, place: String, onLeave: Boolean): PlaceReminder { calls += "skill:place"; return PlaceReminder("p", text, place, onLeave) }
        override fun setUserName(name: String?) { calls += "skill:name" }
        override fun setCity(city: String?) { calls += "skill:city" }
    }

    private fun env(): TestEnv {
        val rec = Recorder()
        return TestEnv(device = rec, skillsFactory = { t -> Skills(rec, null, t) }).also {
            it.settings = AssistantSettings(useAI = false)
        }
    }

    /** Признаки того, что Нова не поняла фразу: такой блок в сценарии будет молчанием. */
    private fun looksLost(text: String): Boolean {
        val t = text.lowercase()
        return t.startsWith("не поняла") || t.startsWith("не понял") || t.startsWith("не знаю, что ответить") ||
            t.startsWith("не могу разобрать") || t.contains("уточните, что именно") || t.isBlank()
    }

    @Test fun everyScenarioBlockAnswers() = runTest {
        val broken = ArrayList<String>()
        val lost = ArrayList<String>()
        RoutineBlocks.ALL.forEach { block ->
            val e = env()
            val reply = runCatching { e.engine.handle(block.command) }.getOrNull()
            when {
                reply == null -> broken += "${block.id}: исключение на «${block.command}»"
                looksLost(reply.text) -> lost += "${block.id}: «${block.command}» → «${reply.text.take(80)}»"
            }
        }
        assertTrue(broken.isEmpty(), "Блоки конструктора падают:\n" + broken.joinToString("\n"))
        assertTrue(lost.isEmpty(), "Блоки конструктора не понимаются:\n" + lost.joinToString("\n"))
    }

    /** Сценарий — это ответы и действия, но не напоминание о самом себе. */
    @Test fun scenarioBlocksDoNotCreateRemindersForThemselves() = runTest {
        val leaked = ArrayList<String>()
        RoutineBlocks.ALL.forEach { block ->
            val e = env()
            e.engine.handle(block.command)
            val created = e.store.reminders.all().map { it.text }
            if (created.any { it.startsWith(ai.nova.core.model.Routine.SCHEDULE_PREFIX) }) leaked += "${block.id}: ${created.joinToString()}"
        }
        assertTrue(leaked.isEmpty(), "Блок создал служебное напоминание:\n" + leaked.joinToString("\n"))
    }

    /** Все команды сценария выполняются по порядку и попадают в ответ, даже если одна из них не удалась. */
    @Test fun scenarioRunsEveryCommandInOrder() = runTest {
        val e = env()
        e.store.routines.save("доброе утро", listOf("привет", "какая погода", "какие задачи на сегодня", "несуществующая команда"))
        val reply = e.engine.runScheduledRoutine(ai.nova.core.model.Routine.SCHEDULE_PREFIX + "доброе утро")
        val text = reply?.text.orEmpty()
        assertTrue(text.startsWith("Сценарий «доброе утро»"), text.take(80))
        assertTrue(text.contains("Добрый") || text.contains("Привет"), "приветствие потерялось: $text")
        assertTrue(text.contains("задач", true), "задачи потерялись: $text")
        // Непонятная команда не должна проглатывать остальные: она остаётся в списке с пометкой.
        assertTrue(text.lines().count { it.trim().startsWith("•") } >= 4, "потерялись шаги: $text")
    }

    /** Сценарий из всех галочек конструктора не теряет хвост: команд больше десяти, выполняются все. */
    @Test fun scenarioRunsAllBlocksNotJustTen() = runTest {
        val e = env()
        val commands = RoutineBlocks.ALL.map { it.command }
        assertTrue(commands.size > 10, "блоков конструктора мало: ${commands.size}")
        e.store.routines.save("всё сразу", commands)
        val text = e.engine.runScheduledRoutine(ai.nova.core.model.Routine.SCHEDULE_PREFIX + "всё сразу")?.text.orEmpty()
        // Первый блок — приветствие, последний — музыка: если оба в ответе, хвост сценария не потерялся.
        assertTrue(text.contains("Добрый") || text.contains("Привет"), "нет первого блока: $text")
        assertTrue(text.contains("музык", true), "нет последнего блока: $text")
        assertFalse(text.contains("Не успела"), "команды не влезли в бюджет: $text")
    }

    /** Расписание сценария — служебная запись: человеку оно не показывается как напоминание. */
    @Test fun routineSchedulesAreHiddenFromReminderLists() = runTest {
        val e = env()
        e.store.reminders.create(ai.nova.core.model.Routine.SCHEDULE_PREFIX + "доброе утро", Instant.parse("2026-09-25T10:00:00Z"), null, "Europe/Moscow")
        e.store.reminders.create("позвонить маме", Instant.parse("2026-09-25T11:00:00Z"), null, "Europe/Moscow")
        val visible = e.store.reminders.all().userVisibleReminders().map { it.text }
        assertTrue(visible == listOf("позвонить маме"), "в списке осталось: $visible")
        val answer = e.engine.handle("мои напоминания").text
        assertFalse(answer.contains(ai.nova.core.model.Routine.SCHEDULE_PREFIX), "в ответе про напоминания: $answer")
    }

    /**
     * Каждая подсказка из «Что умеет Нова» должна работать сама по себе: раз фраза показана человеку,
     * на неё нельзя ответить «не поняла». Так аудит ловит перехваты — когда новая функция забирает
     * чужие фразы, и наоборот.
     */
    @Test fun everyAdvertisedPhraseIsUnderstood() = runTest {
        assertTrue(capabilityExamples.size >= 20, "каталог подсказок пуст: ${capabilityExamples.size}")
        val lost = ArrayList<String>()
        capabilityExamples.forEach { phrase ->
            val e = env()
            val reply = runCatching { e.engine.handle(phrase) }.getOrNull()
            if (reply == null || looksLost(reply.text)) {
                lost += "«$phrase» → «${reply?.text?.take(70) ?: "исключение"}»"
            }
        }
        assertTrue(lost.isEmpty(), "Подсказки, которые Нова не понимает (${lost.size} из ${capabilityExamples.size}):\n" + lost.joinToString("\n"))
    }
}
