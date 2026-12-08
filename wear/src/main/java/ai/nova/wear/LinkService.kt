package ai.nova.wear

import ai.nova.core.health.WearLink
import android.os.Build
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Телефон проверяет связь: «ты здесь?» — часы отвечают моделью и текущими цифрами.
 *
 * Это же и первая сверка: если в ответе есть шаги, значит и датчики читаются, и телефон
 * действительно связан с этими часами, а не просто видит их в системе.
 */
class LinkService : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearLink.PING) return
        val node = event.sourceNodeId ?: return
        scope.launch {
            val health = WatchHealth(applicationContext)
            val sleep = WatchSleep(applicationContext)
            // Пульс здесь не меряем: телефон ждёт ответа пять секунд, а измерение занимает больше.
            val steps = runCatching { health.stepsNow() }.getOrDefault(0)
            val pong = WearLink.Pong(
                model = listOfNotNull(Build.MANUFACTURER, Build.MODEL).joinToString(" ").ifBlank { "часы" },
                steps = steps,
                pulse = 0,
                sleepHours = runCatching { sleep.lastNightHours() }.getOrNull() ?: 0.0,
            )
            runCatching {
                Wearable.getMessageClient(this@LinkService)
                    .sendMessage(node, WearLink.PONG, WearLink.encode(pong))
            }
        }
    }
}
