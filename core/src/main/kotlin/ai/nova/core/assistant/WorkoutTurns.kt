package ai.nova.core.assistant

/**
 * Тренировка: упражнения по очереди, таймер на подход и отметка привычки в конце.
 * Вынесено из движка вместе с текстом упражнений и сигналом таймера.
 */

internal suspend fun AssistantEngine.workoutTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    // Список доступен и посреди занятия: раньше вопрос «какие тренировки» терялся за текущей сессией
    // и уходил в поиск.
    if (ai.nova.core.skills.Workout.isList(text)) return AssistantReply(ai.nova.core.skills.Workout.listText())
    if (workout != null && java.time.Duration.between(workoutAt, time.now()) > java.time.Duration.ofMinutes(30)) workout = null
    val session = workout
    if (session == null) return startWorkout(text, cfg)
    val cmd = ai.nova.core.skills.Workout.command(text)
    // Другая тренировка посреди занятия — начинаем её, а не молчим.
    if (cmd == null) return startWorkout(text, cfg)
    workoutAt = time.now()
    return when (cmd) {
        ai.nova.core.skills.Workout.Command.Stop -> {
            workout = null
            AssistantReply(finishWorkout(session, early = true), endsDialog = true, changedData = session.done > 0)
        }
        ai.nova.core.skills.Workout.Command.Repeat -> exerciseReply(session.step(), session, cfg)
        ai.nova.core.skills.Workout.Command.Next, ai.nova.core.skills.Workout.Command.Skip -> {
            session.advance(skipped = cmd == ai.nova.core.skills.Workout.Command.Skip)
            if (session.finished) {
                workout = null
                AssistantReply(finishWorkout(session, early = false), endsDialog = true, changedData = session.done > 0)
            } else exerciseReply(session.step(), session, cfg)
        }
    }
}

/** Начать программу по фразе. Фраза не про тренировку — возвращаем null и не мешаем остальным. */
internal suspend fun AssistantEngine.startWorkout(text: String, cfg: AssistantSettings): AssistantReply? {
    val request = ai.nova.core.skills.Workout.request(text) ?: return null
    val program = ai.nova.core.skills.Workout.fit(request.program, request.seconds)
    val s = ai.nova.core.skills.WorkoutSession(program)
    workout = s; workoutAt = time.now(); cook = null
    return exerciseReply(s.intro(), s, cfg)
}

/** Текст упражнения + таймер на него (сигнал скажет, когда пора дальше). */
internal suspend fun AssistantEngine.exerciseReply(text: String, s: ai.nova.core.skills.WorkoutSession, cfg: AssistantSettings): AssistantReply {
    val e = s.current ?: return AssistantReply(text, expectFollowUp = true)
    val timer = AssistantAction.Device(DeviceCommand.Timer(e.seconds, "${s.program.name}: ${e.name.lowercase()}"))
    val r = turns.execute(AssistantPlan("", listOf(timer), preface = text), usedAI = false, offline = false, name = cfg.assistantName)
    // Таймер не поставился (нет разрешения) — ведём без него.
    return r.copy(text = if (r.outcomes.any { it.kind == Outcome.Kind.ERROR }) text + " Засеките время сами, потом скажите «дальше»." else text, expectFollowUp = true)
}

/** Конец тренировки: отмечаем привычку («зарядка»), чтобы считались дни подряд. */
internal suspend fun AssistantEngine.finishWorkout(s: ai.nova.core.skills.WorkoutSession, early: Boolean): String {
    if (s.done == 0) return "Хорошо, без тренировки. В другой раз!"
    val streak = runCatching { habits?.run(ai.nova.core.health.HabitCommand.Mark(s.program.habit))?.text }.getOrNull()
    val head = if (early) "Закончили: ${RuFormat.count(s.done, "упражнение", "упражнения", "упражнений")} из ${s.program.exercises.size}." else "Тренировка окончена: ${s.program.name.lowercase()}, ${RuFormat.count(s.done, "упражнение", "упражнения", "упражнений")}. Молодец!"
    return head + (streak?.let { " $it" } ?: "")
}
