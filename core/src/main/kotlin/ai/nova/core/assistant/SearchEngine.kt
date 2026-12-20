package ai.nova.core.assistant

/**
 * Где искать в интернете, когда ссылку всё же нужно открыть в браузере
 * (например, текст песни или запасной вариант для навыка).
 *
 * Поисковик один — Google. Яндекс и другие поисковики не используются.
 */
enum class SearchEngine(val id: String, val title: String, private val base: String) {
    GOOGLE("google", "Google", "https://www.google.com/search?q=");

    /** Страница результатов по запросу. Запрос кодируется целиком — в нём бывают пробелы и кириллица. */
    fun searchUrl(query: String): String = base + java.net.URLEncoder.encode(query.trim(), "UTF-8")

    companion object {
        val DEFAULT: SearchEngine = GOOGLE

        fun fromId(id: String?): SearchEngine = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
