package ai.nova.core.personal

import ai.nova.core.nlp.Gender
import ai.nova.core.nlp.RuTokenizer
import java.time.LocalDate

/**
 * День рождения. Год может быть неизвестен: «день рождения 5 мая» — вполне обычная запись,
 * и возраст тогда не считаем, но поздравление и напоминание работают.
 */
data class Birthday(val day: Int, val month: Int, val year: Int? = null) {

    /** Возраст на сегодня: null, если год рождения неизвестен. */
    fun age(today: LocalDate): Int? {
        val y = year ?: return null
        return today.year - y - if (today.monthValue < month || today.monthValue == month && today.dayOfMonth < day) 1 else 0
    }

    /** «5 мая» или «5 мая 1990» — как произносит человек. */
    fun text(): String = "$day ${MONTHS_GEN[month - 1]}" + (year?.let { " $it" } ?: "")

    /** Хранение в настройках: `1990-05-05` или `--05-05`, если год не назвали. */
    fun iso(): String {
        val md = month.toString().padStart(2, '0') + "-" + day.toString().padStart(2, '0')
        return year?.let { "${it.toString().padStart(4, '0')}-$md" } ?: "--$md"
    }

    companion object {
        private val MONTHS_GEN = listOf(
            "января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря",
        )

        /** Стебли для распознавания: «5 март», «12 сентябр», «1 январь». */
        private val STEMS = listOf(
            "январ", "феврал", "март", "апрел", "ма", "июн",
            "июл", "август", "сентябр", "октябр", "ноябр", "декабр",
        )

        fun fromIso(value: String?): Birthday? {
            val v = value?.trim().orEmpty()
            // Год не назвали — в настройках он записан как «--05-05».
            val year = if (v.startsWith("--")) null else v.substringBefore('-').toIntOrNull()
            val md = if (v.startsWith("--")) v.removePrefix("--") else v.substringAfter('-', "")
            val parts = md.split('-')
            if (parts.size != 2) return null
            val month = parts[0].toIntOrNull() ?: return null
            val day = parts[1].toIntOrNull() ?: return null
            return if (valid(day, month, year)) Birthday(day, month, year) else null
        }

        /** «5 мая 1990», «5 мая», «1990-05-05» — то, что человек называет про себя. */
        fun parse(text: String): Birthday? {
            fromIso(text.trim())?.let { return it }
            val n = RuTokenizer.normalize(text).replace(Regex("""[^a-zа-я0-9\s-]"""), " ")
            val words = n.split(Regex("""[\s-]+""")).filter { it.isNotBlank() }
            val day = words.firstOrNull { it.toIntOrNull() != null }?.toIntOrNull() ?: return null
            // Год рождения — четырёхзначное число, а не день недели и не «в 9».
            val year = words.firstOrNull { it.length == 4 && it.toIntOrNull() in 1900..LocalDate.now().year }?.toIntOrNull()
            val monthIdx = words.indexOfFirst { w -> w.length >= 3 && STEMS.indexOfFirst { s -> w.startsWith(s) } >= 0 && w != "масса" }
            if (monthIdx < 0) return null
            val month = STEMS.indexOfFirst { s -> words[monthIdx].startsWith(s) } + 1
            return if (valid(day, month, year)) Birthday(day, month, year) else null
        }

        /** Проверка по календарю: 30 февраля и 31 июня — не даты. */
        fun valid(day: Int, month: Int, year: Int?): Boolean {
            if (month !in 1..12 || day < 1) return false
            val leap = year?.let { it % 4 == 0 && (it % 100 != 0 || it % 400 == 0) } ?: true
            val max = when (month) {
                2 -> if (leap) 29 else 28
                4, 6, 9, 11 -> 30
                else -> 31
            }
            return day <= max
        }
    }
}

/**
 * Что Нова знает о человеке. Одно место вместо разрозненных записей в памяти: имя, город и день
 * рождения нужны погоде, новостям, поздравлениям и ответам «сколько мне лет».
 * Сюда же не относятся вкусы и привычки — для них есть «Память».
 */
data class UserProfile(
    val name: String = "",
    val city: String = "",
    val birthday: Birthday? = null,
    /** Возраст, если дату рождения не назвали: «мне 30 лет». */
    val ageYears: Int? = null,
    /** Мужской или женский: от него зависит род обращения. */
    val gender: Gender? = null,
) {
    val isEmpty: Boolean get() = name.isBlank() && city.isBlank() && birthday == null && ageYears == null && gender == null

    /** Возраст на сегодня: из даты рождения, иначе — из названного возраста. */
    fun age(today: LocalDate = LocalDate.now()): Int? = birthday?.age(today) ?: ageYears

    /** Строки для промпта и подсказок — только заполненное. */
    fun facts(today: LocalDate = LocalDate.now()): List<String> = listOfNotNull(
        name.takeIf { it.isNotBlank() }?.let { "Имя: $it" },
        city.takeIf { it.isNotBlank() }?.let { "Город: $it" },
        birthday?.let { b ->
            val age = b.age(today)
            if (b.year != null && age != null) "День рождения: ${b.text()}, возраст $age" else "День рождения: ${b.text()}"
        },
        ageYears.takeIf { birthday == null }?.let { "Возраст: $it" },
        gender?.let { "Пол: ${it.label}. ${it.address}" },
    )

    /** Дополнить пустые поля найденным: профиль, заполненный человеком, никогда не перезаписываем. */
    fun fillFrom(other: UserProfile): UserProfile = UserProfile(
        name = name.ifBlank { other.name },
        city = city.ifBlank { other.city },
        birthday = birthday ?: other.birthday,
        ageYears = ageYears ?: other.ageYears,
        gender = gender ?: other.gender,
    )
}

/** Что именно меняем — чтобы навык сказал «запомнила день рождения», а не «записала в память». */
enum class ProfileField(val title: String) {
    NAME("имя"),
    CITY("город"),
    BIRTHDAY("день рождения"),
    AGE("возраст"),
    GENDER("пол"),
}

/**
 * Перенос старых записей памяти в профиль: раньше «меня зовут Аня» и «мне 30 лет» лежали в памяти
 * общим текстом и попадали в промпт дважды. Теперь профиль — единственный дом таких фактов,
 * а записи, из которых профиль заполнен, из памяти убираются.
 */
/**
 * Название города из фразы приходит в том падеже, в котором человек сказал: «живу в Казани».
 * Для погоды и новостей нужен именительный — «Казань». Правила простые и покрывают обычные
 * русские названия; незнакомые слова остаются как есть.
 */
internal object CityName {
    /** Несклоняемые: «в Сочи», «в Тбилиси». */
    private val FIXED = setOf("сочи", "адлер", "сухуми", "тбилиси", "батуми", "хельсинки", "дели", "осло", "токио", "мехико", "бордо")

    fun tidy(raw: String): String {
        val word = raw.trim()
        val low = word.lowercase()
        val fixed = if (low in FIXED) word else when {
            low.endsWith("ии") && low.length >= 5 -> word.dropLast(1) + "я"   // Италии → Италия
            low.endsWith("и") && low.length >= 4 -> word.dropLast(1) + "ь"    // Казани → Казань
            low.endsWith("е") && low.length >= 4 -> word.dropLast(1) + "а"    // Москве → Москва
            else -> word
        }
        return fixed.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}

object ProfilePrefill {

    class Result(val profile: UserProfile, val usedMemoryIds: List<String>)

    /**
     * Заполнить пустые поля профиля тем, что нашлось в памяти. Возвращает ещё и id записей,
     * которые стали дублем: их можно удалить.
     */
    fun fromMemory(contents: List<Pair<String, String>>): Result {
        var p = UserProfile()
        val used = ArrayList<String>()
        contents.forEach { (id, raw) ->
            val before = p
            p = p.fillFrom(parseOne(raw))
            if (p != before) used += id
        }
        return Result(p, used)
    }

    /** Разбор одной записи памяти: имя, город, день рождения или возраст. */
    fun parseOne(raw: String): UserProfile {
        val o = raw.trim().trimEnd('.', '!')
        val n = RuTokenizer.normalize(o)
        Regex("""(?iu)^(?:зовут\s+меня|меня\s+зовут|мо[её]\s+имя)\s+[—-]?\s*(.+)$""").find(o)?.let { m ->
            val name = m.groupValues[1].trim().trim(',', '.', '«', '»', '"').split(Regex("""\s+""")).take(2)
                .joinToString(" ") { w -> w.lowercase().replaceFirstChar { c -> c.uppercase() } }
            if (name.length in 2..40) return UserProfile(name = name)
        }
        Regex("""(?iu)^(?:я\s+живу|я\s+сейчас\s+живу|мы\s+жив[её]м|мой\s+город)\s*(?:в|во)?\s*[—-]?\s*(.+)$""").find(o)?.let { m ->
            val city = CityName.tidy(m.groupValues[1].trim().trim(',', '.'))
            if (city.length in 2..40) return UserProfile(city = city)
        }
        // Только про себя: «у меня день рождения», «мой день рождения», «я родилась».
        if (Regex("""^(?:у\s+меня\s+|мой\s+|моя\s+|я\s+родил(?:ся|ась)\s+|день\s+рождения\s+|др\s+)""").containsMatchIn(n)) {
            Birthday.parse(o)?.let { return UserProfile(birthday = it) }
        }
        Gender.ofWords(n)?.let { return UserProfile(gender = it) }
        Regex("""^(?:мне|возраст)\s+(\d{1,3})\s*(?:лет|года|год)?$""").find(n)?.let { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it in 1..120 }?.let { return UserProfile(ageYears = it) }
        }
        return UserProfile()
    }
}
