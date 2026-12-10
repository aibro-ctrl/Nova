package ai.nova.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ai.nova.ui.shared.NovaMenuIcon
import ai.nova.ui.shared.organicPanel
import androidx.compose.ui.unit.sp
import ai.nova.desktop.DesktopContainer

/** Разделы — те же вкладки, что в нижней навигации на телефоне, и в том же порядке. */
enum class Section(val title: String, val icon: ImageVector) {
    HOME("Нова", Icons.Outlined.GraphicEq),
    RECORDS("Записи", Icons.AutoMirrored.Outlined.StickyNote2),
    HEALTH("Здоровье", Icons.Outlined.MonitorHeart),
    PLANS("Планы", Icons.Outlined.Event),
    EXPENSES("Расходы", Icons.Outlined.Payments),
    SETTINGS("Настройки", Icons.Outlined.Settings),
}

/** Фирменный значок раздела — тот же, что в нижнем меню телефона. */
fun Section.menuIcon(): ai.nova.ui.shared.NovaMenuIcon = when (this) {
    Section.HOME -> ai.nova.ui.shared.NovaMenuIcon.HOME
    Section.RECORDS -> ai.nova.ui.shared.NovaMenuIcon.RECORDS
    Section.HEALTH -> ai.nova.ui.shared.NovaMenuIcon.HEALTH
    Section.PLANS -> ai.nova.ui.shared.NovaMenuIcon.PLANS
    Section.EXPENSES -> ai.nova.ui.shared.NovaMenuIcon.EXPENSES
    Section.SETTINGS -> ai.nova.ui.shared.NovaMenuIcon.SETTINGS
}

@Composable
fun MainWindow(c: DesktopContainer, systemDark: Boolean, section: Section, onSection: (Section) -> Unit) {
    var settingsTarget by remember { mutableStateOf(SettingsSection.PROFILE) }
    // Разговор — вложенный экран главной, как на телефоне: нижней навигации в нём нет.
    var chatOpen by remember { mutableStateOf(false) }
    // Ctrl+1…5 и ярлыки трея переключают раздел — разговор при этом закрывается.
    LaunchedEffect(section) { chatOpen = false }
    fun openSettings(target: SettingsSection) {
        settingsTarget = target
        chatOpen = false
        onSection(Section.SETTINGS)
    }
    val look by c.settings.state.collectAsState()
    Box(Modifier.fillMaxSize()) {
        AppBackground(if (look.themeBackground) "" else look.backgroundPhoto, Accent.of(look.accent).motif())
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = section to chatOpen,
                transitionSpec = {
                    val (_, toChat) = targetState
                    val (_, fromChat) = initialState
                    when {
                        toChat && !fromChat -> (slideInVertically(tween(280)) { it / 3 } + fadeIn(tween(220))) togetherWith fadeOut(tween(160))
                        !toChat && fromChat -> fadeIn(tween(220)) togetherWith (slideOutVertically(tween(240)) { it / 3 } + fadeOut(tween(180)))
                        else -> (fadeIn(tween(200)) + scaleIn(tween(240), initialScale = 0.98f)) togetherWith fadeOut(tween(120))
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "screens",
            ) { (s, chat) ->
                if (chat) {
                    ChatScreen(c, onBack = { chatOpen = false }, openSettings = { openSettings(SettingsSection.AI) })
                } else when (s) {
                    Section.HOME -> HomeScreen(c, onOpenChat = { chatOpen = true }, openSettings = { openSettings(it) })
                    Section.RECORDS -> RecordsScreen(c)
                    Section.HEALTH -> HealthScreen(
                        c,
                        receiverCode = c.healthReceiver.code,
                        lastReceived = c.healthReceiver.lastReceived,
                        receiverError = c.healthReceiver.lastError,
                    )
                    Section.PLANS -> PlansScreen(c)
                    Section.EXPENSES -> MoneyScreen(c)
                    Section.SETTINGS -> SettingsScreen(c, settingsTarget)
                }
            }
            AnimatedVisibility(!chatOpen, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                BottomBar(section) { tab ->
                    chatOpen = false
                    onSection(tab)
                }
            }
        }
    }
}

/**
 * Нижняя навигация один в один как на телефоне: активный раздел — цветом и короткой чертой,
 * без «таблетки» вокруг значка. Размер пунктов совпадает с телефоном: меню должно узнаваться,
 * а не рассматриваться.
 */
@Composable
private fun BottomBar(current: Section, onSelect: (Section) -> Unit) {
    val p = palette
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(NovaRadius.sheet),
            color = organicPanel(0.96f),
            border = androidx.compose.foundation.BorderStroke(1.dp, p.outline),
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Section.entries.forEach { tab ->
                    val selected = current == tab
                    val src = remember { MutableInteractionSource() }
                    val hovered by src.collectIsHoveredAsState()
                    val tint = if (selected) p.accent else p.muted
                    val activeBg = when {
                        selected -> p.accent.copy(alpha = 0.13f)
                        hovered -> p.surfaceHigh.copy(alpha = 0.45f)
                        else -> Color.Transparent
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight().padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(activeBg)
                            .hoverable(src).clickable { onSelect(tab) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        NovaMenuIcon(
                            icon = tab.menuIcon(),
                            selected = selected,
                            tint = tint,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            tab.title,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, letterSpacing = 0.1.sp),
                            color = tint,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
