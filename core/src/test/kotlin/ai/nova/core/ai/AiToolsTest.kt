package ai.nova.core.ai

import ai.nova.core.assistant.ActionParser
import ai.nova.core.data.NovaJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tool-calling: вызовы инструментов превращаются в тот же план, что модель отдавала текстом. */
class AiToolsTest {

    private fun parse(plan: String) =
        ActionParser(Instant.parse("2026-09-25T09:00:00Z"), ZoneId.of("Europe/Moscow")).parse(plan)

    private fun calls(json: String) = NovaJson.parseToJsonElement(json) as JsonArray

    @Test fun toolCallBecomesAction() {
        val plan = AiTools.planFromToolCalls(
            "Записываю.",
            calls(
                """[{"id":"1","type":"function","function":{"name":"create_note",
                   "arguments":"{\"title\":\"Отпуск\",\"content\":\"море в июле\"}"}}]""",
            ),
        )!!
        val parsed = parse(plan)
        assertEquals("Записываю.", parsed.reply)
        assertTrue(parsed.actions.single() is ai.nova.core.assistant.AssistantAction.CreateNote, plan)
    }

    @Test fun severalCallsBecomeSeveralActions() {
        val plan = AiTools.planFromToolCalls(
            null,
            calls(
                """[{"function":{"name":"create_task","arguments":"{\"title\":\"Купить хлеб\"}"}},
                    {"function":{"name":"profile","arguments":"{}"}}]""",
            ),
        )!!
        val parsed = parse(plan)
        assertEquals(2, parsed.actions.size, plan)
    }

    @Test fun unknownToolIsIgnored() {
        assertNull(
            AiTools.planFromToolCalls(
                null,
                calls("""[{"function":{"name":"launch_missiles","arguments":"{}"}}]"""),
            ),
            "неизвестный инструмент не выполняется",
        )
    }

    @Test fun brokenArgumentsDoNotBreakTheCall() {
        val plan = AiTools.planFromToolCalls(
            null,
            calls("""[{"function":{"name":"profile","arguments":"не json"}}]"""),
        )!!
        assertEquals(1, parse(plan).actions.size, plan)
    }

    @Test fun toolDescriptionsAreValidJson() {
        val body = AiTools.requestBody(AiTools.forAssistant())
        assertEquals(AiTools.forAssistant().size, body.size)
        body.forEach { t ->
            val fn = t.jsonObject["function"]!!.jsonObject
            assertTrue(fn["name"].toString().isNotBlank())
            assertTrue(fn["parameters"].toString().contains("\"type\":\"object\""), fn.toString())
        }
    }
}
