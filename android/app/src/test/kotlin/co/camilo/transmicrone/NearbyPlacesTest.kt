package co.camilo.transmicrone

import co.camilo.transmicrone.domain.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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

    @Test fun placesSortByDistanceAcrossKindsAndIgnoreDirection() {
        val found = nearbyPlaces(listOf(
            place("lejos", .009), place("estación", -.004, PlaceKind.ESTACION), place("cerca", .001), place("medio", -.002),
        ), origin, 1_500.0)
        assertEquals(listOf("cerca", "medio", "estación", "lejos"), found.map { it.place.name })
        assertEquals(listOf(111, 222, 445, 1_001), found.map { it.meters.roundToInt() })
    }

    @Test fun equalDistancesPutStationsFirstAndKeepAStableOrder() {
        val found = nearbyPlaces(listOf(
            place("b", .001), place("a", .001), place("z", .001, PlaceKind.ESTACION),
        ), origin, 1_500.0)
        assertEquals(listOf("z", "a", "b"), found.map { it.place.name })
    }

    @Test fun placesOutsideTheRadiusOrWithoutAPositionAreLeftOut() {
        val places = listOf(place("dentro", .001), place("fuera", .02), place("sin posición", null))
        assertEquals(listOf("dentro"), nearbyPlaces(places, origin, 1_500.0).map { it.place.name })
        assertTrue(nearbyPlaces(places, Coordinates(6.25, -75.56), 1_500.0).isEmpty())
    }

    @Test fun manyCloseStopsDoNotPushOutAStation() {
        val stops = List(10) { place("p$it", .0001 * it) }
        val found = nearbyPlaces(stops + place("estación", .01, PlaceKind.ESTACION), origin, 1_500.0, limit = 3)
        assertEquals(listOf("p0", "p1", "p2", "estación"), found.map { it.place.name })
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
