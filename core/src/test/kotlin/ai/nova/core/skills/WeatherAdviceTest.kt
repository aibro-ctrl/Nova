package ai.nova.core.skills

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Забота по погоде — по сезону: в декабрьский мороз Нова не предлагает зонт,
 * а советует тёплую одежду; зонт появляется только там, где с неба падает вода.
 */
class WeatherAdviceTest {

    private val day = LocalDate.of(2026, 12, 6)
    private fun day(code: Int, min: Double, max: Double, chance: Int?, wind: Double? = 3.0) =
        WeatherService.Day(day, code, min, max, chance, wind)

    private fun noUmbrella(text: String) {
        assertFalse(text.contains("зонт", ignoreCase = true) && !text.contains("зонт не нужен"), text)
    }

    @Test fun frostAndSnowDoesNotOfferUmbrella() {
        val text = WeatherAdvice.forDay(day(71, -18.0, -12.0, 90))
        assertTrue(text.lowercase().contains("мороз"), text)
        assertTrue(text.lowercase().contains("перчатк"), text)
        assertFalse(text.contains("возьмите зонт", ignoreCase = true), text)
    }

    @Test fun hardFrostAdvisesToDressWarmer() {
        val text = WeatherAdvice.forDay(day(3, -30.0, -24.0, 20))
        assertTrue(text.lowercase().contains("сильный мороз"), text)
        assertTrue(text.contains("теплее") || text.contains("пуховик"), text)
        assertFalse(text.contains("зонт"), text)
    }

    @Test fun freezingRainProbabilityIsSnowNotUmbrella() {
        // Пасмурно, −5 и 70 % осадков: ниже нуля это снег, зонт не поможет.
        val text = WeatherAdvice.forDay(day(3, -8.0, -5.0, 70))
        assertTrue(text.lowercase().contains("снег"), text)
        assertFalse(text.contains("возьмите зонт", ignoreCase = true), text)
    }

    @Test fun warmRainOffersUmbrella() {
        val text = WeatherAdvice.forDay(day(63, 6.0, 11.0, 80))
        assertTrue(text.contains("возьмите зонт", ignoreCase = true), text)
    }

    @Test fun clearWarmDayNeedsNoAdvice() {
        assertTrue(WeatherAdvice.forDay(day(0, 12.0, 19.0, 0)).isEmpty())
    }

    @Test fun adviceVariesBetweenDays() {
        val texts = (0..9).map { offset ->
            WeatherAdvice.forDay(day(71, -18.0, -12.0, 90).copy(date = day.plusDays(offset.toLong())))
        }
        assertTrue(texts.toSet().size >= 2, "советы не должны быть одинаковыми каждый день: $texts")
        texts.forEach {
            assertTrue(it.lowercase().contains("мороз"), it)
            assertTrue(it.lowercase().contains("перчатк"), it)
            noUmbrella(it)
        }
    }

    @Test fun answerToUmbrellaQuestionInFrostSaysNo() {
        val forecast = WeatherService.Forecast(
            temp = -14.0, feels = -21.0, code = 71, wind = 4.0,
            days = listOf(day(71, -18.0, -12.0, 90)),
        )
        val text = WeatherService.answer(WeatherQuery(aspect = WeatherQuery.Aspect.UMBRELLA), null, forecast, day)
        assertTrue(text.contains("зонт не нужен", ignoreCase = true), text)
        assertTrue(text.contains("мороз") || text.contains("снег"), text)
        assertFalse(text.contains("Зонт лучше взять"), text)
    }

    @Test fun answerToUmbrellaQuestionInRainSaysYes() {
        val forecast = WeatherService.Forecast(
            temp = 12.0, feels = 11.0, code = 61, wind = 2.0,
            days = listOf(day(61, 8.0, 14.0, 80)),
        )
        val text = WeatherService.answer(WeatherQuery(aspect = WeatherQuery.Aspect.UMBRELLA), null, forecast, day)
        assertTrue(text.contains("Зонт лучше взять"), text)
    }

    @Test fun morningBriefInFrostHasNoUmbrella() {
        val forecastText = WeatherAdvice.forDay(day(73, -15.0, -9.0, 85))
        assertTrue(forecastText.lowercase().contains("снег"), forecastText)
        assertFalse(forecastText.contains("возьмите зонт", ignoreCase = true), forecastText)
    }

    @Test fun umbrellaAnswerDoesNotRepeatItself() {
        val forecast = WeatherService.Forecast(
            temp = -14.0, feels = -21.0, code = 71, wind = 4.0,
            days = listOf(day(71, -18.0, -12.0, 90)),
        )
        val text = WeatherService.answer(WeatherQuery(aspect = WeatherQuery.Aspect.UMBRELLA), "Москва", forecast, day)
        assertEquals(1, Regex("зонт", RegexOption.IGNORE_CASE).findAll(text).count(), text)
    }
}
