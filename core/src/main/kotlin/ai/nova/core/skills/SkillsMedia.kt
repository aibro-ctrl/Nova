/** Радио и музыка: станции, поиск песни, приложения и «включи по настроению». */

package ai.nova.core.skills

import ai.nova.core.assistant.AssistantAction
import ai.nova.core.assistant.AssistantPlan
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.DeviceCommand
import ai.nova.core.assistant.DevicePhrases
import ai.nova.core.assistant.LocalCommandParser
import ai.nova.core.assistant.LockPolicy
import ai.nova.core.assistant.SkillAccess
import ai.nova.core.assistant.RuFormat
import ai.nova.core.finance.FinanceAnswers
import ai.nova.core.finance.FinanceSummary
import ai.nova.core.nlp.RuStemmer
import ai.nova.core.nlp.RuTokenizer
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

internal suspend fun Skills.runMusicText(
    cmd: SkillCommand.MusicText,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     musicText(cmd)
}

internal suspend fun Skills.runMusicLike(
    cmd: SkillCommand.MusicLike,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     musicLike(cmd)
}

internal suspend fun Skills.runRadioPlay(
    cmd: SkillCommand.RadioPlay,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     radioPlay(cmd.query)
}

internal suspend fun Skills.runMusicPlay(
    cmd: SkillCommand.MusicPlay,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     musicPlay(cmd)
}

internal suspend fun Skills.runRadioStop(
    cmd: SkillCommand.RadioStop,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     SkillOutcome.Say(if (host.stopRadio()) "Выключила радио." else "Радио и так не играет.")
}

internal suspend fun Skills.runRadioNext(
    cmd: SkillCommand.RadioNext,
    cfg: AssistantSettings,
    ai: SkillAi?,
): SkillOutcome? = run {
     radioNext()
}

    /** В каком приложении включать песню: выбранное раньше, иначе первое, что умеет включать по названию. */
internal fun Skills.playbackApp(): MusicApp? {
        // Выбор человека главнее проверки «установлено»: название пакета у сборок приложения бывает
        // разным, и раньше из-за этого Нова спрашивала «в каком приложении включить» каждый раз,
        // хотя в настройках всё было выбрано. Не установлено — так и скажем, но спрашивать не будем.
        host.musicApp()?.let { return it }
        // Ничего не выбрано: если приложение одно — его и берём, иначе спросим (см. [musicPlay]).
        return MusicApp.PREFERRED.filter { host.hasMusicApp(it) }.singleOrNull()
    }

    /** После ответа «в каком приложении»: играем названную песню, а если её не было — просто музыку. */

    /** После ответа «в каком приложении»: играем названную песню, а если её не было — просто музыку. */
internal suspend fun Skills.playInChosen(app: MusicApp): SkillOutcome {
        val query = awaitMusicQuery
        awaitMusicQuery = null
        // Выбор запоминаем сразу: даже если песня не заиграла (нет подписки, плеер не принял запрос),
        // спрашивать «в каком приложении» второй раз нельзя — человек уже ответил.
        host.rememberMusicApp(app)
        if (query.isNullOrBlank()) return openMusicApp(app)
        if (host.playInMusicApp(query, app)) {
            lastMusicQuery = query
            lastMusicAt = time.now()
            return SkillOutcome.Say("Включаю «$query» в ${app.title}.", media = true)
        }
        return SkillOutcome.Say("Не получилось включить «$query» в ${app.title}. Проверьте приложение и скажите ещё раз.")
    }

    /**
     * «Включи музыку» без названия песни. Раньше Нова просто жала медиа-клавишу и отвечала «Включаю» —
     * если музыка не была запущена, не происходило ничего. Теперь: продолжаем свою станцию,
     * иначе открываем музыкальное приложение (то, что выбрали в прошлый раз, или единственное).
     */

    /**
     * «Включи музыку» без названия песни. Раньше Нова просто жала медиа-клавишу и отвечала «Включаю» —
     * если музыка не была запущена, не происходило ничего. Теперь: продолжаем свою станцию,
     * иначе открываем музыкальное приложение (то, что выбрали в прошлый раз, или единственное).
     */
internal suspend fun Skills.musicWithoutQuery(): SkillOutcome {
        if (host.resumeMusic()) return SkillOutcome.Say("Продолжаю музыку.", media = true)
        val installed = MusicApp.PREFERRED.filter { host.hasMusicApp(it) }
        if (installed.isEmpty()) {
            return SkillOutcome.Say("На телефоне нет музыкального приложения. Скажите «включи песню Кино — Группа крови» — сыграю её сама.")
        }
        val chosen = host.musicApp() ?: installed.singleOrNull()
        if (chosen == null) {
            awaitMusicQuery = null
            awaitMusicApp = installed
            return SkillOutcome.Say(
                "В каком приложении включить музыку: ${installed.joinToString(", ") { it.title }}?",
                followUp = true,
            )
        }
        return openMusicApp(chosen)
    }

internal suspend fun Skills.openMusicApp(app: MusicApp): SkillOutcome {
        // Выбор запоминаем до попытки: если приложение не открылось, спрашивать второй раз всё равно нельзя.
        host.rememberMusicApp(app)
        if (host.playInMusicApp("", app)) {
            return SkillOutcome.Say("Включаю музыку в ${app.title}.", media = true)
        }
        return SkillOutcome.Say("Не получилось открыть ${app.title}. Проверьте, что приложение работает, и скажите ещё раз.")
    }

    /**
     * «Найди текст песни X» / «аккорды к песне X»: уточняем исполнителя и название по каталогу
     * и открываем поиск — тексты песен приложения не отдают.
     */

    /**
     * «Найди текст песни X» / «аккорды к песне X»: уточняем исполнителя и название по каталогу
     * и открываем поиск — тексты песен приложения не отдают.
     */
internal suspend fun Skills.musicText(cmd: SkillCommand.MusicText): SkillOutcome {
        val query = cmd.query?.takeIf { it.isNotBlank() }
        val what = if (cmd.chords) "аккорды" else "текст песни"
        if (query == null) return SkillOutcome.Say("Скажите название: например, «найди ${what} Кино — Группа крови».")
        val track = runCatching { musicSearch.find(query) }.getOrElse { if (it is CancellationException) throw it; null }
        val label = track?.label?.takeIf { it.isNotBlank() } ?: pretty(query)
        val request = label.replace(" — ", " ") + " " + what
        val hint = track?.artist?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return SkillOutcome.Run(
            AssistantPlan(
                "",
                listOf(AssistantAction.Device(DeviceCommand.WebSearch(request))),
                preface = "Ищу $what: «$label»$hint — открываю поиск.",
            ),
        )
    }

    /** Лайк в чужом музыкальном приложении поставить нельзя — честно говорим и предлагаем включить песню. */

    /** Лайк в чужом музыкальном приложении поставить нельзя — честно говорим и предлагаем включить песню. */
internal suspend fun Skills.musicLike(cmd: SkillCommand.MusicLike): SkillOutcome {
        val query = cmd.query?.takeIf { it.isNotBlank() }
            ?: return SkillOutcome.Say("Какую песню лайкнуть? Скажите: «поставь лайк на песню Кино — Группа крови».")
        val track = runCatching { musicSearch.find(query) }.getOrElse { if (it is CancellationException) throw it; null }
        val label = track?.label?.takeIf { it.isNotBlank() } ?: pretty(query)
        val app = MusicApp.PREFERRED.firstOrNull { host.hasMusicApp(it) }
        if (app != null && host.playInMusicApp("$label", app)) {
            return SkillOutcome.Say("Поставить лайк за вас приложение не разрешает, а песню «$label» в ${app.title} открыла — лайк нажмите там.")
        }
        val played = track?.let { runCatching { host.playTrack(it) }.getOrElse { e -> if (e is CancellationException) throw e; false } } == true
        return SkillOutcome.Say(
            if (played) "Лайк в приложении ставится вручную, но «$label» уже играет — нажмите сердечко в приложении."
            else "Лайк в музыкальном приложении я поставить не могу — это делает только само приложение. Скажу иначе: «включи песню $query».",
            media = played,
        )
    }

    /**
     * «Включи песню Кино — Группа крови» — ищем в открытом каталоге и играем фрагмент встроенным плеером.
     * «Включи … в Яндекс Музыке» — песню играет само приложение (у него есть лицензия на полный трек).
     * «Включи музыку» без названия — продолжаем нашу музыку или открываем музыкальное приложение.
     */
internal suspend fun Skills.musicPlay(cmd: SkillCommand.MusicPlay): SkillOutcome {
        val query = cmd.query?.takeIf { it.isNotBlank() }
        // Названную песню включает приложение с лицензией: встроенный плеер умеет только короткий фрагмент.
        val app = cmd.app ?: if (query != null) playbackApp() else null
        if (app != null) {
            // Название песни не повторили («включи в Яндексе» после подсказки) — берём ту, что только что нашли.
            val wanted = query ?: lastMusicQuery?.takeIf { Duration.between(lastMusicAt, time.now()) < Skills.MUSIC_MEMORY }
            if (host.playInMusicApp(wanted.orEmpty(), app)) {
                host.rememberMusicApp(app)
                // «Включи в Яндексе» после песни — про ту же песню, а не про «что-нибудь».
                query?.let { lastMusicQuery = it; lastMusicAt = time.now() }
                // «Звук» включает песню только после нажатия строки в результатах поиска: без спецвозможностей
                // Нова этого сделать не может и честно просит нажать трек.
                val hint = if (app.tapsFirstResult && !host.accessibilityEnabled()) {
                    " Включите спецвозможности Нова — и я буду включать музыку сама."
                } else {
                    ""
                }
                return SkillOutcome.Say(
                    when {
                        wanted != null -> "Включаю «${pretty(wanted)}» — ${app.title}.$hint"
                        else -> "Включаю музыку в ${app.title}.$hint"
                    },
                    media = true,
                )
            }
            // Плеер мог открыться, но не начать играть (подписка, отказ службы воспроизведения) — не обещаем лишнего.
            return if (host.hasMusicApp(app)) SkillOutcome.Say(
                "Не получилось включить ${if (query != null) "«${pretty(query)}» " else "музыку "}в ${app.title} сама." +
                    " Открыла поиск — нажмите трек. Включите спецвозможности Нова, и в следующий раз нажму за вас.",
            )
            else SkillOutcome.Say("На телефоне нет «${app.title}». Скажите «включи песню ${query.orEmpty()}» — найду её и включу сама.")
        }
        // Приложение не выбрано, а их несколько: спрашиваем один раз — ответ попадёт в настройки.
        // Раньше Нова молча брала первое подходящее, и человек не знал, почему играет именно там.
        if (query != null) {
            val installed = MusicApp.PREFERRED.filter { host.hasMusicApp(it) }
            if (installed.size > 1) {
                awaitMusicApp = installed
                awaitMusicQuery = query
                return SkillOutcome.Say(
                    "В каком приложении включить «${pretty(query)}»: ${installed.joinToString(", ") { it.title }}? " +
                        "Запомню выбор — поменять можно в настройках, раздел «Действия».",
                    followUp = true,
                )
            }
        }
        if (query == null) return musicWithoutQuery()
        val track = runCatching { musicSearch.find(query) }.getOrElse { if (it is CancellationException) throw it; null }
            ?: return SkillOutcome.Say("Не нашла песню «${pretty(query)}». Назовите иначе — например, «включи песню Кино — Группа крови».")
        lastMusicQuery = query
        lastMusicAt = time.now()
        if (!host.playTrack(track)) return SkillOutcome.Say("Нашла «${track.label}», но включить не получилось — проверьте интернет.")
        val suggested = MusicApp.PREFERRED.firstOrNull { host.hasMusicApp(it) }
        val hint = if (suggested != null) " Целиком — скажите «включи в ${suggested.spoken}»." else ""
        return SkillOutcome.Say("Включаю «${track.label}» — короткий фрагмент.$hint", media = true)
    }

    /** В каком приложении включать песню: выбранное раньше, иначе первое, что умеет включать по названию. */

internal suspend fun Skills.radioPlay(query: String?): SkillOutcome {
        val found = runCatching { radioCatalog.find(query) }.getOrElse { if (it is CancellationException) throw it; emptyList() }
        if (found.isEmpty()) return SkillOutcome.Say("Не нашла такую радиостанцию. Попробуйте, например, «включи радио Европа Плюс».")
        stations = found
        stationIndex = if (query == null) found.indices.random() else 0
        return playStation()
    }

internal suspend fun Skills.radioNext(): SkillOutcome {        if (stations.isEmpty()) stations = radioCatalog.find(null)
        stationIndex = (stationIndex + 1) % stations.size
        return playStation()
    }

internal suspend fun Skills.playStation(): SkillOutcome {
        repeat(minOf(3, stations.size)) {
            val s = stations[stationIndex]
            if (host.playRadio(s)) return SkillOutcome.Say("Включаю ${s.name}. Скажите «выключи радио» или «следующая станция».", media = true)
            stationIndex = (stationIndex + 1) % stations.size
        }
        return SkillOutcome.Say("Радио сейчас не отвечает. Проверьте интернет и попробуйте ещё раз.")
    }

    // ------------------------------------------------------------------ Музыка

    /**
     * «Включи песню Кино — Группа крови» — ищем в открытом каталоге и играем фрагмент встроенным плеером.
     * «Включи … в Яндекс Музыке» — песню играет само приложение (у него есть лицензия на полный трек).
     * «Включи музыку» без названия — продолжаем нашу музыку или открываем музыкальное приложение.
     */
