package ai.nova.app.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ai.nova.app.R

/**
 * Экран «зачем Нова читает здоровье» — его показывает система перед выдачей доступа Health Connect.
 *
 * Android 14+ ищет в приложении действие с `android.intent.action.VIEW_PERMISSION_USAGE`
 * и категорией `android.intent.category.HEALTH_PERMISSIONS`. Без него системный диалог разрешений
 * Health Connect открывается пустым и сразу закрывается, поэтому нажатие «Health Connect» выглядело
 * как «ничего не произошло».
 */
class HealthPermissionRationale : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RationaleScreen(onClose = { finish() }) }
    }
}

@Composable
private fun RationaleScreen(onClose: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.health_rationale_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.health_rationale_body), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.health_rationale_read), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.health_rationale_stay), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onClose, modifier = Modifier.padding(top = 8.dp)) {
                Text(stringResource(R.string.health_rationale_ok))
            }
        }
    }
}
