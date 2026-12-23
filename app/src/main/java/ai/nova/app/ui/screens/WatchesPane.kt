package ai.nova.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.Segmented
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.core.assistant.RuFormat
import ai.nova.core.shopping.ProductWatch
import ai.nova.core.shopping.ProductWatchHit
import ai.nova.core.shopping.ShoppingProduct
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Отслеживания товаров и история найденного.
 *
 * Уведомление можно случайно смахнуть — поэтому всё, что нашла Нова, лежит здесь:
 * список отслеживаний, а внутри каждого — товары с ценой, датой и ссылкой.
 */
@Composable
internal fun WatchesScreen(
    c: AppContainer,
    segment: Int,
    onSegment: (Int) -> Unit,
    initialWatchId: String? = null,
    onWatchOpened: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var watches by remember { mutableStateOf<List<ProductWatch>>(emptyList()) }
    var selectedId by remember { mutableStateOf(initialWatchId) }
    var hits by remember { mutableStateOf<List<ProductWatchHit>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    val resumeTick = rememberResumeTick()

    suspend fun reload() {
        val list = withContext(Dispatchers.IO) { runCatching { c.store.productWatches.watches() }.getOrDefault(emptyList()) }
        watches = list
        val id = selectedId?.takeIf { sid -> list.any { it.id == sid } }
        if (id != null) {
            hits = withContext(Dispatchers.IO) { runCatching { c.store.productWatches.hits(id) }.getOrDefault(emptyList()) }
        } else {
            selectedId = null
            hits = emptyList()
        }
        loaded = true
    }

    LaunchedEffect(initialWatchId) {
        if (initialWatchId != null) {
            selectedId = initialWatchId
            onWatchOpened()
        }
    }
    LaunchedEffect(initialWatchId, resumeTick) { reload() }

    val selected = watches.firstOrNull { it.id == selectedId }
    val shownHits = hits.filter { hit -> selected?.let { hit.isRelevantFor(it) } ?: true }
    NovaScreen(
        title = "Планы",
        subtitle = selected?.let { "Отслеживание · ${it.speech()}" } ?: "Отслеживания товаров",
        onBack = if (selected != null) ({ selectedId = null; hits = emptyList() }) else null,
    ) {
        item(key = "segments") { Segmented(PLANS_SEGMENTS, segment, onSegment, Modifier.padding(bottom = NovaSpace.m)) }
        if (selected != null) {
            if (shownHits.isEmpty()) {
                item(key = "empty") {
                    SectionLabel("Найденное")
                    Group {
                        RowItem(
                            title = "Пока ничего не нашлось",
                            subtitle = "Нова проверяет это отслеживание раз в день и присылает уведомление, когда появится подходящий товар.",
                            icon = Icons.Rounded.Search,
                        )
                    }
                }
            } else {
                item(key = "hits-label") { SectionLabel("Найденное · ${shownHits.size}") }
                items(shownHits.size, key = { "hit-${shownHits[it].id}" }) { index ->
                    val hit = shownHits[index]
                    val context = LocalContext.current
                    Group {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(hit.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }.onFailure { Toast.makeText(context, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show() }
                            }.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(hit.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(12.dp))
                            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                hit.price?.let { "${ShoppingProduct.formatMoney(it)} ₽" } ?: "цена не указана",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            val oldPrice = hit.oldPrice
                            val price = hit.price
                            if (oldPrice != null && price != null && oldPrice > price) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${ShoppingProduct.formatMoney(oldPrice)} ₽",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textDecoration = TextDecoration.LineThrough,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${hit.marketplaceTitle()} · ${RuFormat.date(hit.foundAt.atZone(java.time.ZoneId.systemDefault()).toLocalDate(), c.time.today())}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        GroupDivider()
                    }
                }
            }
            item(key = "stop") {
                Group(Modifier.padding(top = 12.dp)) {
                    RowItem(
                        title = "Больше не следить",
                        subtitle = "Уведомления и история по этому отслеживанию исчезнут",
                        icon = Icons.Rounded.DeleteOutline,
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { c.store.productWatches.remove(selected.id) }
                                selectedId = null
                                reload()
                            }
                        },
                    )
                }
            }
        } else if (loaded && watches.isEmpty()) {
            item(key = "empty-watches") {
                SectionLabel("Отслеживания")
                Group {
                    RowItem(
                        title = "Пока ничего не отслеживаю",
                        subtitle = "Скажите Нове: «Следи за часами Samsung не дороже 5000» — найденное появится здесь и в уведомлениях.",
                        icon = Icons.Rounded.Notifications,
                    )
                }
            }
        } else {
            item(key = "watches-label") { SectionLabel("Слежу · ${watches.size}") }
            items(watches.size, key = { "watch-${watches[it].id}" }) { index ->
                val w = watches[index]
                Group {
                    RowItem(
                        title = w.speech(),
                        subtitle = w.lastCheckedAt?.let { "Проверено ${RuFormat.dateTime(it, c.time.zone(), c.time.now())}" } ?: "Ещё не проверялось",
                        icon = Icons.Rounded.Notifications,
                        chevron = true,
                        onClick = { selectedId = w.id; scope.launch { reload() } },
                    )
                    GroupDivider()
                }
            }
            item(key = "hint") {
                SectionLabel("О товарах")
                Group {
                    RowItem(
                        title = "Уведомления не пропадают",
                        subtitle = "Всё, что нашла Нова, остаётся здесь — даже если уведомление смахнули.",
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    )
                }
            }
        }
    }
}
