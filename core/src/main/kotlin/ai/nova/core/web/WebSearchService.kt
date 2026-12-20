package ai.nova.core.web

import ai.nova.core.skills.BROWSER_USER_AGENT
import ai.nova.core.skills.fetchText
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import java.net.URLDecoder

/** Строка поисковой выдачи: заголовок, адрес и короткая выдержка. */
data class WebHit(val title: String, val url: String, val snippet: String)

/**
 * Поиск ссылок в Google без API-ключа и регистрации.
 *
 * Используется только Google: Яндекс и DuckDuckGo в приложении убраны.
 * Если Google вернул страницу с требованием включить JavaScript или капчу, поиск честно
 * возвращает пустой список — вызывающий код сам решает, что делать дальше.
 */
class WebSearchService(private val http: HttpClient) {

    suspend fun search(query: String, limit: Int = 8): List<WebHit> = searchGoogle(query, limit)

    /** Поиск в Google: облегчённая HTML-выдача (`gbv=1`) и обычная страница как запасной вход. */
    suspend fun searchGoogle(query: String, limit: Int = 8): List<WebHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val enc = q.encodeURLParameter()
        val urls = listOf(
            "https://www.google.com/search?q=$enc&num=10&hl=ru&gbv=1",
            "https://www.google.ru/search?q=$enc&num=10&hl=ru&gbv=1",
        )
        for (url in urls) {
            val html = orNull { http.fetchText(url, BROWSER_USER_AGENT) } ?: continue
            val hits = parseGoogleSearchPage(html)
            if (hits.isNotEmpty()) return hits.take(limit)
        }
        return emptyList()
    }

    /**
     * Разбор HTML-выдачи Google.
     *
     * Ссылки бывают прямыми или через `/url?q=…` / `/url?url=…`; заголовок — в `<h3>`
     * внутри ссылки либо это первый осмысленный текст ссылки результата.
     */
    fun parseGoogleSearchPage(html: String): List<WebHit> {
        val out = ArrayList<WebHit>()
        val anchors = Regex(
            """<a[^>]+href=["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val headings = Regex("""<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        anchors.findAll(html).forEach { m ->
            val inner = m.groupValues[2]
            val rawTitle = headings.find(inner)?.groupValues?.get(1)
                ?: inner.takeIf { !it.contains("<img", ignoreCase = true) }
            val title = rawTitle?.let { Html.text(it) }?.trim()
                ?.takeIf { it.length in 2..200 } ?: return@forEach
            val url = googleUrl(m.groupValues[1]) ?: return@forEach
            if (out.none { it.url == url }) out += WebHit(title, url, "")
        }
        return out
    }

    private fun googleUrl(rawHref: String): String? {
        var href = Html.decode(rawHref).trim()
        if (href.startsWith("/url?") || href.contains("google.") && href.contains("/url?")) {
            val q = Regex("""[?&](?:q|url)=([^&]+)""").find(href)?.groupValues?.get(1) ?: return null
            href = runCatching { URLDecoder.decode(q, "UTF-8") }.getOrNull() ?: return null
        }
        if (href.startsWith("/") || href.startsWith("#")) return null
        return UrlGuard.normalize(href)?.takeUnless { isGoogleSearchPage(it) }
    }

    private fun isGoogleSearchPage(url: String): Boolean =
        Regex("""^https?://(?:www\.)?google\.[a-z.]+/search\b""", RegexOption.IGNORE_CASE).containsMatchIn(url)

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(TAG, "Поиск Google не ответил: ${e.message}")
        null
    }

    private companion object {
        const val TAG = "WebSearch"
    }
}
