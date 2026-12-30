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
        // Система будит виджет раз в 30 минут: сначала обновляем журнал здоровья, потом рисуем.
        val c = (context.applicationContext as? NovaApp)?.container
        if (c == null) { refresh(context, manager, ids); return }
        scope.launch {
            runCatching { c.refreshHealth() }
            refreshNow(context, manager, ids)
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Перерисовать виджет по уже обновлённому журналу (вызывается из HealthController без рекурсии). */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, NovaHealthWidget::class.java)) }
                .getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            refresh(context, manager, ids)
        }

        private fun refresh(context: Context, manager: AppWidgetManager, ids: IntArray) {
            scope.launch { refreshNow(context, manager, ids) }
        }

        private suspend fun refreshNow(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = context.applicationContext as? NovaApp ?: return
            val c = app.container
            val day = runCatching {
                val start = c.time.today().atStartOfDay(c.time.zone()).toInstant()
                val entries = c.store.habits.since(start)
                HealthDays.byDate(entries, c.time.zone())[c.time.today()]
            }.getOrNull() ?: HealthDay(c.time.today())
            val views = views(context, day)
            ids.forEach { runCatching { manager.updateAppWidget(it, views) } }
        }

        private fun views(context: Context, day: HealthDay): RemoteViews {
            val goal = ActivityRings.STEPS_GOAL
            val steps = day.steps
            val sleep = HealthWidgetText.sleep(day.sleepHours, context.getString(R.string.widget_health_sleep_empty))
            val pulse = HealthWidgetText.pulse(day.pulse, context.getString(R.string.widget_health_pulse_empty))
            return RemoteViews(context.packageName, R.layout.widget_health).apply {
                setTextViewText(
                    R.id.widget_health_steps,
                    HealthWidgetText.steps(steps, context.getString(R.string.widget_health_steps_empty)),
                )
                setTextViewText(R.id.widget_health_percent, HealthWidgetText.percent(steps, goal))
                setProgressBar(R.id.widget_health_progress, goal, steps.coerceAtMost(goal), false)
                setTextViewText(R.id.widget_health_metrics, HealthWidgetText.metrics(steps))
                setTextViewText(R.id.widget_health_sleep, sleep)
                setTextViewText(R.id.widget_health_pulse, pulse)
                setOnClickPendingIntent(R.id.widget_root, openIntent(context))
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
