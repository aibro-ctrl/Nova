/** Разбор вопросов о себе: профиль и память о человеке. */

package ai.nova.core.assistant

import ai.nova.core.finance.PeriodPreset
import ai.nova.core.finance.ReportMode
import ai.nova.core.model.NoteKind
import ai.nova.core.model.RecordType
import ai.nova.core.model.Recurrence
import ai.nova.core.nlp.Calculator
import ai.nova.core.nlp.ExpenseCategories
import ai.nova.core.nlp.Money
import ai.nova.core.nlp.RuDateTimeParser
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.nlp.SmallTalk
import ai.nova.core.nlp.Rx
import ai.nova.core.nlp.Tok
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

fun LocalCommandParser.parseMemoryQuestion(original: String, n: String): AssistantAction? {
    // Профиль — из настроек, а не из памяти: там же имя, город, день рождения и возраст.
    if (Regex(
            """^(?:покажи\s+|открой\s+)?(?:мой\s+|мою\s+)?профил\p{L}*$|^что\s+(?:ты\s+)?(?:знаешь\s+)?обо\s+мне$|^кто\s+я\s+для\s+тебя$|^сколько\s+мне\s+лет$|^когда\s+(?:у\s+меня\s+)?(?:мой\s+|моя\s+)?(?:день\s+рождения|др)$""",
        ).containsMatchIn(n)) {
        return AssistantAction.ShowProfile
    }
    if (Regex("""что ты (обо мне |про меня )?(знаешь|помнишь)|что ты запомнила""").containsMatchIn(n)) return AssistantAction.QueryMemories(null)
    val q = Regex("""^(как меня зовут|что я (люблю|не люблю|не ем|предпочитаю|обожаю)|где я (работаю|живу|учусь)|как(ой|ая|ое|ие) (у меня |мой |моя |мое |моё )?любим\w*.*|как зовут мо\w+.*|когда день рождения у .+|когда у .+ день рождения|на что у меня аллергия|какая у меня аллергия)$""").find(n)
        ?: return null
    return AssistantAction.QueryMemories(original.trimEnd('?'))
}

fun LocalCommandParser.parseMemory(original: String, n: String): AssistantAction? {
    Regex("""^(?:запомни(?:те)?|имей в виду|учти|не забывай|знай)[,:]?\s+(?:что\s+|,\s*что\s+)?(.+)$""").find(n)?.let { m ->
        val content = sub(original, m.groups[1]!!)
        if (content.isEmpty()) return null
        return AssistantAction.Remember(content.replaceFirstChar { it.uppercase() }, categoryOfFact(RuTokenizer.normalize(content)))
    }
    // Факты о себе без слова «запомни»
    val selfFact = Regex("""^(меня зовут .+|мой день рождения .+|у меня день рождения .+|я родил(ся|ась) .+|у меня аллергия .+|я (не )?(люблю|обожаю|ненавижу|предпочитаю|ем|пью) .+|я не ем .+|я не пью .+|мо(й|я|е|ё) любим\w+ .+|я работаю .+|я живу .+|я учусь .+|(моего|мою|мой|моя|моих) \w+ зовут .+|у (моего|моей|мое|моё) \w+ день рождения .+|мне \d+ (лет|год|года))$""").find(n) ?: return null
    return AssistantAction.Remember(original.replaceFirstChar { it.uppercase() }, categoryOfFact(selfFact.value))
}

fun LocalCommandParser.categoryOfFact(n: String): String = when {
    Regex("""(люблю|обожаю|ненавижу|предпочитаю|любим|не ем|не пью)""").containsMatchIn(n) -> "preference"
    Regex("""(зовут|муж|жена|мама|папа|сын|дочь|брат|сестра|друг|подруг|коллег|начальник)""").containsMatchIn(n) -> "person"
    Regex("""(хочу|мечтаю|цель|планирую|собираюсь|когда-нибудь)""").containsMatchIn(n) -> "goal"
    else -> "fact"
}

// --- Списки: «список покупок: молоко, хлеб», «список дел: …» ---------------
