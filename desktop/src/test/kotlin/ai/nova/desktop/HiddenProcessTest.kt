package ai.nova.desktop

import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HiddenProcessTest {
    @Test
    fun quotesWindowsArgumentsLikeCommandLineToArgv() {
        assertEquals("Nova.exe", HiddenProcess.quoteArgument("Nova.exe"))
        assertEquals("\"C:\\Program Files\\Nova\\Nova.exe\"", HiddenProcess.quoteArgument("C:\\Program Files\\Nova\\Nova.exe"))
        assertEquals("\"a\\\"b\"", HiddenProcess.quoteArgument("a\"b"))
        assertEquals("\"C:\\Program Files\\Nova\\\\\"", HiddenProcess.quoteArgument("C:\\Program Files\\Nova\\"))
        assertEquals("C:\\Users\\ann", HiddenProcess.quoteArgument("C:\\Users\\ann"))
        assertEquals(
            "powershell.exe -NoLogo \"hello world\"",
            HiddenProcess.buildCommandLine(listOf("powershell.exe", "-NoLogo", "hello world")),
        )
    }

    @Test
    fun startsProcessAndReadsOutput() {
        val probe = listOf("echo", "nova")
        if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return
        val process = HiddenProcess.start(probe)
        val text = process.inputStream.bufferedReader().readText().trim()
        assertTrue(process.waitFor(5, TimeUnit.SECONDS))
        assertEquals("nova", text)
        assertEquals(0, process.exitValue())
        assertFalse(process.isAlive)
    }

    @Test
    fun appendsOutputToFile() {
        if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return
        val log = Files.createTempFile("nova-hidden-", ".log").toFile()
        try {
            val process = HiddenProcess.start(listOf("echo", "first"), appendOutput = log)
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            val second = HiddenProcess.start(listOf("echo", "second"), appendOutput = log)
            assertTrue(second.waitFor(5, TimeUnit.SECONDS))
            // Поток записи в файл фоновый: даём ему дописать хвост.
            val deadline = System.currentTimeMillis() + 3_000
            while (System.currentTimeMillis() < deadline && !log.readText().contains("second")) Thread.sleep(20)
            assertEquals(listOf("first", "second"), log.readLines().map { it.trim() }.filter { it.isNotEmpty() })
        } finally {
            log.delete()
        }
    }
}
