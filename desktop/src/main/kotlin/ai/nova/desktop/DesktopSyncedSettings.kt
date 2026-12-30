package ai.nova.desktop

import ai.nova.desktop.DesktopSettings.Values
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Несекретные настройки, общие с телефоном. Ключи совпадают с Android,
 * чтобы выбор темы, голоса, карт или таблицы приезжал на другое устройство.
 *
 * Пути к папкам, микрофон/колонки, горячие клавиши и размеры окна сюда не входят:
 * они относятся к конкретному компьютеру.
 */
object DesktopSyncedSettings {
    fun toJson(v: Values): JsonObject = buildJsonObject {
        put("persona", v.persona)
        put("assistant_gender", v.assistantGender)
        put("review_sections", v.reviewSections)
        put("dialog_mode", v.dialogMode)
        put("wake_word", v.wakeWord)
        put("tts", v.voiceReplies)
        put("health_share", v.healthShare)
        put("video_platform", v.videoPlatform)
        put("web_mode", v.webMode)
        put("theme_style", v.accent)
        put("nova_voice", v.novaVoice)
        put("nova_cloud", v.novaCloud)
        put("use_ai", v.aiEnabled)
        put("ai_provider", v.aiProvider)
        put("ai_model", v.aiModel)
        put("ai_endpoint", v.aiEndpoint)
        put("sheets_on", v.sheetsOn)
        put("sheets_id", v.sheetsId)
        put("sheets_web_app_url", v.sheetsUrl)
        put("reminder_popup", v.reminderPopup)
        put("reminder_sound", v.reminderSound)
    }

    fun apply(v: Values, o: JsonObject): Values = v.copy(
        persona = o.string("persona") ?: v.persona,
        assistantGender = o.string("assistant_gender")?.let { ai.nova.core.nlp.Gender.ofWire(it)?.wire } ?: v.assistantGender,
        reviewSections = o.string("review_sections")?.take(120) ?: v.reviewSections,
        dialogMode = o.bool("dialog_mode") ?: v.dialogMode,
        wakeWord = o.bool("wake_word") ?: v.wakeWord,
        voiceReplies = o.bool("tts") ?: v.voiceReplies,
        healthShare = o.bool("health_share") ?: v.healthShare,
        videoPlatform = o.string("video_platform") ?: v.videoPlatform,
        webMode = o.string("web_mode") ?: v.webMode,
        accent = o.string("theme_style") ?: o.string("accent") ?: v.accent,
        novaVoice = o.string("nova_voice") ?: v.novaVoice,
        novaCloud = o.bool("nova_cloud") ?: v.novaCloud,
        // use_ai — общий ключ с телефоном; ai_enabled читаем для старых профилей.
        aiEnabled = o.bool("use_ai") ?: o.bool("ai_enabled") ?: v.aiEnabled,
        aiProvider = o.string("ai_provider") ?: v.aiProvider,
        aiModel = o.string("ai_model") ?: v.aiModel,
        aiEndpoint = o.string("ai_endpoint") ?: v.aiEndpoint,
        sheetsOn = o.bool("sheets_on") ?: v.sheetsOn,
        sheetsId = o.string("sheets_id") ?: v.sheetsId,
        sheetsUrl = o.string("sheets_web_app_url") ?: v.sheetsUrl,
        reminderPopup = o.bool("reminder_popup") ?: v.reminderPopup,
        reminderSound = o.bool("reminder_sound") ?: v.reminderSound,
    )

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
