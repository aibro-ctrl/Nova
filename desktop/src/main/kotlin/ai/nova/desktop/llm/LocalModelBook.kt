package ai.nova.desktop.llm

import ai.nova.core.ai.ModelFile
import ai.nova.core.data.NovaJson
import ai.nova.core.util.Logger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Свои локальные модели: то, что человек добавил сам — репозиторий с Hugging Face или файл `.gguf` с диска.
 *
 * Хранится строкой в настройках: список моделей небольшой, а отдельный файл пришлось бы мигрировать.
 * Битые и устаревшие записи молча отбрасываются — иначе одно испорченное поле ломало бы весь раздел.
 */
object LocalModelBook {
    /** Сколько моделей человек может добавить: больше — это уже склад, а не выбор. */
    const val LIMIT = 12

    fun decode(json: String): List<LocalModel> {
        if (json.isBlank()) return emptyList()
        val array = runCatching { NovaJson.parseToJsonElement(json).jsonArray }.getOrElse {
            Logger.w("LocalModelBook", "Список своих моделей не разобрался — начинаем с пустого")
            return emptyList()
        }
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            val fileName = o.str("fileName") ?: return@mapNotNull null
            val localPath = o.str("localPath").orEmpty()
            val urls = (o["urls"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { u -> u.isNotBlank() } }.orEmpty()
            // Без файла на диске и без ссылки модель бесполезна: запускать нечего.
            if (localPath.isBlank() && urls.isEmpty()) return@mapNotNull null
            LocalModel(
                id = id,
                title = o.str("title")?.ifBlank { null } ?: fileName.removeSuffix(".gguf"),
                about = o.str("about").orEmpty(),
                fileName = fileName,
                urls = urls,
                sha256 = o.str("sha256")?.takeIf { it.length == 64 },
                size = o["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                ram = (o["ram"]?.jsonPrimitive?.longOrNull ?: 0L).toInt(),
                custom = true,
                localPath = localPath,
                source = o.str("source").orEmpty(),
            )
        }.distinctBy { it.id }.take(LIMIT)
    }

    fun encode(models: List<LocalModel>): String = buildJsonArray {
        models.filter { it.custom }.take(LIMIT).forEach { m ->
            add(
                buildJsonObject {
                    put("id", m.id)
                    put("title", m.title)
                    put("about", m.about)
                    put("fileName", m.fileName)
                    put("urls", buildJsonArray { m.urls.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                    m.sha256?.let { put("sha256", it) }
                    put("size", m.size)
                    put("ram", m.ram)
                    if (m.localPath.isNotBlank()) put("localPath", m.localPath)
                    if (m.source.isNotBlank()) put("source", m.source)
                },
            )
        }
    }.toString()

    /** Готовый список для настроек: наши модели, затем добавленные человеком. */
    fun catalog(custom: List<LocalModel>): List<LocalModel> =
        LocalModels.ALL + custom.filter { c -> LocalModels.ALL.none { it.id == c.id } }

    /** Модель из файла на диске: ничего не копируем — работаем по этому пути. */
    fun fromFile(file: File): LocalModel {
        val name = file.name
        return LocalModel(
            id = "file:${file.absolutePath.hashCode().toUInt().toString(16)}",
            title = name.removeSuffix(".gguf").replace('-', ' ').replace('_', ' '),
            about = "Свой файл с этого компьютера.",
            fileName = name,
            urls = emptyList(),
            sha256 = null,
            size = file.length(),
            ram = 0,
            custom = true,
            localPath = file.absolutePath,
            source = file.parent ?: "",
        )
    }

    /** Модель из файла репозитория Hugging Face: имя модели — сам файл, зеркало — одна ссылка. */
    fun fromRepo(file: ModelFile): LocalModel = LocalModel(
        id = "hf:${file.repo}:${file.path}",
        title = file.title.take(60),
        about = "Из репозитория ${file.repo}${if (file.quant.isNotBlank()) ", квант ${file.quant}" else ""}.",
        // Имя файла на диске склеиваем с репозиторием: одноимённые файлы из разных репозиториев не затрут друг друга.
        fileName = file.repo.replace('/', '_') + "__" + file.fileName,
        urls = listOf(file.url),
        sha256 = file.sha256,
        size = file.size,
        ram = 0,
        custom = true,
        source = "https://huggingface.co/${file.repo}",
    )
}

/** Строковое поле объекта; null — поля нет или оно не строка. */
private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

/** Файлы `.gguf` в репозитории Hugging Face — чтобы можно было выбрать модель, а не гадать имя файла. */
class HuggingFaceCatalog {
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(15))
        .build()

    /**
     * Приводим то, что человек вставил, к виду «автор/модель». Из адреса страницы
     * («…/tree/main», «…/blob/main/файл», «?query») берём только первые два сегмента пути.
     */
    fun normalize(input: String): String {
        val clean = input.trim()
            .removePrefix("https://huggingface.co/")
            .removePrefix("http://huggingface.co/")
            .removePrefix("huggingface.co/")
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        val parts = clean.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return clean.removeSuffix(".git")
        return parts.take(2).joinToString("/").removeSuffix(".git")
    }

    fun files(repo: String): List<ModelFile> {
        val clean = normalize(repo)
        if (!clean.contains('/') || clean.startsWith("api/")) return emptyList()
        val request = HttpRequest.newBuilder(URI("https://huggingface.co/api/models/$clean?blobs=true"))
            .timeout(Duration.ofSeconds(25))
            .header("User-Agent", "Nova-Desktop")
            .header("Accept", "application/json")
            .GET()
            .build()
        val response = try {
            client.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (e: javax.net.ssl.SSLException) {
            // Частый случай в корпоративных сетях: сертификат подменяет прокси или антивирус.
            throw IllegalStateException("Не удалось проверить сертификат Hugging Face — похоже, интернет идёт через прокси или антивирус", e)
        }
        if (response.statusCode() !in 200..299) throw IllegalStateException("Hugging Face ответил ${response.statusCode()}")
        return ai.nova.core.ai.LocalModels.parseRepoFiles(clean, response.body())
    }
}
