package ai.nova.app.ui.screens

import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import ai.nova.app.settings.AccentColor
import androidx.compose.material3.Surface
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.BuildConfig
import ai.nova.app.device.BackgroundLauncher
import ai.nova.app.security.KeystoreSecretStore
import ai.nova.app.settings.SttMode
import ai.nova.app.settings.ThemeMode
import ai.nova.app.ui.components.ConfirmDialog
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.MoreToggle
import ai.nova.app.ui.components.Pill
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.PromptDialog
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.ValueItem
import ai.nova.app.ui.components.UpdateCard
import ai.nova.app.update.UpdateState
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.voice.VoskModelManager
import ai.nova.app.voice.WakeWordService
import ai.nova.core.ai.AIProviderType
import ai.nova.core.auth.AuthState
import ai.nova.core.sync.SyncStatus
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.bodySecondaryStyle
import androidx.compose.material.icons.rounded.OpenInNew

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
