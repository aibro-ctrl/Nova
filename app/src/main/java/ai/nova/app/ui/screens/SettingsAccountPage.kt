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

// ------------------------------------------------------------------ Аккаунт

/** Время последней связи устройства: сегодня — часы, раньше — день и часы. */
internal fun syncTime(at: Instant?): String {
    if (at == null) return "—"
    val zoned = at.atZone(ZoneId.systemDefault())
    val format = if (zoned.toLocalDate() == LocalDate.now()) {
        DateTimeFormatter.ofPattern("HH:mm")
    } else {
        DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale("ru"))
    }
    return format.format(zoned)
}

@Composable
internal fun AccountPage(
    c: AppContainer,
    onBack: () -> Unit,
    onOpenAuth: () -> Unit,
    open: (SettingsPage) -> Unit,
) {
    val auth by c.auth.state.collectAsStateWithLifecycle()
    val sync by c.syncEngine.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var devices by remember { mutableStateOf<List<ai.nova.core.sync.SyncDevice>?>(null) }
    var unlinking by remember { mutableStateOf<String?>(null) }
    val me = remember { c.deviceIdentity() }
    LaunchedEffect(sync, refresh) {
        pending = c.store.pendingChanges()
        devices = c.syncedDevices()
    }
    var confirmOut by remember { mutableStateOf(false) }
    var outError by remember { mutableStateOf<String?>(null) }
    var advancedServer by rememberSaveable { mutableStateOf(false) }
    var scanner by remember { mutableStateOf(false) }
    var keyTick by remember { mutableIntStateOf(0) }
    var keyPrompt by remember { mutableStateOf(false) }
    var keyPassword by remember { mutableStateOf("") }
    var keyError by remember { mutableStateOf<String?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var wipeBusy by remember { mutableStateOf(false) }
    var wipeMessage by remember { mutableStateOf<String?>(null) }
    if (scanner) {
        QrLinkScreen(c, onClose = { scanner = false }, onDone = { refresh++ })
        return
    }
    NovaScreen(title = "Аккаунт", subtitle = "Синхронизация между устройствами", onBack = onBack) {
        item(key = "account") {
            when (val a = auth) {
                is AuthState.SignedIn -> {
                    // Состояние ключа читается в композиции: после ввода пароля экран должен обновиться.
                    val unlocked = remember(keyTick) { c.dataKeys.unlocked }
                    Group(Modifier.padding(top = 4.dp)) {
                        ValueItem("Аккаунт", a.email)
                        GroupDivider()
                        ValueItem("Ключ шифрования", if (unlocked) "на этом устройстве ✓" else "нужен пароль", onClick = {
                            if (!unlocked) { keyPrompt = true; keyError = null }
                        })
                        GroupDivider()
                        ValueItem("Не отправлено", "$pending")
                        GroupDivider()
                        val status = when (val st = sync) {
                            SyncStatus.Idle -> "ещё не выполнялась"
                            SyncStatus.Running -> "идёт…"
                            is SyncStatus.Done -> st.report.finishedAt?.let {
                                DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(it)
                            }.orEmpty() + if (st.report.ok) " ✓" else " — ${st.report.error}"
                        }
                        ValueItem("Последний обмен", status)
                    }
                    if (!unlocked) {
                        Hint("Записи в базе зашифрованы ключом, которого нет на сервере. Введите пароль аккаунта, чтобы развернуть ключ на этом устройстве.")
                        PrimaryButton("Ввести пароль", { keyPrompt = true; keyError = null }, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth())
                    }
                    SectionLabel("Устройства")
                    Group(Modifier.padding(top = 2.dp)) {
                        val list = devices
                        when {
                            list == null -> RowItem(title = "Загружаю список…")
                            list.isEmpty() -> RowItem(
                                title = c.deviceIdentity()?.name ?: "Это устройство",
                                subtitle = "Пока только оно: список пополнится после обмена с сервером",
                                trailing = { Text("это устройство", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            )
                            else -> list.forEachIndexed { index, d ->
                                if (index > 0) GroupDivider()
                                RowItem(
                                    title = "${d.name.ifBlank { if (d.platform == "windows") "Компьютер" else "Устройство" }} · ${syncTime(d.lastSeen)}",
                                    trailing = if (d.id == me?.id) {
                                        { Text("это устройство", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    } else {
                                        {
                                            Pill(
                                                text = if (unlinking == d.id) "Отвязываю…" else "Отвязать",
                                                color = MaterialTheme.colorScheme.error,
                                                onClick = if (unlinking == null) ({
                                                    scope.launch {
                                                        unlinking = d.id
                                                        c.unlinkDevice(d.id)
                                                        devices = c.syncedDevices()
                                                        unlinking = null
                                                    }
                                                }) else null,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                    Hint("Отвязанное устройство выйдет из аккаунта при следующем обмене и забудет ключ. Записи на телефоне остаются.")
                    Group(Modifier.padding(top = 12.dp)) {
                        RowItem(
                            title = "Подключить компьютер",
                            subtitle = "Вход на Windows по QR-коду — без пароля и без ключа",
                            icon = Icons.Rounded.QrCode2,
                            onClick = { scanner = true },
                        )
                    }
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton("Синхронизировать", { scope.launch { c.syncNow(); c.rescheduleReminders(); refresh++ } }, enabled = sync !is SyncStatus.Running)
                        SecondaryButton("Выйти", { confirmOut = true })
                    }
                    SectionLabel("Управление синхронизацией")
                    Group {
                        RowItem(
                            title = "Отключить синхронизацию",
                            subtitle = "Записи останутся на телефоне, обмен с облаком прекратится",
                            icon = Icons.Rounded.CloudOff,
                            onClick = { confirmDisconnect = true },
                        )
                        GroupDivider(inset = 66.dp)
                        RowItem(
                            title = "Удалить данные из облака",
                            subtitle = "Записи этого аккаунта исчезнут с сервера, на телефоне останутся",
                            icon = Icons.Rounded.DeleteOutline,
                            onClick = { confirmDelete = true },
                        )
                    }
                    Hint("Нова не может прочитать ваши записи: ключ хранится только на ваших устройствах. Если пароль утерян и ключа нет ни на одном устройстве, расшифровать облачную копию невозможно — локальные записи на телефоне при этом целы.")
                }
                else -> {
                    Hint("Сейчас данные хранятся только на этом устройстве. Войдите, чтобы они синхронизировались между телефонами и сохранялись в облаке.")
                    PrimaryButton("Войти или зарегистрироваться", { scope.launch { c.settings.setLocalOnly(false) }; onOpenAuth() },
                        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth())
                }
            }
        }
        item(key = "google") {
            // Google — часть аккаунта: вход один раз, дальше Нова пишет в вашу таблицу и календарь.
            SectionLabel("Google")
            Group {
                RowItem(
                    title = "Google Таблицы",
                    subtitle = "Напоминания и заметки в вашей таблице",
                    icon = Icons.Rounded.TableChart,
                    chevron = true,
                    onClick = { open(SettingsPage.SHEETS) },
                )
                GroupDivider(inset = 66.dp)
                RowItem(
                    title = "Google Календарь",
                    subtitle = "Напоминания в календаре телефона",
                    icon = Icons.Rounded.Event,
                    chevron = true,
                    onClick = { open(SettingsPage.CALENDAR) },
                )
            }
            Hint("Оба раздела работают с вашим аккаунтом Google: Нова не хранит пароль, а пишет в таблицу и календарь по вашему разрешению.")
        }
        item(key = "more") { MoreToggle(advancedServer, { advancedServer = !advancedServer }, "Для разработчиков") }
        if (advancedServer) item(key = "server") {
            SectionLabel("Сервер")
            ServerConfig(c)
        }
    }
    if (keyPrompt) {
        PromptDialog(
            title = "Пароль аккаунта",
            text = "Пароль нужен только чтобы развернуть ключ шифрования. На сервер он не отправляется.",
            value = keyPassword,
            onChange = { keyPassword = it },
            error = keyError,
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
            onConfirm = {
                scope.launch {
                    val ok = c.unlockEncryption(keyPassword)
                    if (ok) { keyPassword = ""; keyPrompt = false; keyError = null; keyTick++ }
                    else keyError = "Пароль не подошёл к сохранённой копии"
                }
            },
            onDismiss = { keyPrompt = false; keyPassword = ""; keyError = null },
        )
    }
    if (confirmDisconnect) {
        ConfirmDialog(
            title = "Отключить синхронизацию?",
            text = "Нова выйдет из аккаунта на этом телефоне. Все записи останутся и продолжат работать без облака. Подключить аккаунт снова можно в любой момент.",
            confirm = "Отключить",
            onConfirm = {
                confirmDisconnect = false
                scope.launch {
                    c.disconnectSync()
                    onBack()
                }
            },
            onDismiss = { confirmDisconnect = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Удалить данные из облака?",
            text = wipeMessage ?: "Записи этого аккаунта будут удалены с сервера, а также ключ шифрования. На этом телефоне всё останется. Действие необратимо.",
            confirm = if (wipeBusy) "Удаляю…" else "Удалить",
            onConfirm = {
                if (wipeBusy) return@ConfirmDialog
                wipeBusy = true
                scope.launch {
                    val result = c.deleteCloudData()
                    wipeBusy = false
                    if (result.isSuccess) {
                        confirmDelete = false
                        wipeMessage = null
                        onBack()
                    } else {
                        wipeMessage = "Не удалось удалить: ${result.exceptionOrNull()?.message ?: "нет связи"}. Проверьте интернет и попробуйте ещё раз."
                        confirmDelete = true
                    }
                }
            },
            onDismiss = { if (!wipeBusy) { confirmDelete = false; wipeMessage = null } },
        )
    }
    if (confirmOut) {
        ConfirmDialog(
            title = "Выйти из аккаунта?",
            text = outError ?: "Данные останутся в облаке, а с этого устройства будут удалены.",
            confirm = if (outError != null) "Выйти и удалить" else "Выйти",
            onConfirm = {
                scope.launch {
                    if (outError != null) { c.forceSignOutDiscardingLocal(); outError = null }
                    else if (!c.signOut()) {
                        outError = "Не удалось отправить $pending несинхронизированных изменений (нет сети). Выйти всё равно и потерять их?"
                        confirmOut = true
                    }
                }
            },
            onDismiss = { confirmOut = false },
        )
    }
}

@Composable
fun ServerConfig(c: AppContainer) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val cfg = c.supabaseConfig()
    Group {
        ValueItem("Supabase", if (cfg.isConfigured) cfg.url.removePrefix("https://").take(32) else "не настроен", onClick = { expanded = !expanded })
        AnimatedVisibility(expanded) {
            var url by remember { mutableStateOf(s.supabaseUrlOverride) }
            var key by remember { mutableStateOf("") }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaField(url, { url = it.trim() }, "Адрес проекта", placeholder = "https://….supabase.co", keyboardType = KeyboardType.Uri,
                    supporting = "Оставьте пустым, чтобы использовать сервер из сборки")
                NovaField(key, { key = it.trim() }, "anon / publishable key", keyboardType = KeyboardType.Password, visualTransformation = PasswordVisualTransformation())
                PrimaryButton("Применить", {
                    scope.launch {
                        c.settings.setSupabaseUrl(url)
                        if (key.isNotBlank()) c.secrets.put(KeystoreSecretStore.SUPABASE_ANON_OVERRIDE, key)
                        if (url.isBlank()) c.secrets.put(KeystoreSecretStore.SUPABASE_ANON_OVERRIDE, null)
                        c.auth.restore()
                    }
                    expanded = false
                }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    Hint(
        "Своя база — если не хотите пользоваться общим сервером.\n" +
            "1. Создайте проект на supabase.com (бесплатного тарифа достаточно).\n" +
            "2. В разделе SQL Editor по очереди выполните файлы из папки supabase/migrations — они создают таблицы и правила доступа.\n" +
            "3. Скопируйте Project URL и publishable (anon) key из Settings → API.\n" +
            "4. Вставьте их выше и нажмите «Применить».\n" +
            "5. Войдите в аккаунт заново — ключ шифрования создастся уже для новой базы, старые записи останутся на телефоне.",
    )
}
