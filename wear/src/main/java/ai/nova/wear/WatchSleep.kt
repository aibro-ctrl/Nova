package ai.nova.wear

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/**
 * Сон, который посчитали сами часы: берём его из Health Connect на часах.
 *
 * Сон не измеряется датчиками напрямую — его определяет система часов и приложения здоровья
 * (на Galaxy Watch это Samsung Health). Читаем готовые ночные сессии на самом устройстве,
 * ничего никуда не отправляя: телефон получает уже готовое число часов.
 * Нет Health Connect или нет разрешения — сна просто нет, и экран честно показывает «—».
 */
class WatchSleep(private val context: Context) {

    /** Health Connect есть на этих часах. */
    fun available(): Boolean = runCatching {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }.getOrDefault(false)

    /** Разрешения, которые просим: только чтение сна. */
    val permissions: Set<String> = setOf(HealthPermission.getReadPermission(SleepSessionRecord::class))

    suspend fun granted(): Boolean = runCatching {
        client()?.permissionController?.getGrantedPermissions()?.containsAll(permissions) == true
    }.getOrDefault(false)

    private fun client(): HealthConnectClient? = runCatching { HealthConnectClient.getOrCreate(context) }.getOrNull()

    /**
     * Сколько часов спал человек в прошлую ночь. Ночь считаем с 18:00 вчера до сейчас:
     * сессии, которые закончились утром, попадают сюда целиком.
     * null — сна нет или доступа к нему нет.
     */
    suspend fun lastNightHours(): Double? {
        if (!available()) return null
        val c = client() ?: return null
        if (!granted()) return null
        val from = LocalDate.now().minusDays(1).atTime(LocalTime.of(18, 0)).atZone(java.time.ZoneId.systemDefault()).toInstant()
        return runCatching {
            val sessions = c.readRecords(
                ReadRecordsRequest(
                    recordType = SleepSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(from, java.time.Instant.now()),
                ),
            ).records
            val minutes = sessions.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            if (minutes <= 0) null else (minutes / 6.0).roundToInt() / 10.0
        }.getOrNull()
    }
}
