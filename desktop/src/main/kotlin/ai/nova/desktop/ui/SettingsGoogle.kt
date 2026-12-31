package ai.nova.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.DesktopSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- Оформление

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/**
 * Google Таблица: те же три значения, что на телефоне, — ссылка на таблицу, адрес веб-приложения
 * Apps Script и код доступа. Записи дублируются в лист «Нова» и приходят обратно с других устройств.
 */
@Composable
internal fun GoogleSection(c: DesktopContainer, s: DesktopSettings.Values) {
    val p = palette
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(c.sheets.token()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val configured = ai.nova.core.sync.SheetsSync.spreadsheetId(s.sheetsId) != null && s.sheetsUrl.isNotBlank() && token.isNotBlank()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Google Таблица", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Записи, расходы и напоминания дублируются в лист «Нова» и возвращаются с других устройств. " +
                            "Своих ключей Google Нова не просит: данные кладёт веб-приложение в вашей таблице.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ToggleSwitch(s.sheetsOn && configured) { v ->
                    if (v && !configured) {
                        result = false to "Сначала заполните три поля ниже и нажмите «Проверить связь»."
                    } else if (!v) {
                        c.settings.update { it.copy(sheetsOn = false) }
                    } else {
                        c.sheets.setToken(token)
                        scope.launch {
                            busy = true
                            val r = withContext(Dispatchers.IO) { c.sheets.sync() }
                            result = report(r)
                            c.settings.update { it.copy(sheetsOn = r.ok) }
                            busy = false
                        }
                    }
                }
            }
            Divider(Modifier.padding(vertical = 16.dp))
            Field(
                s.sheetsId, { v -> c.settings.update { it.copy(sheetsId = v.trim()) }; result = null },
                "Ссылка на таблицу", "docs.google.com/spreadsheets/d/…", modifier = Modifier.fillMaxWidth(),
            )
            Field(
                s.sheetsUrl, { v -> c.settings.update { it.copy(sheetsUrl = v.trim()) }; result = null },
                "Адрес веб-приложения", "https://script.google.com/macros/s/…/exec",
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Field(
                token, { v -> token = v; c.sheets.setToken(v); result = null }, "Код доступа",
                "Тот же код, что на телефоне",
                secret = true, modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 18.dp)) {
                AccentButton(if (busy) "Проверяю…" else "Проверить связь", {
                    c.sheets.setToken(token)
                    busy = true; result = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { c.sheets.test() }
                        result = if (r.ok) true to "Связь есть: веб-приложение отвечает." else false to r.error.orEmpty()
                        busy = false
                    }
                }, enabled = !busy && s.sheetsId.isNotBlank() && s.sheetsUrl.isNotBlank() && token.isNotBlank())
                GhostButton(if (busy) "…" else "Синхронизировать сейчас", {
                    c.sheets.setToken(token)
                    busy = true; result = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { c.sheets.sync() }
                        result = report(r)
                        if (r.ok) c.settings.update { it.copy(sheetsOn = true) }
                        busy = false
                    }
                }, enabled = !busy && configured)
            }
            result?.let { (ok, text) -> Banner(ok, text) }
            val last = s.sheetsLastSyncAt
            Text(
                if (last > 0) "Последняя синхронизация: " + lastSyncText(last) else "Ещё не синхронизировали.",
                style = MaterialTheme.typography.bodySmall, color = p.muted, modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                "Код доступа хранится зашифрованным в папке данных и никуда больше не отправляется. " +
                    "Скрипт и инструкция лежат в репозитории: docs/google-sheets-sync.md.",
                style = MaterialTheme.typography.labelSmall, color = p.muted, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

private fun report(r: ai.nova.core.sync.SheetsSyncEngine.Report): Pair<Boolean, String> = when {
    !r.ok -> false to (r.error ?: "Не получилось")
    else -> true to buildString {
        append("Отправлено: ").append(r.sent)
        append(", принято с других устройств: ").append(r.pulled)
        if (r.tooLong > 0) append(". Не влезло в ячейку: ").append(r.tooLong)
        append('.')
    }
}

private fun lastSyncText(millis: Long): String =
    java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM в HH:mm"))
