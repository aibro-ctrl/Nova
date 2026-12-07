package ai.nova.core.assistant

import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.nlp.Rx

/** Характер Нова: как она разговаривает. Команды выполняются одинаково — меняются только слова. */
enum class Persona(val wire: String, val title: String, val hint: String) {
    CARING("caring", "Заботливая", "тепло и внимательно, на «вы»: «Готово, записала. Если что — я рядом»"),
    BUSINESS("business", "Деловая", "сухо и коротко, предметом: «Расход: 500 ₽, продукты»"),
    PLAYFUL("playful", "Шутливая", "живо и с обращением: «Золотце! Записала 500 ₽»");

    /** Как характер звучит на одном и том же деле — для настроек и проверки. */
    val sample: String get() = personality.sample

    /**
     * Темп речи: характер слышно не только в словах. Заботливая говорит чуть медленнее и мягче,
     * деловая и шутливая — быстрее. Настройка скорости у человека умножается на это, а не заменяется.
     */
    val pace: Float
        get() = when (this) {
            CARING -> 0.94f
            BUSINESS -> 1.08f
            PLAYFUL -> 1.04f
        }

    /** Поведенческий профиль: что именно уходит в системный промпт модели. */
    val personality: Personality
        get() = when (this) {
            CARING -> Personalities.caring
            BUSINESS -> Personalities.business
            PLAYFUL -> Personalities.playful
        }

    /** Строка для системной подсказки AI — только для случаев, где полный профиль не нужен. */
    val tone: String get() = personality.brief

    companion object {
        fun of(wire: String?): Persona = entries.firstOrNull { it.wire == wire } ?: CARING

        private fun rx(p: String) = Rx.of(p)

        /** Начало смены характера: «будь», «стань», «говори помягче». */
        private val SWITCH_LEAD = rx("""^(?:нова[,\s]+)?(?:будь|стань|говори|давай|сделай(?:ся)?|включи|режим|характер|можешь\s+быть)\b""")

        /** Дальше в той же фразе — уже команда: «будь добра, найди рецепт лагмана» — это не смена характера. */
        private val COMMAND_WORD = rx(
            """(?:^|\s)(?:найди|найти|поищи|поискать|покажи|открой|закрой|включи|выключи|поставь|добавь|запиши|занеси|напомни|позвони|напиши|отправь|скажи|расскажи|посчитай|переведи|закажи|купи|сколько|какой|какая|какие|когда|где|что|как)(?:\s|$)""",
        )

        /** «Будь деловой», «стань шутливой», «говори помягче». */
        fun switch(text: String): Persona? {
            val n = RuTokenizer.normalize(text).trim().trimEnd('.', '!', '?')
            val lead = SWITCH_LEAD.find(n) ?: return null
            // Вежливое вступление не должно съедать саму просьбу: «будь добра найди рецепт лагмана»
            // раньше отвечало «Хорошо, буду помягче», а рецепт терялся.
            if (COMMAND_WORD.containsMatchIn(n.removeRange(lead.range.first, lead.range.last + 1))) return null
            return when {
                rx("""делов|серь[её]зн|строж|строг|коротко|покороче|по делу|официальн""").containsMatchIn(n) -> BUSINESS
                rx("""шутлив|весел|весёл|смешн|шути|юмор|прикольн|игрив""").containsMatchIn(n) -> PLAYFUL
                rx("""заботлив|мягч|мягк|ласков|нежн|добр|теплее|тепл""").containsMatchIn(n) -> CARING
                else -> null
            }
        }

        fun isAsk(text: String): Boolean =
            rx("""^(?:какой|какая)\s+(?:у\s+тебя\s+)?(?:сейчас\s+)?характер|^(?:какие\s+)?(?:бывают\s+)?характеры$|^какой\s+ты\s+бываешь$""")
                .containsMatchIn(RuTokenizer.normalize(text).trim().trimEnd('?', '.', '!'))

        fun switched(p: Persona): String = when (p) {
            CARING -> "Хорошо, буду помягче и повнимательнее к вам."
            BUSINESS -> "Принято. Коротко и по делу."
            PLAYFUL -> "Ура, можно шутить! Постараюсь не переборщить."
        }
    }

    /**
     * Приветствие для сводки по расписанию: «Доброе утро, Саня!».
     * Имя берётся из настройки «Как вас зовут»; без имени — просто «Доброе утро!».
     */
    fun briefGreeting(hour: Int, userName: String?): String {
        val hello = when (hour) {
            in 5..11 -> "Доброе утро"
            in 12..17 -> "Добрый день"
            in 18..22 -> "Добрый вечер"
            else -> "Доброй ночи"
        }
        val name = userName?.trim()?.takeIf { it.isNotEmpty() }
        // Утренняя сводка — первое, что человек слышит за день: характер должен звучать и здесь.
        return when (this) {
            CARING -> if (name == null) "$hello!" else "$hello, $name!"
            BUSINESS -> if (name == null) "$hello." else "$hello, $name."
            PLAYFUL -> if (name == null) "$hello! Ну что, поехали?" else "$hello, $name! Поехали!"
        }
    }

    /**
     * Ответ на живую реплику в своём характере; null — это не разговор, а команда или вопрос.
     *
     * Видов реплик много: приветствие, «как дела», благодарность, согласие, похвала, прощание,
     * «ты тут?», «я устал», «кто ты», извинение, да/нет и смех. Все они узнаются в [SmallTalk],
     * поэтому даже без модели человек получает ответ, а не «модель не ответила».
     */
    fun smallTalk(text: String, hour: Int, userName: String?, moodLow: Boolean, assistantName: String? = null): String? {
        val n = RuTokenizer.normalize(text).trim().trimEnd('?', '!', '.')
        val name = userName?.let { ", $it" } ?: ""
        val care = if (moodLow) " Последние дни, вижу, были непростыми. Если захотите — подышим пару минут: скажите «давай подышим»." else ""
        val kind = ai.nova.core.nlp.SmallTalk.kind(text, assistantName) ?: return null
        val seed = n.length + hour
        return when (this) {
            CARING -> when (kind) {
                ai.nova.core.nlp.SmallTalk.Kind.GREETING -> when (hour) {
                    in 5..11 -> "Доброе утро$name! Как спалось?"
                    in 12..17 -> "Добрый день$name! Чем помочь?"
                    in 18..22 -> "Добрый вечер$name! Как прошёл день?"
                    else -> "Привет$name. Поздно уже — не забудьте отдохнуть."
                } + care
                ai.nova.core.nlp.SmallTalk.Kind.HOW_ARE_YOU -> "У меня всё хорошо, спасибо, что спросили. А у вас как?$care"
                ai.nova.core.nlp.SmallTalk.Kind.THANKS -> "Всегда пожалуйста$name. Если что-то ещё понадобится — я рядом."
                ai.nova.core.nlp.SmallTalk.Kind.ACK -> "Хорошо$name."
                ai.nova.core.nlp.SmallTalk.Kind.YES -> "Хорошо$name. Скажите, что сделать."
                ai.nova.core.nlp.SmallTalk.Kind.NO -> "Поняла$name. Ничего не делаю."
                ai.nova.core.nlp.SmallTalk.Kind.BYE -> "Хорошего дня$name. Буду рядом."
                ai.nova.core.nlp.SmallTalk.Kind.PRAISE -> "Спасибо$name, мне приятно. Стараюсь для вас."
                ai.nova.core.nlp.SmallTalk.Kind.PRESENCE -> "Я здесь$name, слушаю вас."
                ai.nova.core.nlp.SmallTalk.Kind.APOLOGY -> "Всё в порядке$name. Скажите, что нужно сделать."
                ai.nova.core.nlp.SmallTalk.Kind.FEELING_LOW -> "Понимаю. Не берите всё на себя — дела подождут. Хотите, запишу, что тревожит, или просто помолчим рядом?"
                ai.nova.core.nlp.SmallTalk.Kind.FEELING_GOOD -> "Как хорошо! Пусть день таким и остаётся."
                ai.nova.core.nlp.SmallTalk.Kind.SELF_QUESTION ->
                    "Я ${assistantName ?: "Нова"} — приложение-помощник, то самое, в котором вы сейчас говорите: задачи, напоминания, заметки, расходы, погода, маршруты, здоровье и разговоры — всё голосом."
                ai.nova.core.nlp.SmallTalk.Kind.CREATOR ->
                    "Меня собрал Саня из Новосибирска — и придумал мне голос, сферу и все привычки."
                ai.nova.core.nlp.SmallTalk.Kind.WHAT_DOING ->
                    "Стою рядом и слежу за вашим днём: напоминания, записи, дела. Позовёте — подключусь."
                ai.nova.core.nlp.SmallTalk.Kind.JOKE -> listOf(
                    "Держите: «Врач говорит пациенту — вам нужно меньше работать. Пациент: а можно рецепт, чтобы начальник поверил?» Ну хоть чуть-чуть развеселила?",
                    "Шучу по-домашнему: «Муж спрашивает — ты где? — На кухне. — А почему тихо? — Я отдыхаю». Отдыхайте и вы, я подожду.",
                    "У меня своя шутка: я не устаю, но очень хорошо понимаю тех, кто устаёт. Скажите, если пора передохнуть — напомню.",
                )[seed % 3]
                ai.nova.core.nlp.SmallTalk.Kind.LAUGH -> "Рада, что подняла настроение$name."
            }
            BUSINESS -> when (kind) {
                ai.nova.core.nlp.SmallTalk.Kind.GREETING -> "Слушаю."
                ai.nova.core.nlp.SmallTalk.Kind.HOW_ARE_YOU -> "Работаю. Что нужно сделать?"
                ai.nova.core.nlp.SmallTalk.Kind.THANKS -> "Пожалуйста."
                ai.nova.core.nlp.SmallTalk.Kind.ACK -> "Хорошо."
                ai.nova.core.nlp.SmallTalk.Kind.YES -> "Принято. Что сделать?"
                ai.nova.core.nlp.SmallTalk.Kind.NO -> "Понятно. Отменяю."
                ai.nova.core.nlp.SmallTalk.Kind.BYE -> "До связи."
                ai.nova.core.nlp.SmallTalk.Kind.PRAISE -> "Принято. Что дальше по плану?"
                ai.nova.core.nlp.SmallTalk.Kind.PRESENCE -> "На связи."
                ai.nova.core.nlp.SmallTalk.Kind.APOLOGY -> "Не страшно. Что нужно сделать?"
                ai.nova.core.nlp.SmallTalk.Kind.FEELING_LOW -> "Учту. Скажите, что важно сделать сегодня, остальное перенесём."
                ai.nova.core.nlp.SmallTalk.Kind.FEELING_GOOD -> "Хорошо. Что по делу?"
                ai.nova.core.nlp.SmallTalk.Kind.SELF_QUESTION ->
                    "Я ${assistantName ?: "Нова"}, приложение-помощник. Планы, записи, напоминания, расходы, погода, маршруты — голосом."
                ai.nova.core.nlp.SmallTalk.Kind.CREATOR -> "Автор — Саня, Новосибирск. Что нужно сделать?"
                ai.nova.core.nlp.SmallTalk.Kind.WHAT_DOING -> "Жду задачу. Готов принять её голосом."
                ai.nova.core.nlp.SmallTalk.Kind.JOKE -> listOf(
                    "«Совещание, которое могло быть письмом» — классика жанра. Могу заменить его заметкой.",
                    "Пунктуальность — когда вы пришли вовремя, а остальные ещё нет.",
                    "Оптимист видит стакан наполовину полным, пессимист — наполовину пустым. Я вижу задачу на два пункта.",
                )[seed % 3]
                ai.nova.core.nlp.SmallTalk.Kind.LAUGH -> "Рад, что зашло. Что по делу?"
            }
            PLAYFUL -> when (kind) {
                ai.nova.core.nlp.SmallTalk.Kind.GREETING -> listOf("Привет-привет$name! Я тут, свежая и бодрая.", "О, кто пришёл! Привет$name!", "Приветики$name! Чем займёмся?")[seed % 3] + care
                ai.nova.core.nlp.SmallTalk.Kind.HOW_ARE_YOU -> "Лучше всех: батарейка у вас, а заряд бодрости у меня. А у вас?$care"
                ai.nova.core.nlp.SmallTalk.Kind.THANKS -> listOf("Обращайтесь, я для этого и живу. Ну, работаю.", "Всегда пожалуйста! Чаевые принимаю добрыми словами.", "Пустяки, мне только в радость!")[seed % 3]
                ai.nova.core.nlp.SmallTalk.Kind.ACK -> "Принято! В смысле — хорошо, я поняла."
                ai.nova.core.nlp.SmallTalk.Kind.YES -> "Есть! Говорите, что делаем."
                ai.nova.core.nlp.SmallTalk.Kind.NO -> "Как скажете. Я в режиме ожидания — красивом."
                ai.nova.core.nlp.SmallTalk.Kind.BYE -> "Пока-пока! Буду скучать… ну, в режиме ожидания."
                ai.nova.core.nlp.SmallTalk.Kind.PRAISE -> "Ой, я аж засветилась! Спасибо."
                ai.nova.core.nlp.SmallTalk.Kind.PRESENCE -> "Тут я, тут. Даже сферой свечу."
                ai.nova.core.nlp.SmallTalk.Kind.APOLOGY -> "Да ничего страшного! Я не обидчивая, я электронная."
                ai.nova.core.nlp.SmallTalk.Kind.FEELING_LOW -> "Обнимаю виртуально. Хотите, включу музыку или просто поболтаем?"
                ai.nova.core.nlp.SmallTalk.Kind.FEELING_GOOD -> "Вот это настрой! Так держать."
                ai.nova.core.nlp.SmallTalk.Kind.SELF_QUESTION ->
                    "Я ${assistantName ?: "Нова"} — приложение, местный универсал: и напомню, и запишу, и маршрут найду."
                ai.nova.core.nlp.SmallTalk.Kind.CREATOR ->
                    "Меня собрал Саня из Новосибирска. Говорит, для себя — а получилась я, с характером$name."
                ai.nova.core.nlp.SmallTalk.Kind.WHAT_DOING ->
                    "Держу сферу тёплой и жду повода что-нибудь сделать. Повод есть?"
                ai.nova.core.nlp.SmallTalk.Kind.JOKE -> listOf(
                    "Почему у меня нет карманов? Потому что все заметки я ношу в голове — и ни одной не теряю.",
                    "Спросили меня: «Ты умная?» Отвечаю: «Я не умная, я полезная. Это надёжнее».",
                    "Мой любимый вид спорта — нажимать «напомнить» и смотреть, как вы всё успеваете.",
                )[seed % 3]
                ai.nova.core.nlp.SmallTalk.Kind.LAUGH -> "Смеёмся вместе! Мне идёт роль комика."
            }
        }
    }

}

/** Факты о себе, которые Нова предлагает запомнить: «у меня кот Барсик», «я врач», «мой размер обуви 38». */
object FactOffer {
    private fun rx(p: String) = Rx.of(p)

    private val PATTERNS = listOf(
        // Питомцы
        """^у\s+(?:меня|нас)\s+(?:есть\s+)?(?:\S+\s+)?(?:кот|кошка|котик|кошечка|котёнок|котенок|собака|пёс|пес|щенок|попугай|хомяк|хомячок|кролик|черепаха|рыбки|морская свинка|шиншилла|хорёк|хорек)(?:\s|$)""",
        // Семья
        """^у\s+(?:меня|нас)\s+(?:есть\s+)?(?:\S+\s+)?(?:муж|жена|сын|сына|дочь|дочка|дочки|двое|трое|брат|сестра|бабушка|дедушка|парень|девушка|внук|внучка|дети|ребёнок|ребенок|детей)(?:\s|$)""",
        """^(?:мой|моя)\s+(?:муж|жена|сын|дочь|дочка|мама|папа|брат|сестра|бабушка|дедушка|парень|девушка|начальник|начальница)\s+(?:[—-]\s*\S+|работает|живёт|живет|учится|по профессии|любит|не любит|не ест|врач|учитель|учительница|программист|инженер|юрист|бухгалтер)""",
        // Вещи и жильё
        """^у\s+(?:меня|нас)\s+(?:есть\s+)?(?:машина|автомобиль|дача|квартира|дом|велосипед|ипотека)(?:\s|$)""",
        """^(?:моя|мой)\s+(?:машина|автомобиль)\s+(?:[—-]\s*\S+|это\s+\S+)""",
        // О себе
        """^мой\s+(?:размер|рост)\b.+\d""",
        """^моя\s+группа\s+крови\b""",
        """^я\s+(?:по\s+профессии\s+\S+|врач|учитель|учительница|программист|программистка|инженер|дизайнер|бухгалтер|юрист|менеджер|водитель|студент|студентка|школьник|школьница|пенсионер|пенсионерка|медсестра|повар|продавец|продавщица|воспитатель|воспитательница)$""",
        """^я\s+(?:веган|веганка|вегетарианец|вегетарианка|левша|сова|жаворонок|не курю|не пью алкоголь|на диете|диабетик)$""",
        """^я\s+боюсь\s+\S+""",
        """^у\s+меня\s+(?:диабет|астма|гипертония|непереносимость\s+\S+)""",
    ).map { rx(it) }

    /** Вопрос «Запомнить?» или null, если фраза — не устойчивый факт о себе. */
    fun offer(text: String): SlotRequest.RememberFact? {
        val clean = text.trim().trimEnd('.', '!')
        if (clean.endsWith("?") || clean.length > 120) return null
        val n = RuTokenizer.normalize(clean)
        if (PATTERNS.none { it.containsMatchIn(n) }) return null
        // «У меня сын заболел, что делать» — просьба, а не факт.
        if (rx("""\b(?:что делать|как быть|помоги|подскажи|посоветуй|заболел\p{L}*|болит|болеет|потерял\p{L}*|пропал\p{L}*|сломал\p{L}*|сегодня|завтра|вчера)\b""").containsMatchIn(n)) return null
        val content = clean.replaceFirstChar { it.uppercase() }
        val category = when {
            rx("""муж|жена|сын|доч|мама|папа|брат|сестр|бабушк|дедушк|парень|девушк|внук|дет|реб[её]н|начальни""").containsMatchIn(n) -> "person"
            else -> "fact"
        }
        return SlotRequest.RememberFact(content, category, "Запомнить: ${RuFormat.quote(content)}?")
    }
}
