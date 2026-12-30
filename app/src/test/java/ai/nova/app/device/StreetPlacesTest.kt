package ai.nova.app.device

import ai.nova.core.assistant.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Разбор ответа справочника по названию и адресу: без сети, на заранее записанном ответе. */
class StreetPlacesTest {

    private fun hit(
        name: String,
        category: String,
        type: String,
        lat: String,
        lon: String,
        hours: String? = null,
    ): String {
        val extra = if (hours == null) "" else ", \"extratags\": { \"opening_hours\": \"$hours\" }"
        return """
        {
          "lat": "$lat", "lon": "$lon", "name": "$name", "display_name": "$name, Новосибирск",
          "category": "$category", "type": "$type"$extra,
          "address": { "road": "улица Ленина", "house_number": "5", "city": "Новосибирск" }
        }
        """.trimIndent()
    }

    @Test
    fun keepsOnlyTheAskedKind() {
        val body = "[${hit("Аптека Вита", "amenity", "pharmacy", "55.01", "82.90")}," +
            "${hit("Монумент славы", "historic", "monument", "55.02", "82.91")}]"

        val found = Nominatim.places(body, PlaceKind.PHARMACY, here = null)

        assertEquals(listOf("Аптека Вита"), found.map { it.name })
    }

    @Test
    fun keepsEverythingWhenTheKindIsUnknown() {
        val body = "[${hit("Аптека Вита", "amenity", "pharmacy", "55.01", "82.90")}," +
            "${hit("Монумент славы", "historic", "monument", "55.02", "82.91")}]"

        assertEquals(2, Nominatim.places(body, kind = null, here = null).size)
    }

    @Test
    fun keepsNothingWhenTheKindDoesNotMatch() {
        // «Аптекарский огород» в двух шагах — это не аптека: для вида места отбор строгий.
        // Пустой ответ не беда: рядом ничего нет — значит, место ищут сами карты.
        val body = "[${hit("Аптека на Ленина", "building", "yes", "55.01", "82.90")}]"

        assertEquals(emptyList<String>(), Nominatim.places(body, PlaceKind.PHARMACY, here = null).map { it.name })
    }

    @Test
    fun sortsByDistanceAndDropsFarAway() {
        val body = "[${hit("Далёкая", "amenity", "pharmacy", "56.50", "83.50")}," +
            "${hit("Ближняя", "amenity", "pharmacy", "55.001", "82.900")}," +
            "${hit("Средняя", "amenity", "pharmacy", "55.030", "82.900")}]"

        val found = Nominatim.places(body, PlaceKind.PHARMACY, here = 55.0 to 82.9)

        assertEquals(listOf("Ближняя", "Средняя"), found.map { it.name })
        assertTrue("метры считаются от телефона: ${found.first().meters}", (found.first().meters ?: 0) < 500)
    }

    @Test
    fun brokenAnswerIsNotACrash() {
        assertEquals(emptyList<String>(), Nominatim.places("не json", PlaceKind.PHARMACY, here = null).map { it.name })
    }


    /** Часы работы из extratags: открытая сейчас аптека идёт раньше закрытой, даже если закрытая ближе. */
    @Test
    fun openNowGoesBeforeCloserClosedPlace() {
        val body = "[${hit("Закрытая", "amenity", "pharmacy", "55.0008", "82.900", "Mo-Fr 08:00-20:00")}," +
            "${hit("Круглосуточная", "amenity", "pharmacy", "55.003", "82.900", "24/7")}]"
        val now = LocalDateTime.of(2026, 12, 23, 21, 0)

        val found = Nominatim.places(body, PlaceKind.PHARMACY, here = 55.0 to 82.9, now = now)

        assertEquals(listOf("Круглосуточная", "Закрытая"), found.map { it.name })
        assertEquals(true, found.first().openNow)
        assertEquals(false, found.last().openNow)
        assertEquals("24/7", found.first().openingHours)
    }

    /** Ближайшая аптека без часов работы не должна проигрывать дальней с часами. */
    @Test
    fun nearerPlaceWithUnknownHoursStaysFirst() {
        val body = "[${hit("Дальняя открытая", "amenity", "pharmacy", "55.0015", "82.900", "24/7")}," +
            "${hit("Ближняя без часов", "amenity", "pharmacy", "55.0002", "82.900")}]"

        val found = Nominatim.places(body, PlaceKind.PHARMACY, here = 55.0 to 82.9)

        assertEquals(listOf("Ближняя без часов", "Дальняя открытая"), found.map { it.name })
    }

    /** Вечером та же аптека уже закрыта, а круглосуточная по-прежнему открыта. */
    @Test
    fun closedInTheEveningIsMarkedClosed() {
        val body = "[${hit("Дневная", "amenity", "pharmacy", "55.0008", "82.900", "Mo-Fr 08:00-20:00")}]"
        val now = LocalDateTime.of(2026, 12, 23, 21, 0)

        val place = Nominatim.places(body, PlaceKind.PHARMACY, here = 55.0 to 82.9, now = now).single()

        assertEquals(false, place.openNow)
    }

    /** У аптеки без названия в справочнике ответ — её адрес, без повтора «улица, улица». */
    @Test
    fun unnamedPlaceIsKnownByItsAddress() {
        val body = """
            [{
              "lat": "55.001", "lon": "82.900", "display_name": "улица Ленина, 5, Новосибирск",
              "category": "amenity", "type": "pharmacy",
              "address": { "road": "улица Ленина", "house_number": "5", "city": "Новосибирск" }
            }]
        """.trimIndent()

        val place = Nominatim.places(body, PlaceKind.PHARMACY, here = 55.0 to 82.9).single()

        assertEquals("", place.name)
        assertEquals("улица Ленина, 5, Новосибирск", place.title)
    }
}
