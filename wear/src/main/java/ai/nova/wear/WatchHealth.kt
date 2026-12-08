package ai.nova.wear

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import ai.nova.core.health.WearHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.resume

/**
 * Датчики часов: шаги (TYPE_STEP_COUNTER), темп (TYPE_STEP_DETECTOR) и пульс (TYPE_HEART_RATE).
 *
 * Часы отдают «сколько прошёл с загрузки», поэтому точку отсчёта за день храним сами —
 * как это делает Нова на телефоне. Пульс меряем коротким окном, чтобы не жечь батарею.
 */
class WatchHealth(private val context: Context) {

    private fun manager(): SensorManager? = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    fun hasSteps(): Boolean = runCatching { manager()?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null }.getOrDefault(false)

    fun hasPulse(): Boolean = runCatching { manager()?.getDefaultSensor(Sensor.TYPE_HEART_RATE) != null }.getOrDefault(false)

    /** Только шаги за сегодня: для проверки связи не нужно ждать пульс несколько секунд. */
    suspend fun stepsNow(): Int = stepsToday()

    /**
     * Пульс в реальном времени: пока экран открыт, отдаём каждое новое показание датчика.
     *
     * Поток закрывается сам, когда экран ушёл с глаз, — датчик не остаётся включённым.
     * Нет датчика — поток сразу закрывается, и экран показывает прочерк.
     */
    fun pulseUpdates(): Flow<Int> = callbackFlow {
        val manager = manager()
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        if (manager == null || sensor == null) {
            close()
            return@callbackFlow
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val value = event.values.firstOrNull() ?: return
                if (value > 0f) trySend(value.toInt())
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        // Обычная частота: для цифры на экране чаще не нужно, а батарею экономит.
        if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
            close()
            return@callbackFlow
        }
        awaitClose { manager.unregisterListener(listener) }
    }.conflate()

    /**
     * Темп в шагах в минуту: сколько шагов человек делает прямо сейчас.
     *
     * Считаем по событиям шагомера за скользящее окно в 20 секунд и обновляем цифру каждые 5 секунд.
     * Пока человек стоит, окно пустеет — экран показывает прочерк, а не «0 шагов в минуту».
     * Часы это умеют всегда: шагомер есть даже там, где нет пульсометра.
     */
    fun cadenceUpdates(): Flow<Int> = callbackFlow {
        val manager = manager()
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        if (manager == null || sensor == null) {
            close()
            return@callbackFlow
        }
        val stamps = java.util.ArrayDeque<Long>()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if ((event.values.firstOrNull() ?: 0f) > 0f) stamps.addLast(System.currentTimeMillis())
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)) {
            close()
            return@callbackFlow
        }
        val ticker = launch {
            while (isActive) {
                delay(CADENCE_STEP_MS)
                val now = System.currentTimeMillis()
                while (stamps.isNotEmpty() && now - stamps.first > CADENCE_WINDOW_MS) stamps.removeFirst()
                // Шаги за окно, приведённые к минуте: так «3 шага за 20 секунд» читается как «9 шагов в минуту».
                trySend((stamps.size * 60_000L / CADENCE_WINDOW_MS).toInt())
            }
        }
        awaitClose {
            ticker.cancel()
            manager.unregisterListener(listener)
        }
    }.conflate()

    suspend fun sample(): WearHealth.Sample {
        val steps = stepsToday()
        val pulse = if (hasPulse()) readPulse() else 0
        return WearHealth.Sample(steps = steps, pulse = pulse, at = Instant.now())
    }

    /** Шаги за сегодня: разница между показанием счётчика и точкой отсчёта этого дня. */
    private suspend fun stepsToday(): Int {
        val total = read(Sensor.TYPE_STEP_COUNTER, 3_000) ?: return 0
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now().toString()
        val savedDay = prefs.getString(KEY_DAY, null)
        val savedBase = prefs.getFloat(KEY_BASE, -1f)
        val usable = savedDay == today && savedBase >= 0f && total >= savedBase
        if (!usable) {
            prefs.edit().putString(KEY_DAY, today).putFloat(KEY_BASE, total).apply()
            return 0
        }
        return (total - savedBase).toInt().coerceAtLeast(0)
    }

    /** Пульс: среднее по первым показаниям за 8 секунд. */
    private suspend fun readPulse(): Int {
        val manager = manager() ?: return 0
        val sensor = manager.getDefaultSensor(Sensor.TYPE_HEART_RATE) ?: return 0
        val samples = mutableListOf<Float>()
        withTimeoutOrNull(8_000) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val listener = object : SensorEventListener {
                        override fun onSensorChanged(event: SensorEvent) {
                            val value = event.values.firstOrNull() ?: return
                            if (value > 0f) samples.add(value)
                            if (samples.size >= 5) {
                                manager.unregisterListener(this)
                                if (cont.isActive) cont.resume(Unit)
                            }
                        }

                        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                    }
                    cont.invokeOnCancellation { manager.unregisterListener(listener) }
                    if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }
        return samples.takeIf { it.isNotEmpty() }?.average()?.toInt() ?: 0
    }

    /** Одно показание датчика: подписка живёт до первого события или до таймаута. */
    private suspend fun read(type: Int, timeoutMs: Long): Float? {
        val manager = manager() ?: return null
        val sensor = manager.getDefaultSensor(type) ?: return null
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val listener = object : SensorEventListener {
                        override fun onSensorChanged(event: SensorEvent) {
                            manager.unregisterListener(this)
                            if (cont.isActive) cont.resume(event.values.firstOrNull())
                        }

                        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                    }
                    cont.invokeOnCancellation { manager.unregisterListener(listener) }
                    if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
    }

    private companion object {
        /** Окно подсчёта темпа: короткое — цифра живая, но не дёргается от одного шага. */
        const val CADENCE_WINDOW_MS = 20_000L
        /** Как часто пересчитываем темп: чаще глазами не уследить. */
        const val CADENCE_STEP_MS = 5_000L
        const val PREFS = "nova_wear_health"
        const val KEY_DAY = "step_day"
        const val KEY_BASE = "step_base"
    }
}
