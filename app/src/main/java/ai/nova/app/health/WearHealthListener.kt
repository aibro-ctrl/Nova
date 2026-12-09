package ai.nova.app.health

import ai.nova.app.NovaApp
import ai.nova.core.health.WearHealth
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Приём данных с часов: приложение на часах присылает шаги, пульс и сон напрямую телефону
 * (Wear OS Data Layer, без сервера). Записываем в тот же журнал здоровья, что и шаги телефона,
 * поэтому «Мой день», графики и синхронизация с компьютером видят часы наравне с остальными источниками.
 *
 * Источник «Телефон» в настройках здоровья — единственный случай, когда данные часов не принимаются.
 */
class WearHealthListener : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearHealth.PATH) return
        val sample = WearHealth.decode(event.data) ?: return
        if (sample.isEmpty) return
        val container = (application as? NovaApp)?.container ?: return
        scope.launch {
            // Холодный старт из Wear приходит раньше, чем готово хранилище: ждём сессию и настройки.
            runCatching { container.awaitReady() }
            // Источник «Телефон» выбран вручную — данные часов не берём совсем.
            if (container.settings.current().healthSource == ai.nova.app.settings.HealthSource.PHONE) return@launch
            container.storeWatchSample(sample)
            // Свежие цифры с часов сразу видны в виджете на рабочем столе, без открытия приложения.
            ai.nova.app.widget.NovaHealthWidget.refreshAll(this@WearHealthListener)
            // Часы прислали свежие цифры — если компьютер рядом, отправляем их сразу.
            container.healthAuto.requestSoon()
        }
    }
}
