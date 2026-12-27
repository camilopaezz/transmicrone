package co.camilo.transmicrone

import co.camilo.transmicrone.data.catalog.JsonCatalogRepository
import co.camilo.transmicrone.domain.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

class NearbyPlacesTest {
    private val origin = Coordinates(4.6000, -74.0800)

    /** 0.001 degrees of latitude is about 111 m. */
    private fun place(name: String, north: Double?, kind: PlaceKind = PlaceKind.PARADERO) =
        Place(name, kind, name, name, null, name, emptyList(), north?.let { Coordinates(4.6000 + it, -74.0800) })

    @Test fun distanceMatchesAKnownPairInBogota() {
        // Portal 20 de Julio to Patio del Norte, both from the packaged catalog.
        val meters = Coordinates(4.56565, -74.09713).metersTo(Coordinates(4.81936, -74.03480))
        assertEquals(29_044.0, meters, 50.0)
        assertEquals(0.0, origin.metersTo(origin), 0.0)
    }

    private fun station(name: String, north: Double?) = place(name, north, PlaceKind.ESTACION)
    private fun List<NearbyPlace>.names() = map { it.place.name }

    @Test fun eachSystemSortsByDistanceAndIgnoresDirection() {
        val found = nearbyPlaces(listOf(
            place("lejos", .009), station("estación", -.004), place("cerca", .001), station("otra", .002), place("medio", -.002),
        ), origin, 1_500.0)
        assertEquals(listOf("otra", "estación"), found.stations.names())
        assertEquals(listOf("cerca", "medio", "lejos"), found.stops.names())
        assertEquals(listOf(111, 222, 1_001), found.stops.map { it.meters.roundToInt() })
    }

    @Test fun equalDistancesKeepAStableOrder() {
        val found = nearbyPlaces(listOf(place("b", .001), place("a", .001)), origin, 1_500.0)
        assertEquals(listOf("a", "b"), found.stops.names())
    }

    @Test fun stopsOutsideTheRadiusOrPlacesWithoutAPositionAreLeftOut() {
        val places = listOf(place("dentro", .001), place("fuera", .02), place("sin posición", null), station("sin posición", null))
        val found = nearbyPlaces(places, origin, 1_500.0)
        assertEquals(listOf("dentro"), found.stops.names())
        assertTrue(found.stations.isEmpty())
    }

    @Test fun nearestStationsAppearEvenWhenNoneIsWithinTheRadius() {
        // The closest is about 2.2 km away.
        val far = List(6) { station("e$it", .02 + .01 * it) }
        val found = nearbyPlaces(far.reversed() + place("parada", .001), origin, 1_500.0)
        assertEquals(listOf("e0", "e1", "e2"), found.shown(null).stations.names())
        assertEquals(2_224.0, found.shown(null).stations.first().meters, 1.0)
        assertEquals(listOf("parada"), found.shown(null).stops.names())
        assertEquals(6, found.shown(PlaceKind.ESTACION).stations.size)
    }

    @Test fun manyCloseStopsNeitherHideStationsNorAreHiddenByThem() {
        val stops = List(120) { place("p%03d".format(it), .0001 * it) }
        val stations = List(30) { station("e%02d".format(it), .0101 + .0002 * it) }
        val found = nearbyPlaces(stops + stations, origin, 1_500.0)
        assertEquals(listOf("e00", "e01", "e02", "e03", "e04"), found.shown(null).stations.names())
        assertEquals(stops.take(NEARBY_STOP_LIMIT).map { it.name }, found.shown(null).stops.names())
        assertEquals(NEARBY_STATION_LIMIT, found.shown(PlaceKind.ESTACION).stations.size)
    }

    @Test fun filteringToOneSystemLeavesTheOtherOut() {
        val found = nearbyPlaces(listOf(place("parada", .001), station("estación", .002)), origin, 1_500.0)
        assertEquals(NearbyPlaces(stations = found.stations), found.shown(PlaceKind.ESTACION))
        assertEquals(NearbyPlaces(stops = found.stops), found.shown(PlaceKind.PARADERO))
    }

    @Test fun everyStopInThePackagedCatalogHasStationsListedFirst() {
        val catalog = JsonCatalogRepository(Json { ignoreUnknownKeys = true }, gzip = true) {
            File("src/main/assets/catalog.json.gz").inputStream()
        }
        val places = runBlocking { catalog.nearby(Coordinates(4.65, -74.1), 100_000.0) }
        assertEquals(NEARBY_STATION_LIMIT, places.stations.size)
        // Origins across the city, among them many with no station in walking range.
        val origins = runBlocking { catalog.search("calle", 400) }.filter { it.kind == PlaceKind.PARADERO }.mapNotNull { it.coordinates }
        assertTrue(origins.size > 100)
        var withoutStationInRange = 0
        origins.forEach { from ->
            val shown = runBlocking { catalog.nearby(from, NEARBY_RADIUS_METERS) }.shown(null)
            assertTrue(shown.stations.size in 3..5)
            assertTrue(shown.stops.isNotEmpty())
            if (shown.stations.first().meters > NEARBY_RADIUS_METERS) withoutStationInRange++
        }
        assertTrue(withoutStationInRange > 0)
    }

    @Test fun approximateLocationWidensTheSearchWithinALimit() {
        assertEquals(1_520.0, nearbyRadius(20.0), 0.0)
        assertEquals(3_500.0, nearbyRadius(2_000.0), 0.0)
        assertEquals(4_500.0, nearbyRadius(50_000.0), 0.0)
    }

    @Test fun distanceTextUsesMetresThenKilometresWithAComma() {
        assertEquals("10 m", distanceText(0.0))
        assertEquals("80 m", distanceText(83.0))
        assertEquals("990 m", distanceText(994.0))
        assertEquals("1 km", distanceText(996.0))
        assertEquals("1 km", distanceText(1_040.0))
        assertEquals("1,2 km", distanceText(1_240.0))
        assertEquals("12,3 km", distanceText(12_345.0))
    }

    @Test fun approximateDistanceTextIsCoarser() {
        assertEquals("100 m", distanceText(20.0, approximate = true))
        assertEquals("400 m", distanceText(362.0, approximate = true))
        assertEquals("1 km", distanceText(951.0, approximate = true))
        assertEquals("1,2 km", distanceText(1_240.0, approximate = true))
    }
}
