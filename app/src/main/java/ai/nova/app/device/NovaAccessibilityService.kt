package ai.nova.app.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import ai.nova.app.NovaApp
import ai.nova.app.assist.AssistActivity
import ai.nova.app.settings.KeyTrigger
import ai.nova.core.assistant.GlobalAction
import ai.nova.core.util.Logger

/**
 * Спецвозможности Нова: системные кнопки по голосу — «назад», «домой», «недавние», «скриншот»,
 * «заблокируй экран», «открой уведомления». Текст экрана читается только по команде («что на экране»,
 * «перескажи экран») и никуда не сохраняется; окна самой Нова, поля паролей и чужие клавиатуры пропускаются.
 * Включается пользователем вручную: Настройки → Спецвозможности → Нова.
 */
class NovaAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // Системная «кнопка/жест спецвозможностей» и быстрое включение (удержание обеих кнопок громкости),
        // если в настройках телефона они назначены на Нова.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                accessibilityButtonController.registerAccessibilityButtonCallback(object : android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback() {
                    override fun onClicked(controller: android.accessibilityservice.AccessibilityButtonController) = summon()
                })
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    /** Видимый текст активного окна (без полей паролей), по порядку на экране. */
    fun screenText(): String? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() == packageName) {
            // Сверху окно Нова (ассистент) — читаем окно под ним.
            // Клавиатуру пропускаем: по тексту её окна можно было бы восстановить набираемое.
            val other = windows.filter { it.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                .mapNotNull { it.root }.firstOrNull { it.packageName?.toString() != packageName } ?: return null
            return if (isSensitiveApp(other.packageName?.toString())) null else collect(other)
        }
        return if (isSensitiveApp(root.packageName?.toString())) null else collect(root)
    }

    /** Банки, кошельки, госуслуги, менеджеры паролей: их экран не читаем даже по команде — это чужие секреты. */
    private fun isSensitiveApp(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("")
        return AppAccess.isSensitive(pkg, label)
    }

    /**
     * Нажать строку с треком в чужом плеере — на странице поиска «Звука» это единственный способ
     * начать воспроизведение: приложение не реагирует ни на клавишу «играть», ни на запрос «включи по поиску»,
     * пока не открыт трек. Строку узнаём по подписи вида «Трек · Исполнитель».
     *
     * [wanted] — что искать: ждём, пока подгрузятся результаты поиска, и жмём строку с этим названием,
     * а не первую попавшуюся (иначе включается чужая песня с главного экрана плеера).
     */
    fun tapTrack(wanted: String? = null, attempts: Int = 6) {
        val words = wordsOf(wanted)
        val handler = Handler(Looper.getMainLooper())
        fun attempt(left: Int) {
            if (pressTrack(words)) return
            if (left > 1) handler.postDelayed({ attempt(left - 1) }, RETRY_PAUSE_MS)
        }
        attempt(attempts)
    }

    /** Слова названия песни, по которым узнаём строку результата: «Кино — Группа крови». */
    private fun wordsOf(wanted: String?): List<String> = wanted.orEmpty().lowercase()
        .split(' ', ',', '—', '-', '.', '!', '?', '(', ')')
        .map { it.trim() }
        .filter { it.length >= 3 }

    private fun pressTrack(words: List<String>): Boolean {
        // Окно Новы (ассистент) может быть сверху — тогда строку ищем в окне под ним.
        val roots = listOfNotNull(rootInActiveWindow) + windows.mapNotNull { it.root }
        for (root in roots) {
            if (root.packageName?.toString() == packageName) continue
            val hit = findTrackRow(root, 0, words) ?: continue
            return hit.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        }
        return false
    }

    private fun findTrackRow(
        node: android.view.accessibility.AccessibilityNodeInfo?,
        depth: Int,
        words: List<String>,
    ): android.view.accessibility.AccessibilityNodeInfo? {
        if (node == null || depth > 40) return null
        if (node.isVisibleToUser) {
            if (node.isClickable && hasTrackCaption(node, 0) && (words.isEmpty() || matchesWords(node, words, 0))) {
                return node
            }
            for (i in 0 until node.childCount) findTrackRow(node.getChild(i), depth + 1, words)?.let { return it }
        }
        return null
    }

    /** Подпись строки похожа на трек: «Трек · Группа крови» у «Звука», «Песня · …» у других плееров. */
    private fun hasTrackCaption(node: android.view.accessibility.AccessibilityNodeInfo, depth: Int): Boolean {
        if (depth > 6) return false
        val text = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
        if (TRACK_CAPTION.containsMatchIn(text)) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasTrackCaption(child, depth + 1)) return true
        }
        return false
    }

    /** В подписи строки есть название песни или исполнителя. */
    private fun matchesWords(
        node: android.view.accessibility.AccessibilityNodeInfo,
        words: List<String>,
        depth: Int,
    ): Boolean {
        if (depth > 6) return false
        val text = (node.text ?: node.contentDescription)?.toString()?.lowercase().orEmpty()
        if (words.any { text.contains(it) }) return true
        for (i in 0 until node.childCount) {
            if (matchesWords(node.getChild(i) ?: continue, words, depth + 1)) return true
        }
        return false
    }

    private fun collect(root: android.view.accessibility.AccessibilityNodeInfo): String {
        val out = LinkedHashSet<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || out.size > 400) return
            if (!n.isPassword && n.isVisibleToUser) {
                val t = (n.text ?: n.contentDescription)?.toString()?.trim()
                if (!t.isNullOrEmpty() && t.length > 1) out += t
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out.joinToString("\n")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var upDownAt = 0L
    private var downDownAt = 0L
    private var holdFired = false
    private var pendingDown: Runnable? = null
    private var lastDownTap = 0L

    /**
     * Вызов Нова кнопками громкости. Остальные нажатия не теряются: если жест не состоялся,
     * громкость меняется так же, как без Нова.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val trigger = (application as NovaApp).container.settings.settings.value.keyTrigger
        if (trigger == KeyTrigger.NONE) return false
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!up && !down) return false
        // Во время звонка и входящего вызова кнопки громкости — только для звонка (например, выключить звонок).
        val audio = getSystemService(AudioManager::class.java)
        if (audio != null && audio.mode != AudioManager.MODE_NORMAL) return false
        val pressed = event.action == KeyEvent.ACTION_DOWN
        val now = SystemClock.uptimeMillis()
        return when (trigger) {
            KeyTrigger.HOLD_VOLUME_UP -> {
                if (!up) return false
                if (pressed && event.repeatCount == 0) {
                    holdFired = false
                    handler.postDelayed(holdRunnable, HOLD_MS)
                } else if (!pressed) {
                    handler.removeCallbacks(holdRunnable)
                    if (!holdFired) adjust(AudioManager.ADJUST_RAISE)
                }
                true
            }
            KeyTrigger.DOUBLE_VOLUME_DOWN -> {
                if (!down) return false
                // Удержание «−» — обычное плавное уменьшение громкости.
                if (pressed && event.repeatCount > 0) {
                    pendingDown?.let { handler.removeCallbacks(it) }
                    pendingDown = null
                    lastDownTap = 0
                    adjust(AudioManager.ADJUST_LOWER)
                    return true
                }
                if (pressed && event.repeatCount == 0) {
                    if (now - lastDownTap < DOUBLE_MS) {
                        pendingDown?.let { handler.removeCallbacks(it) }
                        pendingDown = null
                        lastDownTap = 0
                        summon()
                    } else {
                        lastDownTap = now
                        val r = Runnable { pendingDown = null; adjust(AudioManager.ADJUST_LOWER) }
                        pendingDown = r
                        handler.postDelayed(r, DOUBLE_MS)
                    }
                }
                true
            }
            KeyTrigger.BOTH_VOLUME -> {
                if (pressed) {
                    if (up) upDownAt = now else downDownAt = now
                    if (upDownAt > 0 && downDownAt > 0 && kotlin.math.abs(upDownAt - downDownAt) < BOTH_MS) {
                        upDownAt = 0; downDownAt = 0
                        summon()
                        return true
                    }
                } else {
                    if (up) upDownAt = 0 else downDownAt = 0
                }
                false // обычная регулировка громкости не блокируется
            }
            KeyTrigger.NONE -> false
        }
    }

    private val holdRunnable = Runnable { holdFired = true; summon() }

    private fun adjust(direction: Int) {
        runCatching {
            getSystemService(AudioManager::class.java)
                .adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
        }
    }

    /** Открыть окно ассистента поверх текущего экрана (в том числе на экране блокировки). */
    private fun summon() {
        val c = (application as NovaApp).container
        val intent = Intent(this, AssistActivity::class.java).setAction(Intent.ACTION_ASSIST)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (!c.launcher.launch(intent)) runCatching { startActivity(intent) }
    }

    /**
     * Отправить сообщение из официального Telegram от имени владельца.
     *
     * Бот и токен не нужны: открываем поиск Telegram, выбираем чат по названию, вставляем текст
     * и нажимаем «Отправить». Работает только пока включены спецвозможности Нова.
     */
    fun sendTelegram(chat: String, text: String, done: (Boolean, String?) -> Unit) {
        if (packageManager.getLaunchIntentForPackage(TELEGRAM_PKG) == null) {
            done(false, "Telegram на телефоне не установлен.")
            return
        }
        val query = telegramQuery(chat)
        if (query.isBlank() || text.isBlank()) {
            done(false, "Не поняла, кому и что отправить.")
            return
        }
        val opened = runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("tg://search?query=" + Uri.encode(query)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
        if (!opened) {
            done(false, "Не удалось открыть Telegram.")
            return
        }

        val deadline = SystemClock.uptimeMillis() + TELEGRAM_TIMEOUT_MS
        var typed = false
        var typedAt = 0L
        var sent = false
        var sentAt = 0L
        var finished = false
        fun finish(ok: Boolean, error: String? = null) {
            if (finished) return
            finished = true
            done(ok, error)
        }

        val poll = object : Runnable {
            override fun run() {
                if (finished) return
                if (SystemClock.uptimeMillis() > deadline) {
                    finish(false, "Не нашла чат «${chat.trim()}» в Telegram. Проверьте название или откройте чат вручную.")
                    return
                }
                val root = rootInActiveWindow
                if (root == null || root.packageName?.toString() != TELEGRAM_PKG) {
                    handler.postDelayed(this, TELEGRAM_POLL_MS)
                    return
                }
                if (!typed) {
                    val field = findMessageField(root)
                    if (field != null) {
                        Logger.d("Telegram", "поле сообщения найдено, вставляю текст")
                        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                        }
                        if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                            typed = true
                            typedAt = SystemClock.uptimeMillis()
                        } else {
                            Logger.w("Telegram", "не удалось вставить текст в поле сообщения")
                        }
                    } else {
                        // Поиск открылся: выбираем верхний подходящий чат.
                        val result = findTelegramResult(root, query)
                        if (result != null) {
                            Logger.d("Telegram", "результат поиска: «${result.text}»")
                            if (!clickNode(result)) Logger.w("Telegram", "не удалось нажать результат поиска")
                        }
                    }
                } else if (!sent) {
                    // Поле появилось и текст вставлен: жмём «Отправить», как только кнопка стала доступна.
                    val field = findMessageField(root)
                    val ready = field == null || field.text?.toString()?.contains(text.take(12)) == true
                    if (ready && SystemClock.uptimeMillis() - typedAt > 250) {
                        findSendButton(root)?.let {
                            if (clickNode(it)) {
                                Logger.d("Telegram", "нажала «Отправить»")
                                sent = true
                                sentAt = SystemClock.uptimeMillis()
                            } else {
                                Logger.w("Telegram", "не удалось нажать «Отправить»")
                            }
                        }
                    }
                } else {
                    val field = findMessageField(root)
                    val empty = field == null || isMessageFieldEmpty(field)
                    if (empty) {
                        finish(true)
                        return
                    }
                    if (SystemClock.uptimeMillis() - sentAt > 5000) {
                        finish(false, "Telegram не подтвердил отправку. Проверьте чат вручную.")
                        return
                    }
                }
                handler.postDelayed(this, TELEGRAM_POLL_MS)
            }
        }
        handler.postDelayed(poll, 400)
    }

    private fun telegramQuery(chat: String): String {
        val clean = chat.trim()
            .replace(Regex("""^(?:в\s+)?(?:чат|групп\w*|канал\w*|пользовател\w*|контакт\w*|человек\w*)\s+""", RegexOption.IGNORE_CASE), "")
            .removePrefix("@")
            .trim()
        if (clean.isBlank()) return ""
        val oneWord = !clean.contains(' ')
        val searchable = ai.nova.core.nlp.RuQuery.toSearchForm(clean)
        if (!oneWord) return searchable
        val stem = ai.nova.core.nlp.TextAnalysis.stems(searchable).firstOrNull().orEmpty()
        // «Маше» → «маш»: Telegram ищет по началу слова, а падежное окончание только мешает.
        return if (stem.length >= 3 && stem.length < searchable.length) stem else searchable
    }

    private fun findMessageField(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || found != null) return
            if (node.isVisibleToUser && node.className?.toString() == "android.widget.EditText") {
                val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching { node.hintText?.toString() }.getOrNull().orEmpty()
                } else {
                    ""
                }
                val desc = node.contentDescription?.toString().orEmpty()
                val looksSearch = listOf(hint, desc, node.text?.toString().orEmpty()).any {
                    it.contains("Поиск", ignoreCase = true) || it.contains("Search", ignoreCase = true)
                }
                val looksMessage = hint.contains("Сообщение", ignoreCase = true) ||
                    hint.contains("Message", ignoreCase = true) ||
                    (hint.isBlank() && desc.isBlank())
                if (!looksSearch && looksMessage) {
                    found = node
                    return
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return found
    }

    private fun findTelegramResult(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val wanted = ai.nova.core.nlp.TextAnalysis.stems(query)
        val needle = query.lowercase().replace('ё', 'е')
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 40) return null
            if (node.isVisibleToUser && node.className?.toString() == "android.view.ViewGroup") {
                val text = node.text?.toString()?.trim().orEmpty()
                val rect = Rect().also { node.getBoundsInScreen(it) }
                // Строка результата, а не вкладка и не заголовок раздела.
                if (text.isNotBlank() && rect.top > 330 && rect.bottom < 2000 && rect.height() in 80..320) {
                    val normalized = text.lowercase().replace('ё', 'е')
                    val stems = ai.nova.core.nlp.TextAnalysis.stems(text)
                    // Первое совпадение по названию. Наугад чужой чат не открываем: лучше сказать, что не нашла.
                    if (normalized.contains(needle) || (wanted.isNotEmpty() && stems.any { it in wanted })) return node
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    /** Пустое поле Telegram показывает подсказкой «Сообщение» — это не отправленный текст. */
    private fun isMessageFieldEmpty(field: AccessibilityNodeInfo): Boolean {
        val text = field.text?.toString()?.trim().orEmpty()
        return text.isBlank() || text == "Сообщение" || text.equals("Message", ignoreCase = true)
    }

    private fun findSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || found != null) return
            if (node.isVisibleToUser) {
                val desc = node.contentDescription?.toString().orEmpty()
                val id = node.viewIdResourceName.orEmpty()
                if (desc.equals("Отправить", true) || desc.equals("Send", true) || id.endsWith("send_button")) {
                    found = node
                    return
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return found
    }

    /**
     * Автоматически подтвердить установку/обновление APK в системном окне.
     *
     * Обычное приложение Android не может поставить обновление совсем без экрана. Но если спецвозможности
     * Нова включены, она сама нажимает «Установить»/«Обновить» в установщике. При наличии Shizuku установка
     * идёт ещё раньше — вообще без этого окна (см. SystemAccess.installApk).
     */
    fun autoConfirmPackageInstall(timeoutMs: Long = 25_000) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val poll = object : Runnable {
            override fun run() {
                val root = rootInActiveWindow
                val pkg = root?.packageName?.toString().orEmpty()
                if (root != null && pkg.contains("packageinstaller", ignoreCase = true)) {
                    findInstallConfirmButton(root)?.let { clickNode(it) }
                }
                if (SystemClock.uptimeMillis() < deadline) handler.postDelayed(this, 400)
            }
        }
        handler.postDelayed(poll, 700)
    }

    private fun findInstallConfirmButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || found != null) return
            if (node.isVisibleToUser) {
                val label = (node.text ?: node.contentDescription)?.toString()?.trim()?.lowercase().orEmpty()
                if (label in INSTALL_CONFIRM_LABELS) {
                    found = node
                    return
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return found
    }

    /** Нажать узел: сначала обычным действием, если он не кликабельный — по координатам центра. */
    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 10) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            depth++
        }
        val rect = Rect().also { node.getBoundsInScreen(it) }
        if (rect.isEmpty) return false
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val ok = dispatchGesture(gesture, null, null)
        if (!ok) Logger.w("Telegram", "жест по координатам не принят: ${node.text}")
        return ok
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        /** Подпись строки результата в плеере: «Трек · Stopban» у «Звука», «Песня — …» у других. */
        private val TRACK_CAPTION = Regex("""^(?:Трек|Песня)\s*[·•\-—]""")
        /** Пауза между попытками нажать строку: страница поиска подгружается не сразу. */
        private const val RETRY_PAUSE_MS = 900L

        private const val HOLD_MS = 550L
        private const val DOUBLE_MS = 350L
        private const val BOTH_MS = 300L
        private const val TELEGRAM_PKG = "org.telegram.messenger"
        private const val TELEGRAM_TIMEOUT_MS = 25_000L
        private const val TELEGRAM_POLL_MS = 300L

        /** Кнопки установщика Android: только подтверждение, «Отмена» сюда не входит. */
        private val INSTALL_CONFIRM_LABELS = setOf(
            "установить", "обновить", "install", "update",
            "всё равно установить", "все равно установить", "install anyway", "обновить все равно",
        )

        @Volatile private var instance: NovaAccessibilityService? = null

        val isEnabled: Boolean get() = instance != null
        /** Работающая служба (для чтения экрана по команде). */
        val current: NovaAccessibilityService? get() = instance

        /** null — служба не включена; false — действие недоступно на этой версии Android. */
        fun perform(action: GlobalAction): Boolean? {
            val service = instance ?: return null
            val code = when (action) {
                GlobalAction.BACK -> GLOBAL_ACTION_BACK
                GlobalAction.HOME -> GLOBAL_ACTION_HOME
                GlobalAction.RECENTS -> GLOBAL_ACTION_RECENTS
                GlobalAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
                GlobalAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
                GlobalAction.POWER_MENU -> GLOBAL_ACTION_POWER_DIALOG
                GlobalAction.SPLIT_SCREEN -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
                GlobalAction.LOCK -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
                GlobalAction.SCREENSHOT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            }
            return service.performGlobalAction(code)
        }
    }
}
