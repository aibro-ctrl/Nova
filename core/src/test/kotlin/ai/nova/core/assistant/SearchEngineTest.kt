package ai.nova.core.assistant

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchEngineTest {
    @Test
    fun `ссылка ведёт на страницу результатов Google`() {
        // Главное: ссылка должна открывать результаты Google, а не главную страницу браузера.
        assertEquals("https://www.google.com/search?q=%D0%BF%D0%BE%D0%B3%D0%BE%D0%B4%D0%B0", SearchEngine.GOOGLE.searchUrl("погода"))
        assertEquals(listOf(SearchEngine.GOOGLE), SearchEngine.entries, "в приложении остался только Google")
    }

    @Test
    fun `запрос кодируется целиком`() {
        // Пробелы, плюсы и кириллица не должны ломать ссылку.
        assertTrue(SearchEngine.GOOGLE.searchUrl("курс доллара +1%").endsWith("%2B1%25"))
        assertTrue(SearchEngine.GOOGLE.searchUrl("  пробелы  ").endsWith("%D0%BF%D1%80%D0%BE%D0%B1%D0%B5%D0%BB%D1%8B"))
    }

    @Test
    fun `любой сохранённый поисковик превращается в Google`() {
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId(null))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId(""))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId("yandex"))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId("duckduckgo"))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId("google"))
    }
}
