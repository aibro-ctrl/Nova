package ai.nova.desktop

import ai.nova.core.skills.MusicApp
import java.io.File

/**
 * Откуда компьютер берёт музыку. На телефоне источник один — плеер системы; здесь их три,
 * и человек выбирает сам: своя папка (файлы на диске), Звук или Яндекс Музыка в браузере.
 */
enum class MusicSource(val id: String, val title: String, val hint: String) {
    FOLDER("folder", "Локально", "Папка с музыкой на компьютере: файлы и вложенные папки"),
    ZVUK("zvuk", "Звук", "zvuk.com — любимое и плейлисты из вашего аккаунта в браузере"),
    YANDEX("yandex", "Яндекс Музыка", "music.yandex.ru — то же, что в браузере, где вы вошли");

    companion object {
        fun of(id: String?): MusicSource = entries.firstOrNull { it.id == id } ?: FOLDER
    }
}

/**
 * Музыка на компьютере: локальная папка или веб-сервис в браузере.
 *
 * Для локальной папки поиск идёт по вложенным папкам — музыка обычно разложена по исполнителям
 * и альбомам. Найденный файл открывается плеером по умолчанию (как двойной щелчок в проводнике):
 * так работают и Windows Media Player, и VLC, и любой другой выбранный плеер.
 */
class MusicPlayer(
    private val settings: () -> DesktopSettings.Values,
    private val browse: (String) -> Boolean,
    private val openFile: (File) -> Boolean,
) {
    private val home = File(System.getProperty("user.home"))

    /** Расширения, которые понимает почти любой плеер. */
    private val extensions = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "aiff")

    /** Папка с музыкой: своя из настроек, иначе системная «Музыка». */
    fun folder(): File {
        val raw = settings().musicFolder.trim()
        return if (raw.isEmpty()) File(home, "Music") else File(raw)
    }

    /**
     * «Включи песню X» — по источнику из настроек.
     * Возвращает фразу для ответа и [ok] — получилось ли.
     */
    fun play(query: String, source: MusicSource = MusicSource.of(settings().musicSource)): Pair<String, Boolean> {
        val q = query.trim()
        return when (source) {
            MusicSource.ZVUK -> web("https://zvuk.com/search?query=" + enc(q), "Звук", q, "https://zvuk.com/collection")
            MusicSource.YANDEX -> web("https://music.yandex.ru/search?text=" + enc(q), "Яндекс Музыке", q, "https://music.yandex.ru")
            MusicSource.FOLDER -> local(q)
        }
    }

    /**
     * «Включи … в Яндекс Музыке / Звуке»: на компьютере приложения заменяет сайт сервиса
     * в браузере. Остальные сервисы тоже открываем сайтом — так человек слышит то, что просил,
     * а не источник из настроек.
     */
    fun playIn(app: MusicApp, query: String): Pair<String, Boolean> {
        val q = query.trim()
        val url = if (q.isEmpty()) appHome(app) else app.webUrl(enc(q))
        val phrase = if (q.isEmpty()) {
            "Открываю ${app.title} в браузере."
        } else {
            "Ищу «$q» — ${app.title} откроется в браузере."
        }
        return if (browse(url)) phrase to true else "Не получилось открыть браузер." to false
    }

    private fun appHome(app: MusicApp): String = when (app) {
        MusicApp.ZVUK -> "https://zvuk.com/collection"
        MusicApp.YANDEX -> "https://music.yandex.ru"
        MusicApp.SPOTIFY -> "https://open.spotify.com"
        MusicApp.VK -> "https://vk.com/audio"
        MusicApp.YOUTUBE -> "https://music.youtube.com"
    }

    /** «Включи мою музыку» — открыть сам источник, ничего не ища. */
    fun openSource(): Pair<String, Boolean> {
        val source = MusicSource.of(settings().musicSource)
        return when (source) {
            MusicSource.ZVUK -> run {
                val ok = browse("https://zvuk.com/collection")
                (if (ok) "Открываю Звук — ваши плейлисты в браузере." else "Не получилось открыть браузер.") to ok
            }
            MusicSource.YANDEX -> run {
                val ok = browse("https://music.yandex.ru")
                (if (ok) "Открываю Яндекс Музыку в браузере." else "Не получилось открыть браузер.") to ok
            }
            MusicSource.FOLDER -> {
                val dir = folder()
                if (!dir.isDirectory) {
                    "Не нашла папку с музыкой: «${dir.path}». Укажите её в настройках — «Музыка»." to false
                } else if (openFile(dir)) {
                    "Открываю папку с музыкой — дальше плейлист выберет ваш плеер." to true
                } else {
                    "Папка есть, но открыть её не получилось: «${dir.path}»." to false
                }
            }
        }
    }

    private fun web(searchUrl: String, service: String, query: String, home: String): Pair<String, Boolean> {
        val url = if (query.isEmpty()) home else searchUrl
        val phrase = if (query.isEmpty()) "Открываю $service в браузере." else "Ищу «$query» в $service — включится в браузере."
        return if (browse(url)) phrase to true else "Не получилось открыть браузер." to false
    }

    private fun local(query: String): Pair<String, Boolean> {
        val dir = folder()
        if (!dir.isDirectory) {
            return "Не нашла папку с музыкой: «${dir.path}». Укажите её в настройках — «Музыка»." to false
        }
        if (query.isEmpty()) return openSource()
        val found = find(dir, query)
        return when {
            found == null -> "В папке «${dir.name}» не нашла «$query». Скажите иначе или откройте папку — покажу где искать." to false
            openFile(found) -> "Включаю «${found.nameWithoutExtension}»." to true
            else -> "Нашла «${found.name}», но плеер не открылся." to false
        }
    }

    /** Ищем по вложенным папкам: и точное совпадение имени файла, и «все слова в названии». */
    private fun find(dir: File, query: String): File? {
        val words = query.lowercase().split(' ', ',', '—', '-').filter { it.length > 1 }
        val files = dir.walkTopDown()
            .onEnter { it.name != ".Trash" && !it.name.startsWith(".") }
            .filter { it.isFile && it.extension.lowercase() in extensions }
            .toList()
        if (files.isEmpty()) return null
        val named = { f: File -> f.nameWithoutExtension.lowercase() }
        return files.firstOrNull { named(it) == query.lowercase() }
            ?: files.firstOrNull { f -> words.isNotEmpty() && words.all { it in named(f) } }
            ?: files.firstOrNull { f -> words.isNotEmpty() && words.any { it.length > 3 && it in named(f) } }
            // «Включи Кино» — группа: берём первый трек из папки с таким именем.
            ?: files.firstOrNull { f -> words.isNotEmpty() && f.parentFile?.name?.lowercase()?.let { p -> words.all { it in p } } == true }
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}
