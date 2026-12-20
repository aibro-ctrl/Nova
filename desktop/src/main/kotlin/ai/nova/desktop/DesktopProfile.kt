package ai.nova.desktop

import ai.nova.core.ai.AIProviderType
import ai.nova.core.sync.ProfileSync
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Общий профиль аккаунта на компьютере: имя ассистента и основной AI.
 * Формат тот же, что у телефона, — одинаковые значения приезжают на оба устройства.
 * API-ключи в облако не уходят никогда: они лежат зашифрованными только здесь.
 */
class DesktopProfile(private val settings: DesktopSettings) : ProfileSync {

    override suspend fun local(): JsonObject? {
        val v = settings.value
        return buildJsonObject {
            put("assistant_name", v.assistantName)
            put("assistant_gender", v.assistantGender)
            // Имя владельца и город приходят с телефона — на компьютере эти поля заполнятся сами.
            put("user_name", v.userName)
            put("city", v.city)
            put("birthday", v.birthday)
            put("age_years", v.ageYears)
            put("gender", v.gender)
            put("shoe_size", v.shoeSize)
            put("top_size", v.topSize)
            put("bottom_size", v.bottomSize)
            put("settings", DesktopSyncedSettings.toJson(v))
            put("ai_provider", AIProviderType.fromId(v.aiProvider).id)
            put("ai_model", v.aiModel)
            put("ai_endpoint", v.aiEndpoint)
            put("updated_at", Instant.ofEpochMilli(v.profileUpdatedAt.coerceAtLeast(1)).toString())
        }
    }

    override suspend fun localUpdatedAt(): Instant? =
        settings.value.profileUpdatedAt.takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    override suspend fun isDirty(): Boolean = settings.value.profileDirty

    override suspend fun applyRemote(profile: JsonObject) {
        fun s(key: String) = (profile[key] as? JsonPrimitive)?.contentOrNull
        val updated = s("updated_at")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: Instant.now()
        val v = settings.value
        val remoteName = s("assistant_name")?.takeIf { it.isNotBlank() }?.let {
            if (it.equals("Джарвис", ignoreCase = true)) "Соло" else it
        } ?: v.assistantName
        val remoteGender = s("assistant_gender")?.let { ai.nova.core.nlp.Gender.ofWire(it)?.wire }
            ?: if (v.assistantGender.isBlank()) ai.nova.core.nlp.Gender.ofAssistant(remoteName).wire else v.assistantGender
        val profileValues = v.copy(
            assistantName = remoteName,
            assistantGender = remoteGender,
            userName = s("user_name") ?: v.userName,
            city = s("city") ?: v.city,
            birthday = s("birthday") ?: v.birthday,
            ageYears = s("age_years")?.toIntOrNull()?.coerceIn(0, 120) ?: v.ageYears,
            // Пол заполняют на любом устройстве: род обращения одинаковый.
            gender = (ai.nova.core.nlp.Gender.ofWire(s("gender"))?.wire ?: v.gender),
            // Размеры приезжают с телефона: заполнили один раз — поиск товаров работает на обоих устройствах.
            shoeSize = s("shoe_size") ?: v.shoeSize,
            topSize = s("top_size") ?: v.topSize,
            bottomSize = s("bottom_size") ?: v.bottomSize,
            aiProvider = (AIProviderType.fromIdOrNull(s("ai_provider")) ?: AIProviderType.fromId(v.aiProvider)).id,
            aiModel = s("ai_model") ?: v.aiModel,
            aiEndpoint = s("ai_endpoint") ?: v.aiEndpoint,
            profileUpdatedAt = updated.toEpochMilli(),
            profileDirty = false,
        )
        val remoteSettings = profile["settings"] as? JsonObject
        val applied = if (remoteSettings != null) DesktopSyncedSettings.apply(profileValues, remoteSettings)
        // Старый профиль без общих настроек: следующим обменом отправим настройки этого компьютера.
        else profileValues.copy(profileDirty = true)
        // Убранный или чужой голос из профиля заменяем подходящим из текущего каталога.
        val gender = applied.assistantGenderValue
        val allowed = ai.nova.desktop.voice.NovaVoice.VOICES.filter { v ->
            if (gender.isMasculine) v.subtitle.startsWith("Мужской") else v.subtitle.startsWith("Женский")
        }
        val fixed = if (allowed.any { it.id == applied.novaVoice }) applied
        else applied.copy(novaVoice = allowed.firstOrNull()?.id ?: ai.nova.desktop.voice.NovaVoice.DEFAULT)
        settings.fromServer(fixed)
    }

    override suspend fun markSynced(updatedAt: Instant) {
        val v = settings.value
        if (v.profileUpdatedAt <= updatedAt.toEpochMilli() && v.profileDirty) settings.fromServer(v.copy(profileDirty = false))
    }
}
