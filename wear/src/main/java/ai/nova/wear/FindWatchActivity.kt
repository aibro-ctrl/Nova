package ai.nova.wear

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Экран поиска: часы звонят и вибрируют.
 *
 * Ни кнопок, ни подсказок: касание в любом месте — «нашёл, выключай».
 */
class FindWatchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        setContent {
            NovaWearTheme {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxSize().clickable(
                        interactionSource = MutableInteractionSource(),
                        indication = null,
                        onClick = {
                            RingingService.stop(this)
                            finish()
                        },
                    ),
                ) {
                    FoundScreen()
                }
            }
        }
    }
}

/** Только сфера и «Я здесь»: касание в любом месте выключает звон. */
@Composable
private fun FoundScreen() {
    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NovaOrb(mode = OrbMode.LISTENING, size = 132.dp)
        Text("Я здесь", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 4.dp))
    }
}
