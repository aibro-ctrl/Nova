package ai.nova.desktop

import ai.nova.core.assistant.RuFormat
import ai.nova.core.assistant.TaskReminders
import ai.nova.core.model.Routine
import ai.nova.core.model.userVisibleReminders
import ai.nova.core.util.Logger
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant

/**
 * Напоминания на компьютере: просыпаемся ровно к ближайшему напоминанию (но не реже раза в 30 с —
 * на случай перевода часов или сна компьютера) и сразу — когда напоминания изменились.
 * Работает, пока Нова запущена (окно можно закрыть — она остаётся в трее). Пропущенное за время
 * выключения покажется при запуске с пометкой «Было в…». Сценарий, опоздавший больше часа, не выполняется —
 * но и не пропадает молча: приходит уведомление «Пропущен…» (как на телефоне).
 */
class ReminderTicker(private val c: DesktopContainer, private val notify: (Fired) -> Unit) {
    /** Сработавшее напоминание: заголовок, текст, пометка об опоздании, сценарий ли это. */
    data class Fired(val title: String, val text: String, val note: String?, val routine: Boolean) {
        /** Текст для уведомления Windows одной строкой. */
        val full: String get() = text + (note?.let { "\n$it" } ?: "")
    }

    private var job: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        if (job?.isActive == true) return
        job = c.scope.launch {
            launch { c.store.reminders.observe().collect { wake.trySend(Unit) } }
            while (isActive) {
                val next = runCatching { tick() }.onFailure { Logger.w("Desktop", "Проверка напоминаний не удалась", it) }.getOrNull()
                val wait = next?.let { Duration.between(c.time.now(), it).toMillis() }?.coerceIn(200, MAX_SLEEP_MS) ?: MAX_SLEEP_MS
                withTimeoutOrNull(wait) { wake.receive() }
            }
        }
    }

    /** Показывает всё, что пора; возвращает время следующего напоминания. */
    suspend fun tick(): Instant? {
        val now = c.time.now()
        val active = c.store.reminders.active()
        for (r in active.filter { !it.triggerAt.isAfter(now.plusMillis(500)) }) {
            c.store.reminders.markFired(r.id, now)
            val late = Duration.between(r.triggerAt, now)
            Logger.i("Reminders", "Сработало напоминание ${r.id.take(8)} (опоздание ${late.seconds} с)")
            if (r.text.startsWith(Routine.SCHEDULE_PREFIX)) {
                if (late > Duration.ofHours(1)) {
                    // Не выполняем спустя полдня, но человек должен знать, что сценарий был и не сработал.
                    val title = r.text.removePrefix(Routine.SCHEDULE_PREFIX)
                    Logger.w("Reminders", "Сценарий пропущен: опоздал на " + RuFormat.delay(late))
                    val fired = Fired(
                        title = "Сценарий: $title",
                        text = "Пропущен: должен был сработать в " + RuFormat.time(r.triggerAt.atZone(c.time.zone()).toLocalTime()) +
                            ", а Нова была выключена " + RuFormat.delay(late) + ". Скажите «$title», чтобы выполнить сейчас.",
                        note = null,
                        routine = true,
                    )
                    runCatching { notify(fired) }.onFailure { Logger.w("Reminders", "Не удалось показать пропущенный сценарий", it) }
                    continue
                }
                val reply = runCatching { c.engine.runScheduledRoutine(r.text) }.onFailure { Logger.w("Desktop", "Сценарий не выполнился", it) }.getOrNull() ?: continue
                notify(Fired(r.text.removePrefix(Routine.SCHEDULE_PREFIX), reply.text.substringAfter('\n', reply.text), null, routine = true))
                continue
            }
            // Напоминание к сроку задачи, а задача уже выполнена или удалена — не показываем.
            if (TaskReminders.obsolete(r.text, c.store.tasks)) continue
            val note = if (late > Duration.ofMinutes(2)) "Было в " + RuFormat.time(r.triggerAt.atZone(c.time.zone()).toLocalTime()) else null
            val fired = if (TaskReminders.isTaskReminder(r.text)) Fired("Пора: задача", TaskReminders.title(r.text), note, routine = false)
            else Fired("Напоминание", r.text, note, routine = false)
            runCatching { notify(fired) }.onFailure { Logger.w("Reminders", "Не удалось показать напоминание", it) }
        }
        // Расписания сценариев не считаем «следующим напоминанием»: человеку они не показываются.
        return c.store.reminders.active().userVisibleReminders().filter { it.triggerAt.isAfter(now) }.minOfOrNull { it.triggerAt }
    }

    private companion object {
        const val MAX_SLEEP_MS = 30_000L
    }
}
