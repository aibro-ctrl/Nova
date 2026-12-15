package ai.nova.core.assistant

import ai.nova.core.ai.AIException
import ai.nova.core.TestEnv
import ai.nova.core.ScriptedAI
import kotlinx.coroutines.test.runTest
import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.web.WebMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Этапы обработки фразы по отдельности: понимание, проверка и запасной план.
 * Раньше всё это жило внутри одного движка, и проверить правила можно было только целой фразой.
 */
class TurnStagesTest {

    // --- Понимание: вопрос это, просьба действия или отказ модели ---

    @Test fun worldQuestionDiffersFromCommand() {
        assertTrue(IntentRouter.looksLikeWorldQuestion("Какая столица Австралии?"))
        assertTrue(IntentRouter.looksLikeWorldQuestion("назови все океаны"))
        assertFalse(IntentRouter.looksLikeWorldQuestion("включи музыку"))
        assertFalse(IntentRouter.looksLikeWorldQuestion("что у меня на завтра"))
    }

    @Test fun actionRequestWithoutCommandVerb() {
        assertTrue(IntentRouter.looksLikeActionRequest("надо не забыть позвонить маме"))
        assertFalse(IntentRouter.looksLikeActionRequest("а кто придумал шахматы?"))
    }

    @Test fun refusalIsNotAnAnswer() {
        assertTrue(IntentRouter.looksLikeRefusal("Не поняла, повторите"))
        assertTrue(IntentRouter.looksLikeRefusal(""))
        assertFalse(IntentRouter.looksLikeRefusal("Записала задачу на завтра"))
    }

    @Test fun searchRequestIsReadFromModelReply() {
        assertTrue(IntentRouter.searchRequest("ПОИСК: курс доллара")!!.startsWith("курс"))
        // Служебная строка вырезается: в ответе её быть не должно.
        assertFalse(IntentRouter.stripSearchRequest("ПОИСК: курс доллара").orEmpty().contains("ПОИСК", ignoreCase = true))
        assertTrue(IntentRouter.stripSearchRequest("Ответ. ПОИСК: курс доллара")!!.startsWith("Ответ."))
        // Список слов вместо запроса заменяем самим вопросом: по нему находится не то.
        assertEquals("какая приманка на щуку", IntentRouter.searchQuery("рыбалка, щука, вода", "какая приманка на щуку"))
    }

    @Test fun researchAskedExplicitly() {
        val cfg = AssistantSettings(useAI = true)
        assertTrue(IntentRouter.wantsResearch("поищи в интернете курс доллара", cfg))
        assertTrue(IntentRouter.wantsResearch("что угодно", cfg.copy(webMode = WebMode.RESEARCH)))
        assertFalse(IntentRouter.wantsResearch("поищи в интернете курс доллара", cfg.copy(webMode = WebMode.OFF)))
        assertFalse(IntentRouter.wantsResearch("включи свет", cfg))
    }

    @Test fun repeatedPreambleIsStrippedFromModelReply() {
        val env = TestEnv()
        val history = listOf(
            ai.nova.core.ai.ChatMessage(ai.nova.core.ai.ChatMessage.Role.USER, "Расскажи о художниках"),
            ai.nova.core.ai.ChatMessage(ai.nova.core.ai.ChatMessage.Role.ASSISTANT,
                "**Ты** – человек, который способен на многое. Леонардо да Винчи писал портреты."),
            ai.nova.core.ai.ChatMessage(ai.nova.core.ai.ChatMessage.Role.USER, "А что главное?"),
        )
        val cleaned = env.engine.stripRepeatedFromHistory(
            "**Ты** – человек, который способен на многое. Главное — смотреть на свет и композицию.", history,
        )
        assertEquals("Главное — смотреть на свет и композицию.", cleaned)
        // Полный повтор прошлого ответа превращается в пустую строку — движок попросит ответить заново.
        assertEquals("", env.engine.stripRepeatedFromHistory(
            "**Ты** – человек, который способен на многое. Леонардо да Винчи писал портреты.", history,
        ))
    }

    @Test fun listReplyIsRecognised() {
        assertTrue(IntentRouter.hasListItems("1. Первый\n2. Второй"))
        assertFalse(IntentRouter.hasListItems("Просто одна строка"))
    }

    @Test fun recipePhraseIsRewrittenForKitchen() {
        assertTrue(IntentRouter.canonicalRecipe("найди рецепт борща").startsWith("дай рецепт "))
    }

    // --- Проверка: что можно выполнять ---

    @Test fun noteIsNotSharedWithoutRequest() {
        val plan = AssistantPlan(
            "", listOf(AssistantAction.ShareNote(TargetRef("n1", null, setOf(RecordType.NOTE)), null), AssistantAction.QueryTasks(TaskFilter.TODAY)),
        )
        val checked = ActionValidator.guardDeviceActions(plan, "какие у меня задачи")
        assertEquals(1, checked.actions.size)
        assertTrue(checked.actions.single() is AssistantAction.QueryTasks)
        assertTrue(checked.rejected.any { it.contains("отправить") })
    }

    @Test fun chosenOptionGetsItsId() {
        val action: AssistantAction = AssistantAction.CompleteTask(TargetRef(null, "позвонить маме", setOf(RecordType.TASK)))
        val targeted = ActionValidator.withTarget(action, "t7") as AssistantAction.CompleteTask
        assertEquals("t7", targeted.target.id)
        assertNull(targeted.target.query)
    }

    @Test fun optionMatchedByTitle() {
        val options = listOf(
            RecordRef(RecordType.TASK, "a", "купить хлеб"),
            RecordRef(RecordType.TASK, "b", "позвонить маме"),
        )
        assertEquals(1, ActionValidator.matchOptionByTitle("позвонить маме", options))
        assertNull(ActionValidator.matchOptionByTitle("совсем другое", options))
    }

    @Test fun ownRecordsQuestionAndFailureReason() {
        assertTrue(ActionValidator.aboutOwnRecords("что я записала про маму"))
        assertFalse(ActionValidator.aboutOwnRecords("какая столица Австралии"))
        assertEquals("нет связи с сервисом", ActionValidator.shortReason(AIException.Network(RuntimeException("x"))))
    }

    // --- Характер: род, малые реплики и запасной план ---

    @Test fun masculineNameChangesVerbGender() = runTest {
        // «Джарвис» — мужское имя: «Записала» превращается в «Записал», иначе ассистент говорит о себе не в том роде.
        val env = TestEnv()
        val narration = narration(env)
        val cfg = AssistantSettings(assistantName = "Джарвис", persona = Persona.BUSINESS)
        assertEquals("Записал.", narration.decorate(AssistantReply("Записала."), cfg).text)
        // Женское имя ничего не меняет.
        val feminine = narration.decorate(AssistantReply("Записала."), cfg.copy(assistantName = "Нова"))
        assertEquals("Записала.", feminine.text)
    }

    private fun narration(env: TestEnv) = Narration(
        env.time, env.store.tasks, env.store.reminders,
        ai.nova.core.health.Habits(env.store.habits, env.time), env.store.memories,
        env.engine.context, env.engine.dialog,
        { a, b -> env.store.expenses.between(a, b) }, {},
    )

    @Test fun withoutModelUnknownPhraseIsAnsweredPolitely() = runTest {
        val env = TestEnv()
        env.settings = AssistantSettings(useAI = false, persona = Persona.CARING)
        // Фразу не поняли правила, модели нет — отвечаем спокойно, без отчёта про модель.
        val reply = env.engine.handle("расскажи что-нибудь интересное", InputSource.TEXT)
        assertTrue(reply.text.contains("Что умеет Нова"), reply.text)
        assertFalse(reply.text.contains("модель на телефоне", ignoreCase = true), reply.text)
    }

    @Test fun dialogOpenerAsksHowAreYou() = runTest {
        val env = TestEnv()
        env.settings = AssistantSettings(persona = Persona.CARING)
        val reply = env.engine.handle("давай поговорим", InputSource.TEXT)
        assertTrue(reply.awaitingAnswer, reply.text)
        assertTrue(reply.text.contains("поговорим", ignoreCase = true), reply.text)
    }

    @Test fun fallbackIsSilentWithoutOpenRecord() {
        val env = TestEnv()
        val planner = Planner(env.time, env.store.notes, env.store.tasks, env.store.reminders, env.store.memories, env.search, env.engine.context)
        assertNull(planner.localFallback("и ещё про холодильник", AssistantSettings(useAI = false)))
    }

    @Test fun localFallbackAddsToOpenIdea() {
        val env = TestEnv()
        val ctx = env.engine.context
        ctx.appendMode = true
        ctx.touchRecord(RecordRef(RecordType.IDEA, "idea-1", "умный холодильник"))
        val planner = Planner(env.time, env.store.notes, env.store.tasks, env.store.reminders, env.store.memories, env.search, ctx)
        val plan = planner.localFallback("добавь сканирование продуктов", AssistantSettings(useAI = false))
        val action = plan!!.actions.single() as AssistantAction.AppendNote
        assertEquals("idea-1", action.target.id)
        assertTrue(action.content.contains("сканирование", ignoreCase = true))
        assertFalse(action.splitQueryFromContent)
    }
}
