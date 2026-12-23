package ai.nova.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.captionStyle
import ai.nova.core.assistant.Ability
import ai.nova.core.assistant.AI
import ai.nova.core.assistant.LOCAL
import ai.nova.core.assistant.ONLINE
import ai.nova.core.assistant.SHOPPING

/** «Что умеет Нова»: что работает на устройстве, а что добавляет AI. */
@Composable
fun CapabilitiesPage(c: AppContainer, onBack: () -> Unit, openAi: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    NovaScreen(title = "Что умеет ${s.assistantName}", subtitle = "На устройстве и с AI", onBack = onBack) {
        item(key = "local") {
            SectionLabel("Без интернета, на устройстве")
            AbilityGroup(LOCAL, Icons.Rounded.Bolt)
            Hint("Всё это работает всегда — даже без интернета и без AI. Данные не покидают телефон.")
        }
        item(key = "shopping") {
            SectionLabel("Покупки на маркетплейсах")
            AbilityGroup(SHOPPING, Icons.Rounded.Bolt)
            Hint(
                "Товары и объявления ищу на Ozon, Wildberries и Авито: показываю подходящие карточки с ценой и прямой ссылкой, без плёнок, чехлов и прочих аксессуаров. " +
                    "Корзина и оформление остаются у вас: Нова не платит и не подтверждает заказы.",
            )
        }
        item(key = "online") {
            SectionLabel("С интернетом — без AI и без ключей")
            AbilityGroup(ONLINE, Icons.Rounded.Bolt)
            Hint("Бесплатные открытые источники: Open-Meteo, ЦБ РФ, Лента.ру, ТАСС, Википедия, каталог radio-browser. Никаких регистраций.")
        }
        item(key = "ai") {
            SectionLabel("С подключённым AI — дополнительно")
            AbilityGroup(AI, Icons.Rounded.AutoAwesome)
            Hint(
                if (s.useAI) "AI включён. Если он недоступен (нет сети, лимит), команды всё равно выполнятся на устройстве — под ответом будет видна причина."
                else "AI выключен. Подключите ключ любого провайдера — Нова станет полноценным AI-помощником, а команды продолжат работать и без сети.",
            )
            Group(Modifier.padding(top = 4.dp)) {
                RowItem(title = if (s.useAI) "Настройки AI" else "Подключить AI", icon = Icons.Rounded.AutoAwesome, chevron = true, onClick = openAi)
            }
        }
    }
}

@Composable
private fun AbilityGroup(items: List<Ability>, icon: ImageVector) {
    Group {
        items.forEachIndexed { i, a ->
            if (i > 0) GroupDivider(inset = 52.dp)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                Column(Modifier.padding(start = 14.dp)) {
                    Text(a.title, style = MaterialTheme.typography.titleSmall)
                    Text(a.examples, style = captionStyle(), modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}
