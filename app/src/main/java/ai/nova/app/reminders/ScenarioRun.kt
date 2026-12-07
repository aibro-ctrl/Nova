package ai.nova.app.reminders

import android.content.Context
import ai.nova.app.AppContainer
import ai.nova.core.model.Routine
import ai.nova.core.util.Logger
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Ручной запуск сценария — «Выполнить сейчас» в конструкторе.
 *
 * Работает ровно так же, как в назначенное время: команды выполняются по очереди, результат
 * произносится целиком и остаётся в истории общения. Так сценарий можно проверить, не дожидаясь утра.
 */
object ScenarioRun {
    private const val TAG = "ScenarioRun"

    /** Сколько даём сценарию, как и в расписании: дольше человек уже не слушает. */
    private const val TIMEOUT_MS = 60_000L

    suspend fun now(context: Context, c: AppContainer, trigger: String) {
        c.awaitReady()
        val text = Routine.SCHEDULE_PREFIX + trigger
        val reply = withTimeoutOrNull(TIMEOUT_MS) {
            runCatching { c.engine.runScheduledRoutine(text) }
                .onFailure { Logger.w(TAG, "Сценарий не выполнился", it) }
                .getOrNull()
        }
        val body = reply?.text?.substringAfter('\n', reply.text)
        SummaryDelivery.deliver(
            context, c, notificationId(trigger),
            title = "Сценарий: $trigger",
            text = body ?: "Не удалось выполнить сценарий за отведённое время. Попробуйте сказать «$trigger» голосом.",
        )
    }

    /** Свой номер уведомления на каждый сценарий: два разных сценария не должны затирать друг друга. */
    fun notificationId(trigger: String): Int = 7000 + (trigger.lowercase().hashCode() and 0x0fffffff) % 100000
}
