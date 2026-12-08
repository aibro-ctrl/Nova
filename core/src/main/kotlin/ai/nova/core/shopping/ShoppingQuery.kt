package ai.nova.core.shopping

/** Категория товара — от неё зависит, какие вопросы вообще уместны. */
enum class ShoppingCategory(val title: String) {
    SHOES("обувь"),
    CLOTHES("одежда"),
    OUTERWEAR("верхняя одежда"),
    TECH("техника"),
    HOME("дом"),
    PET("товары для животных"),
    AUTO("авто"),
    FOOD("продукты"),
    KIDS("детское"),
    BEAUTY("косметика"),
    SPORT("спорт"),
    GARDEN("сад и огород"),
    BOOKS("книги и канцелярия"),
    OTHER("товары"),
    ;

    /** У обуви и одежды размер обязателен: без него подборка бессмысленна. */
    val needsSize: Boolean get() = this == SHOES || this == CLOTHES || this == OUTERWEAR
}

/**
 * Что человек хочет купить: собирается из его слов, сессии и памяти. Незаполненные поля — null,
 * а не «любой»: иначе Нова перестанет спрашивать то, что действительно нужно.
 */
data class ShoppingQuery(
    /** Свободный текст запроса без служебных слов («кеды puma»). Уходит в поиск площадки. */
    val text: String = "",
    val category: ShoppingCategory = ShoppingCategory.OTHER,
    val brand: String? = null,
    val size: String? = null,
    val color: String? = null,
    /** Бюджет сверху, рубли. */
    val priceTo: Int? = null,
    val priceFrom: Int? = null,
    val quantity: Int = 1,
    val marketplaces: Set<Marketplace> = emptySet(),
    /** Объём или вес упаковки — важен для корма, бытовой химии, продуктов. */
    val volume: String? = null,
    /** Вид животного или другое уточнение, без которого подборка будет неверной. */
    val subject: String? = null,
    /** «только с рейтингом от 4,5» — жёсткое требование человека. */
    val minRating: Double? = null,
) {
    /** Текст для площадки: «кеды puma 46». */
    fun searchText(): String {
        val parts = ArrayList<String>(4)
        // «кеды puma» + бренд Puma — площадке хватит одного упоминания.
        fun add(value: String?) {
            val v = value?.trim().orEmpty()
            if (v.isEmpty()) return
            val already = parts.joinToString(" ").lowercase()
            if (already.contains(v.lowercase())) return
            parts += v
        }
        add(text.ifBlank { category.title })
        add(brand)
        add(size?.let { if (category == ShoppingCategory.SHOES) "$it размер" else it })
        add(color)
        add(volume)
        // Животное часто названо прямо в просьбе («корм для кошки», «кошачий корм») — второй раз не добавляем.
        val asked = text.lowercase()
        add(subject?.takeUnless { s -> ShoppingSubjects.roots(s).any { it in asked } })
        return parts.joinToString(" ").trim()
    }

    /**
     * Вопросы, которые действительно нужно задать. Бюджет не спрашиваем: поиск работает и без него,
     * а деньги — не тот вопрос, который стоит задавать на каждый запрос.
     */
    fun questions(profile: ShoppingFacts): List<ShoppingQuestion> {
        val out = ArrayList<ShoppingQuestion>()
        if (category.needsSize && size == null) {
            out += ShoppingQuestion(ShoppingQuestion.Kind.SIZE, profile.sizeFor(category, text))
        }
        if (category == ShoppingCategory.PET && subject == null) {
            out += ShoppingQuestion(ShoppingQuestion.Kind.SUBJECT, profile.petKind)
        }
        return out.take(2)
    }
}

/** Уточняющий вопрос: один, максимум два — не допрос. */
data class ShoppingQuestion(val kind: Kind, val suggestion: String? = null) {
    enum class Kind { SIZE, SUBJECT }
}

/**
 * Факты о человеке, полезные для будущих покупок. Постоянные (размер, бренд, вид животного)
 * отделены от разовых параметров текущего поиска: разовое в память не попадает.
 */
data class ShoppingFacts(
    val shoeSize: String? = null,
    /** Общий размер одежды — запасной вариант, если верх и низ не заполнены. */
    val clothesSize: String? = null,
    val topSize: String? = null,
    val bottomSize: String? = null,
    val preferredBrands: List<String> = emptyList(),
    val petKind: String? = null,
) {
    /**
     * Размер для этой покупки. У одежды он зависит от вещи: джинсы и брюки — низ, свитер и куртка — верх.
     * Пусто — размеров не знаем, и Нова спросит.
     */
    fun sizeFor(category: ShoppingCategory, text: String): String? = when (category) {
        ShoppingCategory.SHOES -> shoeSize
        ShoppingCategory.CLOTHES, ShoppingCategory.OUTERWEAR ->
            if (ShoppingIntent.isBottom(text)) bottomSize ?: clothesSize else topSize ?: clothesSize
        else -> null
    }

    /** Профиль главнее памяти: размеры, заполненные в профиле, человек указал осознанно. */
    fun withProfile(sizes: BodySizes): ShoppingFacts = copy(
        shoeSize = sizes.shoeSize ?: shoeSize,
        topSize = sizes.topSize ?: topSize,
        bottomSize = sizes.bottomSize ?: bottomSize,
    )

    companion object {
        /** Группы фактов, которые имеет смысл запоминать между покупками. */
        val LONG_TERM = setOf("shoe_size", "clothes_size", "top_size", "bottom_size", "preferred_brand", "pet_kind", "preferred_color")
    }
}

/** Какой именно размер: у обуви, верха и низа одежды они разные. */
enum class BodySizeKind { SHOES, TOP, BOTTOM }

/**
 * Размеры человека из профиля (настройки, не память): обувь, верх и низ одежды.
 * Пустая строка — не заполнено.
 */
data class BodySizes(
    val shoeSize: String? = null,
    val topSize: String? = null,
    val bottomSize: String? = null,
) {
    val isEmpty: Boolean get() = shoeSize == null && topSize == null && bottomSize == null

    companion object {
        fun of(shoe: String?, top: String?, bottom: String?): BodySizes = BodySizes(
            shoeSize = shoe?.trim()?.takeIf { it.isNotEmpty() },
            topSize = top?.trim()?.takeIf { it.isNotEmpty() },
            bottomSize = bottom?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
}
