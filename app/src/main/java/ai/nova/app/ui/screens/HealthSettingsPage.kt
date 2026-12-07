package ai.nova.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.collectAsState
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
                    title = "Часы Нова",
                    subtitle = "Приложение на часах отправляет шаги и пульс телефону напрямую, без интернета",
                    icon = Icons.Rounded.Watch,
                )
            }
            Hint(
                "Порядок источников: часы → Health Connect → счётчик телефона. Данные одного дня не складываются, " +
                    "поэтому шаги не удвоятся, если их считают и часы, и телефон.",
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
}
