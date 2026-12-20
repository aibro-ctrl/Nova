package ai.nova.core.assistant

import ai.nova.core.finance.ReportMode
import ai.nova.core.nlp.ExpenseCategories
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Смешанные и разговорные фразы: одна фраза — несколько записей разных типов. */
class MixedPhrasesTest {
    private val now = Instant.parse("2026-09-25T09:00:00Z") // пятница
    private val zone = ZoneId.of("Europe/Moscow")
    private val parser = LocalCommandParser()
    private val monday = LocalDate.of(2026, 9, 28)
    private val tomorrow = LocalDate.of(2026, 9, 26)

    private fun actions(phrase: String) = parser.parse(phrase, now, zone)?.actions.orEmpty()
    private fun reply(phrase: String) = parser.parse(phrase, now, zone)?.reply.orEmpty()

    @Test fun expenseAndTasksInOnePhrase() {
        val a = actions("Потратил 200 рублей на кофе, добавь задачу сходить в зал в понедельник, добавь задачу забрать дочь из садика")
        assertEquals(3, a.size)
        val e = assertIs<AssistantAction.CreateExpense>(a[0])
        assertEquals(20000, e.amountMinor)
        assertEquals(AssistantAction.CreateTask("Сходить в зал", "", monday, null), a[1])
        // Дата стоит в конце первой задачи — на вторую её не переносим.
        assertEquals(AssistantAction.CreateTask("Забрать дочь из садика", "", null, null), a[2])
    }

    @Test fun leadingDateAppliesToWholeList() {
        // Список задач без явной команды: Нова сначала спрашивает подтверждение, а дата первого пункта
        // переносится на все.
        val plan = parser.parse("завтра купить продукты и забрать посылку", now, zone)!!
        assertTrue(plan.actions.isEmpty())
        val slot = assertIs<SlotRequest.SaveAsTask>(plan.slot)
        assertEquals(listOf("Купить продукты", "Забрать посылку"), slot.actions.map { it.title })
        assertTrue(slot.actions.all { it.dueDate == tomorrow })
        val confirmed = parser.fillSlot(slot, "да", now, zone)!!
        assertEquals(slot.actions, confirmed.actions)
    }

    @Test fun introBecomesTaskDetails() {
        // «Нужно купить лекарства» больше не задача молча: Нова предлагает записать её и помнит контекст.
        val plan = parser.parse("дочь заболела, нужно купить лекарства", now, zone)!!
        assertTrue(plan.actions.isEmpty())
        val slot = assertIs<SlotRequest.SaveAsTask>(plan.slot)
        val task = slot.actions.single()
        assertEquals(AssistantAction.CreateTask("Купить лекарства", "Дочь заболела", null, null), task)
        assertTrue(parser.fillSlot(slot, "нет", now, zone)!!.actions.isEmpty())
        assertEquals(task, parser.fillSlot(slot, "да", now, zone)!!.actions.single())
        // Явная просьба создаёт задачу сразу.
        assertEquals(
            AssistantAction.CreateTask("Купить лекарства", "", null, null),
            actions("добавь задачу купить лекарства").single(),
        )
    }

    @Test fun questionBareInfinitiveIsNotATask() {
        for (phrase in listOf("Купить билеты?", "Позвонить маме?", "Оплатить интернет?")) {
            val plan = parser.parse(phrase, now, zone)
            assertTrue(plan == null || plan.actions.none { it is AssistantAction.CreateTask }, "$phrase → $plan")
        }
        // Голый инфинитив без вопроса — предложение, а не задача.
        val plan = parser.parse("позвонить маме", now, zone)!!
        assertTrue(plan.actions.isEmpty())
        assertIs<SlotRequest.SaveAsTask>(plan.slot)
    }

    @Test fun openAppThenMessage() {
        val a = actions("открой телеграм и напиши Саше привет")
        assertEquals(AssistantAction.Device(DeviceCommand.OpenApp("телеграм")), a[0])
        assertEquals(AssistantAction.Device(DeviceCommand.Message("Саше", "привет")), a[1])
    }

    @Test fun namesKeepSpokenCase() {
        assertEquals(AssistantAction.Device(DeviceCommand.Call("Маме")), actions("позвони Маме").single())
        val ev = (actions("добавь в календарь день рождения Пети в субботу").single() as AssistantAction.Device).command
        assertEquals("День рождения Пети", (ev as DeviceCommand.CalendarEvent).title)
    }

    @Test fun reminderWithDontForget() {
        val r = assertIs<AssistantAction.CreateReminder>(actions("не забудь напомнить мне завтра про встречу").single())
        assertEquals("Про встречу", r.text)
    }

    @Test fun onlineQuestionsOpenSearch() {
        assertIs<DeviceCommand.WebSearch>((actions("какая погода завтра").single() as AssistantAction.Device).command)
        assertIs<DeviceCommand.WebSearch>((actions("курс доллара").single() as AssistantAction.Device).command)
    }

    @Test fun worldTimeAndLocalTime() {
        assertTrue(reply("время в Нью-Йорке").startsWith("В Нью-Йорке сейчас"))
        assertTrue(reply("сколько времени в Токио").startsWith("В Токио сейчас"))
        assertTrue(reply("сколько времени").startsWith("Сейчас"))
    }

    @Test fun feelingsGetAnswerNotTask() {
        listOf("я устал", "мне грустно", "сегодня был тяжёлый день").forEach { p ->
            val plan = parser.parse(p, now, zone)!!
            assertTrue(plan.actions.isEmpty(), p)
            assertTrue(plan.reply.isNotBlank(), p)
        }
    }

    @Test fun debtsKeepVerbForm() {
        val a = assertIs<AssistantAction.AppendNote>(actions("Оля должна мне 700").single())
        assertTrue(a.content.startsWith("Оля должна мне"))
    }

    @Test fun expenseReports() {
        assertEquals(ReportMode.TOP, (actions("какой расход был самый большой").single() as AssistantAction.QueryExpenses).mode)
        val avg = actions("сколько в среднем я трачу в день").single() as AssistantAction.QueryExpenses
        assertEquals(ReportMode.AVERAGE, avg.mode)
        assertNull(avg.category)
    }

    @Test fun shoppingListQueryAndAlarmsOff() {
        val s = assertIs<AssistantAction.QueryList>(actions("что в списке покупок").single())
        assertEquals(ai.nova.core.model.ShoppingItem.DEFAULT_LIST, s.listName)
        assertEquals(AssistantAction.Device(DeviceCommand.AlarmOff()), actions("выключи будильник").single())
    }

    @Test fun incomeIsNotSpending() {
        val e = assertIs<AssistantAction.CreateExpense>(actions("зарплата пришла 80000").single())
        assertEquals(ExpenseCategories.INCOME, e.category)
    }

    @Test fun nounsAreNotVerbs() {
        assertNull(parser.parse("дочь", now, zone)?.actions?.firstOrNull { it is AssistantAction.CreateTask })
    }
}

class SpeechFixesTest {
    @Test fun fixesName() {
        assertEquals("Нова, запиши расход 500", ai.nova.core.voice.SpeechFixes.apply("Ноли, запиши расход 500"))
        assertEquals("Нова запиши", ai.nova.core.voice.SpeechFixes.apply("ноле запиши"))
        assertEquals("лапти купить", ai.nova.core.voice.SpeechFixes.apply("лапти купить"))
    }

    @Test fun fixesCommonMishearings() {
        assertEquals("потратил 5 тысяч на ремонт", ai.nova.core.voice.SpeechFixes.apply("потратил 5 тыщ на ремонт"))
        assertEquals("напомни через полчаса", ai.nova.core.voice.SpeechFixes.apply("на помни через пол часа"))
        assertEquals("потратила 300 рублей", ai.nova.core.voice.SpeechFixes.apply("потратила 300 руб"))
        assertEquals("запиши заметку", ai.nova.core.voice.SpeechFixes.apply("за пиши заметку"))
    }

    @Test fun detectsUnfinishedPhrase() {
        assertTrue(ai.nova.core.voice.SpeechFixes.looksUnfinished("купи хлеб и"))
        assertTrue(ai.nova.core.voice.SpeechFixes.looksUnfinished("напомни мне завтра в"))
        assertTrue(!ai.nova.core.voice.SpeechFixes.looksUnfinished("купи хлеб и молоко"))
    }
}

class DictionaryTest {
    private val now = java.time.Instant.parse("2026-09-25T09:00:00Z")
    private val zone = java.time.ZoneId.of("Europe/Moscow")
    private val parser = LocalCommandParser()
    private fun category(p: String) = (parser.parse(p, now, zone)!!.actions.single() as AssistantAction.CreateExpense).category

    @Test fun newCategories() {
        assertEquals("Переводы", category("перевёл маме 5000"))
        assertEquals("Автомобиль", category("шиномонтаж 3000"))
        assertEquals("Налоги и штрафы", category("заплатил штраф 500"))
        assertEquals("Связь и интернет", category("заплатил за мтс 600"))
        assertEquals("Подписки", category("кинопоиск 299 рублей"))
        assertEquals("Развлечения", category("потратила 1500 на зоопарк"))
        assertEquals("Дом и ЖКХ", category("купила в икеа посуду за 2000"))
        assertEquals("Продукты", category("пятёрочка 850"))
    }

    @Test fun noFalseMatches() {
        assertTrue(ai.nova.core.nlp.ExpenseCategories.categorize("спасибо") != "Красота")
        assertTrue(ai.nova.core.nlp.ExpenseCategories.categorize("стиральная машина") != "Автомобиль")
    }
}
