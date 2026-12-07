package ai.nova.core.ai

import ai.nova.core.data.NovaJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Провайдер Anthropic Claude (Messages API, `POST /v1/messages`).
 * Реализован поверх общего HTTP-клиента, как и остальные провайдеры, — без отдельного SDK,
 * чтобы все провайдеры имели одинаковый транспорт, логирование без секретов и тесты на MockEngine.
 */
class AnthropicProvider(
    private val http: HttpClient,
    private val config: AIConfig,
) : AIProvider {

    override val type: AIProviderType get() = AIProviderType.ANTHROPIC
    override val model: String get() = config.model
    override val supportsTools: Boolean get() = true

    /** Claude видит картинки во всех актуальных моделях. */
    override val supportsVision: Boolean get() = true

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    override suspend fun complete(request: AIRequest): AIResponse = aiCall {
        val officialApi = config.endpoint.contains("api.anthropic.com")
        val useFallbacks = officialApi && supportsServerFallback(config.model)
        val body = buildJsonObject {
            put("model", config.model)
            put("max_tokens", request.maxTokens.coerceAtLeast(1024))
            put("system", request.system)
            put("messages", buildJsonArray {
                // Messages API требует, чтобы диалог начинался с реплики пользователя.
                val user = request.messages.dropWhile { it.role != ChatMessage.Role.USER }
                val image = request.imageJpeg
                user.forEachIndexed { i, m ->
                    val withImage = image != null && m.role == ChatMessage.Role.USER && i == user.lastIndex
                    add(buildJsonObject {
                        put("role", if (m.role == ChatMessage.Role.USER) "user" else "assistant")
                        if (withImage) {
                            // Claude ждёт картинку отдельным блоком content — base64 без data-префикса.
                            put("content", buildJsonArray {
                                add(buildJsonObject {
                                    put("type", "image")
                                    put("source", buildJsonObject {
                                        put("type", "base64")
                                        put("media_type", "image/jpeg")
                                        put("data", Base64.encode(image!!))
                                    })
                                })
                                add(buildJsonObject { put("type", "text"); put("text", m.content) })
                            })
                        } else {
                            put("content", m.content)
                        }
                    })
                }
            })
            // Голосовому ассистенту важна скорость ответа: низкое усилие рассуждений.
            if (supportsEffort(config.model)) put("output_config", buildJsonObject { put("effort", "low") })
            if (useFallbacks) put("fallbacks", "default")
            // Инструменты Anthropic: те же описания, другое поле — input_schema вместо parameters.
            if (request.tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    request.tools.forEach { t ->
                        add(buildJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("input_schema", t.parameters)
                        })
                    }
                })
            }
        }
        val response = http.post("${config.endpoint}/v1/messages") {
            contentType(ContentType.Application.Json)
            header("x-api-key", config.apiKey)
            header("anthropic-version", API_VERSION)
            if (useFallbacks) header("anthropic-beta", FALLBACK_BETA)
            setBody(body.toString())
        }
        response.throwIfError()
        val json = NovaJson.parseToJsonElement(response.bodyAsText()).jsonObject
        val stop = json["stop_reason"]?.jsonPrimitive?.contentOrNull
        if (stop == "refusal") throw AIException.Refused()
        val text = (json["content"] as? JsonArray).orEmpty()
            .map { it.jsonObject }
            .filter { it["type"]?.jsonPrimitive?.contentOrNull == "text" }
            .joinToString("") { it["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
        // Модель вызвала инструменты — переводим в обычный план действий.
        val blocks = (json["content"] as? JsonArray).orEmpty().map { it.jsonObject }
        val calls = buildJsonArray {
            blocks.filter { it["type"]?.jsonPrimitive?.contentOrNull == "tool_use" }.forEach { b ->
                add(buildJsonObject {
                    put("function", buildJsonObject {
                        put("name", b["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        put("arguments", (b["input"] ?: kotlinx.serialization.json.JsonObject(emptyMap())).toString())
                    })
                })
            }
        }
        val toolPlan = if (calls.isNotEmpty()) AiTools.planFromToolCalls(text, calls) else null
        if (toolPlan != null) AIResponse(toolPlan, json["model"]?.jsonPrimitive?.contentOrNull, "tool_use") else run {
            if (text.isBlank()) throw AIException.InvalidResponse("пустой ответ (stop_reason=$stop)")
            AIResponse(text, json["model"]?.jsonPrimitive?.contentOrNull, stop)
        }
    }

    override suspend fun listModels(): List<ModelInfo> = aiCall {
        val all = ArrayList<ModelInfo>()
        var after: String? = null
        repeat(10) {
            val response = http.get("${config.endpoint}/v1/models") {
                header("x-api-key", config.apiKey)
                header("anthropic-version", API_VERSION)
                parameter("limit", 1000)
                after?.let { parameter("after_id", it) }
            }
            response.throwIfError()
            val json = NovaJson.parseToJsonElement(response.bodyAsText()).jsonObject
            (json["data"] as? JsonArray).orEmpty().forEach { el ->
                val o = el.jsonObject
                val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                all += ModelInfo(id, o["display_name"]?.jsonPrimitive?.contentOrNull ?: id)
            }
            val more = json["has_more"]?.jsonPrimitive?.contentOrNull == "true"
            after = json["last_id"]?.jsonPrimitive?.contentOrNull
            if (!more || after == null) return@aiCall all
        }
        all
    }

    companion object {
        const val API_VERSION = "2023-06-01"
        const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
        private val modelRegex = Regex("""claude-(opus|sonnet|fable|mythos|haiku)-(\d+)(?:-(\d{1,2}))?(?:$|-\d{8}$|\b)""")

        /** Параметр effort поддерживают Opus/Sonnet 4.6+ и все модели 5-го поколения; Haiku — нет. */
        fun supportsEffort(model: String): Boolean {
            val m = modelRegex.find(model) ?: return false
            val family = m.groupValues[1]
            if (family == "haiku") return false
            val major = m.groupValues[2].toInt()
            val minor = m.groupValues[3].toIntOrNull() ?: 0
            return major >= 5 || (major == 4 && minor >= 6)
        }

        /** Серверный fallback при отказе классификаторов — для Opus и Fable начиная с 5-го поколения. */
        fun supportsServerFallback(model: String): Boolean {
            val m = modelRegex.find(model) ?: return false
            val family = m.groupValues[1]
            return (family == "opus" || family == "fable") && m.groupValues[2].toInt() >= 5
        }
    }
}
