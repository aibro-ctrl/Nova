package ai.nova.desktop.voice

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Дописывает в `.onnx` метаданные, которые ждёт sherpa-onnx (sample_rate, has_espeak и т. д.).
 *
 * Модели Piper с HuggingFace отдают «сырыми», а неготовыми для sherpa-onnx: он читает эти поля из
 * `metadata_props` — повторяющихся полей № 14 в ModelProto. Здесь они дописываются в конец файла:
 * ONNX — это protobuf, и неизвестные поля в конце корректно пропускаются.
 */
object OnnxMetadata {
    /** Метаданные для модели Piper VITS: те же, что пишет sherpa-onnx `vits-piper.py`. */
    fun piper(sampleRate: Int, voice: String, speakers: Int = 1): Map<String, String> = linkedMapOf(
        "model_type" to "vits",
        "comment" to "piper",
        "language" to "Russian",
        "voice" to voice,
        "version" to "1",
        "has_espeak" to "1",
        "has_g2pw" to "0",
        "n_speakers" to speakers.toString(),
        "sample_rate" to sampleRate.toString(),
    )

    fun append(file: File, meta: Map<String, String>) {
        FileOutputStream(file, true).use { out -> out.write(encode(meta)) }
    }

    /** Кодирует `metadata_props` для [meta] — по паре ключ/значение, без разбора protobuf. */
    fun encode(meta: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((k, v) in meta) {
            val entry = ByteArrayOutputStream().also { e ->
                e.field(1, k.toByteArray(Charsets.UTF_8))
                e.field(2, v.toByteArray(Charsets.UTF_8))
            }.toByteArray()
            out.field(METADATA_PROPS, entry)
        }
        return out.toByteArray()
    }

    private const val METADATA_PROPS = 14

    private fun OutputStream.field(number: Int, bytes: ByteArray) {
        varint((number shl 3) or 2)
        varint(bytes.size)
        write(bytes)
    }

    private fun OutputStream.varint(value: Int) {
        var v = value
        while (v and 0x7f.inv() != 0) {
            write((v and 0x7f) or 0x80)
            v = v ushr 7
        }
        write(v)
    }
}
