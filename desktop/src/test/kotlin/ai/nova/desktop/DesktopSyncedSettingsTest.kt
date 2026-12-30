package ai.nova.desktop

import ai.nova.desktop.DesktopSettings.Values
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Общие настройки переживают дорогу через профиль аккаунта в обе стороны. */
class DesktopSyncedSettingsTest {

    @Test
    fun roundTripKeepsEverySyncedChoice() {
        val v = Values(
            persona = "business",
            assistantGender = "male",
            reviewSections = "money,tasks",
            dialogMode = false,
            wakeWord = true,
            voiceReplies = false,
            healthShare = false,
            videoPlatform = "vk",
            webMode = "research",
            accent = "indigo",
            novaVoice = "katya",
            novaCloud = false,
            aiEnabled = true,
            aiProvider = "anthropic",
            aiModel = "claude-sonnet",
            aiEndpoint = "https://example.test",
            sheetsOn = true,
            sheetsId = "sheet-1",
            sheetsUrl = "https://example.test/webapp",
            reminderPopup = false,
            reminderSound = false,
        )

        val restored = DesktopSyncedSettings.apply(Values(), DesktopSyncedSettings.toJson(v))

        assertEquals(v.persona, restored.persona)
        assertEquals(v.assistantGender, restored.assistantGender)
        assertEquals(v.reviewSections, restored.reviewSections)
        assertEquals(v.dialogMode, restored.dialogMode)
        assertEquals(v.wakeWord, restored.wakeWord)
        assertEquals(v.voiceReplies, restored.voiceReplies)
        assertEquals(v.healthShare, restored.healthShare)
        assertEquals(v.videoPlatform, restored.videoPlatform)
        assertEquals(v.webMode, restored.webMode)
        assertEquals(v.accent, restored.accent)
        assertEquals(v.novaVoice, restored.novaVoice)
        assertEquals(v.novaCloud, restored.novaCloud)
        assertEquals(v.aiEnabled, restored.aiEnabled)
        assertEquals(v.aiProvider, restored.aiProvider)
        assertEquals(v.aiModel, restored.aiModel)
        assertEquals(v.aiEndpoint, restored.aiEndpoint)
        assertEquals(v.sheetsOn, restored.sheetsOn)
        assertEquals(v.sheetsId, restored.sheetsId)
        assertEquals(v.sheetsUrl, restored.sheetsUrl)
        assertEquals(v.reminderPopup, restored.reminderPopup)
        assertEquals(v.reminderSound, restored.reminderSound)
    }

    @Test
    fun cloudAiSwitchUsesSharedKeyAndReadsLegacyKey() {
        val json = DesktopSyncedSettings.toJson(Values(aiEnabled = true))
        assertTrue("телефон и компьютер синхронизируют переключатель по общему ключу use_ai", "use_ai" in json)
        assertEquals(true, DesktopSyncedSettings.apply(Values(aiEnabled = false), json).aiEnabled)

        val legacy = JsonObject(mapOf("ai_enabled" to JsonPrimitive(false)))
        assertEquals(false, DesktopSyncedSettings.apply(Values(aiEnabled = true), legacy).aiEnabled)
    }

    @Test
    fun keepsDeviceOnlyValuesAndIgnoresUnknownFields() {
        val local = Values(
            microphone = "mic-1",
            speaker = "speaker-1",
            windowWidth = 900,
            supabaseUrl = "https://my.test",
        )
        val remote = JsonObject(
            DesktopSyncedSettings.toJson(Values(persona = "playful")) +
                ("unknown_from_newer_version" to JsonPrimitive("value")),
        )

        val restored = DesktopSyncedSettings.apply(local, remote)

        assertEquals("playful", restored.persona)
        assertEquals("микрофон остаётся на этом компьютере", "mic-1", restored.microphone)
        assertEquals("speaker-1", restored.speaker)
        assertEquals(900, restored.windowWidth)
        assertEquals("https://my.test", restored.supabaseUrl)
        assertTrue(DesktopSyncedSettings.toJson(restored).containsKey("persona"))
    }
}
