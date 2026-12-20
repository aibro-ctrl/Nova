package ai.nova.app

import ai.nova.app.voice.NovaVoiceModels
import ai.nova.app.voice.VoiceFamily
import ai.nova.app.voice.VoiceProcessKey
import ai.nova.core.voice.Stress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Каталог голосов: у всех один новый словарь произношения, версии закреплены, а по ключу процесса
 * видно, когда нужен перезапуск. Старого классического словаря Piper в каталоге больше нет.
 */
class VoiceCatalogTest {

    private val pinned = Regex("""(resolve|/espeak-ng-data)/[0-9a-f]{7,40}/|/espeak-ng-data/[0-9a-f]{40}/""")

    @Test
    fun `все голоса на новом словаре с ударениями`() {
        for (v in NovaVoiceModels.VOICES) {
            assertEquals(VoiceFamily.NOVA, v.family, "голос ${v.id}")
            assertEquals(NovaVoiceModels.NOVA_DICT_V1, v.dict, "голос ${v.id}: словарь должен быть закреплён за голосом")
            assertTrue(v.dict!!.files.isNotEmpty(), "голос ${v.id}: пустой словарь")
        }
    }

    @Test
    fun `старые голоса убраны, а Катя осталась`() {
        val ids = NovaVoiceModels.VOICES.map { it.id }.toSet()
        assertTrue("katya" in ids, "Катя должна остаться в каталоге")
        for (old in listOf("irina", "denis", "dmitri", "ruslan")) {
            assertTrue(old !in ids, "старого голоса $old не должно быть в каталоге")
        }
    }

    @Test
    fun `добавлены новые голоса для нового словаря`() {
        val ids = NovaVoiceModels.VOICES.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf("maria", "natalya", "pavel", "maksim", "ivan")), ids.toString())
        assertTrue("anton" !in ids, "Антон убран как неудачный голос")
        assertEquals("pavel", NovaVoiceModels.defaultIdFor(ai.nova.core.nlp.Gender.MASCULINE))
        assertEquals(NovaVoiceModels.DEFAULT, NovaVoiceModels.defaultIdFor(ai.nova.core.nlp.Gender.FEMININE))
    }

    @Test
    fun `версия словаря совпадает с закреплённой`() {
        assertEquals(NovaVoiceModels.NOVA_DICT_VERSION, NovaVoiceModels.NOVA_DICT_V1.version)
        assertTrue(NovaVoiceModels.NOVA_DICT_V1.note.isNotBlank(), "не написано, что даёт словарь")
    }

    @Test
    fun `файлы словаря закреплены и посчитаны`() {
        val dict = NovaVoiceModels.NOVA_DICT_V1
        assertEquals(dict.files.map { it.name }.distinct().size, dict.files.size, "имена файлов словаря повторяются")
        for (f in dict.files) {
            assertTrue(Regex("""[0-9a-f]{64}""").matches(f.sha256), "файл ${f.name}: контрольная сумма не посчитана")
            assertTrue(f.bytes > 0, "файл ${f.name}: размер неизвестен")
            assertTrue(pinned.containsMatchIn(f.url), "файл ${f.name}: адрес не закреплён за версией — ${f.url}")
        }
        assertEquals(dict.files.sumOf { it.bytes }, dict.bytes)
    }

    @Test
    fun `у каждого голоса свои файлы и понятный адрес`() {
        assertEquals(NovaVoiceModels.VOICES.map { it.id }.distinct().size, NovaVoiceModels.VOICES.size, "id голосов повторяются")
        for (v in NovaVoiceModels.VOICES) {
            assertTrue(v.files.isNotEmpty(), "голос ${v.id}: нечего скачивать")
            for (f in v.files) {
                assertTrue(Regex("""[0-9a-f]{64}""").matches(f.sha256), "голос ${v.id}, файл ${f.name}: сумма не посчитана")
                assertTrue(f.url.startsWith("https://"), "голос ${v.id}: адрес без https")
            }
        }
    }

    @Test
    fun `ключ процесса различает версию словаря`() {
        val keys = NovaVoiceModels.VOICES.map { it.catalogKey }.distinct()
        assertEquals(1, keys.size, "все голоса на одном словаре — один процесс")
        assertEquals(VoiceProcessKey(VoiceFamily.NOVA, NovaVoiceModels.NOVA_DICT_VERSION), keys.single())
        val next = VoiceProcessKey(VoiceFamily.NOVA, "v2")
        assertNotEquals(keys.single(), next, "другая версия словаря — тоже перезапуск")
        assertNotEquals(VoiceProcessKey(VoiceFamily.NOVA, null), keys.single(), "голос без словаря не равен голосу со словарём")
    }

    @Test
    fun `имена всех голосов есть в словаре ударений`() {
        val missing = NovaVoiceModels.VOICES.filterNot { v -> Stress.apply(v.title).any { it == Stress.MARK } }
        assertTrue(missing.isEmpty(), "нет ударения: ${missing.joinToString { it.title }}")
    }
}
