package ai.nova.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import ai.nova.core.model.NoteKind
import ai.nova.desktop.ui.MainWindow
import ai.nova.desktop.ui.NovaTheme
import ai.nova.desktop.ui.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Скриншоты клиента для компьютера без разрешения «Запись экрана»: окно рисуется офскрин
 * через [ImageComposeScene] и сохраняется в PNG.
 *
 * Работает на временной папке данных, поэтому в документацию не попадают личные записи.
 * Нужен только для документации: `./gradlew :desktop:screenshots`.
 */
fun main() {
    val dataDir = File(System.getProperty("java.io.tmpdir"), "nova-docs-screenshots").apply { deleteRecursively() }
    val outDir = File(System.getProperty("nova.docs.out") ?: "docs/screenshots")
    outDir.mkdirs()

    val c = DesktopContainer(dataDir)
    runBlocking { seed(c) }
    try {
        shoot(c, Section.HOME, File(outDir, "desktop-home.png"))
        shoot(c, Section.HEALTH, File(outDir, "desktop-health.png"))
        shoot(c, Section.PLANS, File(outDir, "desktop-plans.png"))
        shoot(c, Section.EXPENSES, File(outDir, "desktop-expenses.png"))
    } finally {
        c.close()
    }
    println("Готово: " + outDir.absolutePath)
}

/** Кадр раздела: несколько проходов рендера, чтобы доиграли анимации и успели прийти данные из базы. */
private fun shoot(c: DesktopContainer, section: Section, file: File, width: Int = 1280, height: Int = 820) {
    val scene = ImageComposeScene(width, height, Density(1f), Dispatchers.Unconfined) {
        NovaTheme(dark = false) { MainWindow(c, systemDark = false, section = section, onSection = {}) }
    }
    try {
        var frame = 0L
        repeat(60) {
            Thread.sleep(16)
            frame += FRAME_NS
            scene.render(frame)
        }
        file.writeBytes(scene.render(frame + FRAME_NS).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        println(file.name + ": " + width + "×" + height)
    } finally {
        scene.close()
    }
}

/** Демонстрационные записи: документация не должна показывать личные данные, а пустые экраны ничего не объясняют. */
private suspend fun seed(c: DesktopContainer) {
    val store = c.store
    val today = LocalDate.now()

    store.notes.create(NoteKind.NOTE, "Список покупок", "Молоко\nХлеб\nЯйца\nСыр", listOf("дом"))
    store.notes.create(NoteKind.IDEA, "Идея подарка", "Наушники с шумоподавлением", listOf("подарки"))

    store.tasks.create("Позвонить в сервис", "Уточнить время визита мастера", today.plusDays(1), LocalTime.of(10, 0))
    store.tasks.create("Начать сборы", "Собрать чемодан на выходные", today.plusDays(3), null)
    store.tasks.create("Полить цветы", "", today, LocalTime.of(19, 30))

    store.expenses.create(4_290_00, "RUB", "Продукты", "Пятёрочка", today.minusDays(1))
    store.expenses.create(1_190_00, "RUB", "Транспорт", "Такси", today.minusDays(2))
    store.expenses.create(12_000_00, "RUB", "Дом", "Средство для уборки", today.minusDays(4))

    // Здоровье: неделя шагов и сна — по этим записям рисуются графики.
    val zone = ZoneId.systemDefault()
    val steps = listOf(6840, 9120, 4320, 10_450, 5210, 8760, 3120)
    val sleep = listOf(7.4, 6.8, 8.1, 7.0, 6.2, 8.4, 7.7)
    for (i in 0 until 7) {
        val day = today.minusDays(6L - i)
        val from = day.atStartOfDay(zone).toInstant()
        store.habits.putDay("steps", "Шаги", steps[i].toDouble(), from, Instant.now())
        store.habits.putDay("sleep", "Сон", sleep[i], from, Instant.now())
    }
}

private const val FRAME_NS = 16_666_667L
