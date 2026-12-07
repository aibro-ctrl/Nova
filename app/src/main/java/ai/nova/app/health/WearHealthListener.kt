package ai.nova.app.health

import ai.nova.app.NovaApp
import ai.nova.core.health.Vitals
import ai.nova.core.health.WearHealth
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Приём данных с часов: приложение на часах присылает шаги, пульс и сон напрямую телефону
 * (Wear OS Data Layer, без сервера). Записываем в тот же журнал здоровья, что и шаги телефона,
 * поэтому «Мой день», графики и синхронизация с компьютером видят часы наравне с остальными источниками.
 */
class WearHealthListener : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearHealth.PATH) return
        val sample = WearHealth.decode(event.data) ?: return
        if (sample.isEmpty) return
        val container = (application as? NovaApp)?.container ?: return
        scope.launch {
            val zone = container.time.zone()
            val day = LocalDate.ofInstant(sample.at, zone)
            val from = day.atStartOfDay(zone).toInstant()
            runCatching {
                if (sample.steps > 0) container.store.habits.putDay(Vitals.STEPS, WearHealth.SOURCE, sample.steps.toDouble(), from, sample.at)
                if (sample.pulse > 0) container.store.habits.putDay(Vitals.PULSE, WearHealth.SOURCE, sample.pulse.toDouble(), from, sample.at)
                if (sample.sleepHours > 0.0) container.store.habits.putDay(Vitals.SLEEP, WearHealth.SOURCE, sample.sleepHours, from, sample.at)
            }
            // Часы прислали свежие цифры — если компьютер рядом, отправляем их сразу.
            container.healthAuto.requestSoon()
        }
    }
}
