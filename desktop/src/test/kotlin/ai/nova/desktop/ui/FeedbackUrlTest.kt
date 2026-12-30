package ai.nova.desktop.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeedbackUrlTest {
    @Test
    fun buildsGitHubIssueWithVersionAndSystem() {
        val url = feedbackUrl("4.2.1", "Windows 11")
        assertTrue(url.startsWith("https://github.com/aibro-ctrl/Nova/issues/new?"), url)
        val query = url.substringAfter('?').split('&').associate { part ->
            val (k, v) = part.split('=', limit = 2)
            k to java.net.URLDecoder.decode(v, Charsets.UTF_8.name())
        }
        assertEquals("Пожелание или ошибка в Нова", query["title"])
        val body = query.getValue("body")
        assertTrue(body.contains("Что хотелось бы изменить или что не работает:"), body)
        assertTrue(body.contains("Нова 4.2.1 · Windows · Windows 11"), body)
    }

    @Test
    fun encodesSpacesAndCyrillicForBrowser() {
        val url = feedbackUrl("dev", "Windows")
        assertTrue(!url.contains(" "), url)
        assertTrue(!url.contains("+"), url)
        assertTrue(url.contains("%20"), url)
    }
}
