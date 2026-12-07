package ai.nova.core.util

/**
 * Палитра фирменной сферы — одна на телефон, часы и компьютер.
 *
 * Цвет состояния виден без слов: слушаю — голубой, думаю — фиолетовый, говорю — янтарный,
 * ошибка — красный. В покое телефон и компьютер берут цвет выбранного оформления ([idleFor]),
 * а часы остаются с мятным — это их собственный вид. Цвета хранятся числами ARGB, чтобы core
 * оставался без зависимости от Compose, а интерфейсы переводили их в свои `Color`.
 */
object OrbPalette {

    /** Четыре оттенка сферы: светлый верх, ядро, тень в глубине и цвет штрихов внутри. */
    data class Tone(val top: Long, val core: Long, val deep: Long, val ink: Long)

    /**
     * Штрихи эквалайзера всегда белые: на телефоне и компьютере чёрная волна выглядела
     * грязным пятном посреди светящейся сферы, а белая читается как свет.
     */
    private const val INK = 0xFFFFFFFF

    /**
     * Покой в цвете оформления: верх светлее, глубина темнее, штрихи всегда белые.
     * Так сфера не спорит с темой, а состояние по-прежнему читается по цвету.
     */
    fun idleFor(accent: Long): Tone {
        val base = accent or 0xFF000000L
        val top = mix(base, 0xFFFFFFFF, 0.45)
        val deep = mix(base, 0xFF000000, 0.42)
        return Tone(top, base, deep, INK)
    }

    /** Смешивание двух цветов ARGB: [amount] — доля [towards]. */
    private fun mix(from: Long, towards: Long, amount: Double): Long {
        fun channel(shift: Int): Int {
            val a = (from shr shift and 0xFF).toInt()
            val b = (towards shr shift and 0xFF).toInt()
            return (a + (b - a) * amount).toInt().coerceIn(0, 255)
        }
        return 0xFF000000L or
            (channel(16).toLong() shl 16) or (channel(8).toLong() shl 8) or channel(0).toLong()
    }

    fun of(state: String): Tone = when (state.uppercase()) {
        "LISTENING" -> Tone(0xFFA8DEFF, 0xFF5AC8FA, 0xFF1F6E96, INK)
        "THINKING" -> Tone(0xFFCDBAFF, 0xFFA78BFA, 0xFF56379F, INK)
        "SPEAKING" -> Tone(0xFFFFE0A8, 0xFFFFC46B, 0xFF9A6A1F, INK)
        "ERROR" -> Tone(0xFFFF9A96, 0xFFFF5A5F, 0xFF8E1F26, INK)
        else -> Tone(0xFFA6EEDC, 0xFF7BD8C0, 0xFF2C6E60, INK)
    }
}
