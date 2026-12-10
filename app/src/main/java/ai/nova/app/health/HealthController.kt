package ai.nova.app.health

import android.content.Context
import ai.nova.app.settings.SettingsRepository
import ai.nova.app.settings.HealthSource
import ai.nova.app.widget.NovaHealthWidget
import ai.nova.core.data.LocalStore
import ai.nova.core.health.ActivityRings
import ai.nova.core.health.HealthDays
import ai.nova.core.health.Vitals
import ai.nova.core.health.WearHealth
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource

/**
 * Здоровье телефона: шаги, сон, пульс и вес из Health Connect, системного счётчика и часов.
 *
 * Вынесено из [ai.nova.app.AppContainer], чтобы контейнер не знал деталей источников: он только
 * держит этот контроллер и отдаёт экранам последние цифры. Логика одна и та же — выбрать источник,
 * обновить журнал, отправить на компьютер и обновить виджет.
 */
class HealthController(
    private val context: Context,
    private val settings: SettingsRepository,
    private val store: LocalStore,
    private val time: TimeSource,
    private val stepSync: StepSync,
    private val watchLink: WatchLink,
    private val healthConnect: HealthConnectSource,
    private val healthAuto: HealthAutoSync,
) {
    /** Итог последнего чтения Health Connect — показываем в «Здоровье», чтобы пустой экран не выглядел поломкой. */
    @Volatile
    var lastReport: HealthConnectSource.Report = HealthConnectSource.Report()
        private set

    /** Сегодняшние кольца активности: шаги, минуты активности, калории и расстояние. */
    @Volatile
    var lastDay: ActivityRings.Rings = ActivityRings.Rings()
        private set

    /**
     * Обновить шаги, сон и пульс, если человек разрешил. Молча: не вышло — значит, не вышло.
     *
     * Источник выбирается в «Настройки → Здоровье». При «Часах Нова» телефон ничего не читает и не считает:
     * цифры уже пришли с часов, включая сон, который считает система часов. Иначе главный источник —
     * Health Connect, а свой счётчик нужен только там, где Health Connect шагов за сегодня не отдал.
     */
    suspend fun refresh() {
        if (!settings.current().healthSync) return
        val source = settings.current().healthSource
        var report = HealthConnectSource.Report()
        if (source == HealthSource.WATCH) {
            // Спрашиваем часы напрямую: тогда цифры свежие, даже если приложение на часах не открыто.
            val pong = runCatching {
                watchLink.checkAll().mapNotNull { it.pong }.maxByOrNull { it.steps }
            }.getOrNull()
            if (pong != null) {
                storeWatchSample(WearHealth.Sample(
                    steps = pong.steps,
                    pulse = pong.pulse,
                    sleepHours = pong.sleepHours,
                    at = pong.at,
                ))
            }
        }
        if (source != HealthSource.WATCH) {
            report = runCatching { healthConnect.sync() }.getOrDefault(report)
            // Свой счётчик нужен только как подстраховка: если Health Connect шагов за сегодня не отдал.
            if (!report.stepsToday) runCatching { stepSync.sync() }
            val today = time.today()
            val counted = todaySteps()
            // Насчитанные шаги кладём в Health Connect: так они видны другим приложениям и часам,
            // а не только внутри Новы.
            if (!report.stepsToday && counted > 0) {
                val wrote = runCatching { healthConnect.writeSteps(counted, today) }.getOrDefault(false)
                if (wrote) report = report.copy(stepsWritten = true)
            }
        }
        lastReport = report
        // Кольца активности Нова считает сама — из шагов. При источнике «Часы» берём только их записи:
        // старые шаги телефона за сегодня не должны подмешиваться к цифрам часов.
        lastDay = ActivityRings.of(
            stepsForRings(
                source = source,
                report = report,
                watchSteps = todaySteps(fromWatchOnly = true),
                allSteps = todaySteps(),
            ),
        )
        Logger.d(
            "Health",
            "Health Connect: шаги ${report.stepsRecords}, сон ${report.sleepRecords}, пульс ${report.pulseRecords}, " +
                "вес ${report.weightRecords}; кольца $lastDay, шаги записаны: ${report.stepsWritten}",
        )
        // Новые цифры — повод тихо отправить их на компьютер, если он рядом.
        healthAuto.requestSoon()
        // И повод обновить виджет «Здоровье»: на рабочем столе те же цифры, что на экране.
        runCatching { NovaHealthWidget.refreshAll(context) }
    }

    /**
     * Положить присланные с часов цифры в журнал здоровья — одним источником «часы».
     * Одна цифра на день: новая запись заменяет предыдущую, поэтому шаги не складываются.
     */
    suspend fun storeWatchSample(sample: WearHealth.Sample) {
        if (sample.isEmpty) return
        val zone = time.zone()
        val from = java.time.LocalDate.ofInstant(sample.at, zone).atStartOfDay(zone).toInstant()
        runCatching {
            if (sample.steps > 0) {
                store.habits.putDay(Vitals.STEPS, WearHealth.SOURCE, sample.steps.toDouble(), from, sample.at)
            }
            if (sample.pulse > 0) {
                store.habits.putDay(Vitals.PULSE, WearHealth.SOURCE, sample.pulse.toDouble(), from, sample.at)
            }
            if (sample.sleepHours > 0.0) {
                store.habits.putDay(Vitals.SLEEP, WearHealth.SOURCE, sample.sleepHours, from, sample.at)
            }
        }
    }

    /**
     * Сегодняшние шаги из журнала здоровья: одна цифра на день, какую бы запись ни обновил источник.
     * [fromWatchOnly] — считать только то, что прислали часы (когда источник выбран вручную).
     */
    private suspend fun todaySteps(fromWatchOnly: Boolean = false): Int = runCatching {
        val dayStart = time.today().atStartOfDay(time.zone()).toInstant()
        val entries = store.habits.since(dayStart)
            .filter { it.kind == Vitals.STEPS }
            .filter { !fromWatchOnly || it.name == WearHealth.SOURCE }
        HealthDays.byDate(entries, time.zone())[time.today()]?.steps ?: 0
    }.getOrDefault(0)

    companion object {
        /**
         * Какие шаги показывать в кольцах. При источнике «Часы» — только их записи; если Health Connect
         * отдал шаги за сегодня — его цифру; иначе свой счётчик телефона.
         */
        internal fun stepsForRings(
            source: HealthSource,
            report: HealthConnectSource.Report,
            watchSteps: Int,
            allSteps: Int,
        ): Int = when {
            source == HealthSource.WATCH -> watchSteps
            report.stepsToday -> report.stepsTodayCount
            else -> allSteps
        }
    }
}
