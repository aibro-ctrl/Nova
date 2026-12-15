package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.ai.ChatMessage
import ai.nova.core.ai.LocalChat
import ai.nova.core.data.NovaJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.test.assertTrue

/**
 * Ручной стресс-разговор с настоящей локальной моделью: 50 тем по 10 реплик.
 *
 * В обычном прогоне пропускается: нужен запущенный llama-server и URL в NOVA_AUDIT_URL.
 * Запуск: NOVA_AUDIT_URL=http://127.0.0.1:18080 ./gradlew :core:test --tests '*ConversationAuditTest'
 */
class ConversationAuditTest {
    private data class Topic(val name: String, val first: String)

    private val topics = listOf(
        Topic("Космос", "Расскажи о космосе и планетах"),
        Topic("Океан", "Что интересного в океанах и морских глубинах?"),
        Topic("Древний Рим", "Расскажи о Древнем Риме"),
        Topic("Кулинария", "Как приготовить вкусный ужин из простых продуктов?"),
        Topic("Путешествия", "Куда поехать путешествовать по России?"),
        Topic("Сон", "Как наладить здоровый сон?"),
        Topic("Спорт", "Как правильно начать тренироваться?"),
        Topic("Программирование", "С чего начать учиться программированию?"),
        Topic("Искусственный интеллект", "Как работает искусственный интеллект?"),
        Topic("Литература", "Что почитать из классической литературы?"),
        Topic("Кино", "Какие фильмы стоит посмотреть?"),
        Topic("Музыка", "Расскажи о музыке и жанрах"),
        Topic("Живопись", "Расскажи о великих художниках"),
        Topic("Архитектура", "Что интересного в архитектуре?"),
        Topic("Психология", "Как справляться с тревогой и эмоциями?"),
        Topic("Отношения", "Как строить хорошие отношения с людьми?"),
        Topic("Дети", "Как воспитывать детей без криков?"),
        Topic("Животные", "Как заботиться о домашних животных?"),
        Topic("Растения", "Как ухаживать за комнатными растениями?"),
        Topic("Климат", "Почему меняется климат и погода?"),
        Topic("Экология", "Как сортировать мусор и заботиться об экологии?"),
        Topic("Финансы", "Как вести личный бюджет?"),
        Topic("Инвестиции", "Что важно знать об инвестициях?"),
        Topic("Налоги", "Как разобраться в налогах?"),
        Topic("Права потребителя", "Какие права есть у потребителя?"),
        Topic("Медицина", "Что делать при первой помощи?"),
        Topic("Питание", "Какие витамины важны для здоровья?"),
        Topic("Похудение", "Как похудеть без вреда для здоровья?"),
        Topic("Автомобили", "Как ухаживать за автомобилем?"),
        Topic("Велосипед", "Как выбрать велосипед?"),
        Topic("Ремонт", "С чего начать ремонт квартиры?"),
        Topic("Интерьер", "Как сделать уютный интерьер?"),
        Topic("Фотография", "Как научиться хорошо фотографировать?"),
        Topic("Видео", "Как снимать красивые видео?"),
        Topic("Маркетинг", "Как продвигать проект в соцсетях?"),
        Topic("Бизнес", "Как запустить небольшой бизнес?"),
        Topic("Время", "Как успевать больше и управлять временем?"),
        Topic("Привычки", "Как закрепить полезную привычку?"),
        Topic("Языки", "Как эффективно учить иностранный язык?"),
        Topic("Математика", "Почему математика полезна в жизни?"),
        Topic("Физика", "Как устроен физический мир?"),
        Topic("Химия", "Что интересного в химии?"),
        Topic("Биология", "Как работает человеческий организм?"),
        Topic("Астрономия", "Как наблюдать за звёздами?"),
        Topic("Философия", "Что такое счастье с точки зрения философии?"),
        Topic("Религии", "Расскажи о религиях мира"),
        Topic("Мифология", "Какие сюжеты есть в мифологии?"),
        Topic("Шахматы", "Как научиться играть в шахматы?"),
        Topic("Настольные игры", "В какие настольные игры поиграть компанией?"),
        Topic("Будущее", "Каким будет будущее технологий?"),
    )

    private val followUps = listOf(
        "А что в этом самое главное?",
        "Приведи простой пример.",
        "А почему так происходит?",
        "А что ты сама об этом думаешь?",
        "Есть ли другая точка зрения?",
        "Что почитать или посмотреть об этом?",
        "А что будет дальше?",
        "Объясни короче, в двух предложениях.",
        "Что стоит запомнить из этого разговора?",
    )

    private class HttpLocalChat(private val baseUrl: String) : LocalChat {
        override val available: Boolean = true
        private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

        override suspend fun reply(
            system: String,
            history: List<ChatMessage>,
            maxTokens: Int,
            onChunk: ((String) -> Unit)?,
        ): String? = withContext(Dispatchers.IO) {
            // Те же ограничения, что у OfflineLlm на телефоне.
            val messages = buildJsonArray {
                addJsonObject { put("role", "system"); put("content", cleanSystem(system)) }
                val dialog = LocalChat.normalizeHistory(history)
                val last = dialog.lastOrNull()
                val room = if (system.length > 2000) 300 else 1000
                var budget = room - (last?.content?.length ?: 0).coerceAtMost(650)
                val earlier = dialog.dropLast(1).takeLast(4).reversed()
                    .takeWhile { m -> budget -= m.content.length; budget > 0 }.reversed()
                for (m in LocalChat.normalizeHistory(earlier + listOfNotNull(last))) {
                    addJsonObject {
                        put("role", if (m.role == ChatMessage.Role.ASSISTANT) "assistant" else "user")
                        put("content", clean(m.content, if (m === last) 650 else 2000))
                    }
                }
            }
            val body = buildJsonObject {
                put("messages", messages)
                put("max_tokens", maxTokens.coerceIn(16, 600))
                put("temperature", 0.6)
                put("stream", false)
            }.toString()
            val request = HttpRequest.newBuilder(URI("${baseUrl.trimEnd('/')}/chat/completions"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(90))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            check(response.statusCode() in 200..299) { "HTTP ${response.statusCode()}: ${response.body().take(300)}" }
            val root = NovaJson.parseToJsonElement(response.body()).jsonObject
            val text = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
            text?.let { onChunk?.invoke(it) }
            text
        }

        private fun clean(s: String, max: Int): String =
            buildString { s.forEach { ch -> if (!Character.isSurrogate(ch)) append(ch) } }
                .replace("<|", "< |").replace("|>", "| >").take(max)

        private fun cleanSystem(s: String): String {
            if (s.length <= 3200) return clean(s, 3200)
            val head = s.take(3200 * 2 / 3)
            val tail = s.takeLast(3200 / 3)
            return clean(head + "\n" + tail, 3200)
        }
    }

    @Test
    fun fiftyTopicsTenTurns() = runBlocking {
        val url = System.getenv("NOVA_AUDIT_URL")
        assumeTrue("нужен запущенный llama-server и NOVA_AUDIT_URL", !url.isNullOrBlank())
        val env = TestEnv(localChat = HttpLocalChat(url!!)).apply {
            settings = AssistantSettings(
                useAI = false,
                assistantName = "Нова",
                userName = "Александр",
                dialogMode = true,
                persona = Persona.CARING,
            )
        }
        val issues = ArrayList<String>()
        val slow = ArrayList<String>()
        val report = StringBuilder()
        var previous = ""
        var turns = 0
        var totalMs = 0L
        var maxMs = 0L
        var modelTurns = 0
        for (topic in topics) {
            val lines = listOf(topic.first) + followUps
            for ((i, line) in lines.withIndex()) {
                env.time.advanceMillis(1000)
                val started = System.nanoTime()
                val reply = try {
                    env.engine.handle(line)
                } catch (e: Exception) {
                    issues += "${topic.name} #${i + 1} «$line»: исключение ${e::class.simpleName}: ${e.message}"
                    continue
                }
                val ms = (System.nanoTime() - started) / 1_000_000
                turns++
                totalMs += ms
                if (ms > maxMs) maxMs = ms
                val text = reply.text.trim()
                if (reply.provider != null) modelTurns++
                val answer = text.replace(Regex("""\s+"""), " ").trim()
                report.appendLine("[${topic.name} ${i + 1}] U: $line")
                report.appendLine("  A (${ms}мс, ${reply.provider ?: "правила"}): $answer")
                if (answer.isBlank()) issues += "${topic.name} #${i + 1}: пустой ответ"
                if (Regex("""(?i)(модель не ответила|сломалась на этой фразе|что-то пошло не так|не поняла|не понимаю вопрос|офлайн-модель не|не удалось выполнить)""").containsMatchIn(answer)) {
                    issues += "${topic.name} #${i + 1}: отказ/сбой — $answer"
                }
                if (answer.contains("ПОИСК:", ignoreCase = true)) issues += "${topic.name} #${i + 1}: служебный ПОИСК в ответе — $answer"
                if (answer.length > 30 && cyrillicRatio(answer) < 0.15) issues += "${topic.name} #${i + 1}: ответ не по-русски — $answer"
                if (answer.isNotBlank() && answer == previous) issues += "${topic.name} #${i + 1}: повтор предыдущего ответа — $answer"
                if (ms > 15_000) slow += "${topic.name} #${i + 1}: ${ms}мс — $line"
                previous = answer
            }
        }
        val out = java.io.File("build/reports/conversation-audit.txt").apply { parentFile?.mkdirs() }
        out.writeText(report.toString())
        println("AUDIT turns=$turns modelTurns=$modelTurns avgMs=${totalMs / turns.coerceAtLeast(1)} maxMs=$maxMs")
        println("AUDIT issues=${issues.size} slow=${slow.size}")
        issues.take(60).forEach { println("AUDIT ISSUE $it") }
        slow.take(20).forEach { println("AUDIT SLOW $it") }
        assertTrue(issues.isEmpty() && slow.size <= 10, "ошибок: ${issues.size}, медленных: ${slow.size}; отчёт: ${out.absolutePath}")
    }

    private fun cyrillicRatio(s: String): Double {
        val letters = s.count { it.isLetter() }.coerceAtLeast(1)
        val cyr = s.count { it in 'А'..'я' || it == 'Ё' || it == 'ё' }
        return cyr.toDouble() / letters
    }
}
