package ai.nova.app.telegram

import android.content.Context
import ai.nova.app.device.NovaAccessibilityService
import ai.nova.app.notify.NovaNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Сообщение в Telegram от имени владельца, без бота и токена.
 *
 * Сначала пробуем кнопку «Ответить» в уведомлении Telegram: это мгновенно и не открывает приложение.
 * Если уведомления нет — открываем официальный Telegram, ищем чат по названию и отправляем текст
 * через спецвозможности. Сообщение уходит с того же аккаунта, что и обычные сообщения человека.
 */
class TelegramSender(private val context: Context) {
    data class Result(val ok: Boolean, val chat: String? = null, val error: String? = null)

    suspend fun send(who: String, text: String): Result = withContext(Dispatchers.Main) {
        if (who.isBlank() || text.isBlank()) return@withContext Result(false, error = "Не поняла, кому и что отправить.")

        // Быстрый путь: чат уже прислал сообщение, в шторке висит уведомление с кнопкой «Ответить».
        if (NovaNotificationListener.replyToTelegram(who, text)) {
            return@withContext Result(true, who)
        }

        val service = NovaAccessibilityService.current ?: return@withContext Result(
            ok = false,
            error = "Чтобы отправлять из Telegram от вашего имени, включите спецвозможности Нова: " +
                "Настройки → Безопасность и разрешения → Спецвозможности.",
        )

        val outcome = suspendCoroutine<Pair<Boolean, String?>> { cont ->
            service.sendTelegram(who, text) { ok, error -> cont.resume(ok to error) }
        }
        if (outcome.first) {
            Result(true, who)
        } else {
            Result(false, who, outcome.second ?: "Не получилось отправить сообщение в Telegram.")
        }
    }
}
