package ai.nova.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Structure
import com.sun.jna.platform.win32.BaseTSD.SIZE_T
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import kotlin.math.roundToInt

/**
 * Сколько Нова забирает у компьютера: процессор и память.
 *
 * Цифры должны совпадать с «Диспетчером задач», иначе человеку кажется, что Нова врёт.
 * Поэтому не берём размер кучи JVM (он всегда маленький — 20–40 МБ), а спрашиваем у Windows
 * рабочий набор процесса (working set): туда входят сама JVM, модели речи и нативные библиотеки.
 * Процессор считаем по реально потраченному времени процесса, а не по первому замеру JVM,
 * который часто ещё не готов и показывает 0 %.
 */
object SystemStats {
    data class Usage(val cpuPercent: Int, val memoryMb: Long)

    private const val NANOS_PER_SECOND = 1_000_000_000.0

    @Volatile private var lastCpuNanos = 0L
    @Volatile private var lastWallNanos = 0L

    fun read(): Usage = Usage(cpuPercent(), memoryMb())

    /**
     * Загрузка процессора именно Нова в процентах от всей машины — так же, как в «Диспетчере задач».
     * Разница во времени процесса делится на прошедшее время и число ядер.
     */
    @Synchronized
    private fun cpuPercent(): Int {
        val wall = System.nanoTime()
        val cpu = runCatching {
            java.lang.ProcessHandle.current().info().totalCpuDuration().orElse(null)?.toNanos() ?: -1L
        }.getOrDefault(-1L)
        val previousCpu = lastCpuNanos
        val previousWall = lastWallNanos
        lastCpuNanos = cpu
        lastWallNanos = wall
        if (cpu < 0 || previousCpu < 0 || previousWall == 0L) return 0
        val wallDelta = wall - previousWall
        if (wallDelta <= 0) return 0
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val percent = (cpu - previousCpu).toDouble() / wallDelta * 100.0 / cores
        return percent.coerceIn(0.0, 100.0).roundToInt()
    }

    /** Рабочий набор процесса в мегабайтах — то же число, что «Память» в диспетчере задач. */
    private fun memoryMb(): Long = if (Platform.isWindows()) windowsWorkingSetMb() else jvmHeapMb()

    private fun windowsWorkingSetMb(): Long = runCatching {
        val counters = PROCESS_MEMORY_COUNTERS()
        if (!PsapiEx.INSTANCE.GetProcessMemoryInfo(Kernel32.INSTANCE.GetCurrentProcess(), counters, counters.size())) {
            return@runCatching jvmHeapMb()
        }
        counters.WorkingSetSize.toLong() / (1024 * 1024)
    }.getOrElse { jvmHeapMb() }

    private fun jvmHeapMb(): Long {
        val runtime = Runtime.getRuntime()
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
    }

    /** PROCESS_MEMORY_COUNTERS из psapi.h. Размеры — SIZE_T, поэтому на x64 это 64 бита. */
    @Structure.FieldOrder(
        "cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize",
        "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage",
        "QuotaPeakNonPagedPoolUsage", "QuotaNonPagedPoolUsage",
        "PagefileUsage", "PeakPagefileUsage",
    )
    class PROCESS_MEMORY_COUNTERS : Structure() {
        @JvmField var cb: Int = size()
        @JvmField var PageFaultCount: Int = 0
        @JvmField var PeakWorkingSetSize: SIZE_T = SIZE_T(0)
        @JvmField var WorkingSetSize: SIZE_T = SIZE_T(0)
        @JvmField var QuotaPeakPagedPoolUsage: SIZE_T = SIZE_T(0)
        @JvmField var QuotaPagedPoolUsage: SIZE_T = SIZE_T(0)
        @JvmField var QuotaPeakNonPagedPoolUsage: SIZE_T = SIZE_T(0)
        @JvmField var QuotaNonPagedPoolUsage: SIZE_T = SIZE_T(0)
        @JvmField var PagefileUsage: SIZE_T = SIZE_T(0)
        @JvmField var PeakPagefileUsage: SIZE_T = SIZE_T(0)
    }

    private interface PsapiEx : Library {
        fun GetProcessMemoryInfo(process: WinNT.HANDLE, counters: PROCESS_MEMORY_COUNTERS, cb: Int): Boolean

        companion object {
            val INSTANCE: PsapiEx by lazy { Native.load("psapi", PsapiEx::class.java) }
        }
    }
}
