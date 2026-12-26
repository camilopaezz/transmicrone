package co.camilo.transmicrone.domain

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class Coordinates(val latitude: Double, val longitude: Double)

data class NearbyPlace(val place: Place, val meters: Double)

/** Stations and stops near one position, each nearest first. */
data class NearbyPlaces(val stations: List<NearbyPlace> = emptyList(), val stops: List<NearbyPlace> = emptyList()) {
    /**
     * What a list filtered to [kind] shows, or both systems when null. Without a filter only the
     * leading stations are kept, so the stops stay within reach.
     */
    fun shown(kind: PlaceKind?): NearbyPlaces = when (kind) {
        null -> copy(stations = stations.filterIndexed { index, station ->
            index < LEADING_STATIONS || index < LEADING_STATIONS_IN_RANGE && station.meters <= NEARBY_RADIUS_METERS
        })
        PlaceKind.ESTACION -> copy(stops = emptyList())
        PlaceKind.PARADERO -> copy(stations = emptyList())
    }
}

/** How far to look for stops around an exact position: about a 20 minute walk. */
const val NEARBY_RADIUS_METERS = 1_500.0
const val NEARBY_STOP_LIMIT = 40

/** Stations are far apart, so the nearest ones are kept at any distance. */
const val NEARBY_STATION_LIMIT = 20

/** Stations listed above the stops: always this many, and up to the second number when they are in walking range. */
private const val LEADING_STATIONS = 3
private const val LEADING_STATIONS_IN_RANGE = 5

/** Above this accuracy radius the rider sees that distances are approximate. */
const val APPROXIMATE_ACCURACY_METERS = 200.0

/** Approximate location can be off by about 2 km, so the search reaches that much further. */
fun nearbyRadius(accuracyMeters: Double): Double = NEARBY_RADIUS_METERS + accuracyMeters.coerceIn(0.0, 3_000.0)

/** Great-circle distance in metres. */
fun Coordinates.metersTo(other: Coordinates): Double {
    val latitude1 = Math.toRadians(latitude)
    val latitude2 = Math.toRadians(other.latitude)
    val h = sin((latitude2 - latitude1) / 2).pow(2) +
        cos(latitude1) * cos(latitude2) * sin(Math.toRadians(other.longitude - longitude) / 2).pow(2)
    return 2 * 6_371_000.0 * asin(sqrt(h.coerceAtMost(1.0)))
}

/** The nearest stations at any distance, and the nearest stops within [radiusMeters]. */
fun nearbyPlaces(
    places: Collection<Place>,
    origin: Coordinates,
    radiusMeters: Double,
    coordinatesOf: (Place) -> Coordinates? = Place::coordinates,
): NearbyPlaces {
    val (stations, stops) = places
        .mapNotNull { place -> coordinatesOf(place)?.let { NearbyPlace(place, origin.metersTo(it)) } }
        .filter { it.place.kind == PlaceKind.ESTACION || it.meters <= radiusMeters }
        .sortedWith(compareBy<NearbyPlace> { it.meters }.thenBy { it.place.name }.thenBy { it.place.placeId })
        .partition { it.place.kind == PlaceKind.ESTACION }
    return NearbyPlaces(stations.take(NEARBY_STATION_LIMIT), stops.take(NEARBY_STOP_LIMIT))
}

/** `350 m` or `1,2 km`. Approximate distances round to 100 m so they do not look exact. */
fun distanceText(meters: Double, approximate: Boolean = false): String {
    val step = if (approximate) 100 else 10
    val rounded = ((meters / step).roundToInt() * step).coerceAtLeast(step)
    if (rounded < 1_000) return "$rounded m"
    return String.format(Locale.ROOT, "%.1f", meters.coerceAtLeast(1_000.0) / 1_000).removeSuffix(".0").replace('.', ',') + " km"
}
