package ai.nova.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.device.BackgroundLauncher
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.rememberResumeTick
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Разрешения

/**
 * Разрешения одним блоком: сначала то, чего не хватает (с кнопкой «Разрешить»), выданное — одной строкой.
 * Большинство разрешений Нова и так спрашивает сама в момент, когда функция понадобилась.
 */
@Composable
fun PermissionsGroup(c: AppContainer) {
    val context = LocalContext.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val name = settings.assistantName
    val resumeTick = rememberResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val tick = resumeTick + refresh
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    val mic = remember(tick) { has(Manifest.permission.RECORD_AUDIO) }
    val notif = remember(tick) { Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS) }
    val exact = remember(tick) { c.reminderScheduler.canScheduleExact() }
    val overlay = remember(tick) { c.launcher.canLaunchFromBackground() }
    val battery = remember(tick) { isBatteryExempt(context) }
    val contacts = remember(tick) { has(Manifest.permission.READ_CONTACTS) }
    val messages = remember(tick) { ai.nova.app.notify.NovaNotificationListener.enabled(context) }
    val location = remember(tick) { has(Manifest.permission.ACCESS_COARSE_LOCATION) }
    val calls = remember(tick) { has(Manifest.permission.CALL_PHONE) }
    val a11y = remember(tick) { ai.nova.app.device.NovaAccessibilityService.isEnabled }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val calendar = remember(tick) {
        has(Manifest.permission.READ_CALENDAR) && has(Manifest.permission.WRITE_CALENDAR)
    }

    data class P(val ok: Boolean, val important: Boolean, val title: String, val why: String, val icon: ImageVector, val fix: () -> Unit)
    val all = listOf(
        P(mic, true, "Микрофон", "Голосовые команды", Icons.Rounded.Mic) { askMic.launch(Manifest.permission.RECORD_AUDIO) },
        P(notif, true, "Уведомления", "Напоминания и таймеры", Icons.Rounded.Notifications) { if (Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) },
        P(exact, true, "Точные напоминания", "Иначе Android может задержать напоминание", Icons.Rounded.Alarm) {
            if (Build.VERSION.SDK_INT >= 31) runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }
        },
        P(battery, true, "Работа в фоне", "Чтобы напоминания и «Нова» в фоне не засыпали", Icons.Rounded.BatteryChargingFull) { requestBatteryExemption(context) },
        P(overlay, false, "Поверх других приложений", "Открывать приложения и звонки, когда Нова свёрнута", Icons.Rounded.Layers) {
            runCatching { context.startActivity(BackgroundLauncher.overlaySettings(context)) }
        },
        P(messages, false, "Сообщения", "«Прочитай сообщения», «ответь Маше…»", Icons.Rounded.Notifications) {
            runCatching { context.startActivity(ai.nova.app.notify.NovaNotificationListener.settingsIntent(context)) }
        },
        P(contacts, false, "Контакты", "«Позвони маме», «какой номер у папы»", Icons.Rounded.Contacts) { askContacts.launch(Manifest.permission.READ_CONTACTS) },
        P(calendar, false, "Календарь", "Дублировать напоминания в Google Календарь", Icons.Rounded.Event) {
            askCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        },
        P(calls, false, "Звонки", "«Позвони маме» — Нова нажимает вызов сама", Icons.Rounded.Call) { askCalls.launch(Manifest.permission.CALL_PHONE) },
        P(location, false, "Геолокация", "Погода «здесь» и напоминания «когда буду дома»", Icons.Rounded.Place) { askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
        P(a11y, false, "Спецвозможности", "Кнопки громкости, «назад», «что на экране»", Icons.Rounded.TouchApp) { openAccessibility(context) },
    )
    val missingImportant = all.filter { !it.ok && it.important }
    val optional = all.filter { !it.ok && !it.important }
    var showOptional by remember { mutableStateOf(false) }
    SectionLabel("Разрешения")
    Group {
        RowItem(
            title = if (missingImportant.isEmpty()) "Всё нужное разрешено" else "Не хватает: ${missingImportant.size}",
            subtitle = if (missingImportant.isEmpty()) "Остальное $name спросит сама, когда понадобится" else "Нажмите «Разрешить» у каждого пункта",
            icon = if (missingImportant.isEmpty()) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
        )
        missingImportant.forEach { p ->
            GroupDivider(inset = 66.dp)
            RowItem(title = p.title, subtitle = p.why, icon = p.icon, trailing = { TextButton(onClick = p.fix) { Text("Разрешить") } })
        }
        if (optional.isNotEmpty()) {
            GroupDivider(inset = 66.dp)
            RowItem(
                title = "Для отдельных функций: ${optional.size}",
                subtitle = if (showOptional) "Скрыть" else optional.joinToString { it.title.lowercase() },
                icon = Icons.Rounded.Info,
                onClick = { showOptional = !showOptional },
            )
            if (showOptional) optional.forEach { p ->
                GroupDivider(inset = 66.dp)
                RowItem(title = p.title, subtitle = p.why, icon = p.icon, trailing = { TextButton(onClick = p.fix) { Text("Разрешить") } })
            }
        }
    }
}
