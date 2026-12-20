package ai.nova.core.skills

import ai.nova.core.assistant.AssistantAction
import ai.nova.core.assistant.AssistantPlan
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.DeviceCommand
import ai.nova.core.assistant.LocalCommandParser
import ai.nova.core.assistant.LockPolicy
import ai.nova.core.assistant.SkillAccess
import ai.nova.core.assistant.RuFormat
import ai.nova.core.finance.FinanceAnswers
import ai.nova.core.finance.FinanceSummary
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Duration

/** Ответ навыка. */
sealed interface SkillOutcome {
    data class Say(
        val text: String,
        /** Ждём продолжения (игра, «в каком городе?», «ответить?»). */
        val followUp: Boolean = false,
        val permission: Permission? = null,
        val speakLanguage: String? = null,
        /** Личное (сообщения, экран, контакты, календарь, места): не пересказывать AI. */
        val sensitive: Boolean = false,
        /** Карточки товаров — показываются в чате под ответом, а не проговариваются. */
        val products: List<ai.nova.core.shopping.ShoppingProduct> = emptyList(),
        /** Страница, которую навык открыл: остаётся в истории ссылкой, чтобы вернуться к ней позже. */
        val link: String? = null,
        /**
         * Нова только что включила музыку, радио или видео. Слушать дальше нельзя: микрофон и приглушение
         * музыки «глушат» саму песню на десять-двадцать секунд.
         */
        val media: Boolean = false,
    ) : SkillOutcome

    /** Выполнить обычные действия (открыть ссылку, поиск в интернете). */
    data class Run(val plan: AssistantPlan) : SkillOutcome
}

/** Дополнения к плану на день: погода и события календаря. */
data class AgendaExtras(val weather: String? = null, val events: List<String> = emptyList(), val birthdays: List<String> = emptyList())

/** Текстовый запрос к облачному AI (если подключён): system, user, maxTokens → ответ. */
typealias SkillAi = suspend (system: String, user: String, maxTokens: Int) -> String?

/**
 * «Живые» навыки Нова: погода, курсы, новости, справка, сообщения, экран, контакты, календарь,
 * радио, «найди телефон», таймеры, места, имя пользователя, игры и сказки.
 */
class Skills(
    internal val host: SkillHost = NoSkillHost,
    http: HttpClient? = null,
    internal val time: TimeSource,
    memory: ai.nova.core.domain.MemoryRepository? = null,
) {
    internal val weatherService = http?.let(::WeatherService)
    internal val ratesService = http?.let(::RatesService)
    internal val newsService = http?.let(::NewsService)
    internal val wikiService = http?.let(::WikiService)
    internal val webRecipes = http?.let(::WebRecipeSearch)
    internal val radioCatalog = RadioCatalog(http)
    internal val musicSearch = MusicSearch(http)
    internal val reverseGeo = http?.let(::ReverseGeoService)
    /** Покупки на маркетплейсах: понимание просьбы, подборка и корзина. Память — общая, категория «покупки». */
    internal val shopping = ShoppingSkills(host, memory?.let { ai.nova.core.shopping.ShoppingProfile(it) }, time)

    /** Идёт игра — реплики уходят в неё. */
    var game: Game? = null
        private set
    /** Когда играли в последний раз: после сброса игра не идёт, но «сдаюсь» всё ещё осмысленно. */
    internal var lastGameAt: java.time.Instant = java.time.Instant.EPOCH

    /**
     * Игра была недавно. По этому признаку движок заканчивает игру по явному «сдаюсь»,
     * даже если её состояние уже потеряно (перезапуск, сброс навыка), — иначе фразу подхватит модель
     * и просто продолжит игру из истории разговора.
     */
    val playedRecently: Boolean
        get() = game != null || Duration.between(lastGameAt, time.now()) < GAME_MEMORY

    /** Игру закрыли по «сдаюсь»: больше не считаем, что игра только что шла. */
    fun forgetGame() {
        game = null
        awaitGameChoice = false
        lastGameAt = java.time.Instant.EPOCH
    }
    internal var awaitGameChoice = false
    internal var awaitCity: WeatherQuery? = null
    /** «Включи музыку»: спросили, в каком приложении включить, — ждём название. */
    internal var awaitMusicApp: List<MusicApp> = emptyList()
    /** Ждём приложение, но песня уже названа: после ответа включаем именно её, а не «что-нибудь». */
    internal var awaitMusicQuery: String? = null
    /** Какую песню только что искали: «включи в Яндекс Музыке» после подсказки включает именно её. */
    internal var lastMusicQuery: String? = null
    internal var lastMusicAt: java.time.Instant = java.time.Instant.EPOCH
    internal var lastNews: List<NewsService.Item> = emptyList()
    internal var newsShown = 0
    internal var lastNewsTitle = "Новости"
    internal var replyTarget: IncomingMessage? = null
    /** После «где я»: адрес, координаты и когда спросили — чтобы вызвать помощь или передать адрес близкому. */
    internal var helpPlace: HelpPlace? = null
    /** Спросили «Что ответить Маше?» — следующая фраза и есть ответ. */
    internal var awaitReply = false
    internal var stations: List<RadioStation> = emptyList()
    internal var stationIndex = 0
    internal var lastTale: String? = null
    internal var lastTaleRequest: Tales.Request? = null
    internal var lastFact: String? = null
    /** Последний «живой» ответ (погода, курс, новости, сказка) — для «а завтра?», «а евро?», «ещё». */
    internal var lastSkill: SkillCommand? = null
    internal var lastSkillAt = time.now()
    internal var lastTurn = time.now()

    /** Навык ждёт ответа — движок передаёт следующую фразу сюда. Ожидание не вечное: через 3 минуты молчания забываем. */
    val busy: Boolean get() {
        if (helpPlace?.let { Duration.between(it.at, time.now()) > PENDING_TTL } == true) helpPlace = null
        val waiting = game != null || awaitGameChoice || awaitCity != null || awaitReply || helpPlace != null ||
            awaitMusicApp.isNotEmpty() || shopping.awaiting
        if (waiting && Duration.between(lastTurn, time.now()) > PENDING_TTL) reset()
        return game != null || awaitGameChoice || awaitCity != null || awaitReply || helpPlace != null ||
            awaitMusicApp.isNotEmpty() || awaitMusicQuery != null || shopping.awaiting
    }

    /** Экран погас: забываем, кому отвечали, — игра и прочее остаются. */
    fun forgetPrivate() { replyTarget = null; awaitReply = false; helpPlace = null }

    fun reset() {
        game = null; awaitGameChoice = false; awaitCity = null; replyTarget = null; awaitReply = false; helpPlace = null
        awaitMusicApp = emptyList()
        awaitMusicQuery = null
        shopping.reset()
    }

    /**
     * Фраза, пока навык ждёт ответа, — это новая команда, а не ход в игре или название города?
     * «запиши расход 300» во время «Угадай число» — расход, а не число 300.
     */
    fun interruptedBy(text: String, cfg: AssistantSettings, isCommand: (String) -> Boolean): Boolean {
        if (!busy) return false
        val t = SkillPhrases.norm(text)
        // После «где я» ответ про помощь — это ответ, а не новая команда.
        if (helpPlace != null && (HELP_REPLY.containsMatchIn(t) || LocalCommandParser.isNo(t))) return false
        if (game == null && (LocalCommandParser.isDialogEnd(t) || LocalCommandParser.isNo(t) || t in setOf("спасибо", "не надо", "отмена", "отмени"))) return true
        if (t.split(' ').size < 2) return false
        // Текст ответа («буду через 10 минут») похож на команду, но это ответ: прерывает только явный навык.
        if (awaitReply) return SkillPhrases.parse(text, time.today(), cfg.assistantName).let { it != null && it !is SkillCommand.StartGame }
        return when (val cmd = SkillPhrases.parse(text, time.today(), cfg.assistantName)) {
            null -> isCommand(text)
            is SkillCommand.StartGame -> false
            else -> cmd !is SkillCommand.Weather || awaitCity == null
        }
    }

    /** Понимает ли навык фразу (для выбора варианта распознавания). */
    fun recognizes(text: String, name: String): Boolean = SkillPhrases.parse(text, time.today(), name) != null

    suspend fun handle(text: String, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? = handle(text, cfg, ai, parsed = null)

    internal suspend fun handle(text: String, cfg: AssistantSettings, ai: SkillAi?, parsed: SkillCommand?): SkillOutcome? {
        try {
            lastTurn = time.now()
            if (parsed == null) continuation(text, cfg, ai)?.let { return it }
            // Играет радио: «дальше», «переключи» — следующая станция из того же списка, что и «следующая станция».
            if (host.radioPlaying() && RADIO_NEXT.containsMatchIn(SkillPhrases.norm(text))) return radioNext()
            var cmd = parsed ?: SkillPhrases.parse(text, time.today(), cfg.assistantName) ?: return null
            // Деньги — только если помощник отдал сводку и знает ответ; иначе фразу разберут
            // другие навыки или сама Нова (её траты).
            if (cmd is SkillCommand.Finance) {
                finance(cmd, cfg)?.let { return it }
                cmd = SkillPhrases.parse(text, time.today(), cfg.assistantName, money = false) ?: return null
            }
            val policy = cfg.lockPolicy ?: if (cfg.locked) LockPolicy.SAFE else null
            if (cfg.locked && private(cmd)) {
                return SkillOutcome.Say("Разблокируйте телефон — ${privateWhat(cmd)} без разблокировки не показываю.")
            }
            if (policy != null && !policy.allowsSkill(access(cmd))) {
                return SkillOutcome.Say("Разблокируйте телефон — это без разблокировки не разрешено (меняется в настройках Нова).")
            }
            val out = execute(cmd, cfg, ai)
            if (cmd is SkillCommand.Weather || cmd is SkillCommand.Rates || cmd is SkillCommand.News || cmd is SkillCommand.Tale) {
                lastSkill = cmd; lastSkillAt = time.now()
            }
            return if (out is SkillOutcome.Say && private(cmd)) out.copy(sensitive = true) else out
        } catch (e: CancellationException) {
            throw e
        } catch (e: NeedsPermission) {
            return SkillOutcome.Say(permissionText(e.permission, cfg.assistantName), permission = e.permission)
        } catch (e: InfoUnavailable) {
            return SkillOutcome.Say("Не получилось узнать: ${e.message}. Проверьте интернет и спросите ещё раз.")
        } catch (e: Exception) {
            Logger.w(TAG, "Навык не сработал", e)
            return SkillOutcome.Say("Не получилось: ${e.message ?: "ошибка"}. Попробуйте ещё раз.")
        }
    }

    // ------------------------------------------------------------------ Живой диалог: уточнения и «ещё»

    internal fun recentSkill(): SkillCommand? = lastSkill?.takeIf { Duration.between(lastSkillAt, time.now()) <= PENDING_TTL }

    /**
     * Уточнение к последнему ответу: «а завтра?», «а в Казани?», «а на выходных?» после погоды,
     * «а евро?» после курса, «а спорт?» после новостей. null — это не уточнение.
     */
    suspend fun followUp(text: String, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? {
        val last = recentSkill() ?: return null
        val t = SkillPhrases.norm(text)
        if (!FOLLOW_UP.containsMatchIn(t) || t.split(' ').size > 6) return null
        val body = t.replace(FOLLOW_UP, "").trim()
        if (body.isEmpty()) return null
        val cmd: SkillCommand = when (last) {
            is SkillCommand.Weather -> {
                val q = last.query
                val date = SkillPhrases.dayOf(body, time.today())
                val place = SkillPhrases.weatherPlace(body, text).takeIf { Regex("""(?:^|\s)(?:в|во)\s""").containsMatchIn(body) }
                val week = Regex("""на\s+(?:неделю|неделе|выходн|7 дней|семь дней)""").containsMatchIn(body)
                val now = Regex("""^(?:сегодня|сейчас)$""").containsMatchIn(body)
                if (date == null && place == null && !week && !now) return null
                SkillCommand.Weather(q.copy(
                    place = place ?: q.place,
                    date = if (now || week) null else date ?: q.date,
                    aspect = if (week) WeatherQuery.Aspect.WEEK else if (q.aspect == WeatherQuery.Aspect.WEEK) WeatherQuery.Aspect.GENERAL else q.aspect,
                ))
            }
            is SkillCommand.Rates -> {
                val codes = RatesService.codesIn(body).ifEmpty { return null }
                SkillCommand.Rates(last.query.copy(currencies = codes))
            }
            is SkillCommand.News -> when {
                // «а вторую?», «про третью новость» — подробности той, что уже прочитана.
                newsOrdinal(body) != null -> SkillCommand.NewsDetails(newsOrdinal(body))
                Regex("""спорт|футбол|хоккей""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.SPORT)
                Regex("""технолог|айти|гаджет""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.TECH)
                Regex("""наук|космос""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.SCIENCE)
                Regex("""эконом|финанс|бизнес""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.ECONOMY)
                Regex("""культур|кино|театр""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.CULTURE)
                Regex("""здоров|медицин""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.HEALTH)
                Regex("""главн|в мире|в стране""").containsMatchIn(body) -> SkillCommand.News(NewsTopic.MAIN)
                // «а про недвижимость?», «а про видеоигры?» — уточнение темы после ленты.
                else -> SkillPhrases.newsFollowUp(body) ?: return null
            }
            else -> return null
        }
        return handle(text, cfg, ai, parsed = cmd)
    }

    internal val ORDINAL_STEMS = listOf("перв", "втор", "трет", "четверт", "пят", "шест", "седьм", "восьм", "девят", "десят")

    /** «Ещё», «давай ещё», «дальше» — продолжение последнего ответа: следующие новости, другая сказка. */
    suspend fun more(text: String, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? {
        val t = SkillPhrases.norm(text)
        if (host.radioPlaying() && RADIO_NEXT.containsMatchIn(t)) return radioNext()
        if (!MORE.containsMatchIn(t)) return null
        return when (val last = recentSkill()) {
            is SkillCommand.News -> {
                val next = lastNews.drop(newsShown).take(5)
                val from = newsShown
                newsShown += next.size
                lastSkillAt = time.now()
                SkillOutcome.Say(NewsService.answer(lastNewsTitle, next, from = from))
            }
            is SkillCommand.Tale -> { lastSkillAt = time.now(); moreTale(cfg, ai) }
            else -> null
        }
    }

    /** «Расскажи ещё» после сказки: продолжаем ту же тему или рассказываем другую сказку. */
    internal suspend fun moreTale(cfg: AssistantSettings, ai: SkillAi?): SkillOutcome {
        val prev = lastTaleRequest
        val about = prev?.about
        // Если есть модель — просим именно продолжение истории про того же героя.
        if (ai != null && about != null) {
            val out = ai(
                "Ты добрая рассказчица сказок. Продолжи сказку про $about новым коротким эпизодом (2–4 предложения), " +
                    "сохрани героев и добрый тон, без страшных сцен. Только текст продолжения. ${cfg.persona.personality.skillStyle}",
                "Продолжение сказки про $about.",
                700,
            )
            if (!out.isNullOrBlank()) {
                lastTaleRequest = prev
                return SkillOutcome.Say(out.trim())
            }
        }
        // Без модели — другая сказка про того же героя, если такая есть в сборнике.
        if (about != null) {
            val same = Tales.related(about, lastTale)
            if (same.isNotEmpty()) {
                val t = same.random()
                lastTale = t.title
                lastTaleRequest = Tales.Request(about, false)
                return SkillOutcome.Say("«${t.title}». ${t.text}")
            }
        }
        return tale(Tales.Request(null, false), cfg, ai)
    }

    // ------------------------------------------------------------------ Продолжение разговора

    internal suspend fun continuation(text: String, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? {
        helpPlace?.let { h ->
            // Предложение помощи живёт недолго: через несколько минут адрес мог устареть.
            if (Duration.between(h.at, time.now()) > PENDING_TTL) helpPlace = null
            else help(h, text)?.let { return it }
        }
        if (awaitReply) {
            awaitReply = false
            val t = SkillPhrases.norm(text)
            if (LocalCommandParser.isNo(t) || t in setOf("отмена", "отмени", "не надо", "ничего", "не отвечай")) {
                replyTarget = null
                return SkillOutcome.Say("Хорошо, не отвечаю.")
            }
            if (cfg.locked) return SkillOutcome.Say("Разблокируйте телефон — сообщения без разблокировки не отправляю.")
            val body = text.trim().trimEnd('.').removePrefix("что ").trim()
            return replyMessage(SkillCommand.ReplyMessage(null, body, body))
        }
        game?.let { g ->
            val t = SkillPhrases.norm(text)
            // Явный выход и новая игра — не ход в игре.
            Game.parseStart(t)?.takeIf { it::class != g::class }?.let { return startGame(it) }
            lastGameAt = time.now()
            val turn = g.play(text, if (g is Game.Cities) weatherService?.let { w -> { name: String -> w.findPlace(name) != null } } else null)
            if (turn.over) game = null
            return SkillOutcome.Say(turn.text, followUp = !turn.over)
        }
        if (awaitGameChoice) {
            awaitGameChoice = false
            val t = SkillPhrases.norm(text)
            val g = Game.parseStart(t) ?: when {
                t.contains("город") -> Game.Cities()
                t.contains("числ") -> Game.GuessNumber()
                t.contains("загад") -> Game.Riddles()
                t.contains("виктор") || t.contains("вопрос") -> Game.Quiz()
                t.contains("слов") -> Game.GuessWord()
                LocalCommandParser.isYes(t) || t.contains("люб") || t.contains("сама") || t.contains("выбери") -> randomGame()
                else -> null
            }
            if (g != null) return startGame(g)
        }
        // «Какой размер?» / «На какую сумму?» — ответ уточняет поиск, а не начинает новый.
        if (shopping.awaiting) shopping.answer(text)?.let { return it }
        awaitCity?.let { q ->
            awaitCity = null
            val t = SkillPhrases.norm(text)
            if (t.split(' ').size <= 4 && LocalCommandParser.isNo(t).not()) {
                val city = text.trim().trimEnd('.', '!', '?').removePrefix("в ").removePrefix("В ").removePrefix("во ").removePrefix("Во ")
                return weather(q.copy(place = city), cfg)
            }
        }
        // Ответ на вопрос «в каком приложении» — короткая фраза, а не длинная команда.
        if (awaitMusicApp.isNotEmpty() && SkillPhrases.norm(text).split(' ').size <= 4) {
            val choices = awaitMusicApp
            val t = SkillPhrases.norm(text)
            if (LocalCommandParser.isNo(t)) {
                awaitMusicApp = emptyList()
                awaitMusicQuery = null
                return SkillOutcome.Say("Хорошо, музыку не включаю.")
            }
            val app = SkillPhrases.musicApp(t) ?: choices.firstOrNull { t.contains(SkillPhrases.norm(it.title)) }
            if (app != null) {
                awaitMusicApp = emptyList()
                return playInChosen(app)
            }
            // Первое приложение из списка — если назвали просто «первое» / «давай яндекс».
            if (t == "первое" || t == "первый" || t == "любое") {
                awaitMusicApp = emptyList()
                return playInChosen(choices.first())
            }
        }
        return null
    }

    /**
     * Ответ на «нужна помощь» после «где я»: скорая, звонок близкому или сообщение с адресом.
     * Возвращает null, если фраза к помощи не относится — её разберут другие навыки.
     */
    internal suspend fun help(h: HelpPlace, text: String): SkillOutcome? {
        val t = SkillPhrases.norm(text)
        if (LocalCommandParser.isNo(t) || NO_HELP.containsMatchIn(t)) {
            helpPlace = null
            return SkillOutcome.Say("Хорошо. Если понадобится — скажите «где я» ещё раз.")
        }
        if (AMBULANCE.containsMatchIn(t)) {
            helpPlace = null
            // Адрес говорим до звонка: диспетчер спросит его первым, а руки могут быть заняты.
            return SkillOutcome.Run(
                AssistantPlan(
                    reply = "",
                    preface = "Вызываю скорую — 103. Если не отвечают, наберите 112. Диспетчеру скажите: ${h.address}, координаты ${h.coords}.",
                    actions = listOf(AssistantAction.Device(DeviceCommand.Call("103"))),
                ),
            )
        }
        val call = Regex("""^(?:позвони|набери|соедини(?:сь)? с|звонок)\s+(?:в\s+|на\s+|номер\s+)?(.+)$""").find(t)
        val message = Regex("""^(?:напиши|отправь|скинь|пошли|передай|сообщи)\s+(?:сообщение\s+|смс\s+|эсэмэску\s+)?(?:в\s+|на\s+)?(.+)$""").find(t)
        if (call == null && message == null) return null
        val who = (call ?: message)!!.groupValues[1]
            .substringBefore(',').substringBefore(" что ").trim()
        if (who.isBlank()) return SkillOutcome.Say("Кому? Скажите, например: «позвони маме».", followUp = true)
        helpPlace = null
        if (call != null) {
            return SkillOutcome.Run(AssistantPlan(reply = "", actions = listOf(AssistantAction.Device(DeviceCommand.Call(who)))))
        }
        val body = "Я здесь: ${h.address}. Координаты: ${h.coords}."
        return SkillOutcome.Run(
            AssistantPlan(
                reply = "",
                preface = "Пишу $who: «$body»",
                actions = listOf(AssistantAction.Device(DeviceCommand.Message(who, body))),
            ),
        )
    }

    /**
     * Новость из последней ленты по словам из фразы: «подробнее про сухогруз».
     * Совпадает, если хотя бы одно слово длиннее трёх букв встречается в заголовке.
     */
    internal fun findNews(about: String): Int? {
        fun stems(s: String) = s.lowercase().replace('ё', 'е').split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length > 3 && !it.startsWith("новост") && !it.startsWith("подробн") }
            .map { it.take(maxOf(4, it.length - 2)) }
        val words = stems(about)
        if (words.isEmpty()) return null
        val exact = lastNews.indexOfFirst { item -> stems(item.title).any { w -> words.any { it.startsWith(w) || w.startsWith(it) } } }
        if (exact >= 0) return exact
        // Порядковый номер словом («второй») уже разобран парсером, здесь только совпадение по смыслу.
        return null
    }

    // ------------------------------------------------------------------ Выполнение

    internal fun private(cmd: SkillCommand) = cmd is SkillCommand.ReadMessages || cmd is SkillCommand.ReplyMessage || cmd is SkillCommand.Screen ||
        cmd is SkillCommand.ContactNumber || cmd is SkillCommand.Calendar || cmd is SkillCommand.ListPlaces || cmd is SkillCommand.SavePlace ||
        cmd is SkillCommand.Finance || cmd is SkillCommand.WhereAmI

    /** Что можно на экране блокировки: см. [LockPolicy.allowsSkill]. */
    internal fun access(cmd: SkillCommand): SkillAccess = when (cmd) {
        is SkillCommand.Weather -> if (cmd.query.place == "дом") SkillAccess.VIEW else SkillAccess.PUBLIC
        is SkillCommand.Rates, is SkillCommand.News, is SkillCommand.Fact, is SkillCommand.StartGame, is SkillCommand.Tale,
        is SkillCommand.Almanac, is SkillCommand.FactOfDay -> SkillAccess.PUBLIC
        // Найденную статью можно прочитать на блокировке, но сохранять заметку — как любую запись.
        is SkillCommand.FindArticle -> if (cmd.save) SkillAccess.CREATE else SkillAccess.PUBLIC
        // Готовит сообщение человеку — как «напиши Маше».
        is SkillCommand.Greet -> SkillAccess.PRIVATE
        // Подробности новости — это открытые новости, не личные данные: читаем и на блокировке.
        is SkillCommand.NewsDetails -> SkillAccess.PUBLIC
        SkillCommand.AskName, SkillCommand.AskAge, SkillCommand.ModelInfo -> SkillAccess.VIEW
        is SkillCommand.SetName, is SkillCommand.SetCity, is SkillCommand.PlaceRemind,
        is SkillCommand.SetBirthday, is SkillCommand.SetAge -> SkillAccess.CREATE
        is SkillCommand.RadioPlay, SkillCommand.RadioStop, SkillCommand.RadioNext, is SkillCommand.MusicPlay,
        is SkillCommand.MusicText, is SkillCommand.MusicLike, SkillCommand.FindPhone,
        SkillCommand.TimersLeft, is SkillCommand.TimersCancel, is SkillCommand.TimersExtend -> SkillAccess.DEVICE
        SkillCommand.AskName -> SkillAccess.VIEW
        // Адрес — личное: на заблокированном экране не называем.
        SkillCommand.WhereAmI -> SkillAccess.PRIVATE
        is SkillCommand.ReadMessages, is SkillCommand.ReplyMessage, is SkillCommand.Screen, is SkillCommand.ContactNumber,
        is SkillCommand.Calendar, SkillCommand.ListPlaces, is SkillCommand.SavePlace, is SkillCommand.Finance -> SkillAccess.PRIVATE
        // Поиск товара — чтение чужого каталога; корзина меняет данные на площадке — как действие устройства.
        is SkillCommand.Shopping -> SkillAccess.VIEW
        is SkillCommand.ShoppingCart -> SkillAccess.DEVICE
        is SkillCommand.ShoppingMemory -> SkillAccess.VIEW
        // Отслеживание — свои данные на устройстве: смотреть можно, менять — как любую запись.
        SkillCommand.ProductWatchList -> SkillAccess.VIEW
        is SkillCommand.ProductWatchStart, is SkillCommand.ProductWatchStop -> SkillAccess.CREATE
    }

    internal fun privateWhat(cmd: SkillCommand) = when (cmd) {
        is SkillCommand.ReadMessages, is SkillCommand.ReplyMessage -> "сообщения"
        is SkillCommand.Screen -> "содержимое экрана"
        is SkillCommand.ContactNumber -> "контакты"
        is SkillCommand.Calendar -> "календарь"
        is SkillCommand.Finance -> "деньги"
        SkillCommand.WhereAmI -> "ваш адрес"
        else -> "места"
    }

    internal suspend fun execute(cmd: SkillCommand, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome? {
        return when (cmd) {
        is SkillCommand.Weather -> runWeather(cmd, cfg, ai)
        is SkillCommand.MusicText -> runMusicText(cmd, cfg, ai)
        is SkillCommand.MusicLike -> runMusicLike(cmd, cfg, ai)
        is SkillCommand.Rates -> runRates(cmd, cfg, ai)
        is SkillCommand.News -> runNews(cmd, cfg, ai)
        // «Расскажи подробнее о второй» — читаем суть, а ссылку оставляем в чате: её можно открыть позже.
        is SkillCommand.NewsDetails -> runNewsDetails(cmd, cfg, ai)
        is SkillCommand.Fact -> runFact(cmd, cfg, ai)
        is SkillCommand.FindArticle -> runFindArticle(cmd, cfg, ai)
        is SkillCommand.ReadMessages -> runReadMessages(cmd, cfg, ai)
        is SkillCommand.ReplyMessage -> runReplyMessage(cmd, cfg, ai)
        is SkillCommand.Screen -> runScreen(cmd, cfg, ai)
        is SkillCommand.ContactNumber -> runContactNumber(cmd, cfg, ai)
        is SkillCommand.Calendar -> runCalendar(cmd, cfg, ai)
        is SkillCommand.RadioPlay -> runRadioPlay(cmd, cfg, ai)
        is SkillCommand.MusicPlay -> runMusicPlay(cmd, cfg, ai)
        is SkillCommand.RadioStop -> runRadioStop(cmd, cfg, ai)
        is SkillCommand.RadioNext -> runRadioNext(cmd, cfg, ai)
        is SkillCommand.WhereAmI -> runWhereAmI(cmd, cfg, ai)
        is SkillCommand.FindPhone -> runFindPhone(cmd, cfg, ai)
        is SkillCommand.TimersLeft -> runTimersLeft(cmd, cfg, ai)
        is SkillCommand.TimersCancel -> runTimersCancel(cmd, cfg, ai)
        is SkillCommand.TimersExtend -> runTimersExtend(cmd, cfg, ai)
        is SkillCommand.SavePlace -> runSavePlace(cmd, cfg, ai)
        is SkillCommand.PlaceRemind -> runPlaceRemind(cmd, cfg, ai)
        is SkillCommand.ListPlaces -> runListPlaces(cmd, cfg, ai)
        is SkillCommand.SetName -> {
            host.setUserName(cmd.name)
            SkillOutcome.Say("Приятно познакомиться, ${cmd.name}! Буду так вас называть.")
        }
        SkillCommand.AskName -> SkillOutcome.Say(cfg.userName?.let { "Вас зовут $it." } ?: "Вы ещё не сказали, как вас зовут. Скажите: «называй меня …».")
        is SkillCommand.SetBirthday -> {
            host.setBirthday(cmd.birthday)
            val age = cmd.birthday.age(time.today())
            SkillOutcome.Say(
                "Запомнила день рождения: ${cmd.birthday.text()}." +
                    (age?.let { " Вам ${it} ${RuFormat.count(it, "год", "года", "лет")}." } ?: ""),
            )
        }
        is SkillCommand.SetAge -> {
            host.setAgeYears(cmd.years)
            SkillOutcome.Say("Запомнила: вам ${cmd.years} ${RuFormat.count(cmd.years, "год", "года", "лет")}.")
        }
        SkillCommand.AskAge -> {
            val today = time.today()
            val age = cfg.birthday?.age(today) ?: cfg.ageYears
            val born = cfg.birthday
            SkillOutcome.Say(
                when {
                    born != null && age != null -> "Ваш день рождения — ${born.text()}, вам $age ${RuFormat.count(age, "год", "года", "лет")}."
                    born != null -> "Ваш день рождения — ${born.text()}."
                    age != null -> "Вам $age ${RuFormat.count(age, "год", "года", "лет")}."
                    else -> "Дату рождения я пока не знаю. Скажите: «мой день рождения 5 мая 1990» или «мне 35 лет»."
                },
            )
        }
        // «Какая модель сейчас используется» — ответ о настройках, а не словарная статья о слове «модель».
        SkillCommand.ModelInfo -> SkillOutcome.Say(
            host.modelInfo() ?: "Сейчас я отвечаю на устройстве без модели. Подключите Облако Нова или локальную модель в настройках AI.",
        )
        is SkillCommand.SetCity -> {
            val resolved = orNull { weatherService?.findPlace(cmd.city)?.name } ?: cmd.city
            host.setCity(resolved)
            SkillOutcome.Say("Запомнила: ваш город — $resolved. Буду говорить погоду для него, если геолокация выключена.")
        }
        is SkillCommand.StartGame -> cmd.game?.let { startGame(it) } ?: askGame()
        is SkillCommand.Tale -> tale(cmd.request, cfg, ai)
        is SkillCommand.Almanac -> runAlmanac(cmd, cfg, ai)
        // Поздравление пишет облачный AI; без него — готовые шаблоны (офлайн-модель думает долго).
        is SkillCommand.Greet -> runGreet(cmd, cfg, ai)
        is SkillCommand.Finance -> finance(cmd, cfg)
        is SkillCommand.Shopping -> shopping.search(cmd.query)
        is SkillCommand.ShoppingCart -> shopping.cart(cmd.text)
        is SkillCommand.ShoppingMemory -> shopping.memory(cmd.forget)
        is SkillCommand.ProductWatchStart -> shopping.watch(cmd.query)
        is SkillCommand.ProductWatchList -> shopping.watches()
        is SkillCommand.ProductWatchStop -> shopping.watchStop(cmd.text)
        is SkillCommand.FactOfDay -> runFactOfDay(cmd, cfg, ai)
        }
    }

    /**
     * Рецепт блюда: своя книга рецептов (работает без интернета), затем статья Википедии/Викиучебника.
     * null — ни книги, ни статьи (или нет сети).
     */
    suspend fun recipe(dish: String): KitchenRecipe? {
        Cuisine.book(dish)?.let { return it }
        val wiki = wikiService
        val web = webRecipes
        if (wiki == null && web == null) return null
        // Википедия/Викиучебник и поиск по рецептным сайтам идут параллельно: что первым дало
        // полноценный рецепт — то и показываем. Не ждём медленный источник, если быстрый уже ответил.
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.coroutineScope {
            val result = kotlinx.coroutines.CompletableDeferred<KitchenRecipe?>()
            val left = java.util.concurrent.atomic.AtomicInteger(2)
            fun finish(r: KitchenRecipe?) {
                if (r != null) result.complete(r)
                else if (left.decrementAndGet() == 0) result.complete(null)
            }
            val jobs = listOf(
                launch {
                    val r = orNull { kotlinx.coroutines.withTimeoutOrNull(RECIPE_WEB_TIMEOUT_MS) { web?.find(dish) } }
                    finish(r)
                },
                launch {
                    val r = orNull {
                        kotlinx.coroutines.withTimeoutOrNull(RECIPE_WIKI_TIMEOUT_MS) {
                            wiki?.recipe(dish)?.let { article -> Cuisine.fromText(article.title, article.extract) }
                        }
                    }
                    finish(r)
                },
            )
            val found = kotlinx.coroutines.withTimeoutOrNull(RECIPE_TIMEOUT_MS) { result.await() }
            jobs.forEach { it.cancel() }
            found
            }
        }
    }

    /** Как runCatching, но отмену корутины не глотает. */
    internal inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    internal fun offline(what: String) = SkillOutcome.Say("Чтобы узнать $what, нужен интернет.")

    /** Ответ по сводке Финансового помощника; null — сводки нет или она не знает ответа. */
    internal suspend fun finance(cmd: SkillCommand.Finance, cfg: AssistantSettings): SkillOutcome? {
        val summary = FinanceSummary.parse(orNull { host.financeSummary() }) ?: return null
        if (cfg.locked) return SkillOutcome.Say("Разблокируйте телефон — про деньги без разблокировки не рассказываю.")
        val pending = orNull { host.financePending(summary.updatedAt) }.orEmpty()
        val text = FinanceAnswers.answer(summary, cmd.ask, cmd.subject, pending, time.today(), time.zone()) ?: return null
        return SkillOutcome.Say(text, sensitive = true)
    }

    internal fun askGame(): SkillOutcome {
        awaitGameChoice = true
        return SkillOutcome.Say("Давайте! Могу сыграть в «Города», «Угадай число», викторину, «Угадай слово» или загадать загадку. Во что играем?", followUp = true)
    }

    internal fun startGame(g: Game): SkillOutcome {
        game = g
        lastGameAt = time.now()
        awaitGameChoice = false
        return SkillOutcome.Say(g.start(), followUp = true)
    }

    // ------------------------------------------------------------------ Погода

    internal val FOLLOW_UP = Regex("""^(?:а|и|ну а|а если|а как)\s+(?:насчет\s+|на счет\s+|что\s+)?""")
    internal val MORE = Regex(
        """^(?:а\s+)?(?:(?:расскажи|расскажите|скажи|скажите|давай|давайте|ну|пожалуйста)\s+)*""" +
            """(?:ещ[её]|еще|дальше|следующие|другую|другие)(?:\s+(?:одну|один|новости|сказку|историю|рассказ|разок|пожалуйста|давай|мне|нам))*$""",
    )
    internal val RADIO_NEXT = Regex("""^(?:дальше|следующ\S*|переключи|другую|другая|давай другую|не то)(?:\s+(?:станци\S*|волн\S*|радио))?$""")

    internal fun pretty(s: String): String = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    // ------------------------------------------------------------------ Поздравления

    internal suspend fun tale(r: Tales.Request, cfg: AssistantSettings, ai: SkillAi?): SkillOutcome {
        lastTaleRequest = r
        val about = r.about
        val known = Tales.find(about)
        // «придумай сказку» и «сказку про кого-то, кого нет в сборнике» — сочиняем с AI.
        if (r.invent || (about != null && known == null)) {
            val subject = about ?: "доброго котёнка"
            val out = ai?.invoke(taleSystem(cfg, r.long), "Сказка про $subject.", if (r.long) 1600 else 900)
            if (!out.isNullOrBlank()) return SkillOutcome.Say(out.trim())
            // Раньше здесь молча подставлялась случайная сказка: «сказку про кота» превращалось в «Колобка».
            if (about != null && !r.invent) return SkillOutcome.Say(noTale(about))
            val t = Tales.random(lastTale)
            lastTale = t.title
            return SkillOutcome.Say("Придумывать сказки я умею с облачным AI. А пока — «${t.title}». ${t.text}")
        }
        // Просили подлиннее — с облачным AI расскажем развёрнуто, без него честно предупредим.
        if (r.long) {
            val out = ai?.invoke(taleSystem(cfg, true), if (about != null) "Сказка про $about." else "Сказка.", 1600)
            if (!out.isNullOrBlank()) return SkillOutcome.Say(out.trim())
        }
        val t = known ?: Tales.random(lastTale)
        lastTale = t.title
        val longNote = if (r.long) "\n\nЭто короткий пересказ. Сказку подлиннее расскажу, когда подключите облачный AI." else ""
        return SkillOutcome.Say("«${t.title}». ${t.text}$longNote")
    }

    internal fun taleSystem(cfg: AssistantSettings, long: Boolean): String =
        "Ты добрая рассказчица сказок для детей. Сочини ${if (long) "сказку подлиннее (250–400 слов)" else "короткую добрую сказку"} на русском " +
            "без страшных сцен, с хорошим концом. Только текст сказки, начни с названия в кавычках. ${cfg.persona.personality.skillStyle}"

    /** Сказки про такого героя нет, а придумывать без AI нечем: говорим прямо и предлагаем, что есть. */
    internal fun noTale(about: String): String =
        "Сказки про $about у меня нет: такую я придумаю, когда подключите облачный AI. " +
            "А из народных знаю: ${Tales.ALL.joinToString(", ") { it.title }}. Рассказать одну из них?"

    /** Адрес, координаты и время вопроса «где я». */
    internal data class HelpPlace(val address: String, val coords: String, val at: java.time.Instant)

    companion object {
        private const val TAG = "Skills"
        /** Поиск рецепта в интернете: не держим голосовой ответ дольше нескольких секунд. */
        private const val RECIPE_TIMEOUT_MS = 6_000L
        private const val RECIPE_WEB_TIMEOUT_MS = 5_500L
        private const val RECIPE_WIKI_TIMEOUT_MS = 3_500L
        internal val PENDING_TTL: Duration = Duration.ofMinutes(3)
        /** Сколько после игры «сдаюсь» ещё считается отказом от игры, а не обычной фразой. */
        internal val GAME_MEMORY: Duration = Duration.ofMinutes(30)
        /** Сколько помним найденную песню, чтобы «включи в Яндексе» включило именно её. */
        internal val MUSIC_MEMORY: Duration = Duration.ofMinutes(15)
        /** «Вызови скорую», «мне плохо», «нужен врач» — звоним 103. */
        internal val AMBULANCE = Regex("""(?:скор|неотлож|врач|доктор|фельдшер|реанимац|спасател|мне\s+плохо|плохо\s+мне|103|112|03\b)""")
        /** Что считается ответом на предложение помощи: «позвони маме», «напиши сыну», «вызови скорую», «нет». */
        internal val HELP_REPLY = Regex("""^(?:позвони|набери|соедини|звонок|напиши|отправь|скинь|пошли|передай|сообщи|вызови|скор|неотлож|врач|доктор|фельдшер|спас|помог)""")
        internal val NO_HELP = Regex("""^(?:нет|не\s+надо|не\s+нужно|спасибо|ничего|всё\s+хорошо|все\s+хорошо)$""")

        fun permissionText(p: Permission, name: String): String = when (p) {
            Permission.LOCATION -> "Чтобы знать, где вы, разрешите $name доступ к геолокации."
            Permission.BACKGROUND_LOCATION -> "Для напоминаний по месту разрешите геолокацию «Всегда» — иначе $name не узнает, что вы пришли."
            Permission.NOTIFICATIONS_ACCESS -> "Чтобы читать и отвечать на сообщения, разрешите $name доступ к уведомлениям — открываю настройки."
            Permission.CONTACTS -> "Разрешите $name доступ к контактам."
            Permission.CALENDAR -> "Разрешите $name доступ к календарю."
            Permission.ACCESSIBILITY -> "Чтобы видеть текст на экране, включите $name в «Спецвозможностях» — открываю настройки."
        }

        fun placeTitle(p: String) = when (p) { "дом" -> "ваш дом"; "работа" -> "ваша работа"; else -> p }
        fun placeWhen(p: String) = when (p) { "дом" -> "дома"; "работа" -> "на работе"; "дача" -> "на даче"; "спортзал" -> "в спортзале"; "школа" -> "в школе"; "магазин" -> "в магазине"; else -> "в «$p»" }
        fun placeFrom(p: String) = when (p) { "дом" -> "из дома"; "работа" -> "с работы"; "дача" -> "с дачи"; "школа" -> "из школы"; else -> "из «$p»" }
        fun placeSave(p: String) = when (p) { "дом" -> "мой дом"; "работа" -> "моя работа"; "дача" -> "моя дача"; else -> "мой $p" }

        fun durationText(d: Duration): String {
            val s = d.seconds.coerceAtLeast(0)
            val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
            val parts = ArrayList<String>()
            if (h > 0) parts += "$h ${RuFormat.plural(h, "час", "часа", "часов")}"
            if (m > 0) parts += "$m ${RuFormat.plural(m, "минута", "минуты", "минут")}"
            if (h == 0L && (sec > 0 || parts.isEmpty())) parts += "$sec ${RuFormat.plural(sec, "секунда", "секунды", "секунд")}"
            return parts.joinToString(" ")
        }

        /** «+79161234567» → «+7 916 123-45-67» — удобно и прочитать, и продиктовать. */
        fun spacedPhone(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return when {
                digits.length == 11 && (digits[0] == '7' || digits[0] == '8') -> "${if (raw.trim().startsWith("+")) "+" else ""}${digits[0]} ${digits.substring(1, 4)} ${digits.substring(4, 7)}-${digits.substring(7, 9)}-${digits.substring(9)}"
                else -> raw.trim()
            }
        }
    }
}
