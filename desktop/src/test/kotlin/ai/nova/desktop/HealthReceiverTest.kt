package ai.nova.desktop

import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.health.HabitEntry
import ai.nova.core.health.HealthTransfer
import ai.nova.core.health.Vitals
import ai.nova.core.util.FixedTimeSource
import ai.nova.desktop.health.HealthReceiver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Приём здоровья с телефона: без кода компьютер данные не берёт, с кодом — берёт и кладёт в свою базу.
 * Проверяем именно провод (HTTP и заголовок с кодом), потому что ошибка здесь тихо оставила бы
 * человека без данных на компьютере.
 */
class HealthReceiverTest {
    private val time = FixedTimeSource(Instant.parse("2026-12-05T09:00:00Z"), ZoneId.of("Europe/Moscow"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun device(): LocalStore =
        LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { NovaDatabase.Schema.create(it) }, time, Dispatchers.Unconfined)

    private fun post(receiver: HealthReceiver, code: String?, body: String): HttpResponse<String> {
        val builder = HttpRequest.newBuilder()
            .uri(URI.create("http://127.0.0.1:${receiver.boundPort}${HealthTransfer.PATH}"))
            .POST(HttpRequest.BodyPublishers.ofString(body))
        code?.let { builder.header(HealthTransfer.HEADER_CODE, it) }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @AfterTest
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test
    fun withoutCodeNothingIsAccepted() = runBlocking {
        val pc = device()
        // Свободный порт: иначе проверка попадёт в запущенную Нову и получит её ответ вместо нашего.
        val receiver = HealthReceiver(pc.habits, scope, port = 0)
        receiver.start()
        try {
            val from = time.today().atStartOfDay(time.zone()).toInstant()
            val body = HealthTransfer.encode(
                listOf(HabitEntry("watch-1", Vitals.STEPS, "часы", 4_200.0, from)),
            )
            assertEquals(403, post(receiver, null, body).statusCode(), "без кода телефон не должен пройти")
            assertEquals(403, post(receiver, "000000".takeIf { it != receiver.code }, body).statusCode(), "чужой код не подходит")
            assertTrue(pc.habits.since(from, Vitals.STEPS).isEmpty(), "данные без кода не попали в базу")
        } finally {
            receiver.stop()
        }
    }

    @Test
    fun withCodeDataLandsInDatabase() = runBlocking {
        val pc = device()
        val receiver = HealthReceiver(pc.habits, scope, port = 0)
        receiver.start()
        try {
            val from = time.today().atStartOfDay(time.zone()).toInstant()
            val body = HealthTransfer.encode(
                listOf(
                    HabitEntry("watch-1", Vitals.STEPS, "часы", 4_200.0, from),
                    HabitEntry("watch-2", Vitals.PULSE, "часы", 68.0, time.now()),
                ),
            )
            val answer = post(receiver, receiver.code, body)
            assertEquals(200, answer.statusCode(), "со своим кодом компьютер принимает передачу")

            // Ответ приходит раньше записи в базу — ждём, пока приёмник закончит свою работу.
            val deadline = System.currentTimeMillis() + 5_000
            while (pc.habits.since(from, Vitals.STEPS).isEmpty() && System.currentTimeMillis() < deadline) {
                delay(20)
            }
            assertEquals(4_200.0, pc.habits.since(from, Vitals.STEPS).single().amount, "шаги дошли до компьютера")
            assertEquals(68.0, pc.habits.since(time.now().minusSeconds(60), Vitals.PULSE).single().amount, "пульс тоже дошёл")
        } finally {
            receiver.stop()
        }
    }
}
