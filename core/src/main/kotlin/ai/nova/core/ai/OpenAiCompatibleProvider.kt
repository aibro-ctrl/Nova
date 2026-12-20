package ai.nova.core.ai

import ai.nova.core.data.NovaJson
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Провайдер для API в формате OpenAI Chat Completions.
 * Покрывает OpenAI, Google Gemini (OpenAI-совместимый endpoint), OpenRouter,
 * а также локальные серверы (Ollama, LM Studio, vLLM).
 */
class OpenAiCompatibleProvider(
    private val http: HttpClient,
    private val config: AIConfig,
) : AIProvider, EmbeddingProvider {

    override val type: AIProviderType get() = config.type
    override val model: String get() = config.model
    override val embeddingModel: String = config.type.defaultEmbeddingModel.orEmpty()
    override val supportsTools: Boolean get() = true

    /** Картинки понимают облачные модели; локальный сервер (CUSTOM) — как правило, нет. */
    override val supportsVision: Boolean
        get() = config.type in setOf(AIProviderType.OPENAI, AIProviderType.OPENROUTER, AIProviderType.GEMINI)

    override suspend fun complete(request: AIRequest): AIResponse = aiCall {
        try {
            send(request, useJsonFormat = request.jsonMode, extras = true)
        } catch (e: AIException.Server) {
            // Часть моделей и совместимых серверов не принимает response_format или reasoning_effort —
            // повторяем без них, но с тем же лимитом токенов.
            if (e.code in setOf(400, 404, 415, 422)) send(request, useJsonFormat = false, extras = false) else throw e
        }
    }

    companion object {
        /**
         * Навыки просят короткие ответы (300–600 токенов), но у рассуждающих моделей этот бюджет включает и
         * само рассуждение, поэтому меньше 1024 не отправляем — иначе ответ обрывается на полуслове.
         */
        const val MIN_TOKENS = 1024

        private const val TAG = "AI"
    }

    /**
     * Рассуждающая ли это модель — по имени, а не по типу провайдера.
     *
     * Router AI и другие OpenAI-совместимые посредники подключаются как CUSTOM, но модели у них
     * те же gpt-5/6 и o-серия: им нужен max_completion_tokens, иначе API отвечает 400.
     */
    private fun isOpenAiReasoningModel(): Boolean {
        val m = config.model.lowercase().substringAfterLast('/')
        if (m.startsWith("gpt-oss")) return false // открытые gpt-oss принимают обычные параметры
        return Regex("""^(?:gpt-(?:5|6)(?:\.\d+)?(?:-|$)|o[1-9](?:-|$))""").containsMatchIn(m)
    }

    /**
     * Рассуждающие модели OpenAI (gpt-5 и новее, o-серия) отвечают заметно быстрее с низким усилием —
     * для голосового ассистента это важно. Они же требуют max_completion_tokens вместо max_tokens.
     *
     * Усилие отправляем и через посредника (Router AI и т.п.): если сервер этот параметр не знает,
     * fallback повторит запрос без него, но с тем же лимитом токенов.
     */
    private fun supportsReasoningEffort(): Boolean = isOpenAiReasoningModel()

    /**
     * Приводит историю к тому виду, который принимают все серверы: без пустых реплик,
     * без двух подряд user/assistant и без ответа ассистента в начале. Иначе llama-server
     * отвечает 400 «Conversation roles must alternate user/assistant/user/assistant».
     */
    private fun normalized(messages: List<ChatMessage>): List<ChatMessage> {
        val out = ArrayList<ChatMessage>(messages.size)
        for (m in messages) {
            val content = m.content.trim()
            if (content.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.role == m.role) {
                out[out.lastIndex] = ChatMessage(m.role, last.content + "\n\n" + content)
            } else {
                out.add(ChatMessage(m.role, content))
            }
        }
        while (out.firstOrNull()?.role == ChatMessage.Role.ASSISTANT) out.removeAt(0)
        return out
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun send(request: AIRequest, useJsonFormat: Boolean, extras: Boolean): AIResponse {
        val messages = normalized(request.messages)
        val body = buildJsonObject {
            put("model", config.model)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", request.system) })
                val image = request.imageJpeg
                messages.forEachIndexed { i, m ->
                    val withImage = image != null && m.role == ChatMessage.Role.USER && i == messages.lastIndex
                    add(buildJsonObject {
                        put("role", if (m.role == ChatMessage.Role.USER) "user" else "assistant")
                        if (withImage) {
                            // Картинка идёт отдельной частью сообщения: так её принимают OpenAI, Gemini и OpenRouter.
                            put("content", buildJsonArray {
                                add(buildJsonObject { put("type", "text"); put("text", m.content) })
                                add(buildJsonObject {
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,${Base64.encode(image!!)}") })
                                })
                            })
                        } else {
                            put("content", m.content)
                        }
                    })
                }
            })
            // Инструменты и «строго JSON» вместе не отправляем: модель выбирает одно поведение.
            if (request.tools.isNotEmpty()) {
                put("tools", AiTools.requestBody(request.tools))
                put("tool_choice", "auto")
            } else if (useJsonFormat) put("response_format", buildJsonObject { put("type", "json_object") })
            // Лимит токенов обязателен всегда, даже в упрощённом fallback-запросе: без него
            // рассуждающая модель может сгенерировать весь свой максимум (до 128K токенов),
            // и один такой ответ стоит сотни рублей.
            //
            // Локальному серверу не нужен облачный запас: prompt + max_tokens должны влезть в его
            // контекст (8К), иначе llama-server отвечает «request exceeds context size» и модель молчит.
            val limit = if (config.type == AIProviderType.CUSTOM) {
                request.maxTokens.coerceIn(16, 1536)
            } else {
                request.maxTokens.coerceAtLeast(MIN_TOKENS)
            }
            if (isOpenAiReasoningModel()) {
                if (extras && supportsReasoningEffort()) put("reasoning_effort", "low")
                // Рассуждающие модели OpenAI принимают только max_completion_tokens, обычный max_tokens они отвергают.
                put("max_completion_tokens", limit)
            } else {
                put("max_tokens", limit)
            }
        }
        val response = http.post("${config.endpoint}/chat/completions") {
            contentType(ContentType.Application.Json)
            if (config.apiKey.isNotBlank()) header("Authorization", "Bearer ${config.apiKey}")
            if (config.type == AIProviderType.OPENROUTER) header("X-Title", "Nova Assistant")
            setBody(body.toString())
        }
        response.throwIfError()
        val json = NovaJson.parseToJsonElement(response.bodyAsText()).jsonObject
        val choice = (json["choices"] as? JsonArray)?.firstOrNull()?.jsonObject
            ?: throw AIException.InvalidResponse("нет choices")
        val finish = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
        // Токены из ответа: без них расход провайдера виден только в его личном кабинете.
        val usage = json["usage"]?.let { runCatching { it.jsonObject }.getOrNull() }
        val promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull
        val completionTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull
        if (promptTokens != null || completionTokens != null) {
            Logger.i(
                TAG,
                "AI ${config.type.id}/${config.model}: вход ${promptTokens ?: "?"} ток., " +
                    "выход ${completionTokens ?: "?"} ток., finish=$finish",
            )
        }
        val message = choice.obj("message")
        // Обычно content — строка; некоторые серверы отдают массив частей [{type:"text", text:"…"}].
        val content = when (val c = message?.get("content")) {
            is JsonPrimitive -> c.contentOrNull
            is JsonArray -> c.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("")
            else -> null
        }
        // Модель вызвала инструменты — переводим вызовы в обычный план действий.
        val calls = message?.get("tool_calls") as? JsonArray
        if (calls != null && calls.isNotEmpty()) {
            AiTools.planFromToolCalls(content, calls)?.let {
                return AIResponse(it, json["model"]?.jsonPrimitive?.contentOrNull, "tool_calls")
            }
        }
        if (content.isNullOrBlank()) {
            if (finish == "content_filter") throw AIException.Refused()
            throw AIException.InvalidResponse("пустой ответ (finish_reason=$finish)")
        }
        return AIResponse(content, json["model"]?.jsonPrimitive?.contentOrNull, finish)
    }

    override suspend fun listModels(): List<ModelInfo> = aiCall {
        val response = http.get("${config.endpoint}/models") {
            if (config.apiKey.isNotBlank()) header("Authorization", "Bearer ${config.apiKey}")
        }
        response.throwIfError()
        val data = NovaJson.parseToJsonElement(response.bodyAsText()).jsonObject["data"] as? JsonArray
            ?: throw AIException.InvalidResponse("нет списка моделей")
        data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            // Gemini отдаёт «models/gemini-2.5-flash», в запросах нужен id без префикса.
            val id = o["id"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") ?: return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && !it.startsWith("models/") }
                ?: (o["display_name"] as? JsonPrimitive)?.contentOrNull ?: id
            ModelInfo(id, name)
        }.filter { isChatModel(it.id) }.distinctBy { it.id }.sortedBy { it.id }
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> = aiCall {
        if (embeddingModel.isBlank()) throw AIException.InvalidResponse("провайдер не поддерживает эмбеддинги")
        if (texts.isEmpty()) return@aiCall emptyList()
        val body = buildJsonObject {
            put("model", embeddingModel)
            put("input", JsonArray(texts.map { JsonPrimitive(it.take(4000)) }))
        }
        val response = http.post("${config.endpoint}/embeddings") {
            contentType(ContentType.Application.Json)
            if (config.apiKey.isNotBlank()) header("Authorization", "Bearer ${config.apiKey}")
            setBody(body.toString())
        }
        response.throwIfError()
        val data = NovaJson.parseToJsonElement(response.bodyAsText()).jsonObject["data"]?.jsonArray
            ?: throw AIException.InvalidResponse("нет data")
        val sorted = data.map { it.jsonObject }.sortedBy { it["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0 }
        sorted.map { item ->
            val arr = item["embedding"]?.jsonArray ?: throw AIException.InvalidResponse("нет embedding")
            FloatArray(arr.size) { i -> arr[i].jsonPrimitive.floatOrNull ?: 0f }
        }.also { if (it.size != texts.size) throw AIException.InvalidResponse("число векторов не совпадает") }
    }
}
