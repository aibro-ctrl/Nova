package ai.nova.core.assistant

import ai.nova.core.TestEnv
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.Skills
import ai.nova.core.skills.WebRecipeSearch
import kotlin.test.assertNotNull
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Поиск рецептов по живым фразам: из интернета, без ложных рецептов из книги. */
class CookingRecipesTest {
    private class Host : SkillHost

    private val searchHtml = """
        <html><body>
        <div><a href="https://www.povarenok.ru/recipes/show/12345/"><h3>Домашнее мороженое — рецепт</h3></a></div>
        </body></html>
    """.trimIndent()

    private val recipeHtml = """
        <html><head><title>Домашнее мороженое</title>
        <script type="application/ld+json">
        {"@context":"https://schema.org","@type":"Recipe","name":"Домашнее мороженое",
         "recipeYield":"4 порции",
         "recipeIngredient":["сливки 33% — 300 мл","сгущённое молоко — 200 г","ванильный сахар — 1 ч. ложка"],
         "recipeInstructions":[
           {"@type":"HowToStep","text":"Взбейте холодные сливки до мягких пиков."},
           {"@type":"HowToStep","text":"Добавьте сгущённое молоко и ванильный сахар, перемешайте."},
           {"@type":"HowToStep","text":"Уберите в морозилку на 4 часа, каждый час перемешивая."}
         ]}
        </script></head><body><h1>Домашнее мороженое</h1></body></html>
    """.trimIndent()

    private val urls = ArrayList<String>()

    private fun http() = HttpClient(MockEngine { r ->
        val u = r.url.toString()
        urls += u
        val body = when {
            u.contains("google.com/search") || u.contains("google.ru/search") -> searchHtml
            u.contains("povarenok.ru") -> recipeHtml
            else -> return@MockEngine respond("", HttpStatusCode.NotFound)
        }
        respond(body, HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
    })

    private suspend fun env() = TestEnv(skillsFactory = { t -> Skills(Host(), http(), t) }).apply {
        settings = AssistantSettings(useAI = false)
    }

    @Test fun webRecipeSearchUsesGoogleAndPage() = runTest {
        val hits = ai.nova.core.web.WebSearchService(http()).searchGoogle("рецепт мороженое")
        assertTrue(hits.isNotEmpty(), "поиск Google пуст; html=${searchHtml.take(120)}")
        assertTrue(urls.any { it.contains("google.com/search") }, urls.toString())
        val html = ai.nova.core.web.WebPageFetcher(http()).html(hits.first().url)
        assertNotNull(html, "страница не открылась")
        val direct = WebRecipeSearch(http()).recipeFromHtml(html, hits.first().title, "мороженое")
        assertNotNull(direct, "html=${html.take(200)}")
        val r = WebRecipeSearch(http()).find("мороженое")
        assertNotNull(r, "рецепт не найден через поиск; url=$urls")
    }

    @Test fun recipeParserReadsSchemaOrg() {
        val recipe = assertNotNull(WebRecipeSearch(http()).recipeFromHtml(recipeHtml, "Домашнее мороженое", "мороженое"))
        assertTrue(recipe.ingredientTexts.any { it.contains("сливки") }, recipe.ingredientTexts.toString())
        assertTrue(recipe.steps.size == 3, recipe.steps.toString())
    }

    @Test fun iceCreamRequestFindsInternetRecipeNotBread() = runTest {
        val e = env()
        val r = e.engine.handle("расскажи рецепт домашнего мороженого")
        assertTrue(r.text.contains("мороженое", ignoreCase = true), r.text)
        assertTrue(r.text.contains("сливки") && r.text.contains("сгущённое молоко"), r.text)
        assertFalse(r.text.contains("дрожжи") || r.text.contains("мука"), "выдан рецепт хлеба: ${r.text}")
        assertTrue(r.awaitingAnswer)
    }

    @Test fun iceCreamStepsFromInternetRecipeCard() = runTest {
        val e = env()
        val card = e.engine.handle("как сделать мороженое")
        assertTrue(card.text.contains("сливки"), card.text)
        val steps = e.engine.handle("да")
        assertTrue(steps.text.contains("Готовим") || steps.text.contains("Шаг 1"), steps.text)
        assertTrue(steps.text.contains("взбейте", ignoreCase = true), steps.text)
    }

    @Test fun imperativeStartsCookingKnownDish() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        val r = e.engine.handle("приготовь куриный суп")
        assertFalse(r.text.contains("Вам понадобится"), "суп больше не зашит в книгу: ${r.text}")
        assertTrue(r.text.contains("нет ни в заметках") || r.text.contains("интернет"), r.text)
    }

    @Test fun recalculatesForPeople() = runTest {
        val e = TestEnv().apply { settings = AssistantSettings(useAI = false) }
        e.engine.handle("как приготовить плов")
        val r = e.engine.handle("пересчитай на 6 человек")
        assertTrue(r.text.contains("Пересчитала на 6 порций"), r.text)
        assertTrue(r.text.contains("750 г"), r.text)
    }

    private val waffleRecipeHtml = """
        <html><head><title>Домашние вафли</title>
        <script type="application/ld+json">
        {"@context":"https://schema.org","@type":"Recipe","name":"Домашние вафли",
         "recipeYield":"4 порции",
         "recipeIngredient":["мука — 200 г","яйца — 2 шт.","молоко — 200 мл","сливочное масло — 80 г"],
         "recipeInstructions":[
           {"@type":"HowToStep","text":"Смешайте яйца, молоко и растопленное масло."},
           {"@type":"HowToStep","text":"Добавьте муку и вымешайте гладкое тесто."},
           {"@type":"HowToStep","text":"Выпекайте в разогретой вафельнице до золотистого цвета."}
         ]}
        </script></head><body><h1>Домашние вафли</h1></body></html>
    """.trimIndent()

    @Test fun waffleRequestFallsBackToRecipeSiteWhenGoogleIsBlocked() = runTest {
        val urls = ArrayList<String>()
        val http = HttpClient(MockEngine { r ->
            val u = r.url.toString()
            urls += u
            when {
                u.contains("google.com/search") || u.contains("google.ru/search") ->
                    respond("<html><body>enablejs</body></html>", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                // «вафли» в windows-1251 — сайт понимает именно такое название.
                u.contains("povarenok.ru/recipes/search") && u.contains("%E2%E0%F4%EB%E8") ->
                    respond("""<h2><a href="https://www.povarenok.ru/recipes/show/14539/">Домашние вафли</a></h2>""", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                u.contains("povarenok.ru/recipes/show/14539") -> respond(waffleRecipeHtml, HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
                else -> respond("", HttpStatusCode.OK, headersOf("Content-Type", "text/html; charset=utf-8"))
            }
        })
        val e = TestEnv(skillsFactory = { t -> Skills(Host(), http, t) }).apply { settings = AssistantSettings(useAI = false) }
        val r = e.engine.handle("найди рецепт домашних вафель")
        assertTrue(r.text.contains("вафл", ignoreCase = true), r.text)
        assertTrue(r.text.contains("мука", ignoreCase = true) && r.text.contains("молоко", ignoreCase = true), r.text)
        assertFalse(r.text.contains("Открыл поиск") || r.text.contains("Яндекс"), r.text)
        assertTrue(urls.any { it.contains("google.com/search") || it.contains("google.ru/search") }, urls.toString())
        assertTrue(urls.none { it.contains("duckduckgo") || it.contains("yandex") || it.contains("ya.ru") }, urls.toString())
    }
}
