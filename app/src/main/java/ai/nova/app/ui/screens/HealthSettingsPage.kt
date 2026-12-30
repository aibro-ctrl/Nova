package ai.nova.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.health.StepSync
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.QrCameraScanner
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.captionStyle
import kotlinx.coroutines.launch

/**
 * «Настройки → Ещё → Здоровье»: откуда берём данные и куда отдаём.
 * Здесь же отправка на компьютер по Wi-Fi — без аккаунта и без интернета.
 */
@Composable
fun HealthSettingsPage(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val steps = remember { c.stepSync }
    val hc = remember { c.healthConnect }
    var reload by remember { mutableIntStateOf(0) }
    var hcGranted by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf(c.healthSend.code().orEmpty()) }
    // Код с компьютера можно не набирать руками: на экране «Здоровье» рядом с цифрами есть QR.
    var scanning by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) scanning = true }
    var sending by remember { mutableStateOf(false) }
    // Источник показателей и связанные часы: две настройки, без которых «Часы» на часах — только слово.
    var pickingSource by remember { mutableStateOf(false) }
    var watchDialog by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var checks by remember { mutableStateOf<List<ai.nova.app.health.WatchLink.Check>?>(null) }
    val watchLink = remember { c.watchLink }
    val checkWatches: () -> Unit = check@{
        if (checking) return@check
        checking = true
        scope.launch {
            checks = runCatching { watchLink.checkAll() }.getOrDefault(emptyList())
            checking = false
        }
    }
    var result by remember { mutableStateOf<String?>(null) }
    val hcAvailable = remember { hc.available() }
    val auth by c.auth.state.collectAsStateWithLifecycle()
    // Аккаунт уже возит здоровье на компьютер зашифрованным — тогда Wi-Fi не нужен и не предлагается.
    val accountSync = auth is ai.nova.core.auth.AuthState.SignedIn

    androidx.compose.runtime.LaunchedEffect(reload) {
        hcGranted = hcAvailable && hc.granted()
    }

    // Счётчик телефона нужен только как подстраховка, когда Health Connect шагов не отдал,
    // поэтому разрешение на активность спрашиваем после Health Connect и без отдельной кнопки.
    val activityPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch { if (granted) c.refreshHealth() }
        reload++
    }
    // Разрешения Health Connect — обычные системные: на Android 14+ тот же диалог, что у приложений здоровья.
    val hcPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        scope.launch { if (granted.values.any { it }) { c.settings.setHealthSync(true); c.refreshHealth() } }
        if (steps.needsPermission()) activityPermission.launch(StepSync.PERMISSION)
        reload++
    }

    NovaScreen(title = "Здоровье", subtitle = "Источники данных и передача на компьютер", onBack = onBack) {
        item(key = "main") {
            SectionLabel("Что собираем")
            Group {
                SwitchItem(
                    "Здоровье включено",
                    "Шаги, сон, пульс и вес попадают в «Мой день» и в отчёты. Всё считается на телефоне",
                    checked = s.healthSync,
                ) { on ->
                    when {
                        !on -> { scope.launch { c.settings.setHealthSync(false) }; reload++ }
                        hcAvailable && !hcGranted -> hcPermission.launch(hc.permissions.toTypedArray())
                        steps.needsPermission() -> activityPermission.launch(StepSync.PERMISSION)
                        else -> { scope.launch { c.settings.setHealthSync(true); c.refreshHealth() }; reload++ }
                    }
                }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    "Подсказывать по здоровью",
                    "Вечером, если цель по шагам не закрыта, сон был коротким или пульс выше обычного",
                    checked = s.healthNudges,
                ) { on ->
                    scope.launch {
                        c.settings.setHealthNudges(on)
                        ai.nova.app.reminders.HealthNudge.schedule(context, on, replace = true)
                    }
                }
                GroupDivider(inset = 66.dp)
                RowItem(
                    title = "Health Connect",
                    subtitle = when {
                        !hcAvailable -> "На телефоне нет Health Connect — берём данные со счётчика и с часов"
                        hcGranted -> "Доступ выдан: шаги, сон, пульс и вес"
                        else -> "Разрешить чтение из других приложений здоровья и с часов"
                    },
                    icon = Icons.Rounded.MonitorHeart,
                    chevron = hcAvailable && !hcGranted,
                    onClick = if (hcAvailable && !hcGranted) ({ hcPermission.launch(hc.permissions.toTypedArray()) }) else null,
                )
                GroupDivider(inset = 66.dp)
                RowItem(
                    title = "Откуда берём показатели",
                    subtitle = "${s.healthSource.title}: ${s.healthSource.hint}",
                    icon = Icons.Rounded.Sensors,
                    chevron = true,
                    onClick = { pickingSource = true },
                )
                GroupDivider(inset = 66.dp)
                RowItem(
                    title = "Часы Нова",
                    subtitle = when {
                        checking -> "Проверяю связь с часами…"
                        checks == null -> "Посмотреть связанные часы и проверить связь"
                        checks!!.isEmpty() -> "Часы не сопряжены. Подключите их в приложении Wear OS"
                        else -> checks!!.joinToString("; ") { check ->
                            "${check.watch.name}: " + if (check.pong != null) "на связи" else "не отвечает"
                        }
                    },
                    icon = Icons.Rounded.Watch,
                    chevron = true,
                    onClick = {
                        watchDialog = true
                        checkWatches()
                    },
                )
            }
            Hint(
                if (s.healthSource == ai.nova.app.settings.HealthSource.WATCH) {
                    "Показатели берём только с часов: шаги и пульс читаются датчиками, сон — из Health Connect на часах. " +
                        "Телефон в это время ничего не считает."
                } else {
                    "Порядок источников: часы → Health Connect → счётчик телефона. Данные одного дня не складываются, " +
                        "поэтому шаги не удвоятся, если их считают и часы, и телефон."
                },
            )
        }

        item(key = "share") {
            SectionLabel("Компьютер")
            Group {
                if (accountSync) {
                    RowItem(
                        title = "Через аккаунт",
                        subtitle = "Здоровье уходит на компьютер вместе с остальными данными: зашифровано, сервер видит только набор символов",
                        icon = Icons.Rounded.Computer,
                    )
                    GroupDivider(inset = 66.dp)
                    SwitchItem(
                        "Передавать на компьютер",
                        "Выключите, если здоровье не должно покидать телефон",
                        checked = s.healthShare,
                    ) { on -> scope.launch { c.settings.setHealthShare(on) } }
                } else {
                    SwitchItem(
                        "Отправлять, когда компьютер рядом",
                        "Как только телефон и компьютер окажутся в одной сети Wi-Fi, Нова сама отправит то, что изменилось",
                        checked = s.healthLan,
                    ) { on -> scope.launch { c.settings.setHealthLan(on) } }
                }
            }
            if (accountSync) {
                Text(
                    "Передача по Wi-Fi не нужна: аккаунт уже синхронизирует здоровье с компьютером. " +
                        "Wi-Fi останется для случая, когда вы выйдете из аккаунта.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            } else {
                NovaField(
                    value = code,
                    onChange = { code = it.filter { ch -> ch.isDigit() }.take(6) },
                    label = "Код с компьютера",
                    placeholder = "6 цифр",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryButton(
                        if (sending) "Отправляю…" else "Связать и отправить",
                        {
                            scope.launch {
                                sending = true
                                runCatching { c.refreshHealth() }
                                result = c.healthSend.send(code)
                                sending = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        "QR-код",
                        {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            if (granted) scanning = true else askCamera.launch(Manifest.permission.CAMERA)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (scanning) {
                    Dialog(onDismissRequest = { scanning = false }) {
                        Box(Modifier.fillMaxWidth().background(Color.Black)) {
                            Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "Наведите камеру на QR в «Здоровье» на компьютере",
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
                                    QrCameraScanner(enabled = scanning) { raw ->
                                        val parsed = ai.nova.core.health.HealthTransfer.codeFromQr(raw)
                                        if (parsed != null) {
                                            code = parsed
                                            scanning = false
                                            scope.launch {
                                                sending = true
                                                runCatching { c.refreshHealth() }
                                                result = c.healthSend.send(parsed)
                                                sending = false
                                            }
                                        }
                                    }
                                }
                                SecondaryButton("Закрыть", { scanning = false }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                result?.let { Text(it, style = captionStyle(), modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
                Text(
                    "Код показан в разделе «Здоровье» на компьютере: введите его один раз — дальше Нова отправляет " +
                        "данные сама, как только оба устройства оказываются в одной сети Wi-Fi.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }

    if (pickingSource) {
        SourceDialog(
            current = s.healthSource,
            onPick = { pick ->
                pickingSource = false
                scope.launch {
                    c.settings.setHealthSource(pick)
                    // Сменили источник — сразу перечитываем, иначе на экране останутся старые цифры.
                    c.refreshHealth()
                }
            },
            onDismiss = { pickingSource = false },
        )
    }

    if (watchDialog) {
        WatchDialog(
            checks = checks,
            checking = checking,
            source = s.healthSource,
            onTakeFromWatch = { on ->
                scope.launch {
                    c.settings.setHealthSource(if (on) ai.nova.app.settings.HealthSource.WATCH else ai.nova.app.settings.HealthSource.PHONE)
                    c.refreshHealth()
                }
            },
            onCheck = checkWatches,
            onDismiss = { watchDialog = false },
        )
    }
}

/** Выбор источника показателей: три понятных варианта, каждый — одна строка с объяснением. */
@Composable
private fun SourceDialog(
    current: ai.nova.app.settings.HealthSource,
    onPick: (ai.nova.app.settings.HealthSource) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "Откуда берём показатели",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ai.nova.app.settings.HealthSource.entries.forEach { source ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(source) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(source.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                source.hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (source == current) {
                            Text("выбрано", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                SecondaryButton("Закрыть", onDismiss, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
    }
}

/**
 * Связанные часы: что уже подключено, отвечают ли они и какие цифры с них придут.
 *
 * Отдельной «связки» внутри Новы нет и не нужно: часы сопрягаются в приложении Wear OS, а здесь
 * видно результат — так человек понимает, почему на часах есть данные или их нет.
 */
@Composable
private fun WatchDialog(
    checks: List<ai.nova.app.health.WatchLink.Check>?,
    checking: Boolean,
    source: ai.nova.app.settings.HealthSource,
    onTakeFromWatch: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "Часы Нова",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                Text(
                    "Часы подключаются в приложении Wear OS на телефоне — Нова работает с теми, что уже сопряжены.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
                when {
                    checking && checks == null -> Text(
                        "Проверяю связь…",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                    checks.isNullOrEmpty() -> Text(
                        "Связанных часов нет. Откройте Wear OS на телефоне и подключите часы — " +
                            "Нова на часах встанет сама.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                    else -> checks.forEach { check ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                            Text(check.watch.name, style = MaterialTheme.typography.bodyLarge)
                            val pong = check.pong
                            Text(
                                when {
                                    pong == null -> "не отвечает: проверьте, что часы надеты и рядом с телефоном"
                                    pong.describe().isBlank() -> "на связи · ${pong.model}"
                                    else -> "на связи · ${pong.describe()}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (pong == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                SwitchItem(
                    "Брать показатели с часов",
                    "Шаги, пульс и сон — только с часов; телефон их не считает",
                    checked = source == ai.nova.app.settings.HealthSource.WATCH,
                    onChange = onTakeFromWatch,
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryButton(
                        if (checking) "Проверяю…" else "Проверить",
                        { if (!checking) onCheck() },
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton("Закрыть", onDismiss, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
