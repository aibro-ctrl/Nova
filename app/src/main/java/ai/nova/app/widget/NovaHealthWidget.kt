package ai.nova.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import ai.nova.app.NovaApp
import ai.nova.app.R
import ai.nova.app.ui.MainActivity
import ai.nova.core.health.ActivityRings
import ai.nova.core.health.HealthDay
import ai.nova.core.health.HealthDays
import ai.nova.core.health.Vitals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Виджет «Здоровье»: шаги с целью, сон и пульс за сегодня.
 *
 * Данные те же, что на экране «Здоровье» ([HealthDays]) — берём их из журнала на телефоне,
 * без Health Connect и без сети. Обновляется сам раз в 30 минут и после каждого изменения.
 */
class NovaHealthWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        refresh(context, manager, ids)
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, NovaHealthWidget::class.java)) }
                .getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            refresh(context, manager, ids)
        }

        private fun refresh(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = context.applicationContext as? NovaApp ?: return
            val c = app.container
            scope.launch {
                val day = runCatching {
                    val start = c.time.today().atStartOfDay(c.time.zone()).toInstant()
                    val entries = c.store.habits.since(start)
                    HealthDays.byDate(entries, c.time.zone())[c.time.today()]
                }.getOrNull() ?: HealthDay(c.time.today())
                val views = views(context, day)
                ids.forEach { runCatching { manager.updateAppWidget(it, views) } }
            }
        }

        private fun views(context: Context, day: HealthDay): RemoteViews {
            val goal = ActivityRings.STEPS_GOAL
            val steps = day.steps
            val percent = (steps * 100 / goal).coerceIn(0, 999)
            val sleep = day.sleepHours?.let { "Сон ${hours(it)}" } ?: context.getString(R.string.widget_health_sleep_empty)
            val pulse = day.pulse?.let { "Пульс $it" } ?: context.getString(R.string.widget_health_pulse_empty)
            return RemoteViews(context.packageName, R.layout.widget_health).apply {
                setTextViewText(R.id.widget_health_steps, if (steps > 0) steps.toString() else "—")
                setTextViewText(R.id.widget_health_percent, if (steps > 0) "$percent%" else "")
                setProgressBar(R.id.widget_health_progress, goal, steps.coerceAtMost(goal), false)
                setTextViewText(R.id.widget_health_sleep, sleep)
                setTextViewText(R.id.widget_health_pulse, pulse)
                setOnClickPendingIntent(R.id.widget_root, openIntent(context))
            }
        }

        /** «7 ч 20 мин» — так же, как на экране здоровья. */
        private fun hours(value: Double): String {
            val total = Math.round(value * 60).toInt()
            val h = total / 60
            val m = total % 60
            return when {
                h == 0 -> "$m мин"
                m == 0 -> "$h ч"
                else -> "$h ч $m мин"
            }
        }

        private fun openIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_HEALTH)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(
                context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}
