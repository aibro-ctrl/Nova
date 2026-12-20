package ai.nova.core.ai

import ai.nova.core.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Несколько AI-провайдеров одновременно: запрос идёт первому по приоритету,
 * а при ошибке (нет сети, лимит, неверный ключ, сбой сервиса) — автоматически следующему.
 * Ассистент видит один [AIProvider] и не зависит от того, сколько провайдеров подключено.
 */
class ChainAIProvider(val providers: List<AIProvider>) : AIProvider {
    init {
        require(providers.isNotEmpty()) { "нужен хотя бы один провайдер" }
    }

    /** Провайдер, ответивший последним (для подписи ответа в интерфейсе). */
    @Volatile var lastUsed: AIProvider? = null
        private set

    override val type: AIProviderType get() = (lastUsed ?: providers.first()).type
    override val model: String get() = (lastUsed ?: providers.first()).model
    override val supportsTools: Boolean get() = providers.any { it.supportsTools }
    override val supportsVision: Boolean get() = providers.any { it.supportsVision }

    override suspend fun complete(request: AIRequest): AIResponse {
        // Картинку отправляем только тем, кто её понимает: иначе локальная модель получит мусор
        // и ответит выдумкой вместо честной ошибки.
        val targets = if (request.imageJpeg != null) providers.filter { it.supportsVision } else providers
        if (targets.isEmpty()) throw AIException.NoVision()
        var firstError: AIException? = null
        for (provider in targets) {
            var attempt = 0
            while (true) {
                try {
                    return provider.complete(request).also { lastUsed = provider }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AIException.Timeout) {
                    // Запрос мог уже дойти до провайдера и быть оплачен: не повторяем его
                    // ни здесь, ни у следующего провайдера — иначе один сбой стоит как два.
                    throw e
                } catch (e: AIException) {
                    // Кратковременный сбой (сеть моргнула, сервис перегружен, лимит) — одна повторная попытка.
                    val transient = e is AIException.Network || e is AIException.RateLimited || (e is AIException.Server && e.code >= 500)
                    if (transient && attempt++ < RETRIES) {
                        delay(if (e is AIException.RateLimited) 1500L else 600L)
                        continue
                    }
                    Logger.w(TAG, "${provider.type.id} недоступен (${e::class.simpleName}), пробую следующий")
                    if (firstError == null) firstError = e
                    break
                }
            }
        }
        throw firstError ?: AIException.NotConfigured()
    }

    private companion object {
        const val TAG = "AIChain"
        const val RETRIES = 1
    }
}
