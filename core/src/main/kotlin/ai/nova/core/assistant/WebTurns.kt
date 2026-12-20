package ai.nova.core.assistant

import ai.nova.core.skills.Cuisine
import ai.nova.core.web.AnswerFormatter
import ai.nova.core.web.WebMode
import ai.nova.core.web.WebSource

/**
 * Явный поиск в интернете: «найди в интернете …», «загугли …», «что пишут в интернете о …».
 *
 * Нова сама ищет в Google, читает найденные страницы и рассказывает ответ здесь же.
 * Браузер для этого не открывается: страница нужна только как источник, а не как ответ.
 */
private val EXPLICIT_WEB = Regex(
    """^(?:нова[,\s]+)?(?:(?:найди|поищи|посмотри|проверь|глянь|найти|поискать)\s+(?:мне\s+)?(?:в\s+)?(?:интернете|сети|гугле|яндексе)|(?:загугли|погугли))\s*,?\s*(.+)$""",
    RegexOption.IGNORE_CASE,
)
private val EXPLICIT_WEB_TAIL = Regex(
    """^(?:нова[,\s]+)?(?:найди|поищи|посмотри)\s+(?:мне\s+)?(.+?)\s+в\s+(?:интернете|сети|гугле|яндексе)$""",
    RegexOption.IGNORE_CASE,
)
private val WEB_ABOUT = Regex(
    """^(?:что\s+(?:пишут|говорят|известно)\s+в\s+(?:интернете|сети)|(?:найди|поищи|посмотри|узнай)\s+в\s+(?:интернете|сети))\s+(?:о|об|про)\s+(.+)$""",
    RegexOption.IGNORE_CASE,
)

/** Запрос из фразы явного интернет-поиска; null — это обычная команда или вопрос. */
internal fun explicitWebQuery(text: String): String? {
    val t = text.trim().trimEnd('.', '!', '?')
    if (t.isEmpty()) return null
    val raw = EXPLICIT_WEB.find(t)?.groupValues?.get(1)
        ?: EXPLICIT_WEB_TAIL.find(t)?.groupValues?.get(1)
        ?: WEB_ABOUT.find(t)?.groupValues?.get(1)
        ?: return null
    return raw.trim().trim('«', '»', '"', ',', ':', ';', '.', '!', '?').takeIf { it.length >= 2 }
}

/** Поиск без модели: берём суть из найденных источников и пересказываем своими словами. */
private fun extractWebAnswer(sources: List<WebSource>): String {
    val parts = sources.take(2).mapNotNull { source ->
        val sentences = source.snippet
            .replace(Regex("""\s+"""), " ")
            .split(Regex("""(?<=[.!?…])\s+"""))
            .map { it.trim() }
            .filter { it.length >= 20 }
        val text = sentences.take(3).joinToString(" ").trim()
        text.takeIf { it.length >= 20 }
    }
    return parts.joinToString("\n\n").take(900).ifBlank {
        sources.firstOrNull()?.title.orEmpty().take(200)
    }
}

internal suspend fun AssistantEngine.webSearchTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val query = explicitWebQuery(text) ?: return null
    if (cfg.webMode == WebMode.OFF) {
        return AssistantReply("Поиск в интернете выключен в настройках. Включите «Сначала сама» или «С проверкой», и я поищу.")
    }
    // «Найди в интернете рецепт …» — это рецепт, а не общая статья: отвечаем карточкой рецепта.
    if (Regex("""(?iu)\bрецепт""").containsMatchIn(query)) {
        Cuisine.ask(query)?.let { ask ->
            val recipe = findRecipe(ask.dish)
            if (recipe != null) return recipeCard(recipe, cfg)
            return AssistantReply("Не нашла рецепт «${ask.dish}» в интернете. Попробуйте назвать блюдо иначе.")
        }
    }
    val lookup = lookUp(query, force = true, mode = cfg.webMode)
    clarify(lookup)?.let { return it }
    val sources = lookup.research?.sources.orEmpty()
    if (sources.isEmpty()) {
        return AssistantReply(
            "Не нашла в интернете ничего подходящего по запросу «$query». Попробуйте спросить иначе или короче.",
        )
    }
    val body = extractWebAnswer(sources)
    val shown = AnswerFormatter.display(body, sources, lookup.entity.kind, null)
    return AssistantReply(
        text = shown,
        spokenText = AnswerFormatter.spoken(body, sources),
        sources = sources,
        link = sources.firstOrNull()?.url,
        personaStyled = true,
    )
}
