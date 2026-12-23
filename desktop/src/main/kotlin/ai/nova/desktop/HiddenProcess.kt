package ai.nova.desktop

import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.stream.Stream
import kotlin.concurrent.thread

/**
 * Запуск консольных программ (PowerShell, системный синтезатор, llama-server, tar) без окна консоли.
 *
 * Java ProcessBuilder на Windows создаёт для консольного дочернего процесса новое окно cmd/PowerShell:
 * у установленной Новы нет своей консоли, поэтому окно видно и живёт ровно столько, сколько живёт процесс
 * (голосовой синтезатор работал так до самого выхода из программы). Здесь на Windows процесс создаётся
 * через CreateProcess с CREATE_NO_WINDOW и собственными каналами ввода-вывода, а на остальных системах
 * используется обычный ProcessBuilder.
 */
object HiddenProcess {
    private const val STILL_ACTIVE = 259
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /**
     * [command] — программа и аргументы, [directory] — рабочая папка, [appendOutput] — файл, куда
     * дописывается весь вывод (stdout и stderr вместе). Без [appendOutput] вывод читается из [Process.inputStream].
     */
    fun start(command: List<String>, directory: File? = null, appendOutput: File? = null): Process =
        if (windows) WindowsProcess.start(command, directory, appendOutput)
        else startPortable(command, directory, appendOutput)

    private fun startPortable(command: List<String>, directory: File?, appendOutput: File?): Process {
        val pb = ProcessBuilder(command).redirectErrorStream(true)
        if (directory != null) pb.directory(directory)
        if (appendOutput != null) {
            appendOutput.parentFile?.mkdirs()
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(appendOutput))
        }
        return pb.start()
    }

    /** Правила экранирования аргументов командной строки Windows (CommandLineToArgvW). */
    internal fun quoteArgument(arg: String): String {
        if (arg.isNotEmpty() && arg.all { it != ' ' && it != '\t' && it != '"' && it != '\n' }) return arg
        val sb = StringBuilder("\"")
        var backslashes = 0
        for (c in arg) {
            when (c) {
                '\\' -> backslashes++
                '"' -> {
                    repeat(backslashes * 2 + 1) { sb.append('\\') }
                    sb.append('"')
                    backslashes = 0
                }
                else -> {
                    repeat(backslashes) { sb.append('\\') }
                    backslashes = 0
                    sb.append(c)
                }
            }
        }
        repeat(backslashes * 2) { sb.append('\\') }
        sb.append('"')
        return sb.toString()
    }

    internal fun buildCommandLine(command: List<String>): String = command.joinToString(" ") { quoteArgument(it) }

    private object WindowsProcess {
        fun start(command: List<String>, directory: File?, appendOutput: File?): Process {
            if (command.isEmpty()) throw IllegalArgumentException("пустая команда")
            val k32 = Kernel32.INSTANCE
            val inRead = WinNT.HANDLEByReference()
            val inWrite = WinNT.HANDLEByReference()
            val outRead = WinNT.HANDLEByReference()
            val outWrite = WinNT.HANDLEByReference()
            val sa = WinBase.SECURITY_ATTRIBUTES().apply {
                dwLength = WinDef.DWORD(size().toLong())
                bInheritHandle = true
                write()
            }
            if (!k32.CreatePipe(inRead, inWrite, sa, 0)) throw IOException("CreatePipe(stdin): ${k32.GetLastError()}")
            if (!k32.CreatePipe(outRead, outWrite, sa, 0)) {
                close(inRead.value); close(inWrite.value)
                throw IOException("CreatePipe(stdout): ${k32.GetLastError()}")
            }
            val childStdin = inRead.value
            val parentStdin = inWrite.value
            val parentStdout = outRead.value
            val childStdout = outWrite.value
            try {
                // Наследуются только концы труб, с которыми работает дочерний процесс.
                if (!k32.SetHandleInformation(parentStdin, WinBase.HANDLE_FLAG_INHERIT, 0)) {
                    throw IOException("SetHandleInformation(stdin): ${k32.GetLastError()}")
                }
                if (!k32.SetHandleInformation(parentStdout, WinBase.HANDLE_FLAG_INHERIT, 0)) {
                    throw IOException("SetHandleInformation(stdout): ${k32.GetLastError()}")
                }
                val si = WinBase.STARTUPINFO().apply {
                    cb = WinDef.DWORD(size().toLong())
                    dwFlags = WinBase.STARTF_USESHOWWINDOW or WinBase.STARTF_USESTDHANDLES
                    wShowWindow = WinDef.WORD(0) // SW_HIDE
                    hStdInput = childStdin
                    hStdOutput = childStdout
                    hStdError = childStdout
                    write()
                }
                val pi = WinBase.PROCESS_INFORMATION()
                val cmd = Native.toCharArray(buildCommandLine(command))
                val flags = WinDef.DWORD(WinBase.CREATE_NO_WINDOW.toLong())
                val ok = k32.CreateProcessW(
                    null, cmd, null, null, true, flags, null, directory?.absolutePath, si, pi,
                )
                if (!ok) throw IOException("CreateProcessW: ${k32.GetLastError()}")
                val pid = pi.dwProcessId.toLong() and 0xffffffffL
                close(pi.hThread)
                val process = PipeProcess(pi.hProcess, pid, parentStdout, parentStdin)
                // Дочерние концы труб теперь принадлежат только процессу.
                close(childStdin)
                close(childStdout)
                if (appendOutput != null) process.pumpTo(appendOutput)
                return process
            } catch (e: Throwable) {
                close(childStdin); close(parentStdin); close(parentStdout); close(childStdout)
                throw e
            }
        }

        private fun close(handle: WinNT.HANDLE?) {
            if (handle != null) runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
        }
    }

    /** Процесс с каналами через WinAPI. Потоки блокирующие, как у обычного Process. */
    private class PipeProcess(
        private val processHandle: WinNT.HANDLE,
        private val pidValue: Long,
        private val readHandle: WinNT.HANDLE,
        private val writeHandle: WinNT.HANDLE,
    ) : Process() {
        private val input = PipeInputStream(readHandle)
        private val output = PipeOutputStream(writeHandle)
        private val emptyError = ByteArrayInputStream(ByteArray(0))

        @Volatile private var handleClosed = false

        fun pumpTo(file: File) {
            file.parentFile?.mkdirs()
            thread(name = "nova-process-log", isDaemon = true) {
                runCatching {
                    FileOutputStream(file, true).use { out ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n > 0) {
                                out.write(buf, 0, n)
                                out.flush()
                            }
                        }
                    }
                }
            }
        }

        override fun getOutputStream(): OutputStream = output
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = emptyError

        override fun waitFor(): Int {
            Kernel32.INSTANCE.WaitForSingleObject(processHandle, 0xFFFFFFFF.toInt())
            return exitCode()
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            val millis = unit.toMillis(timeout).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            return Kernel32.INSTANCE.WaitForSingleObject(processHandle, millis) == WinBase.WAIT_OBJECT_0
        }

        override fun exitValue(): Int {
            val code = exitCode()
            if (code == STILL_ACTIVE) throw IllegalThreadStateException("процесс ещё работает")
            return code
        }

        private fun exitCode(): Int {
            if (handleClosed) return 0
            val ref = IntByReference()
            if (!Kernel32.INSTANCE.GetExitCodeProcess(processHandle, ref)) return -1
            return ref.value
        }

        override fun isAlive(): Boolean = exitCode() == STILL_ACTIVE

        override fun destroy() {
            if (!handleClosed) Kernel32.INSTANCE.TerminateProcess(processHandle, 1)
        }

        override fun destroyForcibly(): Process {
            destroy()
            // Входной поток закроет сам читатель, когда процесс отпустит трубу:
            // закрывать дескриптор во время блокирующего ReadFile небезопасно.
            runCatching { output.close() }
            return this
        }

        override fun pid(): Long = pidValue

        override fun descendants(): Stream<ProcessHandle> =
            ProcessHandle.of(pidValue).map { it.descendants() }.orElseGet { Stream.empty() }
    }

    private class PipeInputStream(private val handle: WinNT.HANDLE) : InputStream() {
        @Volatile private var closed = false

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (closed) return -1
            if (len == 0) return 0
            val direct = off == 0 && len == b.size
            val buf = if (direct) b else ByteArray(len)
            val ref = IntByReference()
            val ok = Kernel32.INSTANCE.ReadFile(handle, buf, len, ref, null)
            val n = if (ok) ref.value else -1
            if (n <= 0) {
                if (!closed) {
                    closed = true
                    runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
                }
                return -1
            }
            if (!direct) System.arraycopy(buf, 0, b, off, n)
            return n
        }

        override fun close() {
            if (closed) return
            closed = true
            runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
        }
    }

    private class PipeOutputStream(private val handle: WinNT.HANDLE) : OutputStream() {
        @Volatile private var closed = false

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            synchronized(this) {
                if (closed) throw IOException("поток закрыт")
                var remaining = if (off == 0 && len == b.size) b else b.copyOfRange(off, off + len)
                val ref = IntByReference()
                while (remaining.isNotEmpty()) {
                    val ok = Kernel32.INSTANCE.WriteFile(handle, remaining, remaining.size, ref, null)
                    if (!ok) throw IOException("WriteFile: ${Kernel32.INSTANCE.GetLastError()}")
                    val n = ref.value
                    if (n <= 0) throw IOException("WriteFile: записано 0 байт")
                    remaining = if (n >= remaining.size) ByteArray(0) else remaining.copyOfRange(n, remaining.size)
                }
            }
        }

        override fun flush() = Unit

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
                runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
            }
        }
    }
}
