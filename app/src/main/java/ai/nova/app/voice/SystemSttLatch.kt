package ai.nova.app.voice

/**
 * Решение «работает ли системное распознавание на этом телефоне».
 *
 * Раньше одного отказа хватало, чтобы навсегда уйти на офлайн-модель Vosk, которая пишет слова
 * с ошибками и теряет половину фразы. Теперь переключаемся только после нескольких отказов подряд,
 * а первый же удачный разбор возвращает системное распознавание.
 */
internal class SystemSttLatch(private val threshold: Int = 2) {
    var broken: Boolean = false
        private set

    private var failures = 0

    fun failed() {
        failures++
        if (failures >= threshold) broken = true
    }

    fun succeeded() {
        failures = 0
        broken = false
    }
}
