package ai.nova.desktop

import ai.nova.core.data.LocalStore
import ai.nova.core.sync.SheetsSync
import ai.nova.core.sync.SheetsSyncEngine
import io.ktor.client.HttpClient
import java.time.Instant

/**
 * Синхронизация с Google Таблицей на компьютере — тонкая обёртка над общей логикой из `core`.
 *
 * Отличаются только места, где лежат настройки и код доступа; сам протокол, слияние строк
 * и отчёты живут в [SheetsSyncEngine] и общие с телефоном.
 */
class SheetsSyncDesktop(
    store: LocalStore,
    private val settings: DesktopSettings,
    private val secrets: SecretStore,
    http: HttpClient,
    clock: () -> Instant = Instant::now,
) {
    private val engine = SheetsSyncEngine(
        store = store,
        http = http,
        config = {
            val s = settings.value
            val id = SheetsSync.spreadsheetId(s.sheetsId)
            val url = s.sheetsUrl.trim()
            val token = token().trim()
            if (id == null || url.isEmpty() || token.isEmpty()) {
                null
            } else {
                SheetsSyncEngine.Config(id, url, token)
            }
        },
        onSynced = { at -> settings.update { it.copy(sheetsLastSyncAt = at.toEpochMilli()) } },
        clock = clock,
    )

    fun token(): String = secrets.get(TOKEN).orEmpty()

    fun setToken(value: String): Boolean = secrets.put(TOKEN, value.trim().ifEmpty { null })

    /** Проверка связи без отправки записей: скрипт отвечает «ok». */
    suspend fun test(): SheetsSyncEngine.Report = engine.test()

    /** Один проход: отправляем локальные строки и забираем то, что в таблице новее. */
    suspend fun sync(): SheetsSyncEngine.Report = engine.sync()

    private companion object {
        /** Код доступа к веб-приложению: секрет, поэтому лежит в хранилище секретов, а не в настройках. */
        const val TOKEN = "sheets_token"
    }
}
