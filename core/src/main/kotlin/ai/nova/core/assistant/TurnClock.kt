package ai.nova.core.assistant

/**
 * Секундомер фразы: этап засчитывается от прошлой отметки, поэтому сумма этапов равна общему времени.
 * Один экземпляр на фразу — движок обрабатывает реплики по одной.
 */
internal class TurnClock {
    internal val spans = ArrayList<StageSpan>()
    internal var lastAt = System.nanoTime()

    fun mark(name: String) {
        val now = System.nanoTime()
        spans += StageSpan(name, (now - lastAt) / 1_000_000)
        lastAt = now
    }

    fun spans(): List<StageSpan> = spans.toList()
}
