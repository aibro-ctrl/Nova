package ai.nova.desktop

import ai.nova.core.ai.ModelFile
import ai.nova.desktop.llm.LocalModel
import ai.nova.desktop.llm.HuggingFaceCatalog
import ai.nova.desktop.llm.LocalModelBook
import ai.nova.desktop.llm.LocalModels
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Свои модели: добавление с Hugging Face и с диска, хранение в настройках, отбор для списка выбора. */
class LocalModelBookTest {
    private fun repoModel(path: String = "Qwen2.5-7B-Instruct-Q4_K_M.gguf") = LocalModelBook.fromRepo(
        ModelFile(
            repo = "bartowski/Qwen2.5-7B-Instruct-GGUF",
            path = path,
            size = 4_683_074_240,
            sha256 = "65b8fcd92af6b4fefa935c625d1ac27ea29dcb6ee14589c55a8f115ceaaa1423",
        ),
    )

    @Test
    fun ownModelsSurviveRestart() {
        val model = repoModel()
        val decoded = LocalModelBook.decode(LocalModelBook.encode(listOf(model))).single()
        assertEquals(model.id, decoded.id)
        assertEquals(model.urls, decoded.urls)
        assertEquals(model.sha256, decoded.sha256)
        assertEquals(model.size, decoded.size)
        assertEquals(model.source, decoded.source)
        assertTrue(decoded.custom, "своя модель остаётся своей — иначе её нельзя будет убрать из списка")
    }

    @Test
    fun brokenOrEmptySettingsGiveEmptyList() {
        assertEquals(emptyList(), LocalModelBook.decode(""))
        assertEquals(emptyList(), LocalModelBook.decode("не json"))
        // Модель без ссылки и без файла запускать нечем — такую запись отбрасываем.
        assertEquals(emptyList(), LocalModelBook.decode("""[{"id":"x","fileName":"x.gguf","urls":[]}]"""))
    }

    @Test
    fun listHasReadyModelsAndOwnOnes() {
        val catalog = LocalModelBook.catalog(listOf(repoModel()))
        assertEquals(LocalModels.ALL.size + 1, catalog.size)
        assertNotNull(catalog.firstOrNull { it.custom })
        // Готовая модель важнее: подменять её одноимённой своей нельзя.
        assertTrue(catalog.count { it.id == LocalModels.GEMMA.id } == 1)
    }

    @Test
    fun fileFromDiskIsUsedInPlace() {
        val file = File.createTempFile("test-model", ".gguf").apply { writeBytes(ByteArray(1024)) }
        try {
            val model = LocalModelBook.fromFile(file)
            assertTrue(model.fromDisk)
            assertEquals(file.absolutePath, model.localPath)
            assertEquals(1024L, model.size)
            assertNull(model.sha256, "свой файл проверить нечем — суммы у нас нет")
            assertEquals(emptyList(), model.urls, "свой файл не скачиваем")
        } finally {
            file.delete()
        }
    }

    @Test
    fun repoFileGetsUniqueNameAndLink() {
        val a = repoModel()
        val b = LocalModelBook.fromRepo(
            ModelFile(repo = "other/repo-GGUF", path = "Qwen2.5-7B-Instruct-Q4_K_M.gguf", size = 10, sha256 = null),
        )
        assertTrue(a.fileName != b.fileName, "одноимённые файлы из разных репозиториев не должны затирать друг друга")
        assertEquals("https://huggingface.co/bartowski/Qwen2.5-7B-Instruct-GGUF/resolve/main/Qwen2.5-7B-Instruct-Q4_K_M.gguf", a.urls.single())
    }

    @Test
    fun pastedPageLinkBecomesRepositoryName() {
        val c = HuggingFaceCatalog()
        // Человек копирует адрес из браузера — с «tree/main» и параметрами; API нужен только «автор/модель».
        assertEquals("bartowski/Qwen2.5-7B-Instruct-GGUF", c.normalize("https://huggingface.co/bartowski/Qwen2.5-7B-Instruct-GGUF/tree/main"))
        assertEquals("Qwen/Qwen2.5-3B-Instruct-GGUF", c.normalize("huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF?tab=files"))
        assertEquals("Qwen/Qwen2.5-3B-Instruct-GGUF", c.normalize("  Qwen/Qwen2.5-3B-Instruct-GGUF.git "))
        assertEquals("просто-текст", c.normalize("просто-текст"))
    }
}
