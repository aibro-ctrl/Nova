/** Погода, курсы, новости, календарь, праздники и приветствие по времени суток. */

package ai.nova.core.skills

import ai.nova.core.assistant.AssistantAction
import ai.nova.core.assistant.AssistantPlan
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.DeviceCommand
import ai.nova.core.assistant.RuFormat
import java.time.LocalDate
import java.time.ZoneId

internal suspend fun Skills.runWeather(
    cmd: SkillCommand.Weather,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     weather(cmd.query, cfg)
}

internal suspend fun Skills.runRates(
    cmd: SkillCommand.Rates,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     SkillOutcome.Say((ratesService ?: return offline("курс")).answer(cmd.query))
}

internal suspend fun Skills.runNews(
    cmd: SkillCommand.News,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
    val service = newsService ?: return offline("новости")
    val query = cfg.newsQuery()
    // Названная тема («новости про недвижимость») важнее настроек; иначе — рубрика из фразы.
    val about = cmd.about?.takeIf { it.isNotBlank() }
    // Названная рубрика важнее региона из настроек: «новости спорта» — про спорт, а не про мой город.
    val base = if (cmd.topic != null) query.copy(scope = NewsScope.WORLD, city = null) else query
    val picked = if (about != null) base.effectiveTopics else cmd.topic?.let { listOf(it) } ?: base.effectiveTopics
    val feed = runCatching { service.feed(base.copy(topics = picked, about = about)) }.getOrNull()
        ?: return SkillOutcome.Say(
            if (about != null) "Свежих новостей про «$about» не нашла. Попробуйте сказать иначе — например, одним словом."
            else "Свежих новостей не нашла: источники не отвечают.",
        )
    lastNews = feed.items
    newsShown = minOf(5, feed.items.size)
    lastNewsTitle = feed.title
    SkillOutcome.Say(NewsService.answer(feed.title, feed.items.take(5)))
}

internal suspend fun Skills.runNewsDetails(
    cmd: SkillCommand.NewsDetails,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
    if (lastNews.isEmpty()) return SkillOutcome.Say("Сначала попросите новости, потом расскажу подробнее.")
    val index = cmd.index ?: cmd.about?.let { findNews(it) }
    val item = index?.let { lastNews.getOrNull(it) }
        ?: return SkillOutcome.Say("Такой новости в последней ленте нет — попросите новости ещё раз.")
    val summary = (newsService)?.details(item)
    SkillOutcome.Say(NewsService.detailsText(item, summary), link = item.link)
}

internal suspend fun Skills.runFact(
    cmd: SkillCommand.Fact,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     fact(cmd.query, cfg, ai)
}

internal suspend fun Skills.runFactOfDay(
    cmd: SkillCommand.FactOfDay,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     SkillOutcome.Say(
    if (cmd.ofDay) "Факт дня: " + Trivia.FACTS[Math.floorMod(time.today().toEpochDay(), Trivia.FACTS.size.toLong()).toInt()]
    else Trivia.FACTS.filter { it != lastFact }.random().also { lastFact = it },
    )
}

internal suspend fun Skills.runFindArticle(
    cmd: SkillCommand.FindArticle,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     findArticle(cmd, cfg, ai)
}

internal suspend fun Skills.runCalendar(
    cmd: SkillCommand.Calendar,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     calendar(cmd)
}

internal suspend fun Skills.runAlmanac(
    cmd: SkillCommand.Almanac,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     SkillOutcome.Say(almanac(cmd))
}

internal suspend fun Skills.runGreet(
    cmd: SkillCommand.Greet,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     greet(cmd, ai.takeIf { cfg.useAI })
}

internal suspend fun Skills.weather(q: WeatherQuery, cfg: AssistantSettings): SkillOutcome {
        val w = weatherService ?: return offline("погоду")
        val today = time.today()
        var name: String? = null
        val point: GeoPoint? = when {
            q.place == "дом" -> host.places().firstOrNull { it.name == "дом" }?.let { GeoPoint(it.lat, it.lon, "дома") }
                ?: return SkillOutcome.Say("Я пока не знаю, где ваш дом. Скажите дома: «запомни, я дома».")
            q.place != null -> {
                val p = w.findPlace(q.place) ?: return SkillOutcome.Say("Не нашла город «${q.place}». Скажите иначе, например «погода в Казани».")
                name = p.name
                GeoPoint(p.lat, p.lon, p.name)
            }
            else -> orNull { host.location() }
                ?: cfg.city?.let { c -> w.findPlace(c)?.let { p -> name = p.name; GeoPoint(p.lat, p.lon, p.name) } }
        }
        if (point == null) {
            awaitCity = q
            return SkillOutcome.Say("В каком городе? Можно сказать один раз «я живу в …» — запомню.", followUp = true)
        }
        if (q.place == "дом") name = "дома"
        val f = w.forecast(point.lat, point.lon)
        return SkillOutcome.Say(WeatherService.answer(q, name, f, today))
    }

    /** Строка погоды для утренней сводки. */
suspend fun Skills.weatherLine(cfg: AssistantSettings): String? = orNull {
    val w = weatherService ?: return null
    var name: String? = null
    val point = host.location() ?: cfg.city?.let { c -> w.findPlace(c)?.let { name = it.name; GeoPoint(it.lat, it.lon) } } ?: return null
    val f = w.forecast(point.lat, point.lon)
    val d = f.days.firstOrNull { it.date == time.today() } ?: return null
    buildString {
        append("Погода${name?.let { " ($it)" } ?: ""}: ")
        f.temp?.let { append("сейчас ${WeatherService.deg(it)}, ") }
        append("днём до ${WeatherService.deg(d.max)}, ${WeatherService.describe(d.code)}")
        append(".")
        // Совет по погоде, а не всегда «возьмите зонт»: в мороз и снег он был бы неуместен.
        WeatherAdvice.forDay(d, f.feels).takeIf { it.isNotEmpty() }?.let { append(" $it") }
    }
}

suspend fun Skills.agendaExtras(date: LocalDate, cfg: AssistantSettings): AgendaExtras {
    val zone = time.zone()
    val events = if (cfg.locked) emptyList() else (orNull {
        host.calendar(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant())
    } ?: emptyList()).map { formatEvent(it, zone, withDate = false) }
    val weather = if (date == time.today()) weatherLine(cfg) else null
    val md = java.time.MonthDay.from(date)
    val birthdays = if (cfg.locked) emptyList() else (orNull { host.contactBirthdays() } ?: emptyList()).filter { it.second == md }.map { it.first }
    return AgendaExtras(weather, events, birthdays)
}

    // ------------------------------------------------------------------ Справка

internal suspend fun Skills.fact(query: String, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? {
        // Когда есть модель, отвечает она: статью из Википедии она получает как факт (см. Research),
        // а вслух читаем её только без модели. Браузер вместо ответа не открываем.
        if (ai != null || cfg.useAI) return null
        val wiki = wikiService
        val article = if (wiki != null) orNull { wiki.lookup(query) } else null
        if (article != null) return SkillOutcome.Say(article.extract)
        return SkillOutcome.Say("Не нашла «$query» в энциклопедии. Попробуйте спросить иначе.")
    }

    /**
     * «Найди рецепт борща и запиши в заметки»: ищем полный текст статьи (для рецепта — раздел о приготовлении),
     * вслух отвечаем коротко, а в заметки кладём весь найденный текст.
     */

    /**
     * «Найди рецепт борща и запиши в заметки»: ищем полный текст статьи (для рецепта — раздел о приготовлении),
     * вслух отвечаем коротко, а в заметки кладём весь найденный текст.
     */
internal suspend fun Skills.findArticle(cmd: SkillCommand.FindArticle, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? {
        // Рецепт ищем тем же путём, что и кухня: книга, Википедия и интернет (Google).
        if (cmd.recipe) {
            val dish = Cuisine.cleanDish(cmd.query.replace(Regex("""(?iu)^рецепт\w*\s+"""), ""))
            val recipe = recipe(dish)
            if (recipe != null) {
                val body = kitchenRecipeText(recipe)
                if (!cmd.save) return SkillOutcome.Say(body.take(1400))
                val title = "Рецепт: " + recipe.title.replaceFirstChar { it.uppercase() }
                val saved = host.saveNote(title, body)
                if (!saved) return SkillOutcome.Say("Нашла «${recipe.title}», но сохранить в заметки не удалось.")
                val first = recipe.ingredientTexts.firstOrNull()?.take(180)?.trim().orEmpty()
                val tail = if (first.isNotEmpty()) " Понадобится: $first." else ""
                return SkillOutcome.Say("Записала в заметки: «$title».$tail".trim())
            }
            if (cmd.save) return SkillOutcome.Say("Не нашла рецепт «$dish» — сохранять нечего. Назовите блюдо точнее.")
            if (cfg.useAI) return null
            return SkillOutcome.Say("Не нашла рецепт «$dish» в интернете. Попробуйте назвать блюдо иначе.")
        }
        val wiki = wikiService ?: return offline("поиск")
        val article = orNull { wiki.article(cmd.query) }
        if (article == null) {
            if (cmd.save) return SkillOutcome.Say("Не нашла «${cmd.query}» — сохранять нечего. Назовите точнее, например: «найди рецепт борща и запиши в заметки».")
            if (cfg.useAI) return null
            return SkillOutcome.Say("Не нашла статью «${cmd.query}» в энциклопедии. Попробуйте назвать точнее.")
        }
        if (!cmd.save) {
            return SkillOutcome.Say(WikiService.shorten(article.extract, 600))
        }
        val title = article.title
        val saved = host.saveNote(title, article.extract.trim())
        if (!saved) return SkillOutcome.Say("Нашла «${article.title}», но сохранить в заметки не удалось.")
        val first = article.extract.lineSequence().firstOrNull { it.isNotBlank() }?.take(180)?.trim().orEmpty()
        val tail = if (first.isNotEmpty()) " $first." else ""
        return SkillOutcome.Say("Записала в заметки: «$title».$tail".trim())
    }

internal fun kitchenRecipeText(recipe: KitchenRecipe): String = buildString {
        if (recipe.ingredientTexts.isNotEmpty()) {
            appendLine("Ингредиенты:")
            recipe.ingredientTexts.forEach { appendLine(it) }
            appendLine()
        }
        if (recipe.steps.isNotEmpty()) {
            appendLine("Приготовление:")
            recipe.steps.forEachIndexed { i, step -> appendLine("${i + 1}. $step") }
        }
    }.trim()

    // ------------------------------------------------------------------ Сообщения

internal suspend fun Skills.calendar(cmd: SkillCommand.Calendar): SkillOutcome {
        val zone = time.zone()
        val from = if (cmd.from == time.today()) time.now() else cmd.from.atStartOfDay(zone).toInstant()
        val items = host.calendar(if (cmd.nextOnly) time.now() else cmd.from.atStartOfDay(zone).toInstant(), cmd.to.plusDays(1).atStartOfDay(zone).toInstant())
            .sortedBy { it.start }
        if (cmd.nextOnly) {
            val next = items.firstOrNull { !it.start.isBefore(from) || it.allDay } ?: return SkillOutcome.Say("В календаре на ближайший месяц ничего нет.")
            return SkillOutcome.Say("Ближайшее: ${formatEvent(next, zone, withDate = true)}.")
        }
        val today = time.today()
        val when_ = if (cmd.from == cmd.to) RuFormat.date(cmd.from, today) else "неделю"
        if (items.isEmpty()) return SkillOutcome.Say("В календаре на $when_ ничего нет.")
        return SkillOutcome.Say("Календарь на $when_:\n" + items.take(10).joinToString("\n") { "• " + formatEvent(it, zone, withDate = cmd.from != cmd.to) })
    }

internal fun Skills.formatEvent(e: CalendarItem, zone: ZoneId, withDate: Boolean): String {
        val z = e.start.atZone(zone)
        val day = if (withDate) RuFormat.date(z.toLocalDate(), time.today()) + (if (e.allDay) "" else " ") else ""
        val t = if (e.allDay) (if (withDate) "" else "весь день") else "в ${RuFormat.time(z.toLocalTime())}"
        val where = e.location?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return "${e.title}${where} — ${(day + t).trim()}"
    }

    // ------------------------------------------------------------------ Радио

internal fun Skills.almanac(cmd: SkillCommand.Almanac): String {
        val today = time.today()
        val d = cmd.date
        val whenWord = when (d) { today -> "Сегодня"; today.plusDays(1) -> "Завтра"; today.plusDays(2) -> "Послезавтра"; else -> ai.nova.core.assistant.RuFormat.date(d, today).replaceFirstChar { it.uppercase() } }
        return when (cmd.kind) {
            AlmanacKind.HOLIDAY -> {
                val h = Almanac.holidays(d)
                if (h.isNotEmpty()) "$whenWord: ${h.joinToString(", ")}."
                else Almanac.nextHoliday(d).let { (nd, names) -> "$whenWord праздника в моём календаре нет. Ближайший — ${names.first()}, ${ai.nova.core.assistant.RuFormat.date(nd, today)}." }
            }
            AlmanacKind.NEXT_HOLIDAY -> Almanac.nextHoliday(today).let { (nd, names) ->
                val days = java.time.temporal.ChronoUnit.DAYS.between(today, nd)
                "Ближайший праздник — ${names.joinToString(", ")}, ${ai.nova.core.assistant.RuFormat.date(nd, today)}${if (days > 1) " (через ${RuFormat.count(days.toInt(), "день", "дня", "дней")})" else ""}."
            }
            AlmanacKind.WHEN_HOLIDAY -> {
                val name = cmd.name.orEmpty()
                val days = java.time.temporal.ChronoUnit.DAYS.between(today, d)
                "${name.replaceFirstChar { it.uppercase() }} — ${ai.nova.core.assistant.RuFormat.date(d, today)}" +
                    (if (days > 1) ", через ${RuFormat.count(days.toInt(), "день", "дня", "дней")}." else ".")
            }
            AlmanacKind.NAME_DAY -> {
                val names = Almanac.NAME_DAYS[java.time.MonthDay.from(d)]
                if (names != null) "$whenWord именины: ${names.joinToString(", ")}."
                else {
                    val next = generateSequence(d.plusDays(1)) { it.plusDays(1) }.take(366).first { Almanac.NAME_DAYS.containsKey(java.time.MonthDay.from(it)) }
                    "$whenWord главных именин в моём календаре нет. Ближайшие — ${ai.nova.core.assistant.RuFormat.date(next, today)}: ${Almanac.NAME_DAYS.getValue(java.time.MonthDay.from(next)).joinToString(", ")}."
                }
            }
            AlmanacKind.NAME_DAY_OF -> {
                val name = cmd.name.orEmpty().replaceFirstChar { it.uppercase() }
                val dates = Almanac.nameDays(name)
                if (dates.isEmpty()) "Не знаю, когда именины у имени «$name». В моём календаре только главные даты."
                else "Именины ${name}: " + dates.joinToString(", ") { md -> "${md.dayOfMonth} ${MONTHS_GEN[md.monthValue - 1]}" } + "."
            }
            AlmanacKind.OMEN -> "Примета: ${Almanac.omen(d)}"
        }
    }

    // ------------------------------------------------------------------ Таймеры

internal suspend fun Skills.greet(cmd: SkillCommand.Greet, ai: SkillAi?): SkillOutcome {
        val occasion = cmd.occasion
        val fromAi = ai?.let { a ->
            orNull { a("Напиши короткое тёплое поздравление на русском (2–3 предложения, без хэштегов и кавычек) — ${occasion.ifBlank { "просто хорошего дня" }}. Обращение на «ты».", "Кому: ${cmd.person}", 200) }
        }?.trim()?.trim('"', '«', '»')?.takeIf { it.length in 10..600 }
        val text = fromAi ?: Greetings.pick(occasion)
        val plan = AssistantPlan("", listOf(AssistantAction.Device(DeviceCommand.Message(cmd.person, text))), preface = "Поздравление: «$text»")
        return SkillOutcome.Run(plan)
    }

    // ------------------------------------------------------------------ Календарь: праздники, именины, приметы

    /** «Первая», «о второй», «про третью новость» — номер новости из последней ленты. */
internal fun Skills.newsOrdinal(text: String): Int? {
        val m = Regex("""^(?:а\s+)?(?:(?:о|об|про)\s+)?(перв|втор|трет|четверт|пят|шест|седьм|восьм|девят|десят)\p{L}*(?:\s+новост\p{L}*)?$""")
            .find(text.trim()) ?: return null
        return ORDINAL_STEMS.indexOf(m.groupValues[1]).takeIf { it >= 0 }
    }

internal val MONTHS_GEN = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")
