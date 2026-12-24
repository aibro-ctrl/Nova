package ai.nova.core.finance

import ai.nova.core.nlp.ExpenseCategories

/**
 * Покупка, распознанная в уведомлении банковского приложения.
 *
 * Такие пуши приходят почти от всех банков: «Покупка 850 ₽ · ПЯТЁРОЧКА», «Оплата 1 250,00 RUB
 * в YANDEX GO». Нова разбирает их и записывает трату в расходы — без ручного ввода.
 */
data class BankPush(
    /** Сумма в копейках. */
    val amountMinor: Long,
    val currency: String,
    /** Доход это или трата: зачисления и возвраты в расходы не пишем. */
    val isIncome: Boolean,
    /** Магазин или получатель — то, что покажем в записи. */
    val merchant: String,
    /** Последние 4 цифры карты, если банк их прислал. */
    val card: String?,
    /** Банк, от которого пришло уведомление. */
    val bank: String,
    /** Исходный текст — для проверки пользователем. */
    val raw: String,
) {
    /**
     * Категория по названию магазина: «Пятёрочка» → «Продукты».
     * Магазина в уведомлении может не быть — тогда категорию подсказывает сам текст пуша
     * («Перевод», «Штраф», «Оплата связи»), а не глухое «Другое».
     */
    val category: String
        get() = if (isIncome) ExpenseCategories.INCOME
        else ExpenseCategories.categorize(merchant).takeIf { it != ExpenseCategories.OTHER }
            ?: ExpenseCategories.categorize(raw).takeIf { it != ExpenseCategories.OTHER }
            ?: ExpenseCategories.OTHER

    /** Что это была за операция, если банк не назвал магазин: «Покупка», «Списание», «Перевод». */
    val operation: String
        get() = when {
            Regex("""(?iu)(?<![а-яёa-z])покупк""").containsMatchIn(raw) -> "Покупка"
            Regex("""(?iu)(?<![а-яёa-z])оплат""").containsMatchIn(raw) -> "Оплата"
            Regex("""(?iu)(?<![а-яёa-z])снят""").containsMatchIn(raw) -> "Снятие наличных"
            Regex("""(?iu)(?<![а-яёa-z])перевод""").containsMatchIn(raw) -> "Перевод"
            else -> "Списание"
        }

    /**
     * Описание записи: где потрачено, а если банк магазин не прислал — что за операция.
     * Название банка сюда не попадает: «Сбер · карта 8123» ничего не говорило о трате.
     */
    val description: String
        get() = buildString {
            append(merchant.ifBlank { operation })
            card?.let { append(" · карта ").append(it) }
        }

    /**
     * Один и тот же пуш банки часто присылают дважды (приложение и виджет).
     * Ключ без времени: одинаковые сумма и магазин в пределах нескольких минут — дубль.
     */
    val dedupKey: String get() = "$amountMinor|${merchant.lowercase().trim()}|$isIncome"
}

/**
 * Разбор банковских пушей. Только чистая логика: пакеты, тексты и суммы.
 * Всё, что связано с уведомлениями Android, остаётся в приложении.
 */
object BankPushParser {
    /** Банковские приложения, чьи пуши разбираем. Ключ — пакет, значение — название банка. */
    private val BANKS: Map<String, String> = mapOf(
        "ru.sberbankmobile" to "Сбер",
        "ru.sberbank.online" to "Сбер",
        "com.idamob.tinkoff.android" to "Т-Банк",
        "ru.tinkoff.mb" to "Т-Банк",
        "com.tinkoff.tinkoff" to "Т-Банк",
        "ru.tinkoff.investing" to "Т-Банк",
        "ru.alfabank.mobile.android" to "Альфа-Банк",
        "ru.alfabank.oavdo.amobile" to "Альфа-Банк",
        "ru.vtb24.mobilebanking.android" to "ВТБ",
        "ru.raiffeisen.mobile" to "Райффайзен",
        "ru.gazprombank.android.mobilebank" to "Газпромбанк",
        "ru.rosbank.android" to "Росбанк",
        "ru.sovcombank.halva" to "Совкомбанк",
        "ru.sovcombank.mobile" to "Совкомбанк",
        "ru.openbank.mobile" to "Открытие",
        "ru.ozon.ozonbank" to "Озон Банк",
        "ru.ozon.finance" to "Озон Банк",
        "com.yandex.bank" to "Яндекс Пэй",
        "ru.yandex.mobilebank" to "Яндекс Банк",
        "ru.psbank.mobile" to "ПСБ",
        "ru.promsvyazbank.mobilebank" to "ПСБ",
        "ru.mts.bank" to "МТС Банк",
        "ru.mts.mtbank" to "МТС Банк",
        "ru.pochtabank.mobile" to "Почта Банк",
        "ru.homecredit.mobile" to "Хоум Банк",
        "ru.uralsib.mobile" to "Уралсиб",
        "ru.akbars.mobile" to "Ак Барс",
        "ru.rncb.mobile" to "РНКБ",
        "ru.bspb.mobile" to "БСПБ",
    )

    /** Название банка по пакету или null, если это не банк. */
    fun bank(pkg: String): String? = BANKS[pkg]

    /** Какие банки уже поддерживаются — показываем в настройках. */
    val supportedBanks: List<String> get() = BANKS.values.distinct().sorted()

    // «850 ₽», «1 234,50 руб», «1250.00 RUB», «1 234 рубля». Флаг u обязателен: без него
    // Java не складывает регистр кириллицы и «Баланс» не совпадёт с «баланс».
    private val AMOUNT = Regex(
        """(\d{1,3}(?:[\s\u00A0\u202F]\d{3})+(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)\s*(₽|руб(?:\.|лей|ля|ль)?|р\.|rub)""",
        setOf(RegexOption.IGNORE_CASE),
    )

    /**
     * Поступление. Слова, которые банк пишет только про деньги «на счёт»: раньше «Перевод 23 000 ₽»
     * без получателя уходил в расходы, и зарплата портила статистику.
     */
    private val INCOME_WORDS = Regex(
        """(?iu)(?<![а-яёa-z])(зачислен|пополнен|поступлен|поступил|пришл|возврат|вернул|перевод от|отправител|""" +
            """получен|начислен|доход|зарплат|аванс|кэшбэк|кешбэк)""",
    )
    /** Явная трата: если банк пишет так, это расход даже без названия магазина. */
    private val EXPENSE_WORDS = Regex(
        """(?iu)(?<![а-яёa-z])(покупка|покупку|оплата|оплачен|списание|списано|снятие|снято|платёж|платеж|""" +
            """комисси|штраф|подписк|отправлен|расход)""",
    )
    /** Перевод: трата, только если назван получатель. Иначе это поступление (в том числе между своими). */
    private val TRANSFER = Regex("""(?iu)(?<![а-яёa-z])(перевод|перевели|перевел|перевёл|сбп)""")
    private val RECIPIENT = Regex("""(?iu)(получател|кому|на счёт получател|на счет получател)""")

    /**
     * Одноразовые коды, пароли и подтверждения входа. Такие уведомления не должны даже попадать в разбор:
     * слушатель отбрасывает их до любой обработки ([isSecret]), а не полагается только на фильтр ниже.
     */
    private val SECRET = Regex(
        """(?iu)(код[\s:-]|код подтвержд|одноразов|пароль|password|passcode|otp\b|verification code|security code|\bpin\b|пин-код|никому не сообщайте|не сообщайте|подтвердите вход|вход в|авторизац|2fa|двухфактор)""",
    )

    /** Похоже на одноразовый код или пароль: это не трата, и хранить такой текст нельзя. */
    fun isSecret(title: String, text: String): Boolean = SECRET.containsMatchIn("$title · $text")

    // Служебные пуши: сумма есть, но траты нет. Никогда не пишем.
    private val HARD_SKIP = Regex(
        """(?iu)(код подтвержд|пароль|выписк|кэшбэк|кешбэк|бонус|акци|предложен|тариф|лимит|рейтинг|страховк|инвест|ставк|одобрен|заявк|подписк|напомин|между своими|между счетами|между вашими|внутрибанковск)""",
    )

    // «Баланс 12 340 ₽» — служебное, но в настоящей покупке банк пишет его рядом: гасим только без признаков операции.
    private val SOFT_SKIP = Regex("""(?iu)(баланс|остаток|доступн)""")

    private val CARD = Regex("""[*•·]{1,}\s?(\d{4})""")

    /** Слова, которые не могут быть названием магазина. */
    private val NOT_MERCHANT = setOf(
        "покупка", "покупку", "оплата", "оплачено", "списание", "перевод", "платёж", "платеж", "карта", "картой",
        "счет", "счёт", "успешно", "банк", "операция", "операции", "средства", "sms", "смс", "сообщение",
    )

    /**
     * Разбор уведомления. [knownBank] — название банка, если пакет известен; иначе null,
     * и тогда разбор идёт строже: такое уведомление никогда не пишется без подтверждения.
     */
    fun parse(title: String, text: String, knownBank: String?): BankPush? {
        val raw = listOf(title, text).filter { it.isNotBlank() }.joinToString(" · ").trim()
        if (raw.isBlank()) return null
        if (isSecret(title, text) || HARD_SKIP.containsMatchIn(raw)) return null
        val saysIncome = INCOME_WORDS.containsMatchIn(raw)
        val saysExpense = EXPENSE_WORDS.containsMatchIn(raw)
        val amount = operationAmount(raw) ?: return null
        // Знак перед суммой: «+5000 ₽» — поступление, «−500 ₽» — списание. Банки пишут так почти всегда.
        val sign = amount.sign
        if (SOFT_SKIP.containsMatchIn(raw) && !saysIncome && !saysExpense && sign == 0) return null
        // У незнакомого пакета без явного «покупка/оплата/списание» или знака не рискуем.
        if (knownBank == null && !saysIncome && !saysExpense && sign == 0) return null
        val amountMinor = toMinor(amount.value) ?: return null
        if (amountMinor <= 0) return null
        val merchant = (merchant(text.ifBlank { raw }, amount.value) ?: merchantFromTitle(title)).orEmpty()
        if (knownBank == null && merchant.isBlank()) return null
        // «Перевод 23 000 ₽» без получателя — это поступление или перевод между своими счетами,
        // а не трата. Раньше такие пуши попадали в расходы и портили статистику.
        val transferWithoutRecipient = TRANSFER.containsMatchIn(raw) && !RECIPIENT.containsMatchIn(raw) && !saysExpense
        return BankPush(
            amountMinor = amountMinor,
            currency = "RUB",
            // «Перевод от Ивана +5000 ₽» — это доход, хотя слово «перевод» есть и в тратах:
            // решает знак суммы, а без него — слово «зачисление/поступление/возврат».
            isIncome = when {
                sign > 0 -> true
                sign < 0 -> false
                saysIncome -> true
                transferWithoutRecipient -> true
                else -> false
            },
            merchant = merchant,
            card = CARD.find(raw)?.groupValues?.get(1),
            bank = knownBank ?: "Банк",
            raw = raw,
        )
    }

    /** Выбранная сумма операции и знак перед ней. */
    private data class AmountChoice(val value: String, val sign: Int)

    /** Границы смысловых кусков: запятая не внутри числа («90.00», «1 250,50»), точка в конце предложения. */
    private val CLAUSE_SPLIT = Regex("""[·•|;\n]+|,(?!\d)|\.(?=\s|$)""")

    /**
     * Сумма именно операции, а не остатка. В пушах часто рядом две суммы:
     * «Покупка на 90.00 RUB … Доступно 386.03 RUB» — «Доступно» это баланс, его брать нельзя.
     * Смотрим на ближайшее слово перед каждой суммой: покупка/оплата/списание/перевод важнее остатка.
     */
    private fun operationAmount(raw: String): AmountChoice? {
        var best: Pair<Int, AmountChoice>? = null
        for (clause in CLAUSE_SPLIT.split(raw)) {
            for (match in AMOUNT.findAll(clause)) {
                val before = clause.substring(0, match.range.first)
                val opAt = listOf(EXPENSE_WORDS, INCOME_WORDS, TRANSFER)
                    .flatMap { r -> r.findAll(before).map { it.range.last } }
                    .maxOrNull() ?: -1
                val softAt = SOFT_SKIP.findAll(before).map { it.range.last }.maxOrNull() ?: -1
                // Ближе к сумме стоит «Доступно/Баланс», а не операция — это остаток.
                if (softAt > opAt) continue
                val score = when {
                    opAt >= 0 -> 3
                    else -> 1
                }
                val choice = AmountChoice(match.groupValues[1], signOf(clause, match.range.first))
                if (best == null || score > best.first) best = score to choice
            }
        }
        return best?.second
    }

    /** 1 — перед суммой «+», −1 — «−»/«-», 0 — знака нет. */
    private fun signOf(raw: String, amountStart: Int): Int {
        val before = raw.substring(maxOf(0, amountStart - 5), amountStart)
        val plus = before.contains('+')
        val minus = before.any { it == '-' || it == '−' || it == '–' }
        return when {
            plus && !minus -> 1
            minus && !plus -> -1
            else -> 0
        }
    }

    /** «1 234,50» → 123450 копеек. */
    fun toMinor(value: String): Long? {
        val cleaned = value.replace(Regex("""[\s\u00A0\u202F]"""), "").replace(',', '.')
        val parts = cleaned.split('.')
        val rub = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val kop = parts.getOrNull(1)?.let { (it + "00").take(2).toLongOrNull() } ?: 0L
        return rub * 100 + kop
    }

    /**
     * Магазин из текста. Банки пишут по-разному:
     * «Покупка 850 ₽ · ПЯТЁРОЧКА», «Оплата 1 250 ₽ в YANDEX GO», «Покупка в магазине МАГНИТ: 500 ₽».
     */
    private fun merchant(text: String, amountText: String): String? {
        val segments = SEGMENT_SPLIT.split(text)
            .map { it.trim() }
            .filter { it.isNotBlank() }
        // «Сбер · карта 8123» — это банк и карта, а не магазин: такие строки пропускаем целиком.
        val usable = segments.filter { !bankOnlySegment(it) }
        // Сумма и магазин в одном куске: «Оплата 1 250 ₽ в YANDEX GO прошла успешно».
        for (segment in usable) {
            if (!segment.contains(amountText)) continue
            Regex("""(?iu)(?<![а-яёa-z])в\s+(\S.*)$""").find(segment)?.let { match ->
                cleanMerchant(match.groupValues[1])?.let { return it }
            }
        }
        // Магазин отдельным куском: «ПЯТЁРОЧКА», «MAGNUM CASH&CARRY», «ПЯТЁРОЧКА 1234».
        for (segment in usable) {
            if (segment.contains(amountText)) continue
            if (HARD_SKIP.containsMatchIn(segment) || SOFT_SKIP.containsMatchIn(segment)) continue
            // Цифра в куске — ещё не повод выбрасывать его: у магазина часто есть номер точки.
            // Выбрасываем только строки без названия — дату, время, маску карты, остаток.
            if (Regex("""\d""").containsMatchIn(segment) && !storeWithNumber(segment)) continue
            cleanMerchant(segment)?.let { return it }
        }
        return null
    }

    /**
     * Разделители частей пуша. Точка внутри суммы («90.00 RUB») или инициалов — не граница:
     * делим только по точке в конце предложения, иначе сумма «90.00 RUB» разваливалась на куски.
     */
    private val SEGMENT_SPLIT = Regex("""[·•|;\n]+|\.(?=\s|$)""")

    /** Название приложения/банка в заголовке — не магазин: «Яндекс Пэй», «СберБанк», «Уведомление». */
    private val TITLE_NOT_MERCHANT = Regex(
        """(?iu)^(?:яндекс\s*пэй|yandex\s*pay|яндекс\s*банк|банк[\p{L}]*|уведомлени[\p{L}]*|операци[\p{L}]*|платеж[\p{L}]*|платёж[\p{L}]*|""" +
            """покупк[\p{L}]*|оплат[\p{L}]*|списани[\p{L}]*|зачислени[\p{L}]*|перевод[\p{L}]*|доступно|баланс|остаток|карта|картой)$""",
    )

    /**
     * Магазин из заголовка уведомления. У Яндекс Пэй и некоторых банков в заголовке именно магазин
     * («Солнечный день», «Транспорт Новосибирска»), а в тексте — только сумма и остаток.
     */
    private fun merchantFromTitle(title: String): String? {
        val t = title.trim()
        if (t.length < 3) return null
        if (AMOUNT.containsMatchIn(t)) return null
        if (TITLE_NOT_MERCHANT.matches(t)) return null
        if (SERVICE_START.containsMatchIn(t)) return null
        return cleanMerchant(t)
    }

    /** Служебное начало строки: «Баланс 100 ₽», «Карта *8123», «Операция 08:45». */
    private val SERVICE_START = Regex(
        """(?iu)^(?:баланс|остаток|доступно|карта|картой|счет|счёт|код|дата|время|операция|сумма|комисси|лимит|платеж|платёж|перевод|списание|покупка|оплата)(?![\p{L}])""",
    )

    /** Имя банка с номером карты: «Sber 8013», «Тинькофф ••8123» — это не магазин. */
    private val BANK_LABEL = Regex(
        """(?iu)^(?:сбер[\p{L}]*|sber[\p{L}]*|тинькофф[\p{L}]*|tinkoff[\p{L}]*|т-?банк[\p{L}]*|альфа[\p{L}]*|alfa[\p{L}]*|втб[\p{L}]*|vtb[\p{L}]*|""" +
            """райф[\p{L}]*|газпромбанк[\p{L}]*|росбанк[\p{L}]*|совкомбанк[\p{L}]*|открытие|озон|яндекс|псб|мтс|почта|хоум|уралсиб[\p{L}]*|ак\s*барс|рнкб|бспб)(?![\p{L}])""",
    )

    /** «ПЯТЁРОЧКА 1234», «АЗС 42» — название точки с номером, а не служебная строка с цифрами. */
    private fun storeWithNumber(segment: String): Boolean {
        val v = segment.trim()
        if (SERVICE_START.containsMatchIn(v) || BANK_LABEL.containsMatchIn(v)) return false
        val m = Regex("""^(.+?)\s+\d{1,6}$""").find(v) ?: return false
        return m.groupValues[1].count { it.isLetter() } >= 3
    }

    /**
     * Строка целиком про банк и карту: «Сбер», «Sber 8013», «Карта *8123», «Сбербанк · карта 8123».
     * Такие строки в поиске магазина пропускаем: иначе названием траты становился банк.
     * «Яндекс Go» или «МТС Деньги» магазином остаются — там есть второе слово.
     */
    private fun bankOnlySegment(segment: String): Boolean {
        val v = segment.trim().trim('·', '•', '*', ' ')
        if (v.isEmpty()) return false
        if (!BANK_LABEL.containsMatchIn(v)) return false
        val words = v.split(Regex("""[\s·•*&/,.]+""")).filter { it.isNotBlank() }
        // Остались только банк, карта, цифры и служебные слова — это не магазин.
        val rest = words.filterNot { w ->
            w.any { it.isDigit() } || Regex("""(?iu)^(?:карта|картой|карту|счет|счёт|счету|баланс|остаток|операция|сбер[\p{L}]*|sber[\p{L}]*|тинькофф[\p{L}]*|tinkoff[\p{L}]*|т-?банк[\p{L}]*|альфа[\p{L}]*|альфабанк|alfa[\p{L}]*|втб[\p{L}]*|vtb[\p{L}]*|райф[\p{L}]*|газпромбанк[\p{L}]*|росбанк[\p{L}]*|совкомбанк[\p{L}]*|открытие|озон|яндекс|псб|мтс|почта|хоум|уралсиб[\p{L}]*|ак|барс|рнкб|бспб|банк)$""").matches(w)
        }
        return rest.isEmpty()
    }

    /** Магазин не может быть названием банка: «Сбер», «Тинькофф», «Альфа-Банк». */
    private fun bankNameOnly(v: String): Boolean = bankOnlySegment(v)

    private fun cleanMerchant(raw: String): String? {
        var v = raw.trim().trim('"', '«', '»', '\'', ':', ',', '—', '-', '.')
        v = Regex("""(?iu)\s+(?:прошл[\p{L}]*|успешн[\p{L}]*|выполнен[\p{L}]*|одобрен[\p{L}]*|подтвержден[\p{L}]*|зачислен[\p{L}]*)(?:\s.*)?$""").replace(v, "")
        v = Regex("""(?iu)^(?:в\s+)?(магазине|магазин|аптеке|аптека|кафе|ресторане|сервисе|сайте)\s+""").replace(v, "")
        v = Regex("""(?iu)\s+(?:по карте|картой|карта)(?![\p{L}]).*$""").replace(v, "")
        v = Regex("""\s*[*•·]{1,}\s?\d{4}\s*$""").replace(v, "")
        v = Regex("""\s{2,}""").replace(v.trim(), " ")
        if (v.length < 3) return null
        if (v.lowercase() in NOT_MERCHANT) return null
        // «Сбер», «Sber 8013», «Карта *8123» — не магазин.
        if (bankNameOnly(v)) return null
        // Банки пишут магазины капсом: «ПЯТЁРОЧКА» → «Пятёрочка». Латиницу не трогаем: «MAGNUM CASH&CARRY».
        if (v.length > 4 && v.none { it in 'a'..'z' || it in 'A'..'Z' } && v == v.uppercase()) {
            v = v.lowercase().replaceFirstChar { it.titlecase() }
        }
        return v.take(60)
    }
}
