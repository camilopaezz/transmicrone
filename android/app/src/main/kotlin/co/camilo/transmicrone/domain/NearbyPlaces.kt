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

/** How far to look around an exact position: about a 20 minute walk. */
const val NEARBY_RADIUS_METERS = 1_500.0
const val NEARBY_LIMIT = 40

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

/**
 * Places within [radiusMeters], nearest first. Dense stops cannot push a station out:
 * past [limit] places, only stations are kept.
 */
fun nearbyPlaces(
    places: Collection<Place>,
    origin: Coordinates,
    radiusMeters: Double,
    limit: Int = NEARBY_LIMIT,
    coordinatesOf: (Place) -> Coordinates? = Place::coordinates,
): List<NearbyPlace> = places
    .mapNotNull { place -> coordinatesOf(place)?.let { NearbyPlace(place, origin.metersTo(it)) } }
    .filter { it.meters <= radiusMeters }
    .sortedWith(compareBy<NearbyPlace> { it.meters }.thenBy { it.place.kind.ordinal }
        .thenBy { it.place.name }.thenBy { it.place.placeId })
    .filterIndexed { index, nearby -> index < limit || nearby.place.kind == PlaceKind.ESTACION }

/** `350 m` or `1,2 km`. Approximate distances round to 100 m so they do not look exact. */
fun distanceText(meters: Double, approximate: Boolean = false): String {
    val step = if (approximate) 100 else 10
    val rounded = ((meters / step).roundToInt() * step).coerceAtLeast(step)
    if (rounded < 1_000) return "$rounded m"
    return String.format(Locale.ROOT, "%.1f", meters.coerceAtLeast(1_000.0) / 1_000).removeSuffix(".0").replace('.', ',') + " km"
}
