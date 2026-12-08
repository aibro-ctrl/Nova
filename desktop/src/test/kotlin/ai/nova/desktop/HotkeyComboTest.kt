package ai.nova.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Сочетания из настроек: строка «Ctrl+Alt+Space» должна давать понятные коды клавиш,
 * а мусор — отказ, чтобы окно не показало «включено», когда ничего не работает.
 */
class HotkeyComboTest {

    @Test
    fun parsesModifiersAndKey() {
        val ask = assertNotNull(HotkeyCombo.parse("Ctrl+Alt+Space"))
        assertEquals(0x20, ask.key, "пробел — код 0x20")
        assertEquals(
            HotkeyCombo.WIN_CONTROL or HotkeyCombo.WIN_ALT or HotkeyCombo.WIN_NOREPEAT,
            ask.modifiers,
            "Ctrl и Alt без повторов",
        )

        val dictate = assertNotNull(HotkeyCombo.parse("ctrl+shift+d"))
        assertEquals('D'.code, dictate.key, "буква в любом регистре")
        assertEquals(HotkeyCombo.WIN_CONTROL or HotkeyCombo.WIN_SHIFT or HotkeyCombo.WIN_NOREPEAT, dictate.modifiers)

        val fnKey = assertNotNull(HotkeyCombo.parse("Alt+F9"))
        assertEquals(0x78, fnKey.key, "F9")
    }

    @Test
    fun rejectsCombinationsThatWouldBreakTyping() {
        assertNull(HotkeyCombo.parse("Shift+A"), "без Ctrl, Alt или Win сочетание перекрыло бы обычный ввод")
        assertNull(HotkeyCombo.parse("Ctrl"), "нечего нажимать")
        assertNull(HotkeyCombo.parse("Ctrl+Alt+НетТакой"), "неизвестная клавиша")
        assertNull(HotkeyCombo.parse("Meta+Alt+A"), "неизвестный модификатор")
        assertNull(HotkeyCombo.parse(""), "пустая настройка")
        assertNull(HotkeyCombo.parse(null), "настройки нет")
    }

    @Test
    fun describeBuildsCanonicalText() {
        // Порядок модификаторов всегда один: иначе «Alt+Ctrl+D» и «Ctrl+Alt+D» выглядели бы разными.
        assertEquals("Ctrl+Alt+D", HotkeyCombo.describe(ctrl = true, alt = true, shift = false, win = false, key = "D"))
        assertEquals("Ctrl+Alt+D", HotkeyCombo.describe(ctrl = true, alt = true, shift = false, win = false, key = "d"))
        assertEquals("Ctrl+Shift+F9", HotkeyCombo.describe(ctrl = true, alt = false, shift = true, win = false, key = "F9"))
        assertEquals("Win+K", HotkeyCombo.describe(ctrl = false, alt = false, shift = false, win = true, key = "K"))
        assertEquals("Ctrl+Alt+NUM4", HotkeyCombo.describe(ctrl = true, alt = true, shift = false, win = false, key = "NUM4"))
    }

    @Test
    fun describeKeepsOnlyCombinationsThatRegister() {
        // Без Ctrl, Alt или Win сочетание перехватило бы обычный ввод — в настройки такое не пишем.
        assertNull(HotkeyCombo.describe(ctrl = false, alt = false, shift = true, win = false, key = "A"))
        assertNull(HotkeyCombo.describe(ctrl = false, alt = false, shift = false, win = false, key = "A"))
        assertNull(HotkeyCombo.describe(ctrl = true, alt = true, shift = false, win = false, key = "НетТакой"))
        assertNull(HotkeyCombo.describe(ctrl = true, alt = true, shift = false, win = false, key = null))
        // Модификаторы не считаются клавишей: ждём настоящую.
        assertNull(HotkeyCombo.describe(ctrl = true, alt = false, shift = false, win = false, key = ""))
    }

    @Test
    fun describedCombinationParsesBack() {
        val text = assertNotNull(HotkeyCombo.describe(ctrl = true, alt = false, shift = true, win = false, key = "PAGEUP"))
        val combo = assertNotNull(HotkeyCombo.parse(text))
        assertEquals(0x21, combo.key, "Page Up")
        assertEquals(HotkeyCombo.WIN_CONTROL or HotkeyCombo.WIN_SHIFT or HotkeyCombo.WIN_NOREPEAT, combo.modifiers)
    }

    @Test
    fun defaultsAreParsable() {
        assertNotNull(HotkeyCombo.parse("Ctrl+Alt+Space"))
        assertNotNull(HotkeyCombo.parse("Ctrl+Alt+D"))
        assertEquals(0x20, GlobalHotkey.DEFAULT_ASK.key)
        assertEquals(0x44, GlobalHotkey.DEFAULT_DICTATE.key)
    }
}
