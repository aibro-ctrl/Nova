package ai.nova.core.skills

import ai.nova.core.data.NovaJson
import ai.nova.core.web.Html
import ai.nova.core.web.WebPageFetcher
import ai.nova.core.web.WebSearchService
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URLEncoder

/**
 * Поиск рецепта в интернете, когда блюда нет в небольшой офлайн-книге.
 *
 * Сначала читаем поисковую выдачу и структурированную разметку schema.org/Recipe (JSON-LD) —
 * там уже лежат ингредиенты и шаги. Если разметки нет, разбираем заголовки «Ингредиенты» и
 * «Приготовление» из текста страницы. Всё ограничено таймаутами: лучше быстро сказать, что
 * рецепт не нашёлся, чем держать ответ десяток секунд.
 */
internal class WebRecipeSearch(http: HttpClient) {
    private val search = WebSearchService(http)
    private val fetcher = WebPageFetcher(http)
    private val cache = TtlCache<String, KitchenRecipe?>(6 * 3600_000L)

    suspend fun find(dish: String): KitchenRecipe? = withContext(Dispatchers.IO) {
        val key = dish.trim().lowercase().replace('ё', 'е')
        if (key.isEmpty()) return@withContext null
        if (cache.contains(key)) return@withContext cache.get(key)
        var found: KitchenRecipe? = null
        // Первый запрос точный, второй — запасной: сайты по-разному называют страницы рецептов.
        // Поиск идёт только через Google.
        val queries = listOf("рецепт $dish", "$dish рецепт пошагово")
        for (query in queries) {
            val hits = orNull { withTimeoutOrNull(SEARCH_TIMEOUT_MS) { search.searchGoogle(query, limit = 6) } }.orEmpty()
            if (hits.isEmpty()) continue
            val pages = coroutineScope {
                hits.take(3).map { hit ->
                    hit to async { orNull { withTimeoutOrNull(PAGE_TIMEOUT_MS) { fetcher.html(hit.url) } } }
                }
            }
            for ((hit, htmlDeferred) in pages) {
                val html = htmlDeferred.await() ?: continue
                found = recipeFromHtml(html, hit.title, dish)
                if (found != null) break
            }
            if (found != null) break
        }
        // Google иногда отвечает страницей с проверкой вместо выдачи. Тогда идём напрямую
        // в поиск по рецептам на кулинарном сайте: это не поисковик, а источник рецептов.
        if (found == null) found = directRecipeSite(dish)
        cache.put(key, found)
        found
    }

    /** Запасной путь, если выдача Google не открылась: поиск по рецептам на Поварёнке. */
    private suspend fun directRecipeSite(dish: String): KitchenRecipe? {
        for (variant in dishVariants(dish)) {
            val q = runCatching { URLEncoder.encode(variant, "windows-1251") }.getOrNull() ?: continue
            val searchUrl = "https://www.povarenok.ru/recipes/search/?name=$q"
            val html = orNull { withTimeoutOrNull(PAGE_TIMEOUT_MS) { fetcher.html(searchUrl) } } ?: continue
            val want = variant.lowercase().replace('ё', 'е')
            val links = RECIPE_LINK.findAll(html).mapNotNull { m ->
                val title = Html.text(m.groupValues[2]).trim()
                if (title.length !in 2..120) return@mapNotNull null
                m.groupValues[1] to title
            }.distinctBy { it.first }
                // Точное название блюда важнее соседнего рецепта: «Вафли» — раньше «Сырных вафель».
                .sortedBy { (_, title) ->
                    val t = title.lowercase().replace('ё', 'е').trim('"', '«', '»')
                    when {
                        t == want -> 0
                        t.startsWith(want + " ") || t.endsWith(" " + want) -> 1
                        else -> 2 + title.length
                    }
                }
                .take(3).toList()
            for ((url, title) in links) {
                val page = orNull { withTimeoutOrNull(PAGE_TIMEOUT_MS) { fetcher.html(url) } } ?: continue
                recipeFromHtml(page, title, dish)?.let { return it }
            }
        }
        return null
    }

    /** Простые варианты названия блюда: «вафель» → «вафли», «тортов» → «торт» — для поиска по сайту. */
    private fun dishVariants(dish: String): List<String> {
        val raw = dish.trim().lowercase().replace('ё', 'е')
        if (raw.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        out += raw
        val words = raw.split(' ')
        val last = words.lastOrNull().orEmpty()
        fun withLast(w: String) = (words.dropLast(1) + w).joinToString(" ")
        when {
            last.endsWith("ель") && last.length > 4 -> out += withLast(last.dropLast(3) + "ли")
            last.endsWith("ов") && last.length > 4 -> out += withLast(last.dropLast(2))
            last.endsWith("ей") && last.length > 4 -> out += withLast(last.dropLast(2) + "я")
            last.endsWith("ок") && last.length > 4 -> out += withLast(last.dropLast(2) + "ки")
            last.endsWith("ы") && last.length > 3 -> out += withLast(last.dropLast(1))
        }
        return out.toList()
    }

    /** Рецепт из HTML: сначала JSON-LD schema.org/Recipe, затем разделы страницы. */
    fun recipeFromHtml(html: String, fallbackTitle: String, dish: String): KitchenRecipe? {
        val scripts = JSON_LD.findAll(html).map { it.groupValues[1].trim() }.toList()
        for (script in scripts) {
            recipeFromJsonLd(script, fallbackTitle, dish)?.let { return it }
        }
        microdataRecipe(html, fallbackTitle)?.let { return it }
        val title = titleOf(html) ?: fallbackTitle.replaceFirstChar { it.uppercase() }.take(80)
        val lines = htmlLines(html)
        val ingAt = lines.indexOfFirst { INGREDIENT_HEAD.containsMatchIn(it) }
        val stepAt = lines.indexOfFirst { STEP_HEAD.containsMatchIn(it) }
        if (ingAt < 0 || stepAt < 0 || stepAt <= ingAt) return null
        val ingredients = ArrayList<String>()
        for (i in ingAt + 1 until stepAt) {
            val line = lines[i]
            if (line.length > 120) break
            if (INGREDIENT_HEAD.matches(line) || STEP_HEAD.matches(line)) continue
            if (line.length >= 3) ingredients += line.trimStart('•', '·', '-', '—', '*').trim()
            if (ingredients.size >= 30) break
        }
        val steps = ArrayList<String>()
        for (i in stepAt + 1 until lines.size) {
            val line = lines[i]
            if (ingredients.isNotEmpty() && steps.size >= 2 && STOP_AFTER_STEPS.containsMatchIn(line)) break
            if (line.length > 400) continue
            if (line.length >= 10) steps += line.trimStart('•', '·', '-', '—', '*').trim()
            if (steps.size >= 20) break
        }
        if (steps.isEmpty() || (ingredients.isEmpty() && steps.size < 2)) return null
        val fake = buildString {
            if (ingredients.isNotEmpty()) {
                appendLine("Ингредиенты:")
                ingredients.forEach { appendLine(it) }
                appendLine()
            }
            appendLine("Приготовление:")
            steps.forEach { appendLine(it) }
        }
        return Cuisine.fromText(title, fake)?.copy(source = "интернет")
    }

    /** Ингредиенты и шаги из JSON-LD объекта Recipe (в том числе внутри @graph и массивов). */
    fun recipeFromJsonLd(raw: String, fallbackTitle: String, dish: String): KitchenRecipe? {
        val root = orNull { NovaJson.parseToJsonElement(raw) } ?: return null
        val recipe = findRecipeObject(root) ?: return null
        val name = recipe.string("name")?.takeIf { it.isNotBlank() }
            ?: fallbackTitle.replaceFirstChar { it.uppercase() }.take(80)
        val title = if (name.contains(dish, ignoreCase = true)) name else name.ifBlank { dish }
        val ingredients = stringList(recipe["recipeIngredient"]) +
            stringList(recipe["ingredients"]) +
            listOfNotNull(recipe.string("recipeIngredient") ?: recipe.string("ingredients"))
        val steps = instructionTexts(recipe["recipeInstructions"])
        if (ingredients.isEmpty() || steps.isEmpty()) return null
        val servings = servingsOf(recipe["recipeYield"]) ?: KitchenRecipe.DEFAULT_SERVINGS
        return KitchenRecipe.of(
            title.replaceFirstChar { it.uppercase() }.take(120),
            ingredients.map { it.trim() }.filter { it.isNotEmpty() }.take(30),
            steps.take(20),
            servings = servings,
            source = "интернет",
        )
    }

    /** Разметка schema.org itemprop (без JSON-LD): её отдают многие кулинарные сайты. */
    private fun microdataRecipe(html: String, fallbackTitle: String): KitchenRecipe? {
        val ingredients = Regex(
            """<li[^>]+itemprop=["']recipeIngredient["'][^>]*>(.*?)</li>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).map { Html.text(it.groupValues[1]) }
            .map { it.replace(Regex("""\s*/\s*"""), " / ").trim() }
            .filter { it.length in 3..120 }
            .distinct()
            .take(30)
            .toList()
        if (ingredients.isEmpty()) return null
        val steps = Regex(
            """<li[^>]+class=["'][^"']*cooking-bl[^"']*["'][^>]*>(.*?)</li>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).map { Html.text(it.groupValues[1]) }
            .filter { it.length >= 10 }
            .take(20)
            .toList()
        if (steps.isEmpty()) return null
        val title = titleOf(html) ?: fallbackTitle.replaceFirstChar { it.uppercase() }.take(120)
        return KitchenRecipe.of(title.replaceFirstChar { it.uppercase() }.take(120), ingredients, steps, source = "интернет")
    }

    private fun findRecipeObject(node: JsonElement): JsonObject? = when (node) {
        is JsonObject -> {
            val type = node["@type"]
            val isRecipe = when (type) {
                is JsonPrimitive -> type.contentOrNull?.contains("Recipe", ignoreCase = true) == true
                is JsonArray -> type.any { (it as? JsonPrimitive)?.contentOrNull?.contains("Recipe", ignoreCase = true) == true }
                else -> false
            }
            if (isRecipe) node else node.values.firstNotNullOfOrNull { findRecipeObject(it) }
        }
        is JsonArray -> node.firstNotNullOfOrNull { findRecipeObject(it) }
        else -> null
    }

    private fun instructionTexts(el: JsonElement?): List<String> = when (el) {
        null -> emptyList()
        is JsonPrimitive -> el.contentOrNull.orEmpty().let { text ->
            if (text.isBlank()) emptyList()
            else text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                .flatMap { line ->
                    if (NUMBERED_STEP.containsMatchIn(line)) line.split(Regex("""\s+(?=\d{1,2}[.)]\s)""")) else listOf(line)
                }
                .map { it.replace(Regex("""^\s*(?:шаг\s*)?\d{1,2}[.)]\s*""", RegexOption.IGNORE_CASE), "").trim() }
                .filter { it.isNotEmpty() }
        }
        is JsonArray -> el.flatMap { instructionTexts(it) }
        is JsonObject -> {
            val nested = el["itemListElement"]
            if (nested != null) instructionTexts(nested)
            else listOfNotNull(
                el.string("text")?.takeIf { it.isNotBlank() },
                el.string("name")?.takeIf { it.isNotBlank() },
            ).flatMap { instructionTexts(JsonPrimitive(it)) }
        }
    }

    private fun servingsOf(el: JsonElement?): Int? {
        val raw = when (el) {
            is JsonPrimitive -> el.contentOrNull ?: el.intOrNull?.toString()
            is JsonArray -> el.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull ?: (it as? JsonPrimitive)?.intOrNull?.toString() }
            else -> null
        } ?: return null
        return Regex("""\d{1,2}""").find(raw)?.value?.toIntOrNull()?.takeIf { it in 1..30 }
    }

    private fun stringList(el: JsonElement?): List<String> = when (el) {
        null -> emptyList()
        is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
        is JsonArray -> el.flatMap { stringList(it) }
        else -> emptyList()
    }

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun titleOf(html: String): String? {
        H1.find(html)?.groupValues?.get(1)?.let { Html.text(it).takeIf { t -> t.length in 2..120 } }?.let { return it }
        TITLE.find(html)?.groupValues?.get(1)?.let { raw ->
            val t = Html.text(raw).substringBefore('|').substringBefore(" — ").trim()
            if (t.length in 2..120) return t
        }
        return null
    }

    private fun htmlLines(html: String): List<String> {
        var s = html.replace(DROP_BLOCKS, " ")
        s = s.replace(BLOCK_END, "\n")
        s = s.replace(TAGS, " ")
        s = Html.decode(s)
        return s.lines().map { it.replace(WHITESPACE, " ").trim() }.filter { it.isNotEmpty() }
    }

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val SEARCH_TIMEOUT_MS = 2200L
        const val PAGE_TIMEOUT_MS = 2200L
        val RECIPE_LINK = Regex(
            """href="(https://www\.povarenok\.ru/recipes/show/\d+/)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val JSON_LD = Regex(
            """<script[^>]+type\s*=\s*["']application/ld\+json["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val DROP_BLOCKS = Regex(
            """<(script|style|noscript|svg|header|footer|nav|aside|template)\b.*?</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val BLOCK_END = Regex("""<br\s*/?>|</(?:p|div|li|h[1-6]|tr|section|article)>""", RegexOption.IGNORE_CASE)
        val TAGS = Regex("""<[^>]+>""")
        val WHITESPACE = Regex("""[\s\u00a0\u200b]+""")
        val H1 = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val INGREDIENT_HEAD = Regex(
            """^(?:ингредиенты|состав(?:\s+блюда)?|вам\s+понадобится|что\s+понадобится|продукты|нам\s+понадобится)\b.*$""",
            RegexOption.IGNORE_CASE,
        )
        val STEP_HEAD = Regex(
            """^(?:приготовление|способ\s+приготовления|пошаговый\s+рецепт|как\s+приготовить|как\s+готовить|инструкция|рецепт)\b.*$""",
            RegexOption.IGNORE_CASE,
        )
        val STOP_AFTER_STEPS = Regex(
            """^(?:подача\s+и\s+сервировка|советы|примечания|комментарии|отзывы|похожие\s+рецепты|вам\s+может\s+понравиться|читайте\s+также)\b""",
            RegexOption.IGNORE_CASE,
        )
        val NUMBERED_STEP = Regex("""\d{1,2}[.)]\s""")
    }
}
