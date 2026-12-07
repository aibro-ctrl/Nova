package ai.nova.core.ai

import ai.nova.core.data.NovaJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Описание инструмента для модели: имя совпадает с типом действия в [ai.nova.core.assistant.ActionParser]. */
data class ToolDef(val name: String, val description: String, val parameters: JsonObject)

/**
 * Tool-calling вместо «попроси JSON и надейся».
 *
 * Модели, которые умеют инструменты, вызывают их явно и с проверенными аргументами —
 * реже путают действие и меньше ломают формат. Ответ инструмента переводится в тот же
 * план действий, что и раньше, поэтому вся проверка и исполнение остаются прежними.
 *
 * Если модель вернула обычный JSON-план, ничего не меняется: tools — это надстройка,
 * а не замена работающего пути.
 */
object AiTools {

    /** Инструменты ассистента. Намеренно короткий список: только то, что делают каждый день. */
    fun forAssistant(): List<ToolDef> = listOf(
        tool("create_note", "Создать заметку или идею.", requireObject("title" to "string", "content" to "string", "kind" to "note|idea")),
        tool("create_task", "Добавить задачу.", requireObject("title" to "string", "due_date" to "YYYY-MM-DD?", "due_time" to "HH:MM?")),
        tool("create_reminder", "Напоминание на конкретное время.", requireObject("text" to "string", "at" to "ISO-8601 datetime")),
        tool("create_expense", "Записать расход или доход.", requireObject("amount" to "number", "description" to "string", "category" to "string?")),
        tool("remember", "Запомнить факт о пользователе надолго.", requireObject("content" to "string", "category" to "preference|fact|goal|person|other")),
        tool("forget_memory", "Забыть факт о пользователе.", requireObject("target" to "string")),
        tool("query_notes", "Показать заметки или идеи.", requireObject("query" to "string?")),
        tool("query_tasks", "Показать задачи.", requireObject("filter" to "today|open|done?")),
        tool("search", "Найти записи по смыслу.", requireObject("query" to "string")),
        tool("agenda", "Что запланировано на день.", requireObject("date" to "YYYY-MM-DD?")),
        tool("profile", "Короткая карточка о пользователе.", requireObject()),
    )

    private fun tool(name: String, description: String, parameters: JsonObject) = ToolDef(name, description, parameters)

    private fun requireObject(vararg fields: Pair<String, String>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            fields.forEach { (name, type) ->
                put(name, buildJsonObject {
                    put("type", if (type.endsWith("?")) "string" else if (type == "number") "number" else "string")
                    put("description", type.trimEnd('?'))
                })
            }
        })
        val required = fields.filterNot { it.second.endsWith("?") }.map { it.first }
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    /** Тело запроса: массив инструментов в формате OpenAI (его же понимают совместимые серверы). */
    fun requestBody(tools: List<ToolDef>): JsonArray = buildJsonArray {
        tools.forEach { t ->
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", t.name)
                    put("description", t.description)
                    put("parameters", t.parameters)
                })
            })
        }
    }

    /**
     * Ответ модели с вызовами инструментов → обычный план `{"reply":…, "actions":[…]}`.
     * Неизвестные инструменты пропускаются: лучше ничего не сделать, чем сделать наугад.
     */
    fun planFromToolCalls(reply: String?, calls: JsonArray, known: Collection<String> = forAssistant().map { it.name }.toSet()): String? {
        val actions = ArrayList<String>()
        for (call in calls) {
            val fn = (call as? JsonObject)?.get("function")?.jsonObject ?: continue
            val name = (fn["name"] as? JsonPrimitive)?.contentOrNull ?: continue
            if (name !in known) continue
            val args = (fn["arguments"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            // Аргументы — JSON-объект: разбираем и добавляем тип действия, чтобы отдать штатному разборщику.
            val parsed = runCatching { NovaJson.parseToJsonElement(args) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
            actions += JsonObject(parsed + ("type" to JsonPrimitive(name))).toString()
        }
        if (actions.isEmpty()) return null
        val plan = buildJsonObject {
            reply?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reply", it) }
            put("actions", buildJsonArray { actions.forEach { add(NovaJson.parseToJsonElement(it)) } })
        }
        return plan.toString()
    }
}
