package ai.nova.core.ai

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProvidersTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val req = AIRequest("system prompt", listOf(ChatMessage(ChatMessage.Role.USER, "привет")))

    @Test fun openAiRequestFormat() = runTest {
        var captured: HttpRequestData? = null
        val http = HttpClient(MockEngine { r ->
            captured = r
            respond("""{"model":"gpt-5-mini","choices":[{"message":{"content":"{\"reply\":\"ok\"}"},"finish_reason":"stop"}]}""", HttpStatusCode.OK, json)
        })
        val provider = OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, null, "sk-test-123456789"))
        val res = provider.complete(req)
        assertEquals("{\"reply\":\"ok\"}", res.text)
        val r = captured!!
        assertEquals("https://api.openai.com/v1/chat/completions", r.url.toString())
        assertEquals("Bearer sk-test-123456789", r.headers["Authorization"])
        val body = (r.body as TextContent).text
        assertTrue(body.contains("\"response_format\":{\"type\":\"json_object\"}"))
        assertTrue(body.contains("\"role\":\"system\""))
    }

    @Test fun sendsTokenLimitWithTheNameTheModelFamilyExpects() = runTest {
        val bodies = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            bodies += (r.body as TextContent).text
            respond("""{"choices":[{"message":{"content":"ok"}}]}""", HttpStatusCode.OK, json)
        })
        // Обычная модель — max_tokens; рассуждающая (gpt-5, o-серия) — max_completion_tokens.
        OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, "gpt-4.1", "sk-test-123456789"))
            .complete(AIRequest("s", listOf(ChatMessage(ChatMessage.Role.USER, "привет")), maxTokens = 300))
        OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, "gpt-5-mini", "sk-test-123456789"))
            .complete(AIRequest("s", listOf(ChatMessage(ChatMessage.Role.USER, "привет")), maxTokens = 300))

        assertTrue(bodies[0].contains("\"max_tokens\":1024"), bodies[0])
        assertFalse(bodies[0].contains("max_completion_tokens"), bodies[0])
        assertTrue(bodies[1].contains("\"max_completion_tokens\":1024"), bodies[1])
        assertFalse(bodies[1].contains("\"max_tokens\""), bodies[1])
    }

    @Test fun localServerKeepsRequestedTokenLimit() = runTest {
        // Локальному серверу облачные 1024 не нужны: prompt + max_tokens должны влезть в контекст.
        val bodies = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            bodies += (r.body as TextContent).text
            respond("""{"choices":[{"message":{"content":"ok"}}]}""", HttpStatusCode.OK, json)
        })
        OpenAiCompatibleProvider(http, AIConfig(AIProviderType.CUSTOM, "http://127.0.0.1:8080/v1", "llama", ""))
            .complete(AIRequest("s", listOf(ChatMessage(ChatMessage.Role.USER, "привет")), maxTokens = 200))
        assertTrue(bodies.single().contains("\"max_tokens\":200"), bodies.single())
        assertFalse(bodies.single().contains("\"max_tokens\":1024"), bodies.single())
    }

    @Test fun consecutiveRolesAreMergedForStrictServers() = runTest {
        // llama-server требует строгого чередования user/assistant: иначе 400 и «модель не ответила».
        var body = ""
        val http = HttpClient(MockEngine { r ->
            body = (r.body as TextContent).text
            respond("""{"choices":[{"message":{"content":"ok"}}]}""", HttpStatusCode.OK, json)
        })
        val messages = listOf(
            ChatMessage(ChatMessage.Role.USER, "раз"),
            ChatMessage(ChatMessage.Role.USER, "два"),
            ChatMessage(ChatMessage.Role.ASSISTANT, "три"),
            ChatMessage(ChatMessage.Role.ASSISTANT, "четыре"),
            ChatMessage(ChatMessage.Role.USER, "пять"),
        )
        OpenAiCompatibleProvider(http, AIConfig(AIProviderType.CUSTOM, "http://127.0.0.1:8080/v1", "llama", ""))
            .complete(AIRequest("s", messages))
        assertEquals(2, Regex("\"role\":\"user\"").findAll(body).count(), body)
        assertEquals(1, Regex("\"role\":\"assistant\"").findAll(body).count(), body)
        assertTrue(body.contains("раз\\n\\nдва") && body.contains("три\\n\\nчетыре"), body)
    }

    /** Каталог провайдеров: у каждого есть модель по умолчанию, она же в подсказках, без повторов и мусора. */
    @Test fun providerCatalogueIsConsistent() {
        AIProviderType.entries
            .filter { it != AIProviderType.CUSTOM && it != AIProviderType.NOVA_CLOUD }
            .forEach { type ->
                assertTrue(type.defaultModel.isNotBlank(), "${type.title}: не задана модель по умолчанию")
                assertTrue(type.defaultModel in type.suggestedModels, "${type.title}: модели по умолчанию нет в подсказках")
                assertEquals(type.suggestedModels.size, type.suggestedModels.distinct().size, "${type.title}: подсказки повторяются")
                type.suggestedModels.forEach { id ->
                    assertTrue(isChatModel(id), "${type.title}: «$id» — не модель для диалога")
                    assertTrue(id.length >= 3 && !id.contains(' '), "${type.title}: «$id» выглядит подозрительно")
                }
            }
    }

    /** Новые поколения (gpt-6, gpt-5.6) — тоже рассуждающие: им нужен max_completion_tokens, а gpt-oss — нет. */
    @Test fun reasoningParametersFollowTheModelFamily() = runTest {
        val bodies = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            bodies += (r.body as TextContent).text
            respond("""{"choices":[{"message":{"content":"ok"}}]}""", HttpStatusCode.OK, json)
        })
        listOf("gpt-6-luna", "gpt-6.2-sol", "gpt-6.3-astra", "gpt-5.6-sol", "o4-mini", "gpt-oss-120b", "gemini-4-hydrogen").forEach { model ->
            OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, model, "sk-test-123456789"))
                .complete(AIRequest("s", listOf(ChatMessage(ChatMessage.Role.USER, "привет"))))
        }
        val reasoning = bodies.map { it.contains("\"reasoning_effort\"") }
        assertEquals(listOf(true, true, true, true, true, false, false), reasoning, bodies.toString())
        assertTrue(bodies[0].contains("\"max_completion_tokens\""), bodies[0])
        assertTrue(bodies[5].contains("\"max_tokens\""), bodies[5])
    }

    /** GPT Astra 6.3 доступна и в OpenAI, и в OpenRouter под своим префиксом. */
    @Test fun gptAstra63IsSuggestedForOpenAiAndOpenRouter() {
        assertTrue("gpt-6.3-astra" in AIProviderType.OPENAI.suggestedModels)
        assertTrue("openai/gpt-6.3-astra" in AIProviderType.OPENROUTER.suggestedModels)
    }

    @Test fun geminiUsesOpenAiCompatibleEndpoint() = runTest {
        var url = ""
        val http = HttpClient(MockEngine { r -> url = r.url.toString(); respond("""{"choices":[{"message":{"content":"x"}}]}""", HttpStatusCode.OK, json) })
        OpenAiCompatibleProvider(http, AIConfig(AIProviderType.GEMINI, null, null, "AIza-key")).complete(req)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", url)
    }

    @Test fun retriesPlainRequestWhenServerRejectsParameters() = runTest {
        val bodies = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            bodies += (r.body as TextContent).text
            if (bodies.size == 1) respond("""{"error":{"message":"Unsupported parameter: reasoning_effort"}}""", HttpStatusCode.BadRequest, json)
            else respond("""{"choices":[{"message":{"content":[{"type":"text","text":"{\"reply\":\"ok\"}"}]}}]}""", HttpStatusCode.OK, json)
        })
        val res = OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, "gpt-5-mini", "sk-x")).complete(req)
        assertEquals("{\"reply\":\"ok\"}", res.text)
        assertTrue(bodies[0].contains("reasoning_effort") && bodies[0].contains("response_format"))
        assertFalse(bodies[1].contains("reasoning_effort") || bodies[1].contains("response_format"))
        // Упрощённый повтор обязан сохранять лимит токенов, иначе модель может сгенерировать
        // весь максимум (128K) и один запрос будет стоить сотни рублей.
        assertTrue(bodies[1].contains("\"max_completion_tokens\":4096"), bodies[1])
    }

    @Test fun geminiBadKeyWith400IsUnauthorized() = runTest {
        val http = HttpClient(MockEngine { respond("""[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}]""", HttpStatusCode.BadRequest, json) })
        assertFailsWith<AIException.Unauthorized> { OpenAiCompatibleProvider(http, AIConfig(AIProviderType.GEMINI, null, null, "bad")).complete(req) }
    }

    @Test fun anthropicRequestFormat() = runTest {
        var captured: HttpRequestData? = null
        val http = HttpClient(MockEngine { r ->
            captured = r
            respond("""{"model":"claude-opus-5","stop_reason":"end_turn","content":[{"type":"thinking","thinking":""},{"type":"text","text":"{\"reply\":\"ok\"}"}]}""", HttpStatusCode.OK, json)
        })
        val provider = AnthropicProvider(http, AIConfig(AIProviderType.ANTHROPIC, null, "claude-opus-5", "sk-ant-key-123456"))
        assertEquals("{\"reply\":\"ok\"}", provider.complete(req).text)
        val r = captured!!
        assertEquals("https://api.anthropic.com/v1/messages", r.url.toString())
        assertEquals("sk-ant-key-123456", r.headers["x-api-key"])
        assertEquals("2023-06-01", r.headers["anthropic-version"])
        assertEquals(AnthropicProvider.FALLBACK_BETA, r.headers["anthropic-beta"])
        val body = (r.body as TextContent).text
        assertTrue(body.contains("\"system\":\"system prompt\""))
        assertTrue(body.contains("\"effort\":\"low\""))
        assertTrue(body.contains("\"fallbacks\":\"default\""))
    }

    @Test fun anthropicEffortSupportByModel() {
        assertTrue(AnthropicProvider.supportsEffort("claude-opus-5"))
        assertTrue(AnthropicProvider.supportsEffort("claude-sonnet-5"))
        assertTrue(AnthropicProvider.supportsEffort("claude-sonnet-4-6"))
        assertFalse(AnthropicProvider.supportsEffort("claude-haiku-4-5"))
        assertFalse(AnthropicProvider.supportsEffort("claude-sonnet-4-5"))
    }

    /** Серверный fallback — для Opus и Fable 5+, включая 5.5 и 5.2, но не для Sonnet и старых версий. */
    @Test fun anthropicServerFallbackFollowsGenerations() {
        assertTrue(AnthropicProvider.supportsServerFallback("claude-opus-5"))
        assertTrue(AnthropicProvider.supportsServerFallback("claude-opus-5-5"))
        assertTrue(AnthropicProvider.supportsServerFallback("claude-fable-5-2"))
        assertFalse(AnthropicProvider.supportsServerFallback("claude-opus-4-8"))
        assertFalse(AnthropicProvider.supportsServerFallback("claude-sonnet-5-5"))
    }

    @Test fun anthropicRefusal() = runTest {
        val http = HttpClient(MockEngine { respond("""{"stop_reason":"refusal","content":[]}""", HttpStatusCode.OK, json) })
        assertFailsWith<AIException.Refused> { AnthropicProvider(http, AIConfig(AIProviderType.ANTHROPIC, null, "claude-sonnet-5", "k")).complete(req) }
    }

    @Test fun errorsMapped() = runTest {
        suspend fun status(code: HttpStatusCode): AIException = try {
            val http = HttpClient(MockEngine { respond("""{"error":{"message":"bad key sk-abcdefghijklmnop"}}""", code, json) })
            OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, null, "k")).complete(req)
            error("должно было упасть")
        } catch (e: AIException) { e }
        val unauthorized = status(HttpStatusCode.Unauthorized)
        assertTrue(unauthorized is AIException.Unauthorized)
        assertFalse(unauthorized.message!!.contains("abcdefghijklmnop"), "ключ не должен попадать в сообщение об ошибке")
        assertTrue(status(HttpStatusCode.TooManyRequests) is AIException.RateLimited)
        assertTrue(status(HttpStatusCode.InternalServerError) is AIException.Server)
        val http = HttpClient(MockEngine { throw IOException("offline") })
        assertFailsWith<AIException.Network> { OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, null, "k")).complete(req) }
    }

    @Test fun retriesWithoutJsonFormatOn400() = runTest {
        val bodies = mutableListOf<String>()
        val http = HttpClient(MockEngine { r ->
            bodies += (r.body as TextContent).text
            if (bodies.size == 1) respond("""{"error":"response_format not supported"}""", HttpStatusCode.BadRequest, json)
            else respond("""{"choices":[{"message":{"content":"ok"}}]}""", HttpStatusCode.OK, json)
        })
        OpenAiCompatibleProvider(http, AIConfig(AIProviderType.CUSTOM, "http://localhost:11434/v1", "llama3", "")).complete(req)
        assertEquals(2, bodies.size)
        assertFalse(bodies[1].contains("response_format"))
        assertTrue(bodies[1].contains("\"max_tokens\":1536"), bodies[1])
    }

    /** Router AI подключается как CUSTOM, но gpt-6 у него та же рассуждающая модель OpenAI. */
    @Test fun customRouterAiReasoningModelStillGetsCompletionTokens() = runTest {
        val bodies = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            bodies += (r.body as TextContent).text
            respond("""{"choices":[{"message":{"content":"ok"}}]}""", HttpStatusCode.OK, json)
        })
        OpenAiCompatibleProvider(
            http,
            AIConfig(AIProviderType.CUSTOM, "https://routerai.ru/api/v1", "openai/gpt-6.2-sol", "sk-router"),
        ).complete(AIRequest("s", listOf(ChatMessage(ChatMessage.Role.USER, "привет")), maxTokens = 300))
        assertTrue(bodies.single().contains("\"max_completion_tokens\":300"), bodies.single())
        assertFalse(bodies.single().contains("\"max_tokens\""), bodies.single())
        // Низкое усилие рассуждения — через посредника тоже: он отвечает быстрее и дешевле.
        assertTrue(bodies.single().contains("reasoning_effort"), bodies.single())
    }

    @Test fun embeddingsParsed() = runTest {
        val http = HttpClient(MockEngine {
            respond("""{"data":[{"index":1,"embedding":[0.0,1.0]},{"index":0,"embedding":[1.0,0.0]}]}""", HttpStatusCode.OK, json)
        })
        val v = OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, null, "k")).embed(listOf("a", "b"))
        assertEquals(1.0f, v[0][0])
        assertEquals(1.0f, v[1][1])
    }

    @Test fun configToStringHidesKey() {
        assertFalse(AIConfig(AIProviderType.OPENAI, null, null, "sk-very-secret").toString().contains("very-secret"))
    }
}

class ChainAIProviderTest {
    private val req = AIRequest("s", listOf(ChatMessage(ChatMessage.Role.USER, "привет")))

    private class Fake(override val type: AIProviderType, private val fail: AIException?) : AIProvider {
        override val model = "m-${type.id}"
        var calls = 0
        override suspend fun complete(request: AIRequest): AIResponse {
            calls++
            fail?.let { throw it }
            return AIResponse("ответ ${type.id}", model, "stop")
        }
    }

    @Test fun fallsBackToNextProviderAndRemembersWhoAnswered() = runTest {
        val openai = Fake(AIProviderType.OPENAI, AIException.RateLimited())
        val claude = Fake(AIProviderType.ANTHROPIC, AIException.Network(null))
        val gemini = Fake(AIProviderType.GEMINI, null)
        val chain = ChainAIProvider(listOf(openai, claude, gemini))
        assertEquals("ответ gemini", chain.complete(req).text)
        assertEquals(AIProviderType.GEMINI, chain.lastUsed?.type)
        // Лимит и сбой сети — кратковременные: одна повторная попытка, затем следующий провайдер.
        assertEquals(listOf(2, 2, 1), listOf(openai.calls, claude.calls, gemini.calls))
    }

    @Test fun timeoutIsNotRetriedAndStopsChain() = runTest {
        val openai = Fake(AIProviderType.OPENAI, AIException.Timeout(null))
        val gemini = Fake(AIProviderType.GEMINI, null)
        val chain = ChainAIProvider(listOf(openai, gemini))
        assertFailsWith<AIException.Timeout> { chain.complete(req) }
        // Таймаут мог быть уже оплачен: ни повтора, ни перехода к следующему провайдеру.
        assertEquals(1, openai.calls)
        assertEquals(0, gemini.calls)
    }

    @Test fun badKeyIsNotRetried() = runTest {
        val openai = Fake(AIProviderType.OPENAI, AIException.Unauthorized("401"))
        val gemini = Fake(AIProviderType.GEMINI, null)
        val chain = ChainAIProvider(listOf(openai, gemini))
        assertEquals("ответ gemini", chain.complete(req).text)
        assertEquals(1, openai.calls)
    }

    @Test fun apiKeyIsCleaned() {
        assertEquals("sk-abc123", AIConfig(AIProviderType.OPENAI, null, null, "  sk-abc\n123 \n").apiKey)
        assertEquals("sk-abc123", AIConfig(AIProviderType.OPENAI, null, null, "Bearer sk-abc123").apiKey)
        assertEquals("AIzaXYZ", AIConfig(AIProviderType.GEMINI, null, null, "\"AIzaXYZ\"").apiKey)
    }

    @Test fun allFailedReportsFirstError() = runTest {
        val chain = ChainAIProvider(listOf(Fake(AIProviderType.OPENAI, AIException.Unauthorized("401")), Fake(AIProviderType.GEMINI, AIException.RateLimited())))
        assertFailsWith<AIException.Unauthorized> { chain.complete(req) }
    }

    @Test fun factorySkipsProvidersWithoutKeys() {
        val http = HttpClient(MockEngine { error("no") })
        val single = AIProviderFactory.createChain(http, listOf(
            AIConfig(AIProviderType.OPENAI, null, null, ""),
            AIConfig(AIProviderType.DEEPSEEK, null, null, "sk-deepseek"),
        ))
        assertEquals(AIProviderType.DEEPSEEK, single.type)
        val chain = AIProviderFactory.createChain(http, listOf(
            AIConfig(AIProviderType.ANTHROPIC, null, null, "k1"),
            AIConfig(AIProviderType.MISTRAL, null, null, "k2"),
        ))
        assertTrue(chain is ChainAIProvider && chain.providers.size == 2)
        assertFailsWith<AIException.NotConfigured> { AIProviderFactory.createChain(http, listOf(AIConfig(AIProviderType.OPENAI, null, null, ""))) }
    }
}

class ModelListTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test fun openAiModelsFilteredAndSorted() = runTest {
        var path = ""
        var auth: String? = null
        val http = HttpClient(MockEngine { r ->
            path = r.url.encodedPath; auth = r.headers["Authorization"]
            respond("""{"data":[{"id":"gpt-5-mini"},{"id":"text-embedding-3-small"},{"id":"gpt-4o"},{"id":"whisper-1"},{"id":"tts-1"}]}""", HttpStatusCode.OK, json)
        })
        val models = AIProviderFactory.listModels(http, AIConfig(AIProviderType.OPENAI, null, null, "sk-key"))
        assertEquals("/v1/models", path)
        assertEquals("Bearer sk-key", auth)
        assertEquals(listOf("gpt-4o", "gpt-5-mini"), models.map { it.id })
    }

    @Test fun geminiPrefixRemoved() = runTest {
        val http = HttpClient(MockEngine {
            respond("""{"data":[{"id":"models/gemini-2.5-flash"},{"id":"models/gemini-embedding-001"}]}""", HttpStatusCode.OK, json)
        })
        assertEquals(listOf("gemini-2.5-flash"), AIProviderFactory.listModels(http, AIConfig(AIProviderType.GEMINI, null, null, "k")).map { it.id })
    }

    @Test fun anthropicModelsPaginated() = runTest {
        var calls = 0
        val http = HttpClient(MockEngine { r ->
            calls++
            assertEquals("/v1/models", r.url.encodedPath)
            assertEquals("k", r.headers["x-api-key"])
            if (r.url.parameters["after_id"] == null) {
                respond("""{"data":[{"id":"claude-opus-5","display_name":"Claude Opus 5"}],"has_more":true,"last_id":"claude-opus-5"}""", HttpStatusCode.OK, json)
            } else {
                respond("""{"data":[{"id":"claude-haiku-4-5","display_name":"Claude Haiku 4.5"}],"has_more":false,"last_id":"claude-haiku-4-5"}""", HttpStatusCode.OK, json)
            }
        })
        val models = AIProviderFactory.listModels(http, AIConfig(AIProviderType.ANTHROPIC, null, null, "k"))
        assertEquals(2, calls)
        assertEquals(listOf("Claude Opus 5", "Claude Haiku 4.5"), models.map { it.name })
    }

    @Test fun keyRequired() = runTest {
        assertFailsWith<AIException.NotConfigured> {
            AIProviderFactory.listModels(HttpClient(MockEngine { error("no") }), AIConfig(AIProviderType.OPENAI, null, null, ""))
        }
    }
}

class EndpointSecurityTest {
    @Test fun httpOnlyForLocalNetwork() {
        fun secure(url: String) = AIConfig(AIProviderType.CUSTOM, url, "m", "").isSecureEndpoint
        assertTrue(secure("https://api.example.com/v1"))
        assertTrue(secure("http://192.168.1.10:11434/v1"))
        assertTrue(secure("http://localhost:1234/v1"))
        assertTrue(secure("http://172.20.0.5/v1"))
        assertFalse(secure("http://api.example.com/v1"))
        assertFalse(secure("http://172.40.0.5/v1"))
        // Обход проверки по началу строки.
        assertFalse(secure("http://10.evil.com/v1"))
        assertFalse(secure("http://192.168.evil.com/v1"))
        assertFalse(secure("http://10.0.0.1@evil.com/v1"))
        assertFalse(secure("http://127.0.0.1.nip.io/v1"))
        assertTrue(secure("http://10.0.2.2:11434/v1"))
        assertTrue(secure("http://my-pc.local:1234/v1"))
        assertFailsWith<AIException.InsecureEndpoint> {
            AIProviderFactory.create(io.ktor.client.HttpClient(MockEngine { error("no") }), AIConfig(AIProviderType.CUSTOM, "http://evil.com/v1", "m", "k"))
        }
    }
}

/** Картинка с фото: её понимают только те модели, которые видят изображения. */
class VisionTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val photo = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01, 0x02)

    private fun request() = AIRequest(
        "система",
        listOf(ChatMessage(ChatMessage.Role.USER, "выпиши текст")),
        jsonMode = false,
        imageJpeg = photo,
    )

    @Test fun openAiSendsImageAsContentPart() = runTest {
        var captured: HttpRequestData? = null
        val http = HttpClient(MockEngine { r ->
            captured = r
            respond("""{"choices":[{"message":{"content":"Текст"},"finish_reason":"stop"}]}""", HttpStatusCode.OK, json)
        })
        val provider = OpenAiCompatibleProvider(http, AIConfig(AIProviderType.OPENAI, null, "gpt-4.1-mini", "sk-test-123456789"))
        assertTrue(provider.supportsVision)
        provider.complete(request())
        val body = (captured!!.body as TextContent).text
        assertTrue(body.contains("\"type\":\"image_url\""), body)
        assertTrue(body.contains("data:image/jpeg;base64,/9j/AQI="), body)
        assertTrue(body.contains("\"type\":\"text\""), body)
    }

    @Test fun anthropicSendsBase64Block() = runTest {
        var captured: HttpRequestData? = null
        val http = HttpClient(MockEngine { r ->
            captured = r
            respond("""{"content":[{"type":"text","text":"Текст"}],"model":"claude","stop_reason":"end_turn"}""", HttpStatusCode.OK, json)
        })
        val provider = AnthropicProvider(http, AIConfig(AIProviderType.ANTHROPIC, null, "claude-sonnet-5-5", "sk-ant-123456789"))
        provider.complete(request())
        val body = (captured!!.body as TextContent).text
        assertTrue(body.contains("\"type\":\"image\""), body)
        assertTrue(body.contains("\"media_type\":\"image/jpeg\""), body)
        assertTrue(body.contains("\"data\":\"/9j/AQI=\""), body)
    }

    /** Локальная модель картинок не видит — вместо выдумки человек получает понятный отказ. */
    @Test fun chainRefusesWhenNoProviderSeesImages() = runTest {
        val local = object : AIProvider {
            override val type = AIProviderType.CUSTOM
            override val model = "local"
            override suspend fun complete(request: AIRequest) = AIResponse("не должно случиться", model, "stop")
        }
        val chain = ChainAIProvider(listOf(local))
        assertFalse(chain.supportsVision)
        assertFailsWith<AIException.NoVision> { chain.complete(request()) }
    }

    /** Провайдер без зрения пропускается, запрос уходит тому, кто картинки понимает. */
    @Test fun chainSkipsBlindProviders() = runTest {
        val calls = ArrayList<String>()
        fun provider(id: String, vision: Boolean) = object : AIProvider {
            override val type = AIProviderType.CUSTOM
            override val model = id
            override val supportsVision = vision
            override suspend fun complete(request: AIRequest): AIResponse {
                calls += id
                return AIResponse("текст с фото", id, "stop")
            }
        }
        val chain = ChainAIProvider(listOf(provider("blind", false), provider("sighted", true)))
        assertEquals("текст с фото", chain.complete(request()).text)
        assertEquals(listOf("sighted"), calls)
    }
}
