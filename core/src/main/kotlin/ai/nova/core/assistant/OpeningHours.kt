package ai.nova.core.assistant

import java.time.LocalDateTime

/**
 * Открыто ли место сейчас по строке `opening_hours` из OpenStreetMap.
 *
 * Разбираем самый ходовой синтаксис: `24/7`, `Mo-Fr 08:00-20:00; Sa-Su 09:00-18:00`,
 * `Mo-Su,PH 08:00-22:00`, несколько интервалов в день и переход через полночь
 * (`Fr 20:00-02:00`). Сложные правила (праздники, `sunrise-sunset`, недели месяца)
 * честно дают null — «неизвестно», чтобы не назвать открытое место закрытым.
 */
object OpeningHours {
    private val DAYS = mapOf(
        "mo" to 1, "tu" to 2, "we" to 3, "th" to 4, "fr" to 5, "sa" to 6, "su" to 7,
    )

    private val TIME = Regex("""(?<!\d)(\d{1,2})(?::(\d{2}))?\s*[-–]\s*(\d{1,2})(?::(\d{2}))?(?!\d)""")

    /** true — открыто, false — закрыто, null — правило сложное или не распознано. */
    fun isOpen(spec: String?, at: LocalDateTime): Boolean? {
        if (spec.isNullOrBlank()) return null
        val text = spec.trim()
        if (text.equals("24/7", ignoreCase = true)) return true
        if (text.any { it == '(' || it == ')' } || text.contains("sunrise", true) || text.contains("sunset", true) ||
            text.contains("week ", true) || text.contains("easter", true)
        ) return null

        val today = at.dayOfWeek.value
        val yesterday = if (today == 1) 7 else today - 1
        val now = at.hour * 60 + at.minute
        var parsedRules = 0
        var matchedDay = false
        var inside = false

        for (rawRule in text.split(';')) {
            val rule = rawRule.trim()
            if (rule.isEmpty()) continue
            val lower = rule.lowercase()
            if (lower.startsWith("ph ") || lower == "ph") continue // праздники не предсказываем

            if (rule.equals("24/7", ignoreCase = true)) {
                parsedRules++
                matchedDay = true
                inside = true
                continue
            }

            val timeMatch = TIME.find(rule)
            val special = Regex("""(?i)\b(off|closed|24/7)\b""").find(rule)
            val dayPartEnd = timeMatch?.range?.first ?: special?.range?.first ?: rule.length
            val daySpec = rule.substring(0, dayPartEnd).trim()
            val timeSpec = rule.substring(dayPartEnd).trim()
            val days = parseDays(daySpec) ?: continue
            if (days.isEmpty()) continue

            val off = Regex("""(?i)\b(off|closed)\b""").containsMatchIn(timeSpec)
            val ranges = TIME.findAll(timeSpec).mapNotNull { m -> parseRange(m) }.toList()
            if (!off && ranges.isEmpty()) {
                if (timeSpec.contains("24/7")) {
                    parsedRules++
                    if (today in days) { matchedDay = true; inside = true }
                } else if (timeSpec.isNotEmpty()) {
                    // Незнакомая запись времени: не рискуем сказать «закрыто».
                    return null
                } else {
                    continue
                }
                continue
            }
            parsedRules++
            if (today in days) matchedDay = true
            if (off) {
                // «Mo-Fr off» перекрывает день, но не отменяет другой открытый интервал.
                continue
            }
            for ((start, end) in ranges) {
                val crossesMidnight = end <= start
                if (!crossesMidnight) {
                    if (today in days && now >= start && now < end) inside = true
                } else {
                    // Вечерний интервал сегодня и его продолжение после полуночи от вчерашнего дня.
                    if (today in days && now >= start) inside = true
                    if (yesterday in days && now < end) inside = true
                    if (today in days || yesterday in days) matchedDay = true
                }
            }
        }
        if (parsedRules == 0) return null
        return matchedDay && inside
    }

    /** «Mo-Fr,Su» → набор дней недели; null — запись дня непонятна. */
    private fun parseDays(spec: String): Set<Int>? {
        val s = spec.trim()
        if (s.isEmpty() || s.equals("daily", ignoreCase = true)) return (1..7).toSet()
        val result = mutableSetOf<Int>()
        for (part in s.split(',')) {
            val token = part.trim()
            if (token.isEmpty()) continue
            if (token.equals("PH", ignoreCase = true) || token.equals("SH", ignoreCase = true)) continue
            val pieces = token.split('-')
            when (pieces.size) {
                1 -> {
                    val d = DAYS[pieces[0].trim().lowercase()] ?: return null
                    result += d
                }
                2 -> {
                    val a = DAYS[pieces[0].trim().lowercase()] ?: return null
                    val b = DAYS[pieces[1].trim().lowercase()] ?: return null
                    var d = a
                    while (true) {
                        result += d
                        if (d == b) break
                        d = if (d == 7) 1 else d + 1
                    }
                }
                else -> return null
            }
        }
        return result
    }

    /** «08:00-20:00» → минуты от полуночи; 24:00 превращается в 1440. */
    private fun parseRange(m: MatchResult): Pair<Int, Int>? {
        val h1 = m.groupValues[1].toIntOrNull() ?: return null
        val m1 = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        val h2 = m.groupValues[3].toIntOrNull() ?: return null
        val m2 = m.groupValues[4].ifEmpty { "0" }.toIntOrNull() ?: return null
        if (h1 !in 0..24 || h2 !in 0..24 || m1 !in 0..59 || m2 !in 0..59) return null
        if (h1 == 24 && m1 != 0 || h2 == 24 && m2 != 0) return null
        val start = h1 * 60 + m1
        val end = h2 * 60 + m2
        if (start == end) return null
        return start to end
    }
}
