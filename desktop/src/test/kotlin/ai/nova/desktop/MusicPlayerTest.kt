package ai.nova.desktop

import ai.nova.core.skills.MusicApp
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Музыка на компьютере: папка с файлами и сервисы в браузере. */
class MusicPlayerTest {
    private val dir: File = Files.createTempDirectory("nova-music-test").toFile()

    @AfterTest fun cleanup() { dir.deleteRecursively() }

    private fun player(
        source: MusicSource,
        opened: MutableList<String> = ArrayList(),
        files: MutableList<File> = ArrayList(),
    ) = MusicPlayer(
        settings = { DesktopSettings.Values(musicSource = source.id, musicFolder = dir.absolutePath) },
        browse = { url -> opened += url; true },
        openFile = { f -> files += f; true },
    )

    @Test fun `звук ищет трек на сайте в браузере`() {
        val opened = ArrayList<String>()
        val (phrase, ok) = player(MusicSource.ZVUK, opened).play("кино — группа крови")
        assertTrue(ok)
        assertTrue(phrase.contains("Звук"), phrase)
        assertTrue(opened.single().startsWith("https://zvuk.com/search?query="), opened.single())
    }

    @Test fun `названное приложение важнее источника из настроек`() {
        val opened = ArrayList<String>()
        // В настройках папка, но человек попросил Яндекс Музыку — открываем её сайт.
        val (phrase, ok) = player(MusicSource.FOLDER, opened).playIn(MusicApp.YANDEX, "кино")
        assertTrue(ok)
        assertTrue(phrase.contains("Яндекс Музыка"), phrase)
        assertTrue(opened.single().startsWith("https://music.yandex.ru/search?text="), opened.single())
    }

    @Test fun `без названия открываем сам сервис`() {
        val opened = ArrayList<String>()
        val (phrase, ok) = player(MusicSource.ZVUK, opened).playIn(MusicApp.ZVUK, "")
        assertTrue(ok)
        assertTrue(phrase.contains("Звук"), phrase)
        assertEquals("https://zvuk.com/collection", opened.single())
    }

    @Test fun `локальная папка открывает найденный файл плеером`() {
        File(dir, "Кино").mkdirs()
        val track = File(File(dir, "Кино"), "Группа крови.mp3")
        track.writeBytes(ByteArray(16))
        val files = ArrayList<File>()
        val (phrase, ok) = player(MusicSource.FOLDER, files = files).play("группа крови")
        assertTrue(ok, phrase)
        assertEquals(track.absolutePath, files.single().absolutePath)
    }

    @Test fun `в пустой папке честно говорим, что трека нет`() {
        val (phrase, ok) = player(MusicSource.FOLDER).play("группа крови")
        assertTrue(!ok)
        assertTrue(phrase.contains("не нашла"), phrase)
    }
}
