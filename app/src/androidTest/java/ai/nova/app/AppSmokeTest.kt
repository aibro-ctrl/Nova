package ai.nova.app

import ai.nova.app.ui.MainActivity
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Приложение запускается и держится на экране без падения; копия открывается по своему действию. */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    private fun launch(action: String? = null): android.app.Activity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        action?.let { intent.action = it; intent.putExtra("kind", "task") }
        return instrumentation.startActivitySync(intent)
    }

    private fun assertAlive(activity: android.app.Activity, label: String) {
        Thread.sleep(2500)
        assertFalse("$label: activity завершилась", activity.isFinishing)
        assertFalse("$label: activity уничтожена", activity.isDestroyed)
    }

    @Test
    fun launchesAndStaysResumed() {
        val activity = launch()
        try {
            assertAlive(activity, "запуск")
        } finally {
            activity.finish()
        }
    }

    @Test
    fun backupAndQuickActionsOpenWithoutCrash() {
        for (action in listOf(MainActivity.ACTION_BACKUP, MainActivity.ACTION_QUICK)) {
            val activity = launch(action)
            try {
                assertAlive(activity, action)
            } finally {
                activity.finish()
            }
        }
    }
}
