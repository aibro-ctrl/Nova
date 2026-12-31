package ai.nova.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Timelapse
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.ValueItem
import ai.nova.core.nlp.Gender
import ai.nova.core.personal.Birthday
import ai.nova.core.personal.UserProfile
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Text
import java.time.LocalDate

/**
 * Профиль: то, что Нова знает о человеке и что нужно её функциям — обращение по имени, погода
 * без геолокации, «сколько мне лет», поздравления. Одни и те же поля есть на компьютере;
 * данные лежат в настройках, а не в памяти, поэтому не дублируются.
 */
@Composable
internal fun ProfilePage(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf<String?>(null) }
    val birthday = Birthday.fromIso(s.birthday)
    val profile = UserProfile(
        name = s.userName, city = s.city, birthday = birthday,
        ageYears = s.ageYears.takeIf { it > 0 },
        gender = Gender.ofWire(s.gender),
    )
    val age = profile.age(LocalDate.now())

    when (edit) {
        "gender" -> GenderDialog(s.gender, { v -> scope.launch { c.settings.setGender(v) } }) { edit = null }
        "user" -> TextDialog(
            "Как вас зовут", s.userName,
            hint = "${s.assistantName} будет обращаться к вам по имени и в вашем роде. Можно и голосом: «называй меня …»",
            onDismiss = { edit = null },
        ) { v -> scope.launch { c.settings.setUserName(v) } }
        "city" -> TextDialog(
            "Ваш город", s.city,
            hint = "Для погоды и новостей, когда геолокация выключена. Можно и голосом: «я живу в …»",
            onDismiss = { edit = null },
        ) { v -> scope.launch { c.settings.setCity(v) } }
        "birthday" -> TextDialog(
            "День рождения", birthday?.text().orEmpty(),
            hint = "Например: 5 мая 1990. Год можно не называть — тогда возраст не считается, а поздравление будет",
            onDismiss = { edit = null },
            validate = { v ->
                if (v.isEmpty() || Birthday.parse(v) != null) null
                else "Не получилось разобрать дату. Напишите, например: 5 мая 1990."
            },
        ) { v ->
            val typed = v.trim()
            scope.launch {
                if (typed.isEmpty()) c.settings.setBirthday("")
                else Birthday.parse(typed)?.let { b -> c.settings.setBirthday(b.iso()) }
            }
        }
        "age" -> TextDialog(
            "Сколько вам лет", s.ageYears.takeIf { it > 0 }?.toString().orEmpty(),
            hint = "Если день рождения указывать не хотите. Точную дату можно добавить позже",
            onDismiss = { edit = null },
            validate = { v ->
                val years = v.toIntOrNull()
                if (v.isNotEmpty() && v.all { it.isDigit() } && years != null && years in 1..120) null
                else "Укажите возраст числом от 1 до 120."
            },
        ) { v -> scope.launch { c.settings.setAgeYears(v.toIntOrNull() ?: 0) } }
        // Размеры: цифры с площадок («44», «M», «48-50»), поэтому принимаем любую короткую запись.
        "shoe" -> TextDialog(
            "Размер обуви", s.shoeSize,
            hint = "Например: 42, 42,5 или 270 (по стельке). Нужен, когда просите «найди кеды»",
            onDismiss = { edit = null },
        ) { v -> scope.launch { c.settings.setShoeSize(v) } }
        "top" -> TextDialog(
            "Верх одежды", s.topSize,
            hint = "Размер футболки, свитера, куртки: S, M, L или 48. Нужен, когда просите «найди свитер»",
            onDismiss = { edit = null },
        ) { v -> scope.launch { c.settings.setTopSize(v) } }
        "bottom" -> TextDialog(
            "Низ одежды", s.bottomSize,
            hint = "Размер брюк, джинсов, шорт: 46, 48, M. Нужен, когда просите «найди джинсы»",
            onDismiss = { edit = null },
        ) { v -> scope.launch { c.settings.setBottomSize(v) } }
    }

    NovaScreen(title = "Профиль", onBack = onBack) {
        item(key = "me") {
            SectionLabel("Обо мне")
            Group {
                ValueItem("Как вас зовут", s.userName.ifBlank { "не указано" }, Icons.Rounded.Badge) { edit = "user" }
                GroupDivider(inset = 66.dp)
                ValueItem("Мой город", s.city.ifBlank { "по геолокации" }, Icons.Rounded.LocationCity) { edit = "city" }
                GroupDivider(inset = 66.dp)
                // Пол — для рода обращения: «вы сказали» нейтрально, а «вы готовы» уже нет.
                ValueItem("Пол", Gender.ofWire(s.gender)?.label?.replaceFirstChar { it.uppercase() } ?: "не указан", Icons.Rounded.Person) { edit = "gender" }
                GroupDivider(inset = 66.dp)
                ValueItem(
                    "День рождения",
                    birthday?.text() ?: "не указан",
                    Icons.Rounded.Cake,
                ) { edit = "birthday" }
                GroupDivider(inset = 66.dp)
                // Возраст из даты рождения считается сам: второе поле нужно, только когда даты нет.
                if (birthday == null) {
                    ValueItem("Возраст", s.ageYears.takeIf { it > 0 }?.toString().orEmpty().ifBlank { "не указан" }, Icons.Rounded.Timelapse) { edit = "age" }
                    GroupDivider(inset = 66.dp)
                }
                ValueItem("Размер обуви", s.shoeSize.ifBlank { "не указан" }, Icons.Rounded.Straighten) { edit = "shoe" }
                GroupDivider(inset = 66.dp)
                ValueItem("Верх одежды", s.topSize.ifBlank { "не указан" }, Icons.Rounded.Checkroom) { edit = "top" }
                GroupDivider(inset = 66.dp)
                ValueItem("Низ одежды", s.bottomSize.ifBlank { "не указан" }, Icons.Rounded.Checkroom) { edit = "bottom" }
            }
            Hint(
                if (age != null) "Сейчас вам $age ${ai.nova.core.assistant.RuFormat.count(age, "год", "года", "лет")}. " +
                    "Имя, пол, город, день рождения и размеры хранятся в профиле — в памяти они не дублируются."
                else "Имя, пол, город, день рождения и размеры хранятся в профиле — в памяти они не дублируются. " +
                    "Сказать можно и голосом: «называй меня Аня», «я живу в Казани», «мой день рождения 5 мая 1990», «я женщина».",
            )
        }
        item(key = "why") {
            SectionLabel("Зачем это нужно")
            Group {
                Text(
                    "Обращение по имени и в вашем роде, погода и новости без геолокации, поздравления, " +
                        "ответ «сколько мне лет». Размеры нужны поиску товаров: назвали один раз — Нова не спрашивает " +
                        "их каждую покупку. Остальные вкусы и привычки остаются в «Памяти».",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** Выбор пола: два варианта, без свободного ввода — так ответ всегда однозначный. */
@Composable
private fun GenderDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val chosen = Gender.ofWire(current)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Пол") },
        text = {
            Column {
                Text(
                    "Пол нужен, чтобы Нова говорила о вас в правильном роде: «ты пришёл» или «ты пришла».",
                    style = MaterialTheme.typography.bodyMedium,
                )
                listOf(Gender.MASCULINE, Gender.FEMININE).forEach { g ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp)
                            .clickable { onPick(g.wire); onDismiss() },
                    ) {
                        RadioButton(selected = chosen == g, onClick = { onPick(g.wire); onDismiss() })
                        Text(
                            g.label.replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}
