package ai.nova.app.settings

import ai.nova.app.settings.ThemeMode.DARK
import ai.nova.app.settings.ThemeMode.LIGHT
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.UUID

/** Профиль и общие настройки целиком доезжают с одного устройства на другое. */
class SettingsProfileSyncTest {

    private fun resources(): Pair<CoroutineScope, File> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File(System.getProperty("java.io.tmpdir"), "nova-settings-${UUID.randomUUID()}.preferences_pb")
        return scope to file
    }

    private fun repository(scope: CoroutineScope, file: File): SettingsRepository {
        val store = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        return SettingsRepository(store)
    }

    @Test
    fun restoresProfileAndEverySyncedSettingOnAnotherDevice() = runTest {
        val (scopeA, fileA) = resources()
        val (scopeB, fileB) = resources()
        try {
            val phone = repository(scopeA, fileA)
            val tablet = repository(scopeB, fileB)
            fillProfile(phone)

            val remote = phone.local()!!
            tablet.applyRemote(remote)

            val restored = tablet.current()
            assertEquals("Ася", restored.assistantName)
            assertEquals("Алексей", restored.userName)
            assertEquals("Москва", restored.city)
            assertEquals("1990-05-04", restored.birthday)
            assertEquals("male", restored.gender)
            assertEquals("42", restored.shoeSize)
            assertEquals("L", restored.topSize)
            assertEquals("32", restored.bottomSize)
            assertEquals(DARK, restored.themeMode)
            assertEquals(AccentColor.PURPLE, restored.accent)
            assertEquals("business", restored.persona)
            assertEquals(BankPushMode.AUTO, restored.bankPushes)
            assertEquals("yandex", restored.mapsApp)
            assertEquals("ozon,wb", restored.shoppingMarketplaces)
            assertEquals("money,tasks", restored.reviewSections)
            assertFalse(restored.dynamicColor)
        } finally {
            scopeA.cancel()
            scopeB.cancel()
            fileA.delete()
            fileB.delete()
        }
    }

    @Test
    fun keepsChangedLocalSettingDirtyUntilItIsSent() = runTest {
        val (scopeA, fileA) = resources()
        val (scopeB, fileB) = resources()
        try {
            val phone = repository(scopeA, fileA)
            val tablet = repository(scopeB, fileB)
            fillProfile(phone)
            tablet.applyRemote(phone.local()!!)

            tablet.setTheme(LIGHT)

            assertTrue("новая правка должна уехать в облако", tablet.isDirty())
            val pushed = tablet.local()!!
            assertEquals("light", pushed["settings"]!!.jsonObject["theme"]!!.jsonPrimitive.content)
            tablet.markSynced(Instant.parse(pushed["updated_at"]!!.jsonPrimitive.content))
            assertFalse("после отправки профиль не остаётся dirty", tablet.isDirty())
        } finally {
            scopeA.cancel()
            scopeB.cancel()
            fileA.delete()
            fileB.delete()
        }
    }

    @Test
    fun oldProfileWithoutSettingsIsRestoredAndThenSendsLocalChoices() = runTest {
        val (scopeA, fileA) = resources()
        val (scopeB, fileB) = resources()
        try {
            val phone = repository(scopeA, fileA)
            val tablet = repository(scopeB, fileB)
            fillProfile(phone)
            val withoutSettings = kotlinx.serialization.json.JsonObject(phone.local()!!.filterKeys { it != "settings" })

            tablet.applyRemote(withoutSettings)

            assertEquals("Алексей", tablet.current().userName)
            assertTrue("старый профиль без настроек должен отправить их из текущего устройства", tablet.isDirty())
        } finally {
            scopeA.cancel()
            scopeB.cancel()
            fileA.delete()
            fileB.delete()
        }
    }

    @Test
    fun cloudAiMasterSwitchSyncsBothWaysWithLegacyKey() = runTest {
        val (scopeA, fileA) = resources()
        val (scopeB, fileB) = resources()
        try {
            val phone = repository(scopeA, fileA)
            val desktop = repository(scopeB, fileB)
            phone.setUseAI(true)
            // Телефон и компьютер пишут общий ключ use_ai.
            desktop.applyRemote(phone.local()!!)
            assertTrue("включённый облачный AI доехал до компьютера", desktop.current().useAI)

            // Старая сборка компьютера присылает ai_enabled вместо use_ai.
            val oldSettings = kotlinx.serialization.json.JsonObject(
                phone.local()!!["settings"]!!.jsonObject.filterKeys { it != "use_ai" } +
                    ("ai_enabled" to kotlinx.serialization.json.JsonPrimitive(false)),
            )
            val legacy = kotlinx.serialization.json.JsonObject(phone.local()!! + ("settings" to oldSettings))
            desktop.applyRemote(legacy)
            assertFalse("старый ключ ai_enabled тоже понимается", desktop.current().useAI)
        } finally {
            scopeA.cancel()
            scopeB.cancel()
            fileA.delete()
            fileB.delete()
        }
    }

    @Test
    fun neverPutsDeviceSecretsIntoSharedSettings() = runTest {
        val (scope, file) = resources()
        try {
            val phone = repository(scope, file)
            phone.setAppLock(true)
            phone.setSecureScreen(true)
            phone.setLocalOnly(true)
            phone.setTtsEngine("com.example.tts")
            phone.setVoiceName("secret-voice")
            phone.setSupabaseUrl("https://private.example")
            phone.setSheetsLastSyncAt(123)

            val settings = phone.local()!!["settings"]!!.jsonObject

            assertFalse("блокировка приложения — только на этом устройстве", "app_lock" in settings)
            assertFalse("защита экрана — только на этом устройстве", "secure_screen" in settings)
            assertFalse("локальный режим — только на этом устройстве", "local_only" in settings)
            assertFalse("движок речи зависит от телефона", "tts_engine" in settings)
            assertFalse("имя голоса зависит от движка", "voice_name" in settings)
            assertFalse("свой сервер — не общая настройка", "supabase_url" in settings)
            assertFalse("время последней синхронизации таблицы — локальное", "sheets_last_sync_at" in settings)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    private suspend fun fillProfile(phone: SettingsRepository) {
        phone.setAssistantName("Ася")
        phone.setUserName("Алексей")
        phone.setCity("Москва")
        phone.setBirthday("1990-05-04")
        phone.setGender("male")
        phone.setShoeSize("42")
        phone.setTopSize("L")
        phone.setBottomSize("32")
        phone.setTheme(DARK)
        phone.setAccent(AccentColor.PURPLE)
        phone.setPersona("business")
        phone.setBankPushes(BankPushMode.AUTO)
        phone.setMapsApp("yandex")
        phone.setShoppingMarketplaces("ozon,wb")
        phone.setReviewSections("money,tasks")
    }
}
