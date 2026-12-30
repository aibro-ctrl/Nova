package ai.nova.app.device

import ai.nova.core.assistant.OpeningHours
import ai.nova.core.assistant.PlaceCandidate
import ai.nova.core.assistant.PlaceKind
import ai.nova.core.assistant.Places
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * Ближайшие места — через открытый справочник OpenStreetMap (Nominatim).
 *
 * Ищет две вещи: название или адрес («Галерея», «Большевистская, 36») и вид места рядом
 * («аптека», «кафе», «заправка»). Для вида места Нова выбирает ближайшее открытое сейчас место
 * по координатам, а не отдаёт слово приложению карт: карты по слову «аптека» могли повести
 * в раскрученную сеть за час-два езды.
 *
 * Часы работы приходят в extratags.opening_hours: закрытые сейчас места уходят в конец списка,
 * а если в ближнем кольце всё закрыто — поиск расширяется, пока не найдётся открытое.
 * Свободный поиск сортирует ответы по релевантности, а не по расстоянию. Поэтому запрос идёт
 * маленькими кольцами вокруг телефона — двор, квартал, район, — и результаты Нова сортирует сама.
 *
 * Запрос уходит в интернет, как и любой поиск на карте. Правила справочника: не чаще одного запроса
 * в секунду и с честным именем приложения — поэтому ответы кэшируются на десять минут.
 */
class StreetPlaces(private val http: HttpClient) {

    private data class Hit(val at: Long, val list: List<PlaceCandidate>)

    private val cache = ConcurrentHashMap<String, Hit>()
    private val throttle = Mutex()
    private var lastCallAt = 0L

    suspend fun search(query: String, city: String?, here: Pair<Double, Double>?, limit: Int = DEFAULT_LIMIT): List<PlaceCandidate> {
        val q = clean(query)
        if (q.isBlank()) return emptyList()
        val kind = Places.kind(query)
        // Округление — только для ключа кэша (шаг около 11 метров). Сам поиск и расстояния
        // считаются от настоящей точки: округление до сотых уводило «ближайшее» на 150 метров.
        val at = here?.let { round(it.first) to round(it.second) }
        val key = "$q|${city.orEmpty().lowercase()}|${at?.first ?: ""},${at?.second ?: ""}"
        val now = LocalDateTime.now()
        cache[key]?.takeIf { System.currentTimeMillis() - it.at < TTL_MS }?.let { hit ->
            // Часы работы могли смениться за время жизни кэша: пересчитываем «открыто сейчас».
            return refresh(hit.list, now).take(limit)
        }
        val list = if (kind != null) byKind(kind, city, here, limit, now) else byName(q, city, here, limit, now)
        if (list.isNotEmpty()) cache[key] = Hit(System.currentTimeMillis(), list)
        if (cache.size > 40) cache.entries.removeIf { System.currentTimeMillis() - it.value.at > TTL_MS }
        return list
    }

    /** Пересчитывает «открыто сейчас» у закэшированных мест по их часам работы. */
    private fun refresh(list: List<PlaceCandidate>, now: LocalDateTime): List<PlaceCandidate> =
        Places.nearestFirst(
            list.map { place ->
                if (place.openingHours.isNullOrBlank()) place
                else place.copy(openNow = OpeningHours.isOpen(place.openingHours, now))
            },
        )

    /**
     * Ближайшее место нужного вида: кольца от двора до района, ответ — по расстоянию.
     * Справочник не знает слов «торговый центр», «парковка» — у вида места свой запрос ([PlaceKind.osm]).
     */
    private suspend fun byKind(
        kind: PlaceKind,
        city: String?,
        here: Pair<Double, Double>?,
        limit: Int,
        now: LocalDateTime,
    ): List<PlaceCandidate> {
        // Без точки телефона колец не построить: спрашиваем по городу целиком.
        val rings = if (here == null) listOf(null) else if (kind.byCar) RINGS_BY_CAR else RINGS
        val collected = ArrayList<PlaceCandidate>()
        var ringsWithResults = 0
        for (meters in rings) {
            val list = runCatching { request(kind.osm, city, here, limit, kind, meters, now) }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                Logger.w(TAG, "Поиск «${kind.osm}» не удался", it)
                emptyList()
            }
            if (list.isEmpty()) continue
            ringsWithResults++
            collected += list
            // Есть подтверждённо открытое — это и есть ответ.
            if (list.any { it.openNow == true }) break
            // Всё явно закрыто — ищем открытое дальше.
            if (list.all { it.openNow == false }) continue
            // Есть точки без часов, но подтверждённо открытых нет: смотрим ещё одно кольцо —
            // вдруг чуть дальше есть место с известными часами. Дальше не расширяем, чтобы не ждать.
            if (list.any { it.openNow == null } && ringsWithResults >= 2) break
        }
        return Places.nearestFirst(collected).take(limit)
    }

    /** Поиск по названию: справочник не понимает падежи, поэтому пробуем варианты запроса. */
    private suspend fun byName(
        query: String,
        city: String?,
        here: Pair<Double, Double>?,
        limit: Int,
        now: LocalDateTime,
    ): List<PlaceCandidate> {
        // Сначала название с городом («Галерея Новосибирск»), потом фразу целиком.
        for (variant in Places.searchQueries(query, city)) {
            val list = runCatching { request(variant, city, here, limit, null, null, now) }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                Logger.w(TAG, "Поиск места «$variant» не удался", it)
                emptyList()
            }
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    private suspend fun request(
        query: String,
        city: String?,
        here: Pair<Double, Double>?,
        limit: Int,
        kind: PlaceKind?,
        meters: Int?,
        now: LocalDateTime,
    ): List<PlaceCandidate> {
        // Город добавляем только когда ищем без рамки вокруг телефона (или по названию).
        // Для вида места «аптека, Новосибирск» ломает распознавание категории в справочнике:
        // вместо всех аптек района приходят только две, чьё название содержит слово «аптека».
        val text = if (meters == null && city != null && !query.contains(city, ignoreCase = true)) "$query, $city" else query
        // Кольцо вокруг телефона: двор, квартал, район. Рамка на полгорода отвечала чем угодно,
        // кроме ближайшего: свободный поиск сортирует по релевантности, а не по расстоянию.
        val halfLat = meters?.let { it / METERS_PER_DEGREE } ?: BOX_LAT
        val halfLon = meters?.let { it / (METERS_PER_DEGREE * Math.cos(Math.toRadians(here?.first ?: 0.0))) } ?: BOX_LON
        val url = buildString {
            append("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&extratags=1&accept-language=ru")
            append("&limit=").append(MAX_RESULTS)
            append("&q=").append(enc(text))
            if (here != null) {
                // Рамка вокруг человека: чужие города и одноимённые улицы в другой области не нужны.
                append("&viewbox=")
                append(here.second - halfLon).append(',').append(here.first + halfLat).append(',')
                append(here.second + halfLon).append(',').append(here.first - halfLat)
                append("&bounded=1")
            }
        }
        throttle.withLock {
            val wait = MIN_INTERVAL_MS - (System.currentTimeMillis() - lastCallAt)
            if (wait > 0) delay(wait)
            lastCallAt = System.currentTimeMillis()
        }
        val body = http.get(url) {
            header("User-Agent", AGENT)
            header("Accept", "application/json")
        }.bodyAsText()
        // За кольцом не смотрим: «ближайшее» должно быть внутри него.
        return Nominatim.places(body, kind, here, limit, maxMeters = meters ?: Nominatim.MAX_METERS, now = now)
            .filter { place -> meters == null || (place.meters ?: Int.MAX_VALUE) <= meters }
    }

    private fun clean(text: String) = text.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\p{N}\s\-.,]"""), " ")
        .replace(Regex("""\s+"""), " ").trim()

    private fun enc(text: String) = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** Ячейка кэша: четыре знака после запятой — около 11 метров, чтобы не путать соседние дома. */
    private fun round(v: Double) = Math.round(v * 10_000.0) / 10_000.0

    private companion object {
        const val TAG = "Nova/Places"
        const val AGENT = "Nova-Assistant/3.0.0 (Android; +https://github.com/aibro-ctrl/Nova)"
        const val TTL_MS = 10 * 60_000L
        const val MIN_INTERVAL_MS = 1_100L
        /** Справочник отдаёт не больше 40 ответов: для названия или адреса этого хватает с запасом. */
        const val MAX_RESULTS = 40
        const val DEFAULT_LIMIT = 6
        /** Половина рамки поиска названия вокруг телефона: примерно 25 км на запад-восток и 33 км на север-юг. */
        const val BOX_LON = 0.35
        const val BOX_LAT = 0.30

        /**
         * Кольца поиска вида места: двор, квартал, район. Следующее кольцо берётся, только если
         * в предыдущем ничего нет или всё найденное уже закрыто.
         */
        val RINGS = listOf(600, 2_000, 6_000, 12_000)

        /** До заправки, парковки и гостиницы едут: в кольце двора их обычно нет. */
        val RINGS_BY_CAR = listOf(2_000, 6_000, 12_000)

        const val METERS_PER_DEGREE = 111_320.0
    }
}

/**
 * Разбор ответа справочника: только точки с координатами, нужного вида и в разумной дали.
 * Отдельно от сети — чтобы правила отбора можно было проверить тестом.
 */
internal object Nominatim {

    fun places(
        body: String,
        kind: PlaceKind?,
        here: Pair<Double, Double>?,
        limit: Int = 6,
        maxMeters: Int = MAX_METERS,
        now: LocalDateTime = LocalDateTime.now(),
    ): List<PlaceCandidate> {
        val array = runCatching { Json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val parsed = array.mapNotNull { element ->
            val o = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val lat = o.double("lat") ?: return@mapNotNull null
            val lon = o.double("lon") ?: return@mapNotNull null
            val tag = listOfNotNull(o.str("category"), o.str("type")).joinToString("/")
            val display = o.str("display_name").orEmpty()
            val name = o.str("name").orEmpty()
            val hours = runCatching { o["extratags"]?.jsonObject?.str("opening_hours") }.getOrNull()
            PlaceCandidate(
                // Без имени не подставляем первую часть адреса в название: иначе в ответе
                // «улица Ленина» звучит и как имя, и как адрес. [PlaceCandidate.title] сам возьмёт адрес.
                name = name,
                address = shortAddress(o, name, display),
                lat = lat,
                lon = lon,
                meters = here?.let { distanceMeters(it.first, it.second, lat, lon) },
                openingHours = hours,
                openNow = hours?.let { OpeningHours.isOpen(it, now) },
            ) to tag
        }
        // Совсем далёкое — уже не «ближайшее»: лучше честно сказать, что рядом не нашла.
        val within = matching(parsed, kind).filter { place -> place.meters?.let { it <= maxMeters } ?: true }
        // Сначала открытые сейчас, среди них — ближайшие; закрытые уходят в конец.
        return Places.nearestFirst(within).take(limit)
    }

    /**
     * Свободный поиск по слову цепляет лишнее: по «аптеке» приходит и монумент с похожим адресом.
     * Держим только объекты нужного вида (теги OpenStreetMap), а если разметки нет — не фильтруем.
     */
    private fun matching(parsed: List<Pair<PlaceCandidate, String>>, kind: PlaceKind?): List<PlaceCandidate> {
        val tags = kind?.let { OSM[it] } ?: return parsed.map { it.first }
        // Для вида места строго по тегам: похожее название в двух шагах — это не аптека, а
        // «Аптекарский огород». Если рядом ничего нет, карты найдут сами.
        return parsed.filter { (_, tag) -> tags.any { want -> tag == want || tag.startsWith("$want/") } }.map { it.first }
    }

    /** Адрес без повторов названия: «улица Ленина, 5, Новосибирск» вместо простыни из справочника. */
    private fun shortAddress(o: JsonObject, name: String, display: String): String {
        val a = runCatching { o["address"]?.jsonObject }.getOrNull()
        val road = a?.str("road") ?: a?.str("pedestrian") ?: a?.str("square")
        val house = a?.str("house_number")
        val town = a?.str("city") ?: a?.str("town") ?: a?.str("village")
        val short = listOfNotNull(
            road?.let { if (house != null) "$it, $house" else it }
                ?: display.substringBefore(',').takeIf { it != name },
            town,
        ).joinToString(", ")
        return short.ifBlank { display }.take(90)
    }

    private fun JsonObject.str(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.double(key: String): Double? =
        runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

    /** Расстояние по прямой: для «ближайшего» достаточно, карты потом считают точный путь. */
    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int =
        metersBetween(lat1, lon1, lat2, lon2)

    /** Вид места в разметке OpenStreetMap: «категория/тип» из ответа справочника. */
    private val OSM = mapOf(
        PlaceKind.FOOD to listOf("amenity/cafe", "amenity/restaurant", "amenity/fast_food", "amenity/food_court", "amenity/bar", "amenity/pub"),
        PlaceKind.COFFEE to listOf("amenity/cafe", "shop/coffee"),
        PlaceKind.PHARMACY to listOf("amenity/pharmacy", "shop/chemist", "healthcare/pharmacy"),
        PlaceKind.CLOTHES to listOf("shop/clothes", "shop/shoes", "shop/fashion", "shop/boutique"),
        PlaceKind.MALL to listOf("shop/mall", "shop/department_store"),
        PlaceKind.GROCERY to listOf("shop/supermarket", "shop/convenience", "shop/grocery", "shop/greengrocer"),
        PlaceKind.FUEL to listOf("amenity/fuel"),
        PlaceKind.BANK to listOf("amenity/bank"),
        PlaceKind.ATM to listOf("amenity/atm"),
        PlaceKind.CINEMA to listOf("amenity/cinema"),
        PlaceKind.HOTEL to listOf("tourism/hotel", "tourism/hostel", "tourism/guest_house"),
        PlaceKind.PARKING to listOf("amenity/parking"),
        PlaceKind.DENTIST to listOf("amenity/dentist", "amenity/clinic"),
        PlaceKind.MARKET to listOf("amenity/marketplace", "shop/market"),
        PlaceKind.STOP to listOf("highway/bus_stop", "public_transport/platform", "railway/tram_stop"),
    )

    const val MAX_METERS = 40_000
}

/** Расстояние по прямой между двумя точками, метры: для «ближайшего» этого достаточно. */
internal fun metersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
        Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2)
    return (r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))).toInt()
}
