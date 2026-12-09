package ai.nova.desktop

import java.lang.management.ManagementFactory

/**
 * Сколько Нова забирает у компьютера: процессор и память.
 *
 * Частое подозрение к голосовому помощнику — «почему всё тормозит». Цифры берём у самой JVM:
 * загрузка процессора процессом и занятая память. Системная загрузка целиком здесь не нужна —
 * человеку важно понять, виноват ли Нова.
 */
object SystemStats {
    data class Usage(val cpuPercent: Int, val memoryMb: Long)

    fun read(): Usage {
        // java.management есть не в каждой урезанной сборке JRE: без него раньше падал весь экран.
        // Показываем 0 вместо падения — память всё равно доступна через Runtime.
        val cpu = runCatching {
            val os = ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean
            os?.processCpuLoad?.let { load ->
                // null и −1 — загрузка ещё не измерена: показываем 0, а не пугающее «−100%».
                if (load < 0) 0 else (load * 100).toInt()
            } ?: 0
        }.getOrDefault(0)
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        return Usage(cpu, usedMb)
    }
}
