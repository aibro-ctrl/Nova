package ai.nova.desktop

import ai.nova.core.remote.SupabaseConfig
import java.util.Properties

/**
 * Адрес и публичный ключ Supabase для клиента Windows.
 *
 * Значения записываются в ресурсы при сборке из тех же gradle-свойств, что у Android:
 * пользователю ничего настраивать не нужно — вход, синхронизация и связка с телефоном работают сразу.
 */
object DesktopSupabase {
    private val values: Properties = Properties().apply {
        runCatching {
            DesktopSupabase::class.java.getResourceAsStream("/ai/nova/desktop/supabase.properties")?.use { load(it) }
        }
    }

    /**
     * Резервные значения на случай сборки без `supabase.properties` (например, при локальном запуске
     * без пересборки ресурсов). Publishable-ключ Supabase публичен по определению и защищён RLS,
     * а без адреса сервера вход по QR и синхронизация просто не работают.
     */
    private const val DEFAULT_URL = "https://fbhutxorvpllghxyzacl.supabase.co"
    private const val DEFAULT_KEY = "sb_publishable_kWlu1Ji0A4srVL9uh9_F7Q_tTpxqiIS"

    val url: String = values.getProperty("url").orEmpty().trim().trimEnd('/').ifBlank { DEFAULT_URL }
    val key: String = values.getProperty("key").orEmpty().trim().ifBlank { DEFAULT_KEY }

    fun config(): SupabaseConfig = SupabaseConfig(url, key)
}
