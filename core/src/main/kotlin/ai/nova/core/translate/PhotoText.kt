package ai.nova.core.translate

import ai.nova.core.data.NovaJson
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Язык текста с фото: нужно ли переводить его на русский. */
object PhotoText {
    /**
     * Текст на другом языке — когда латиницы или других букв не меньше, чем кириллицы.
     * Чисто русский текст не переводим: иначе на русском документе показывался бы тот же текст дважды.
     */
    fun needsRussianTranslation(text: String): Boolean {
        var cyrillic = 0
        var foreign = 0
        for (ch in text) {
            if (!ch.isLetter()) continue
            when (ch) {
                in 'А'..'Я', in 'а'..'я', 'Ё', 'ё' -> cyrillic++
                else -> foreign++
            }
        }
        return foreign > 0 && foreign >= cyrillic
    }

    /**
     * Главная светлая область снимка по вертикальным колонкам.
     * На фото экрана тёмная боковая панель (меню, список чатов) даёт обрывки строк — она
     * отрезается, и в OCR попадает только основной текст. Возвращает null, если обрезать нечего.
     */
    fun mainContentColumns(luma: IntArray, threshold: Int = 155, minShare: Double = 0.35): IntRange? {
        if (luma.size < 20) return null
        var bestStart = 0
        var bestEnd = -1
        var start = -1
        for (i in luma.indices) {
            if (luma[i] >= threshold) {
                if (start < 0) start = i
                if (i - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = i
                }
            } else {
                start = -1
            }
        }
        val len = bestEnd - bestStart + 1
        if (len < luma.size * minShare) return null
        if (bestStart == 0 && bestEnd == luma.lastIndex) return null
        return bestStart..bestEnd
    }

    /** Чистит распознанный текст: убирает пустой мусор, лишние пробелы и дубли пустых строк. */
    fun cleanOcr(text: String): String = text
        .lines()
        .map { line ->
            line.replace(Regex("""[ \t\u00a0]+"""), " ").trim()
                .trimStart { ch -> !ch.isLetterOrDigit() && ch !in "«\"'([" }
                .trim()
        }
        .filter { line -> line.any { it.isLetterOrDigit() } }
        .joinToString("\n")
        .trim()

    /** Строка OCR с положением на снимке и уверенностью распознавания. */
    data class OcrLine(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val confidence: Int,
    )

    /**
     * Отбирает осмысленные строки и собирает их в абзацы для перевода.
     *
     *  - выбрасывает мусор: обрывки без букв, версии/водяные знаки, строки из символов и одиночных букв;
     *  - отрезает начальный обрывок статьи, если снимок начался с середины предложения (строка со строчной);
     *  - склеивает переносы строк внутри абзаца и сохраняет границы абзацев по вертикальным промежуткам
     *    и размеру шрифта — иначе переводчик переводит каждую строку отдельно и получается каша.
     */
    fun composeOcr(lines: List<OcrLine>, imageWidth: Int, imageHeight: Int): String {
        val kept = lines.mapNotNull { raw ->
            val text = raw.text.replace(Regex("""[ \t\u00a0]+"""), " ").trim()
            if (text.isEmpty() || raw.confidence < 30) return@mapNotNull null
            if (isJunkLine(text, raw, imageWidth, imageHeight)) return@mapNotNull null
            raw.copy(text = text)
        }
        if (kept.isEmpty()) return ""
        // Снимок мог начаться с середины абзаца: «to the war-torn country…», «раздираемую войной…».
        // Такие ведущие строки со строчной буквы — обрывок, пока не начался нормальный заголовок/абзац.
        val firstGood = kept.indexOfFirst { line ->
            val c = line.text.trimStart('«', '"', '(', '—', '-').firstOrNull()
            c != null && (c.isUpperCase() || c.isDigit())
        }
        val useful = if (firstGood > 0) kept.drop(firstGood) else kept
        if (useful.isEmpty()) return ""
        val paragraphs = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) paragraphs += current.toString().trim()
            current.clear()
        }
        for ((i, line) in useful.withIndex()) {
            val prev = useful.getOrNull(i - 1)
            if (prev == null || isParagraphBreak(prev, line)) flush()
            if (current.isNotEmpty()) {
                val joinedHyphen = current.endsWith("-") && line.text.firstOrNull()?.isLowerCase() == true
                if (joinedHyphen) current.setLength(current.length - 1) else current.append(' ')
            }
            current.append(line.text)
        }
        flush()
        return paragraphs.joinToString("\n\n").takeIf { it.any(Char::isLetterOrDigit) } ?: ""
    }

    private val TIME_LINE = Regex("""^\d{1,2}[:.]\d{2}$""")
    private val APP_VERSION_LINE = Regex("""(?iu)(?:^|\s)нова[\s-]*\d+\.\d+(?:\.\d+)?(?:\s|$)|^\p{L}{1,4}[- ]?\d+\.\d+\.\d+$""")

    private fun isJunkLine(text: String, line: OcrLine, imageWidth: Int, imageHeight: Int): Boolean {
        val letters = text.count { it.isLetter() }
        // Отдельная строка со временем — таймкод плеера или статус-бар, а не текст статьи.
        if (TIME_LINE.matches(text)) return true
        if (letters == 0) return true
        if (APP_VERSION_LINE.containsMatchIn(text)) return true
        val nonSpace = text.count { !it.isWhitespace() }
        if (nonSpace > 0 && letters.toDouble() / nonSpace < 0.55) return true
        val tokens = text.split(' ').filter { it.isNotEmpty() }
        if (tokens.size >= 2) {
            val avg = tokens.sumOf { t -> t.count { it.isLetterOrDigit() } }.toDouble() / tokens.size
            if (avg < 1.8) return true
        }
        if (letters <= 2 && tokens.size == 1 && line.confidence < 60) return true
        // Строка у самого края снимка — обрывок соседней колонки или интерфейса.
        if ((line.left <= 1 || line.right >= imageWidth - 1) && tokens.size <= 4) return true
        // Слишком низкие строки у нижней кромки — кнопки/подписи интерфейса, а не статья.
        if (line.top > imageHeight * 0.93 && letters < 14 && line.confidence < 70) return true
        return false
    }

    private fun isParagraphBreak(prev: OcrLine, cur: OcrLine): Boolean {
        val prevH = (prev.bottom - prev.top).coerceAtLeast(1)
        val curH = (cur.bottom - cur.top).coerceAtLeast(1)
        val gap = cur.top - prev.bottom
        if (gap > minOf(prevH, curH) * 0.9) return true
        // Крупный заголовок и мелкий текст статьи — разные абзацы.
        if (maxOf(prevH, curH) > minOf(prevH, curH) * 1.28) return true
        val p = prev.text.trimEnd()
        val c = cur.text.trimStart()
        if ((p.endsWith(".") || p.endsWith("!") || p.endsWith("?")) && c.firstOrNull()?.isUpperCase() == true) {
            // Если после точки на следующей строке начинается новое предложение — это тот же абзац,
            // но переводчику всё равно полезно видеть целый абзац; склеиваем только явные заголовки.
            return false
        }
        return false
    }

    /**
     * Готовит английский текст к машинному переводу: убирает типичные буквальные ошибки
     * (AG → Attorney General, flailing probes → failing investigations, retribution campaign → campaign of revenge).
     * Русский и другие языки не трогаем.
     */
    fun prepareForTranslation(text: String): String {
        if (text.none { it in 'A'..'Z' || it in 'a'..'z' }) return text
        var t = text
        // OCR часто путает CIA с CLA, а Google переводит аббревиатуры буквально.
        t = Regex("""\bCLA\b""").replace(t, "CIA")
        t = Regex("""\bAG\s+([A-Z][a-z]+)\b""").replace(t) { "Attorney General ${it.groupValues[1]}" }
        t = Regex("""\bflailing probes?\b""", RegexOption.IGNORE_CASE).replace(t, "failing investigations")
        t = Regex("""\bretribution campaign\b""", RegexOption.IGNORE_CASE).replace(t, "campaign of revenge")
        t = Regex("""\bInvestigation targets include\b""").replace(t, "The list of investigation targets includes")
        t = Regex("""\bseethes\b""", RegexOption.IGNORE_CASE).replace(t, "is indignant")
        t = Regex("""\bmakes? a visit to ([A-Z][\w-]+(?:\s+[A-Z][\w-]+)*)""").replace(t) { "visits ${it.groupValues[1]}" }
        t = Regex("""\bmakes? an? (Mar-a-Lago) visit\b""").replace(t) { "visits ${it.groupValues[1]}" }
        return t
    }

    /** Вариант OCR: язык, распознанный текст и уверенность Tesseract (0..100). */
    data class OcrCandidate(val language: String, val text: String, val confidence: Int)

    /**
     * Выбирает лучший результат OCR из русского и английского прогонов.
     * Один общий прогон «rus+eng» на английском фото выдавал кириллическую кашу, поэтому
     * читаем отдельно и сравниваем уверенность с долей букв нужного алфавита.
     */
    fun chooseOcr(candidates: List<OcrCandidate>): String? {
        if (candidates.isEmpty()) return null
        val best = candidates.maxByOrNull { c -> c.confidence + scriptScore(c.language, c.text) } ?: return null
        // Текст уже очищен composeOcr; здесь только нормализуем пробелы, не теряя абзацы.
        return best.text.lines().joinToString("\n") { line ->
            line.replace(Regex("""[ \t\u00a0]+"""), " ").trim()
        }.trim().takeIf { it.isNotEmpty() }
    }

    private fun scriptScore(language: String, text: String): Int {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return 0
        val native = letters.count { ch ->
            if (language == "rus") ch in 'А'..'Я' || ch in 'а'..'я' || ch == 'Ё' || ch == 'ё'
            else ch.code < 128
        }
        // Небольшой бонус за родной алфавит: уверенность важнее, иначе смешанный
        // русско-английский текст проигрывал одноязычному прогону.
        return native * 15 / letters.length
    }

    /** Разбивает длинный текст на куски, которые помещаются в GET-запрос переводчика. */
    fun chunks(text: String, max: Int = 1600): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) out += current.toString().trim()
            current.clear()
        }
        for (line in clean.split('\n')) {
            if (line.length > max) {
                flush()
                var i = 0
                while (i < line.length) {
                    out += line.substring(i, minOf(i + max, line.length))
                    i += max
                }
                continue
            }
            if (current.isNotEmpty() && current.length + 1 + line.length > max) flush()
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)
        }
        flush()
        return out
    }
}

/**
 * Перевод текста на русский через Google Перевод.
 *
 * Бесплатный публичный вход без ключа: им пользуется и приложение, и тесты.
 * Если сервис недоступен, возвращаем null — вызывающий код покажет оригинал и честно скажет об ошибке.
 */
class GoogleTranslate(private val http: HttpClient) {

    suspend fun toRussian(text: String): String? {
        val parts = PhotoText.chunks(text)
        if (parts.isEmpty()) return null
        val translated = ArrayList<String>()
        for (part in parts) {
            val chunk = translateChunk(part) ?: return null
            translated += chunk
        }
        return translated.joinToString("\n").takeIf { it.isNotBlank() }
    }

    private suspend fun translateChunk(text: String): String? {
        val url = ENDPOINT + text.encodeURLParameter()
        return try {
            val response = http.get(url) {
                header("User-Agent", "Mozilla/5.0")
                header("Accept-Language", "ru")
            }
            if (response.status.value !in 200..299) return null
            parse(response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Google Перевод не ответил: ${e.message}")
            null
        }
    }

    /** Ответ Google: `[[["перевод","оригинал",…], …], …]` — склеиваем первые части всех сегментов. */
    fun parse(body: String): String? = runCatching {
        val root = NovaJson.parseToJsonElement(body) as? JsonArray ?: return null
        val segments = root.firstOrNull() as? JsonArray ?: return null
        segments.mapNotNull { segment ->
            (segment as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
        }.joinToString("").trim().takeIf { it.isNotEmpty() }
    }.getOrNull()

    private companion object {
        const val TAG = "Translate"
        const val ENDPOINT = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=ru&dt=t&q="
    }
}
