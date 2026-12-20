package ai.nova.app

import ai.nova.app.voice.NovaVoice
import ai.nova.app.voice.NovaVoiceModels
import ai.nova.app.voice.VoiceFamily
import ai.nova.app.voice.VoiceProcessKey
import ai.nova.core.nlp.Gender
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Field

/**
 * Голос в сборе: голос говорит из своего пакета, словарь у всех один (новый), перезапуск при смене
 * голоса не нужен. Статический ключ процесса сбрасываем отражением.
 */
@RunWith(AndroidJUnit4::class)
class NovaVoiceDictTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val models by lazy { NovaVoiceModels(context) }

    @After
    fun resetProcessKey() {
        field().set(null, null)
    }

    private fun field(): Field = NovaVoice::class.java.getDeclaredField("processKey").apply { isAccessible = true }

    private fun setKey(key: VoiceProcessKey?) = field().set(null, key)

    private fun novaVoice(id: String) = NovaVoice(
        models, voiceId = { id }, rate = { 1f }, pitch = { 1f }, volume = { 1f },
        gender = { Gender.FEMININE },
    )

    /** Голос установлен и говорит из своего словаря; звук проверяем настоящим AudioTrack. */
    @Test
    fun novaVoiceSpeaksFromItsOwnDictionary() {
        val id = NovaVoiceModels.VOICES.firstOrNull { it.family == VoiceFamily.NOVA && models.isReady(it.id) }?.id
        org.junit.Assume.assumeTrue("нет скачанного голоса", id != null)
        setKey(null)
        val voice = novaVoice(id!!)

        assertFalse("первый голос не требует перезапуска", voice.needsRestart(id))
        assertTrue("голос говорит", runBlocking { voice.speak("Проверка словаря произношения.") })
        assertEquals("в процессе загружен словарь этого голоса", models.processKey(id), NovaVoice.processKey)
        assertEquals(VoiceFamily.NOVA, NovaVoice.processFamily)
        assertTrue("голос не сказал фразу с ударением", runBlocking { voice.speak(ai.nova.core.voice.Stress.apply("Он звонит про каталог")) })
    }

    /** Голос на том же словаре перезапуска не требует — даже если это другая модель. */
    @Test
    fun sameDictionaryNeedsNoRestart() {
        val ready = NovaVoiceModels.VOICES.filter { models.isReady(it.id) }
        org.junit.Assume.assumeTrue("нужны два скачанных голоса", ready.size >= 2)
        setKey(null)
        val first = ready[0].id
        val voice = novaVoice(first)
        assertTrue(runBlocking { voice.speak("Первый голос.") })
        val second = ready[1].id
        assertFalse("голос на том же словаре перезапуска не требует", voice.needsRestart(second))
        assertTrue("и сразу говорит", runBlocking { voice.speak("Второй голос.", voice = second) })
    }

    /** Убранный старый голос не считается выбранным и не мешает говорить новым. */
    @Test
    fun retiredVoiceFallsBackToDefault() {
        setKey(null)
        val voice = novaVoice("denis")
        val ready = NovaVoiceModels.VOICES.any { models.isReady(it.id) }
        org.junit.Assume.assumeTrue("нет скачанного голоса", ready)
        val playable = voice.playable("denis")
        assertTrue("должен выбраться скачанный голос", playable != null && models.isReady(playable))
    }
}
