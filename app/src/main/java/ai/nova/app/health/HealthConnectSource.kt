package ai.nova.app.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import ai.nova.core.health.HabitStore
import ai.nova.core.health.Vitals
import ai.nova.core.util.Logger
import ai.nova.core.util.TimeSource
import java.time.Instant
import java.time.LocalDate

/**
 * Health Connect: шаги, сон, пульс и вес, которые уже собрали другие приложения и часы.
 *
 * Данные читаются на устройстве и попадают в журнал здоровья Новы; никуда не отправляются,
 * кроме собственной синхронизации аккаунта (и только если человек её включил).
 * Всё в try/catch: если Health Connect на телефоне нет или доступ не выдан — просто нет данных.
 */
class HealthConnectSource(
    private val context: Context,
    private val store: HabitStore,
    private val time: TimeSource,
) {
    /** Health Connect есть на телефоне (Android 14+ или установлен из Play). */
    fun available(): Boolean = runCatching {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }.getOrDefault(false)

    /**
     * Разрешения, которые просим: чтение шагов, сна, пульса и веса плюс запись шагов — Нова кладёт
     * в Health Connect то, что насчитала сама, чтобы данные были общими для других приложений.
     */
    val permissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getWritePermission(StepsRecord::class),
    )

    /** Можно ли писать шаги в Health Connect (человек мог разрешить только чтение). */
    suspend fun canWriteSteps(): Boolean = runCatching {
        client()?.permissionController?.getGrantedPermissions()
            ?.contains(HealthPermission.getWritePermission(StepsRecord::class)) == true
    }.getOrDefault(false)

    private fun client(): HealthConnectClient? = runCatching { HealthConnectClient.getOrCreate(context) }.getOrNull()

    suspend fun granted(): Boolean = runCatching {
        client()?.permissionController?.getGrantedPermissions()?.containsAll(permissions) == true
    }.getOrDefault(false)

    /** Что удалось прочитать из Health Connect за последнее обновление. */
    data class Report(
        val stepsRecords: Int = 0,
        val stepDays: Int = 0,
        val sleepRecords: Int = 0,
        val pulseRecords: Int = 0,
        val weightRecords: Int = 0,
        val written: Boolean = false,
        /** Health Connect отдал шаги именно за сегодня — тогда свой счётчик не нужен. */
        val stepsToday: Boolean = false,
        /** Сколько шагов за сегодня пришло из Health Connect (не считая записей самой Новы). */
        val stepsTodayCount: Int = 0,
        /** Шаги записаны в Health Connect — другие приложения увидят их тоже. */
        val stepsWritten: Boolean = false,
    ) {
        /** Health Connect доступен и разрешён, но данных в нём нет — чаще всего не включена передача из Samsung Health. */
        val empty: Boolean get() = !written
    }

    /**
     * Прочитать последние [days] дней и записать в журнал: шаги и сон по дням, пульс и вес — последние значения.
     * Возвращает отчёт: сколько записей отдал Health Connect и что из этого попало в журнал.
     */
    suspend fun sync(days: Long = 3): Report {
        if (!available()) return Report()
        val c = client() ?: return Report()
        if (!granted()) return Report()
        val zone = time.zone()
        val from = time.today().minusDays(days - 1).atStartOfDay(zone).toInstant()
        val to = Instant.now()
        var report = Report()

        runCatching {
            val records = c.readRecords(
                ReadRecordsRequest(StepsRecord::class, timeRangeFilter = TimeRangeFilter.between(from, to)),
            ).records
            // Свои записи отличаем от чужих: если шаги пишет кто-то ещё (часы, Samsung Health),
            // главный источник он, и счётчик Новы не должен перебивать его цифру.
            val foreign = records.filter { it.metadata.dataOrigin.packageName != context.packageName }
            val perDay = foreign.groupBy { LocalDate.ofInstant(it.startTime, zone) }
                .mapValues { (_, list) -> list.sumOf { it.count }.toDouble() }
            var written = false
            perDay.forEach { (day, steps) ->
                if (store.putDay(Vitals.STEPS, NAME, steps, day.atStartOfDay(zone).toInstant(), nowOf(day, zone)) != null) written = true
            }
            report = report.copy(
                stepsRecords = records.size,
                stepDays = perDay.size,
                written = written,
                stepsToday = perDay.containsKey(time.today()),
                stepsTodayCount = perDay[time.today()]?.toInt() ?: 0,
            )
            Logger.d(TAG, "шаги: ${records.size} записей за $days дн., из них чужих ${foreign.size}")
        }.onFailure { Logger.w(TAG, "шаги не прочитались", it) }
        runCatching {
            val sessions = c.readRecords(
                ReadRecordsRequest(SleepSessionRecord::class, timeRangeFilter = TimeRangeFilter.between(from, to)),
            ).records
            // Ночь относим к дню пробуждения: «спал 7 часов» про сегодняшнюю ночь.
            val perDay = sessions.groupBy { LocalDate.ofInstant(it.endTime, zone) }
                .mapValues { (_, list) -> list.sumOf { s -> java.time.Duration.between(s.startTime, s.endTime).toMinutes() } / 60.0 }
            var written = report.written
            perDay.forEach { (day, hours) ->
                if (store.putDay(Vitals.SLEEP, NAME, hours, day.atStartOfDay(zone).toInstant(), nowOf(day, zone)) != null) written = true
            }
            report = report.copy(sleepRecords = sessions.size, written = written)
        }.onFailure { Logger.w(TAG, "сон не прочитался", it) }
        runCatching {
            val samples = c.readRecords(
                ReadRecordsRequest(HeartRateRecord::class, timeRangeFilter = TimeRangeFilter.between(from, to)),
            ).records.flatMap { it.samples }
            report = report.copy(pulseRecords = samples.size)
            val last = samples.maxByOrNull { it.time } ?: return@runCatching
            val day = LocalDate.ofInstant(last.time, zone)
            store.putDay(Vitals.PULSE, NAME, last.beatsPerMinute.toDouble(), day.atStartOfDay(zone).toInstant(), last.time)
            report = report.copy(written = true)
        }.onFailure { Logger.w(TAG, "пульс не прочитался", it) }
        runCatching {
            val records = c.readRecords(
                ReadRecordsRequest(WeightRecord::class, timeRangeFilter = TimeRangeFilter.between(from, to)),
            ).records
            report = report.copy(weightRecords = records.size)
            val last = records.maxByOrNull { it.time } ?: return@runCatching
            val day = LocalDate.ofInstant(last.time, zone)
            store.putDay(Vitals.WEIGHT, NAME, last.weight.inKilograms, day.atStartOfDay(zone).toInstant(), last.time)
            report = report.copy(written = true)
        }.onFailure { Logger.w(TAG, "вес не прочитался", it) }

        return report
    }

    /**
     * Записать сегодняшние шаги в Health Connect от имени Новы.
     *
     * Одна запись на день: идентификатор clientRecordId = nova-steps-ГГГГ-ММ-ДД, поэтому повторная запись
     * обновляет её же, а не плодит дубликаты. Так шаги Новы видны другим приложениям и часам.
     */
    suspend fun writeSteps(steps: Int, day: LocalDate): Boolean {
        if (steps <= 0) return false
        val c = client() ?: return false
        if (!canWriteSteps()) return false
        val zone = time.zone()
        val start = day.atStartOfDay(zone).toInstant()
        val end = if (day == time.today()) time.now() else day.plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1)
        if (!end.isAfter(start)) return false
        return runCatching {
            val record = StepsRecord(
                startTime = start,
                startZoneOffset = zone.rules.getOffset(start),
                endTime = end,
                endZoneOffset = zone.rules.getOffset(end),
                count = steps.toLong(),
                metadata = Metadata(clientRecordId = "nova-steps-$day", clientRecordVersion = 1),
            )
            c.insertRecords(listOf(record))
            Logger.d(TAG, "записала шаги в Health Connect: $steps за $day")
            true
        }.getOrElse {
            Logger.w(TAG, "не удалось записать шаги в Health Connect", it)
            false
        }
    }

    /** Время записи: сейчас, если день сегодняшний, иначе конец того дня. */
    private fun nowOf(day: LocalDate, zone: java.time.ZoneId): Instant =
        if (day == time.today()) time.now() else day.plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1)

    companion object {
        const val NAME = "Health Connect"
        private const val TAG = "HealthConnect"
    }
}
