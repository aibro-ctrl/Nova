package ai.nova.core.health

import ai.nova.core.assistant.DevicePhrases
import ai.nova.core.assistant.RuFormat
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.nlp.Rx
import ai.nova.core.util.TimeSource
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * Давление, пульс, вес, сон, шаги и показания счётчиков. Хранятся в журнале привычек
 * (на телефоне, входят в резервную копию).
 *
 * Разговор о здоровье устроен одинаково для всех метрик: сначала понимаем, **какую цифру назвали**
 * и **за какой день** («вчера», «позавчера», «3 дня назад», «5 декабря»), потом — это запись
 * или вопрос. Запись за прошлый день заменяет значение того дня, а не дописывается к сегодняшнему:
 * иначе «вчера спала 5 часов» попадало бы в сегодняшнюю ночь.
 *
 * Вопросы отвечают по тем же сведённым дням ([HealthDay]), что и экран «Здоровье», поэтому цифры
 * в чате и на графике всегда совпадают: «сколько я прошёл вчера», «как мой сон за неделю»,
 * «сколько осталось до цели», «что с моим здоровьем за месяц».
 *
 * Давление: amount — верхнее, name — «130/85» или «130/85, пульс 70».
 */
class Vitals(private val store: HabitStore, private val time: TimeSource) {
    /** [access]: CREATE — запись, PRIVATE — просмотр. [monthlyMeterReminder] — поставить ежемесячное напоминание (день месяца). */
    data class Reply(val text: String, val changed: Boolean = false, val write: Boolean = false, val monthlyMeterReminder: Int? = null)

    /** Что спрашивают: шаги, сон, пульс, вес, давление или всё сразу. */
    private enum class Metric { STEPS, SLEEP, PULSE, WEIGHT, BP, ALL }

    companion object {
        const val BP = "bp"
        const val PULSE = "pulse"
        const val WEIGHT = "weight"
        const val SLEEP = "sleep"
        const val STEPS = "steps"
        const val METER = "meter"

        /** Норма шагов в день — та же, что у колец активности: по ней считаем, сколько осталось. */
        private const val STEPS_GOAL = ActivityRings.STEPS_GOAL

        /** Длина шага в метрах — для «сколько это в километрах». */
        private const val STRIDE_METERS = ActivityRings.STRIDE_METERS

        /** Пульс в покое: вне этих границ предупреждаем словами, но запись не отменяем. */
        private val RESTING_PULSE = 60..90

        private fun rx(p: String) = Rx.of(p)

        private val METERS = linkedMapOf(
            "холодн\\p{L}*\\s+вод\\p{L}*|хвс" to "Холодная вода",
            "горяч\\p{L}*\\s+вод\\p{L}*|гвс" to "Горячая вода",
            "электричеств\\p{L}*|электроэнерги\\p{L}*|свет\\p{L}*|электросчетчик\\p{L}*" to "Электричество",
            "газ\\p{L}*" to "Газ",
            "отоплени\\p{L}*|тепл\\p{L}*" to "Отопление",
            "вод\\p{L}*" to "Вода",
        )
        private val METER_ALT = METERS.keys.joinToString("|") { "(?:$it)" }
        private val METER_UNIT = mapOf("Холодная вода" to "м³", "Горячая вода" to "м³", "Вода" to "м³", "Электричество" to "кВт·ч", "Газ" to "м³", "Отопление" to "Гкал")

        /** «5 декабря», «1 января» — дата словами. Год не называем: берём ближайшую такую дату. */
        private val DATE_RX = rx(
            """(\d{1,2})\s+(январ\p{L}*|феврал\p{L}*|март\p{L}*|апрел\p{L}*|ма[йя]\p{L}*|июн\p{L}*|июл\p{L}*|август\p{L}*|сентябр\p{L}*|октябр\p{L}*|ноябр\p{L}*|декабр\p{L}*)""",
        )

        /** «за неделю», «за месяц», «за 5 дней» — это итог за период, а не цифра одного дня. */
        private val PERIOD_RX = rx("""за\s+(?:неделю|месяц|год)|за\s+\d{1,2}\s+(?:день|дня|дней)|последн\p{L}*\s+(?:недел\p{L}*|месяц\p{L}*)""")

        /** Личное: без этих слов вопрос «сколько шагов в день нужно» — общий, на него отвечает интернет. */
        private val PERSONAL_RX = rx(
            """(?:^|\s)(?:я|мне|меня|мой|моя|мое|моё|мои|моих|моим|моему|моего|покажи|покажите|динамика|статистика|сегодня|вчера|позавчера|вчерашн\p{L}*|недел\p{L}*|месяц\p{L}*|цель|цели|осталось|хватает|норма\s+ли)(?:\s|$)""",
        )

        /** Команды других навыков: «напомни измерить давление», «добавь задачу про сон» — не наш разговор. */
        private val OTHER_COMMAND_RX = rx(
            """^(?:напомни|напомнить|поставь|создай|добавь|запиши|отметь|включи|выключи|позвони|отправь|открой|переключи|удали|отмени)""",
        )

        /** Общие вопросы о здоровье: на них отвечают статьи, а не записи человека. */
        private val GENERAL_RX = rx(
            """(?:^|\s)(?:нужно|надо|рекоменд\p{L}*|польз\p{L}*|вред\p{L}*|сколько\s+калорий\s+в|норма\s+шаг\p{L}*|сколько\s+шагов\s+в\s+день\s+нужно|как\s+счита\p{L}*|что\s+такое|чем\s+опасн\p{L}*)(?:\s|$)""",
        )

        /** «Давление 120 на 80», «120/80», «ад 120 на 80, пульс 70». */
        private val BP_RX = rx("""(?:давлени\p{L}*|\bад)\s+(?:сейчас\s+|сегодня\s+|утром\s+|вечером\s+)?(\d{2,3})\s*(?:на|/|\\|и)\s*(\d{2,3})(?:[,\s]+(?:пульс|чсс)\s+(\d{2,3}))?""")

        /** «Пульс 88», «вчера чсс 70 ударов». */
        private val PULSE_RX = rx("""(?:пульс|чсс)[^\d]{0,14}(\d{2,3})(?:\s*(?:удар\p{L}*|уд))?""")

        /** «Вес 68», «весила 68,5», «взвесился 70». */
        private val WEIGHT_RX = rx("""(?:вес|вешу|весил\p{L}*|взвесил\p{L}*|взвесилась|взвесился)[^\d]{0,14}(\d{2,3}(?:\.\d+)?)""")

        /** «Прошёл 8000 шагов», «8 000 шагов». */
        private val STEPS_RX = rx(
            """(?:прош[её]л\p{L}*|прошагал\p{L}*|прогулял\p{L}*|нагулял\p{L}*|протопал\p{L}*|отходил\p{L}*|шагал\p{L}*)\s+(?:сегодня\s+|за\s+день\s+)?(\d{2,6})\s*(?:шаг\p{L}*)?|(\d{2,6})\s+шаг\p{L}*""",
        )

        /** «Спала 7 часов», «сон 6,5», «проспала 8 ч 20 мин». */
        private val SLEEP_RX = rx("""(?:спал|спала|спали|поспал\p{L}*|проспал\p{L}*|\bсон\b|\bсна\b)""")

        private val BED_RX = rx("""легл\p{L}*\s+(?:спать\s+)?(?:в\s+)?(\d{1,2})(?:[:.](\d{2}))?""")
        private val WAKE_RX = rx("""(?:встал\p{L}*|проснул\p{L}*)\s+(?:в\s+)?(\d{1,2})(?:[:.](\d{2}))?""")

        /** Похоже ли на фразу про шаги/сон/пульс/вес/давление/счётчики — чтобы обновить здоровье до ответа. */
        private val RELATED_RX = rx(
            """шаг|прош[её]л|пройд|ходьб|спал|спали|проспал|поспал|\bсон\b|\bсна\b|пульс|чсс|вес(?:ом)?\b|вешу|весил|взвесил|""" +
                """давлен|\bад\b|кольц|калор|активност|километр|здоров|счетчик|счётчик|показани|холодн|горяч|электр|отоплен|""" +
                """расход\s+по|сравни|по\s+сравнению|осталось.*цел|цел.*осталось""",
        )

        /** Фраза может читать или писать показатели здоровья — перед разбором стоит обновить журнал. */
        fun looksRelated(text: String): Boolean {
            val n = RuTokenizer.normalize(text.trim().trimEnd('.', '!'))
            return RELATED_RX.containsMatchIn(n)
        }
    }

    private fun num(s: String): Double? = s.replace(',', '.').toDoubleOrNull()

    private fun fmt(x: Double): String = if (x % 1.0 == 0.0) x.toLong().toString() else String.format(Locale.forLanguageTag("ru"), "%.1f", x)

    private fun meterName(s: String): String? = METERS.entries.firstOrNull { (k, _) -> rx("^(?:$k)$").matches(s.trim()) }?.value

    /** null — фраза не про здоровье и счётчики. */
    suspend fun handle(text: String): Reply? {
        val raw = text.trim().trimEnd('.', '!')
        val n = RuTokenizer.normalize(raw).trimEnd('?').trim()
        val d = DevicePhrases.digitize(n).replace(Regex("""(\d)\s*[,.]\s*(\d)"""), "$1.$2")
        val question = raw.endsWith("?") || rx("""^(?:какое|какой|какие|сколько|как|мой|моё|мое|мои|покажи|динамика|статистика|что)\b""").containsMatchIn(n)

        // --- Показания счётчиков
        if (rx("""показани|счетчик|счётчик""").containsMatchIn(n) || rx("""\b(?:холодн\p{L}*|горяч\p{L}*)\s+вод""").containsMatchIn(n)) {
            if (rx("""^(?:напоминай|напоминать|напомни)\b.*(?:сдавать|сдать|передавать|передать|подавать|подать)\s+показания""").containsMatchIn(n)) {
                val day = rx("""(\d{1,2})\s*(?:числа|число|го)""").find(d)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 28) ?: 20
                return Reply("", write = true, monthlyMeterReminder = day)
            }
            if (rx("""^(?:мои\s+|последние\s+|покажи\s+)?(?:мои\s+)?показания(?:\s+счетчиков)?$|^расход\s+по\s+счетчикам|^сколько\s+(?:я\s+|мы\s+)?(?:израсходовал\p{L}*|потратил\p{L}*|нажгл\p{L}*|накрутил\p{L}*)""").containsMatchIn(d)) {
                return Reply(meterReport(), write = false)
            }
            val pairs = rx("""($METER_ALT)\s*[:\-—]?\s*(\d+(?:\.\d+)?)""").findAll(d).mapNotNull { m ->
                val name = meterName(m.groupValues[1]) ?: return@mapNotNull null
                val v = num(m.groupValues[2]) ?: return@mapNotNull null
                name to v
            }.toList()
            if (pairs.isNotEmpty()) {
                val first = store.since(Instant.EPOCH, METER).isEmpty()
                val now = time.now()
                val lines = pairs.distinctBy { it.first }.map { (name, v) ->
                    val prev = store.since(Instant.EPOCH, METER).lastOrNull { it.name == name }
                    store.log(METER, name, v, now)
                    val diff = prev?.let { v - it.amount }?.takeIf { it >= 0 }
                    "$name ${fmt(v)}" + (diff?.let { " (+${fmt(it)} ${METER_UNIT[name]} с ${dayName(prev.at)})" } ?: "")
                }
                val hint = if (first) " Напоминать сдавать показания каждый месяц? Скажите «напоминай сдавать показания 20 числа»." else ""
                return Reply("Записала показания: ${lines.joinToString(", ")}.$hint", changed = true, write = true)
            }
        }

        val day = dayMention(d)

        // --- Давление
        BP_RX.find(d)?.let { m ->
            val sys = m.groupValues[1].toInt(); val dia = m.groupValues[2].toInt()
            if (sys !in 60..260 || dia !in 30..160 || dia >= sys) return null
            val pulse = m.groupValues[3].toIntOrNull()?.takeIf { it in 30..220 }
            val date = day ?: time.today()
            val at = atFor(date)
            store.log(BP, "$sys/$dia" + (pulse?.let { ", пульс $it" } ?: ""), sys.toDouble(), at)
            pulse?.let { putDay(PULSE, it.toDouble(), date) }
            val note = when {
                sys >= 180 || dia >= 110 -> " Это очень высокое давление. Если плохо — вызовите скорую (103)."
                sys >= 140 || dia >= 90 -> " Выше нормы. Если повторяется — стоит показаться врачу."
                sys < 90 || dia < 60 -> " Пониженное. Если кружится голова — присядьте и выпейте воды."
                else -> ""
            }
            return Reply("Записала давление $sys на $dia" + (pulse?.let { ", пульс $it" } ?: "") + dayTail(date) + ".$note", changed = true, write = true)
        }

        // --- Пульс
        PULSE_RX.find(d)?.let { m ->
            val p = m.groupValues[1].toInt().takeIf { it in 30..220 } ?: return@let
            val date = day ?: time.today()
            putDay(PULSE, p.toDouble(), date)
            return Reply("Записала пульс $p" + dayTail(date) + "." + pulseNote(p), changed = true, write = true)
        }

        // --- Вес
        WEIGHT_RX.find(d)?.let { m ->
            val w = num(m.groupValues[1])?.takeIf { it in 20.0..300.0 } ?: return@let
            val date = day ?: time.today()
            val prev = store.since(Instant.EPOCH, WEIGHT).maxByOrNull { it.at }
            store.log(WEIGHT, "", w, atFor(date))
            val diff = prev?.let { w - it.amount }
            val tail = when {
                diff == null -> ""
                Math.abs(diff) < 0.05 -> " Как и в прошлый раз."
                else -> " ${if (diff > 0) "+" else "−"}${fmt(Math.abs(Math.round(diff * 10) / 10.0))} кг с ${dayName(prev.at)}."
            }
            return Reply("Записала вес ${fmt(w)} кг" + dayTail(date) + ".$tail", changed = true, write = true)
        }

        // --- Шаги
        STEPS_RX.find(d)?.let { m ->
            val steps = (if (m.groupValues[1].isNotEmpty()) m.groupValues[1] else m.groupValues[2]).toIntOrNull()
                ?.takeIf { it in 1..150_000 } ?: return@let
            // «За неделю 30 000 шагов» — это итог, а не шаги одного дня: отдаём вопросу.
            if (PERIOD_RX.containsMatchIn(d)) return@let
            val date = day ?: time.today()
            putDay(STEPS, steps.toDouble(), date)
            val goal = STEPS_GOAL
            val rings = ActivityRings.of(steps)
            val tail = when {
                steps >= goal -> " Цель дня ($goal) закрыта."
                date == time.today() -> " До цели $goal осталось ${RuFormat.count(goal - steps, "шаг", "шага", "шагов")}."
                else -> " Цель дня — $goal — не закрыта: не хватило ${RuFormat.count(goal - steps, "шага", "шагов", "шагов")}."
            }
            return Reply(
                "Записала ${RuFormat.count(steps, "шаг", "шага", "шагов")}" + dayTail(date) +
                    ". Это ${km(rings)} км и ${minutes(rings.activeMinutes)} активности.$tail",
                changed = true, write = true,
            )
        }

        // --- Сон: «спала 7 часов», «сон 6,5», «легла в 23, встала в 7»
        val slept = BED_RX.containsMatchIn(d) && WAKE_RX.containsMatchIn(d)
        if ((SLEEP_RX.containsMatchIn(d) || slept) && !rx("""режим\s+сна""").containsMatchIn(d)) {
            val h = if (slept) sleptHours(d) else hoursOf(d)
            if (h != null && h > 0.3 && h <= 20) {
                val date = day ?: time.today()
                putDay(SLEEP, Math.round(h * 100) / 100.0, date)
                return Reply("Записала сон" + dayTail(date) + ": ${hours(h)}." + sleepVerdict(h), changed = true, write = true)
            }
        }

        // «Поставь таймер», «добавь задачу», «коплю на отпуск» — это другие навыки.
        if (OTHER_COMMAND_RX.containsMatchIn(n)) return null
        // «Статистика здоровья», «мой день здоровья», «статистика привычек» — это экраны, а не разговор.
        if (rx("""привыч|статистик\p{L}*\s+здоров|день\s+здоров""").containsMatchIn(n)) return null

        // «Сколько шагов в день нужно» — вопрос про цель Новы, а не про медицинские нормы.
        if (rx("""(?:сколько|какая|какую)\s+(?:шагов\s+)?(?:в\s+день\s+)?(?:нужно|надо|норма)|норма\s+шаг\p{L}*|цель\s+(?:по\s+)?шаг\p{L}*""").containsMatchIn(n)) {
            return Reply(
                "Цель дня в Нове — $STEPS_GOAL шагов: по ней считаются кольца активности, процент цели и графики. " +
                    "Общая рекомендация для взрослых — 7–10 тысяч, но важнее регулярность.",
                write = false,
            )
        }

        // «Сравни с прошлой неделей» — текущий период против предыдущего.
        if (rx("""сравни|по\s+сравнению|прошл\p{L}*\s+(?:недел\p{L}*|месяц\p{L}*)""").containsMatchIn(n)) {
            return Reply(compareAnswer(d), write = false)
        }

        // «Сколько осталось до цели» — одной цифрой, без отчёта за неделю.
        val stepsTalk = rx("""шаг\p{L}*|прош[её]л\p{L}*|пройд\p{L}*|ходьб\p{L}*|цел\p{L}*""").containsMatchIn(n)
        if (stepsTalk && rx("""осталось|хватает|не\s+хватает""").containsMatchIn(n)) {
            val steps = daysOf(listOf(time.today())).first().steps
            val left = (STEPS_GOAL - steps).coerceAtLeast(0)
            return Reply(
                when {
                    steps == 0 -> "Шагов за сегодня ещё нет. Цель дня — $STEPS_GOAL шагов: весь путь впереди."
                    left == 0 -> "Сегодня уже ${RuFormat.count(steps, "шаг", "шага", "шагов")} — цель $STEPS_GOAL закрыта, можно идти дальше."
                    else -> "Сегодня ${RuFormat.count(steps, "шаг", "шага", "шагов")}. До цели $STEPS_GOAL осталось " +
                        "${RuFormat.count(left, "шаг", "шага", "шагов")}."
                },
                write = false,
            )
        }

        // --- Вопросы о своих показателях
        val metric = metricOf(n) ?: return null
        if (!question && !PERIOD_RX.containsMatchIn(d) && !rx("""покажи|показать|статистик\p{L}*|динамик\p{L}*|расскажи|сравни""").containsMatchIn(n)) return null
        if (!PERSONAL_RX.containsMatchIn(n) && GENERAL_RX.containsMatchIn(n)) return null
        return Reply(answer(metric, span(d)), write = false)
    }

    // --- Когда это было --------------------------------------------------------

    private fun month(word: String): Int? = when {
        word.startsWith("янв") -> 1
        word.startsWith("фев") -> 2
        word.startsWith("мар") -> 3
        word.startsWith("апр") -> 4
        word.startsWith("ма") -> 5
        word.startsWith("июн") -> 6
        word.startsWith("июл") -> 7
        word.startsWith("авг") -> 8
        word.startsWith("сен") -> 9
        word.startsWith("окт") -> 10
        word.startsWith("ноя") -> 11
        word.startsWith("дек") -> 12
        else -> null
    }

    /**
     * День, о котором говорит фраза: «вчера», «позавчера», «3 дня назад», «5 декабря».
     * null — день не назван, значит речь о сегодняшнем.
     */
    private fun dayMention(d: String): LocalDate? {
        val today = time.today()
        if (rx("""(?:^|\s)позавчера""").containsMatchIn(d)) return today.minusDays(2)
        if (rx("""(?:^|\s)вчера""").containsMatchIn(d)) return today.minusDays(1)
        val back = rx("""(\d{1,3})\s+(?:день|дня|дней)\s+назад""").find(d)?.groupValues?.get(1)?.toIntOrNull()
        if (back != null && back in 0..365) return today.minusDays(back.toLong())
        DATE_RX.find(d)?.let { m ->
            val day = m.groupValues[1].toIntOrNull()?.takeIf { it in 1..31 } ?: return@let
            val month = month(m.groupValues[2]) ?: return@let
            val date = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return@let
            return if (date.isAfter(today)) date.minusYears(1) else date
        }
        return null
    }

    /** Время записи: за сегодня — сейчас, за прошлый день — вечером того дня (чтобы ручная запись была последней). */
    private fun atFor(date: LocalDate, hour: Int = 20): Instant =
        if (date == time.today()) time.now() else date.atTime(hour, 0).atZone(time.zone()).toInstant()

    private fun fromFor(date: LocalDate): Instant = date.atStartOfDay(time.zone()).toInstant()

    /**
     * Значение за один день вместо прежнего: сенсор и человек не должны суммироваться.
     *
     * Заменяем только сам день: [HabitStore.putDay] удаляет всё «начиная с дня», поэтому запись
     * «вчера спала 5 часов» стирала бы и сегодняшнюю ночь.
     */
    private suspend fun putDay(kind: String, amount: Double, date: LocalDate) {
        val start = fromFor(date)
        store.putDay(kind, "", amount, start, atFor(date, hour = if (kind == SLEEP) 9 else 20))
    }

    /** «сегодня»/«вчера»/«3 декабря» — как назвать день в ответе. */
    private fun dayName(at: Instant): String = RuFormat.date(LocalDate.ofInstant(at, time.zone()), time.today())

    /** « за вчера» — приписка к подтверждению записи; для сегодняшнего дня её нет. */
    private fun dayTail(date: LocalDate): String =
        if (date == time.today()) "" else " за ${RuFormat.date(date, time.today())}"

    // --- Разбор чисел ----------------------------------------------------------

    /** Часы сна из фразы: «7 часов», «7,5», «7 с половиной», «7 ч 20 мин», «7:20». */
    private fun hoursOf(d: String): Double? {
        rx("""(\d{1,2})\s*:\s*(\d{2})(?:\s|$)""").find(d)?.let { m ->
            val min = m.groupValues[2].toInt()
            if (min in 0..59) return m.groupValues[1].toInt() + min / 60.0
        }
        rx("""(\d{1,2})\s*(?:ч|час\p{L}*)\s*(?:и\s+)?(\d{1,2})\s*(?:мин\p{L}*|м)(?:\s|$)""").find(d)?.let { m ->
            val min = m.groupValues[2].toInt()
            if (min in 0..59) return m.groupValues[1].toInt() + min / 60.0
        }
        rx("""(\d{1,2}(?:\.\d+)?)\s*(?:с\s+половиной\s+)?час\p{L}*""").find(d)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            return h + if (rx("""с\s+половиной""").containsMatchIn(d)) 0.5 else 0.0
        }
        // «сон 6,5», «спала 7.5» — часы без слова «час». «в 7» и «до 7» — это время, а не длительность.
        rx("""(?<![\d.,])(\d{1,2}(?:\.\d+)?)(?![\d.,])""").find(d)?.let { m ->
            val prev = d.substring(0, m.range.first).trimEnd().substringAfterLast(' ')
            if (prev !in setOf("в", "во", "до", "к", "с", "со", "после", "около", "примерно", "на")) {
                return num(m.groupValues[1])
            }
        }
        return null
    }

    /** «Легла в 23, встала в 7» → 8 часов. Считаем, только когда названы оба времени. */
    private fun sleptHours(d: String): Double? {
        val bed = BED_RX.find(d) ?: return null
        val wake = WAKE_RX.find(d) ?: return null
        fun minutes(m: MatchResult): Int? {
            val h = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
            val min = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
            return h * 60 + min
        }
        val from = minutes(bed) ?: return null
        val to = minutes(wake) ?: return null
        val diff = if (to > from) to - from else to + 24 * 60 - from
        return diff / 60.0
    }

    private fun hours(h: Double): String {
        val whole = h.toInt()
        val rest = Math.round((h - whole) * 60).toInt()
        return when {
            rest in 25..35 -> "$whole с половиной ${RuFormat.plural(whole, "час", "часа", "часов")}"
            rest >= 5 -> RuFormat.count(whole, "час", "часа", "часов") + " " + RuFormat.count(rest, "минута", "минуты", "минут")
            else -> RuFormat.count(whole, "час", "часа", "часов")
        }
    }

    private fun km(rings: ActivityRings.Rings): String = fmt(Math.round(rings.distanceMeters / 100.0) / 10.0)

    private fun minutes(m: Int): String = RuFormat.count(m, "минута", "минуты", "минут")

    private fun sleepVerdict(h: Double): String = when {
        h < 6 -> " Маловато — постарайтесь сегодня лечь пораньше."
        h < 7 -> " Чуть меньше нормы: хороший сон — 7–9 часов."
        h <= 9.5 -> " Хорошая норма."
        else -> " Больше обычной нормы — организм, видимо, отсыпался."
    }

    private fun pulseNote(p: Int): String = when {
        p < RESTING_PULSE.first -> " Ниже обычного пульса покоя (60–90). Если чувствуете слабость — отдохните."
        p > RESTING_PULSE.last -> " Выше пульса покоя (60–90): если это не после нагрузки — посидите и измерьте ещё раз."
        else -> ""
    }

    // --- Что спрашивают --------------------------------------------------------

    private fun metricOf(n: String): Metric? = when {
        rx("""(?:^|[\s,])давлени|(?:^|[\s,])ад(?:\s|$)""").containsMatchIn(n) -> Metric.BP
        rx("""пульс|чсс|сердцебиени""").containsMatchIn(n) -> Metric.PULSE
        rx("""\bвес\b|вешу|похудел\p{L}*|поправил\p{L}*|набрал\p{L}*\s+вес|сбросил\p{L}*""").containsMatchIn(n) -> Metric.WEIGHT
        rx("""(?:^|[\s,])сон(?:\s|$)|(?:^|[\s,])сна(?:\s|$)|спал\p{L}*|сплю|высыпа\p{L}*|заснул\p{L}*|проснул\p{L}*""").containsMatchIn(n) -> Metric.SLEEP
        rx("""шаг\p{L}*|прош[её]л\p{L}*|прошла|ходьб\p{L}*|активност\p{L}*|километр\p{L}*|\bкм\b|калори\p{L}*|ккал|цель\s+дня|до\s+цели""").containsMatchIn(n) -> Metric.STEPS
        rx("""здоров\p{L}*|самочувств\p{L}*|метрик\p{L}*|показател\p{L}*|статистик\p{L}*|динамик\p{L}*""").containsMatchIn(n) -> Metric.ALL
        else -> null
    }

    /** Дни, о которых спрашивают: один день, неделя, месяц или «за N дней». */
    private fun span(d: String): List<LocalDate> {
        val today = time.today()
        if (rx("""(?:^|\s)(?:сегодня|сейчас)""").containsMatchIn(d) && !rx("""вчера""").containsMatchIn(d)) return listOf(today)
        // «Сколько осталось до цели» — всегда про сегодняшний день.
        if (rx("""осталось|хватает|не\s+хватает""").containsMatchIn(d)) return listOf(today)
        dayMention(d)?.let { return listOf(it) }
        rx("""(\d{1,2})\s+(?:день|дня|дней)""").find(d)?.groupValues?.get(1)?.toIntOrNull()?.let { n ->
            if (n in 1..365) return (n - 1 downTo 0).map { today.minusDays(it.toLong()) }
        }
        // Без слов о периоде отвечаем за сегодня: «сколько я прошёл» — это про текущий день.
        val days = when {
            rx("""месяц|30\s+дн""").containsMatchIn(d) -> 30
            rx("""недел|7\s+дн""").containsMatchIn(d) -> 7
            else -> 1
        }
        return (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
    }

    private suspend fun daysOf(dates: List<LocalDate>): List<HealthDay> {
        val from = dates.first().atStartOfDay(time.zone()).toInstant()
        val byDate = HealthDays.byDate(store.since(from), time.zone())
        return dates.map { byDate[it] ?: HealthDay(it) }
    }

    private suspend fun answer(metric: Metric, dates: List<LocalDate>): String = when (metric) {
        Metric.STEPS -> stepsAnswer(daysOf(dates))
        Metric.SLEEP -> sleepAnswer(daysOf(dates))
        Metric.PULSE -> pulseAnswer(daysOf(dates))
        Metric.WEIGHT -> weightReport(dates.size)
        Metric.BP -> bpReport(dates.size)
        Metric.ALL -> summaryAnswer(daysOf(dates))
    }

    // --- Ответы ---------------------------------------------------------------

    private fun stepsAnswer(days: List<HealthDay>): String {
        val goal = STEPS_GOAL
        if (days.size == 1) {
            val day = days.first()
            if (day.steps == 0) {
                return "За ${RuFormat.date(day.date, time.today())} шагов не записано. Шаги приходят из Health Connect и с часов, " +
                    "а можно сказать и голосом: «прошёл 5 000 шагов»."
            }
            val rings = day.rings
            val head = "${dayWord(day.date)} — ${RuFormat.count(day.steps, "шаг", "шага", "шагов")}."
            val body = " Это ${km(rings)} км, ${minutes(rings.activeMinutes)} активности и ${RuFormat.count(rings.calories, "килокалория", "килокалории", "килокалорий")}."
            val tail = when {
                day.steps >= goal -> " Цель дня — $goal — закрыта."
                day.date == time.today() -> " До цели $goal осталось ${RuFormat.count(goal - day.steps, "шаг", "шага", "шагов")}."
                else -> " Цель дня — $goal — не закрыта: не хватило ${RuFormat.count(goal - day.steps, "шага", "шагов", "шагов")}."
            }
            return head + body + tail
        }
        val total = HealthDays.totalSteps(days)
        if (total == 0) return "За ${periodWord(days.size)} шагов не записано."
        val best = days.maxByOrNull { it.steps }!!
        val goalDays = HealthDays.goalDays(days, goal)
        val totalKm = fmt(Math.round(total * STRIDE_METERS / 100.0) / 10.0)
        val totalKcal = Math.round(total * ActivityRings.KILOCALORIES_PER_STEP).toInt()
        val head = "За ${periodWord(days.size)} — ${RuFormat.count(total, "шаг", "шага", "шагов")} (это $totalKm км и $totalKcal ккал), " +
            "в среднем ${RuFormat.count(HealthDays.averageSteps(days), "шаг", "шага", "шагов")} в день."
        val bestPart = " Лучший день — ${RuFormat.date(best.date, time.today())}: ${RuFormat.count(best.steps, "шаг", "шага", "шагов")}."
        val goalPart = if (goalDays > 0) {
            " Цель $goal закрыта в ${RuFormat.count(goalDays, "дне", "днях", "днях")} из ${days.size}."
        } else {
            " Цель $goal за ${periodWord(days.size)} ни разу не закрыта."
        }
        val quiet = if (days.count { it.steps in 1 until 2000 } >= 3) {
            " В некоторые дни телефон, видимо, оставался дома — среднее считаю только по дням с шагами."
        } else ""
        return head + bestPart + goalPart + quiet
    }

    private fun sleepAnswer(days: List<HealthDay>): String {
        if (days.size == 1) {
            val day = days.first()
            val h = day.sleepHours
                ?: return "За ${RuFormat.date(day.date, time.today())} сон не записан. Скажите утром: «спала 7 часов»."
            return "${dayWord(day.date)} спали ${hours(h)}." + sleepVerdict(h)
        }
        val nights = days.filter { it.sleepHours != null }
        if (nights.isEmpty()) return "За ${periodWord(days.size)} сон не записан. Скажите утром: «спала 7 часов»."
        val avg = HealthDays.averageSleep(days)!!
        val short = nights.count { it.sleepHours!! < 6 }
        val best = nights.maxByOrNull { it.sleepHours!! }!!
        val head = "Сон за ${periodWord(days.size)}: в среднем ${fmt(avg)} ч, ночей с записью — ${nights.size} из ${days.size}."
        val shortPart = if (short > 0) " Короче шести часов — ${RuFormat.count(short, "ночь", "ночи", "ночей")}." else " Все ночи не короче шести часов."
        val bestPart = " Лучше всего спали ${RuFormat.date(best.date, time.today())}: ${hours(best.sleepHours!!)}."
        val advice = if (avg < 7) " Стоит ложиться пораньше." else ""
        return head + shortPart + bestPart + advice
    }

    private fun pulseAnswer(days: List<HealthDay>): String {
        val values = days.mapNotNull { it.pulse }
        if (values.isEmpty()) {
            return "Пульс за ${periodWord(days.size)} не записан. Скажите, например: «пульс 72» — или наденьте часы."
        }
        if (days.size == 1) {
            val p = days.first().pulse!!
            return "${dayWord(days.first().date)} пульс $p уд/мин." + pulseNote(p)
        }
        val avg = values.average().toInt()
        val normal = if (values.all { it in RESTING_PULSE }) "Все значения в пределах нормы покоя." else "Есть значения вне нормы покоя (60–90)."
        if (values.size == 1) return "Пульс за ${periodWord(days.size)}: ${values.single()}, запись пока одна. $normal"
        val spread = if (values.min() == values.max()) "все значения ${values.min()}" else "от ${values.min()} до ${values.max()}"
        return "Пульс за ${periodWord(days.size)}: в среднем $avg, $spread, последний — ${values.last()}. $normal"
    }

    /** Общая сводка: «как моё здоровье», «статистика за неделю». */
    private fun summaryAnswer(days: List<HealthDay>): String {
        val period = periodWord(days.size)
        val lines = mutableListOf<String>()
        if (HealthDays.totalSteps(days) > 0) {
            val goalDays = HealthDays.goalDays(days, STEPS_GOAL)
            val goalPart = if (goalDays > 0) {
                "цель $STEPS_GOAL закрыта в ${RuFormat.count(goalDays, "дне", "днях", "днях")} из ${days.size}"
            } else {
                "цель $STEPS_GOAL ни разу не закрыта"
            }
            lines += "шаги — ${RuFormat.count(HealthDays.averageSteps(days), "шаг", "шага", "шагов")} в день ($goalPart)"
        }
        val avgSleep = HealthDays.averageSleep(days)
        avgSleep?.let { lines += "сон — ${fmt(it)} ч в среднем" }
        val pulses = days.mapNotNull { it.pulse }
        if (pulses.isNotEmpty()) lines += "пульс — ${pulses.average().toInt()} в среднем"
        if (lines.isEmpty()) return "За ${period} записей нет: включите шаги и сон в Health Connect или скажите «пульс 72»."
        val advice = when {
            HealthDays.averageSteps(days) in 1 until STEPS_GOAL -> " Можно добавить прогулку до цели."
            avgSleep != null && avgSleep < 7 -> " Сну стоит уделить внимание — меньше семи часов."
            else -> ""
        }
        return "За $period: ${lines.joinToString(", ")}.$advice"
    }

    /** Текущая неделя (или месяц) против предыдущей: шаги и сон числами, без лишних слов. */
    private suspend fun compareAnswer(d: String): String {
        val month = rx("""месяц""").containsMatchIn(d)
        val len = if (month) 30 else 7
        val today = time.today()
        val now = daysOf((len - 1 downTo 0).map { today.minusDays(it.toLong()) })
        val was = daysOf((2 * len - 1 downTo len).map { today.minusDays(it.toLong()) })
        val parts = mutableListOf<String>()
        val nowSteps = HealthDays.averageSteps(now)
        val wasSteps = HealthDays.averageSteps(was)
        if (nowSteps > 0 || wasSteps > 0) {
            val diff = nowSteps - wasSteps
            parts += when {
                wasSteps == 0 -> "шаги — ${RuFormat.count(nowSteps, "шаг", "шага", "шагов")} в день, до этого записей не было"
                diff == 0 -> "шаги — те же ${RuFormat.count(nowSteps, "шаг", "шага", "шагов")} в день"
                diff > 0 -> "шаги — ${RuFormat.count(nowSteps, "шаг", "шага", "шагов")} в день против ${RuFormat.count(wasSteps, "шаг", "шага", "шагов")}, на ${RuFormat.count(diff, "шаг", "шага", "шагов")} больше"
                else -> "шаги — ${RuFormat.count(nowSteps, "шаг", "шага", "шагов")} в день против ${RuFormat.count(wasSteps, "шаг", "шага", "шагов")}, на ${RuFormat.count(-diff, "шаг", "шага", "шагов")} меньше"
            }
        }
        val nowSleep = HealthDays.averageSleep(now)
        val wasSleep = HealthDays.averageSleep(was)
        if (nowSleep != null && wasSleep != null) {
            val diff = Math.round((nowSleep - wasSleep) * 10) / 10.0
            parts += when {
                diff == 0.0 -> "сон — те же ${fmt(nowSleep)} ч"
                else -> "сон — ${fmt(nowSleep)} ч против ${fmt(wasSleep)} (${if (diff > 0) "+" else "−"}${fmt(Math.abs(diff))})"
            }
        }
        if (parts.isEmpty()) return "Сравнивать нечего: записей за этот период и за прошлый нет."
        val head = if (month) "Последние 30 дней против предыдущих 30: " else "Эта неделя против прошлой: "
        return head + parts.joinToString(", ") + "."
    }

    private fun dayWord(date: LocalDate): String = RuFormat.date(date, time.today()).replaceFirstChar { it.uppercase() }

    private fun periodWord(days: Int): String = when (days) {
        1 -> "сегодня"
        7 -> "неделю"
        30 -> "месяц"
        else -> RuFormat.count(days, "день", "дня", "дней")
    }

    // --- Отчёты ---------------------------------------------------------------

    private suspend fun bpReport(days: Int): String {
        val list = store.since(since(days.toLong()), BP).sortedBy { it.at }
        if (list.isEmpty()) return "Давление за ${if (days > 7) "месяц" else "неделю"} не записано. Скажите, например: «давление 120 на 80, пульс 70»."
        val parsed = list.mapNotNull { e -> Regex("""^(\d+)/(\d+)""").find(e.name)?.let { Triple(it.groupValues[1].toInt(), it.groupValues[2].toInt(), e.at) } }
        if (parsed.isEmpty()) return "Давление за ${if (days > 7) "месяц" else "неделю"} не записано."
        val last = parsed.last()
        val avgS = parsed.map { it.first }.average().toInt(); val avgD = parsed.map { it.second }.average().toInt()
        val high = parsed.count { it.first >= 140 || it.second >= 90 }
        return "Последнее давление — ${last.first} на ${last.second} (${dayName(last.third)}). " +
            (if (parsed.size > 1) "За ${if (days > 7) "месяц" else "неделю"} в среднем $avgS на $avgD, замеров: ${parsed.size}, от ${parsed.minOf { it.first }} до ${parsed.maxOf { it.first }} верхнее. " else "") +
            (if (high > 0) "Повышенное — ${RuFormat.count(high, "раз", "раза", "раз")}." else "Повышенного не было.")
    }

    private suspend fun weightReport(days: Int): String {
        val all = store.since(Instant.EPOCH, WEIGHT).sortedBy { it.at }
        if (all.isEmpty()) return "Вес ещё не записан. Скажите, например: «вес 68,5»."
        val last = all.last()
        val from = since(days.toLong())
        val base = all.firstOrNull { !it.at.isBefore(from) }?.takeIf { it !== last }
        val change = base?.let { last.amount - it.amount }
        return "Вес — ${fmt(last.amount)} кг (${dayName(last.at)})." +
            (change?.let { c -> if (Math.abs(c) < 0.05) " За ${if (days > 7) "месяц" else "неделю"} без изменений." else " За ${if (days > 7) "месяц" else "неделю"}: ${if (c > 0) "+" else "−"}${fmt(Math.abs(Math.round(c * 10) / 10.0))} кг." } ?: "")
    }

    private suspend fun meterReport(): String {
        val all = store.since(Instant.EPOCH, METER)
        if (all.isEmpty()) return "Показаний пока нет. Скажите, например: «показания: холодная вода 345, горячая 210, свет 12500»."
        val lines = all.groupBy { it.name }.map { (name, list) ->
            val sorted = list.sortedBy { it.at }
            val last = sorted.last()
            val prev = sorted.dropLast(1).lastOrNull()
            val used = prev?.let { last.amount - it.amount }?.takeIf { it >= 0 }
            "• $name: ${fmt(last.amount)} (${dayName(last.at)})" + (used?.let { " — израсходовано ${fmt(Math.round(it * 100) / 100.0)} ${METER_UNIT[name]} с ${dayName(prev.at)}" } ?: "")
        }
        return "Показания счётчиков:\n" + lines.joinToString("\n")
    }

    private fun since(days: Long): Instant = time.today().minusDays(days - 1).atStartOfDay(time.zone()).toInstant()

    /** Точки для графика на экране: (дата, значение) за [days] дней. */
    suspend fun series(kind: String, days: Long): List<Pair<Instant, Double>> = store.since(since(days), kind).map { it.at to it.amount }
}
