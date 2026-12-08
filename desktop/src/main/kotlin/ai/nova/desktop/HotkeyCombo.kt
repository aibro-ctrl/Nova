package ai.nova.desktop

/**
 * Сочетание клавиш, записанное человеком: «Ctrl+Alt+Space», «Ctrl+Shift+D», «Alt+F9».
 *
 * Хранится текстом в настройках, а в виртуальные коды Win32 переводится при регистрации.
 * Одна строка — одно сочетание, поэтому настройку можно показать полем ввода и не заводить
 * отдельный экран.
 */
data class HotkeyCombo(val modifiers: Int, val key: Int) {

    companion object {
        /** Модификаторы Windows. */
        const val WIN_ALT = 0x0001
        const val WIN_CONTROL = 0x0002
        const val WIN_SHIFT = 0x0004
        const val WIN_WIN = 0x0008
        const val WIN_NOREPEAT = 0x4000

        /** Виртуальные коды Windows: буквы и цифры совпадают с символами, служебные — по таблице. */
        private val WIN_KEYS = mapOf(
            "SPACE" to 0x20,
            "ENTER" to 0x0D,
            "TAB" to 0x09,
            "ESC" to 0x1B,
            "LEFT" to 0x25,
            "UP" to 0x26,
            "RIGHT" to 0x27,
            "DOWN" to 0x28,
            "INSERT" to 0x2D,
            "DELETE" to 0x2E,
            "HOME" to 0x24,
            "END" to 0x23,
            "PAGEUP" to 0x21,
            "PAGEDOWN" to 0x22,
            "MINUS" to 0xBD,
            "EQUALS" to 0xBB,
            "COMMA" to 0xBC,
            "PERIOD" to 0xBE,
            "SLASH" to 0xBF,
            "BACKTICK" to 0xC0,
            "SEMICOLON" to 0xBA,
            "QUOTE" to 0xDE,
            "BACKSLASH" to 0xDC,
            "LEFT_BRACKET" to 0xDB,
            "RIGHT_BRACKET" to 0xDD,
        ) + (1..24).associate { "F$it" to 0x6F + it } + (0..9).associate { "NUM$it" to 0x60 + it }

        /**
         * Разобрать строку настройки. Неразобранное сочетание возвращает null — вызывающий код
         * тогда берёт значение по умолчанию и пишет в журнал, что настройка не понята.
         */
        fun parse(text: String?): HotkeyCombo? {
            val parts = text.orEmpty().split('+').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            val name = parts.last().uppercase()
            var mods = 0
            for (raw in parts.dropLast(1)) {
                mods = mods or when (raw.lowercase()) {
                    "ctrl", "control", "управление" -> WIN_CONTROL
                    "alt", "option", "опция" -> WIN_ALT
                    "shift" -> WIN_SHIFT
                    "win", "cmd", "command", "super" -> WIN_WIN
                    else -> return null
                }
            }
            if (mods and (WIN_CONTROL or WIN_ALT or WIN_WIN) == 0) return null
            val key = WIN_KEYS[name] ?: if (name.length == 1 && name[0].isLetterOrDigit()) name[0].code else return null
            // Ctrl+Alt без повторов: удержание клавиши не должно вызывать Нову десять раз.
            return HotkeyCombo(mods or WIN_NOREPEAT, key)
        }

        /**
         * Сочетание из нажатого человеком: модификаторы и имя клавиши → строка настройки.
         *
         * Порядок модификаторов всегда один и тот же (Ctrl, Alt, Shift, Win): иначе «Alt+Ctrl+D» и
         * «Ctrl+Alt+D» выглядели бы разными сочетаниями. Возвращает null, если сочетание не годится —
         * нет ни Ctrl, ни Alt, ни Win, или клавиша не поддерживается: записывать его в настройки нельзя.
         */
        fun describe(ctrl: Boolean, alt: Boolean, shift: Boolean, win: Boolean, key: String?): String? {
            val name = key?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (!ctrl && !alt && !win) return null
            val text = buildString {
                if (ctrl) append("Ctrl+")
                if (alt) append("Alt+")
                if (shift) append("Shift+")
                if (win) append("Win+")
                append(name.uppercase())
            }
            // Проверка тем же разбором, что и при регистрации: в настройки не попадёт то, что не зарегистрируется.
            return text.takeIf { parse(it) != null }
        }
    }
}
