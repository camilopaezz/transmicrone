package co.camilo.transmicrone

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import co.camilo.transmicrone.data.catalog.CatalogRepository
import co.camilo.transmicrone.data.location.LocationResult
import co.camilo.transmicrone.data.location.LocationSource
import co.camilo.transmicrone.domain.*
import co.camilo.transmicrone.ui.NearbyFailure
import co.camilo.transmicrone.ui.NearbyState
import co.camilo.transmicrone.ui.NearbyViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class NearbyViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val here = Coordinates(4.6000, -74.0800)
    private val near = place("cerca", 4.6010)
    private val farther = place("más lejos", 4.6050)
    private var requests = 0

    @Before fun setMain() = Dispatchers.setMain(dispatcher)
    @After fun reset() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun place(name: String, latitude: Double) =
        Place(name, PlaceKind.PARADERO, name, name, null, name, emptyList(), Coordinates(latitude, -74.0800))

    private class Catalog(private val find: (Coordinates, Double) -> NearbyPlaces) : CatalogRepository {
        override suspend fun search(query: String, limit: Int) = emptyList<Place>()
        override suspend fun explore(query: String, limit: Int) = CatalogResults()
        override suspend fun service(painted: String, destino: String): CatalogEntry.Service? = null
        override fun place(placeId: String): Place? = null
        override suspend fun generatedAt(): String? = null
        override suspend fun nearby(origin: Coordinates, radiusMeters: Double) = find(origin, radiusMeters)
    }

    private val places = Catalog { origin, radius -> nearbyPlaces(listOf(farther, near), origin, radius) }

    private fun viewModel(catalog: CatalogRepository = places, source: LocationSource): NearbyViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = NearbyViewModel(
                catalog, { requests++; source.current() }, dispatcher) as T
        }
        return ViewModelProvider(store, factory)[NearbyViewModel::class.java]
    }

    private fun nearbyTest(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    private fun TestScope.failureOf(source: LocationSource, catalog: CatalogRepository = places): NearbyFailure {
        val vm = viewModel(catalog, source)
        vm.locate()
        runCurrent()
        return (vm.state.value as NearbyState.Failed).reason
    }

    @Test fun locationIsReadOnlyWhenAskedAndOncePerRequest() = nearbyTest {
        val answer = CompletableDeferred<LocationResult>()
        val vm = viewModel { answer.await() }
        advanceTimeBy(60_000)
        assertEquals(0, requests)
        assertEquals(NearbyState.Idle, vm.state.value)

        vm.locate()
        vm.locate()
        runCurrent()
        assertEquals(NearbyState.Locating, vm.state.value)
        answer.complete(LocationResult.Fix(here, 15.0))
        advanceTimeBy(60_000)
        assertEquals(1, requests)
        val found = vm.state.value as NearbyState.Found
        assertEquals(listOf(near, farther), found.places.stops.map { it.place })
        assertEquals(false, found.approximate)

        vm.locate()
        runCurrent()
        assertEquals(2, requests)
    }

    @Test fun approximateLocationFindsPlacesAndSaysSo() = nearbyTest {
        // About 2.8 km away: outside an exact search, inside an approximate one.
        val vm = viewModel { LocationResult.Fix(Coordinates(4.6260, -74.0800), 2_000.0) }
        vm.locate()
        runCurrent()
        val found = vm.state.value as NearbyState.Found
        assertEquals(listOf(farther, near), found.places.stops.map { it.place })
        assertTrue(found.approximate)
    }

    @Test fun deniedPermissionNeverReadsLocation() = nearbyTest {
        val vm = viewModel { error("Location must not be read") }
        vm.onPermissionResult(listOf(false, false), canAskAgain = true)
        assertEquals(NearbyState.Failed(NearbyFailure.PERMISSION_DENIED), vm.state.value)
        vm.onPermissionResult(listOf(false, false), canAskAgain = false)
        assertEquals(NearbyState.Failed(NearbyFailure.PERMISSION_BLOCKED), vm.state.value)
        runCurrent()
        assertEquals(0, requests)
    }

    @Test fun approximatePermissionAloneIsEnoughAndRecoversFromADenial() = nearbyTest {
        val vm = viewModel { LocationResult.Fix(here, 2_000.0) }
        vm.onPermissionResult(listOf(false, false), canAskAgain = false)
        vm.onPermissionResult(listOf(false, true), canAskAgain = true)
        runCurrent()
        assertTrue(vm.state.value is NearbyState.Found)
    }

    @Test fun interruptedPermissionRequestIsNotARefusal() = nearbyTest {
        val vm = viewModel { LocationResult.NoFix }
        vm.onPermissionResult(emptyList(), canAskAgain = false)
        assertEquals(NearbyState.Idle, vm.state.value)
    }

    @Test fun permissionRevokedDuringTheRequestIsADenial() = nearbyTest {
        assertEquals(NearbyFailure.PERMISSION_DENIED, failureOf({ LocationResult.NoPermission }))
    }

    @Test fun locationTurnedOffIsReported() = nearbyTest {
        assertEquals(NearbyFailure.LOCATION_OFF, failureOf({ LocationResult.TurnedOff }))
    }

    @Test fun unavailableFixIsReported() = nearbyTest {
        assertEquals(NearbyFailure.NO_FIX, failureOf({ LocationResult.NoFix }))
    }

    @Test fun slowFixTimesOutStopsTheRequestAndCanRetry() = nearbyTest {
        var stopped = false
        var slow = true
        val vm = viewModel {
            if (slow) try { awaitCancellation() } finally { stopped = true }
            LocationResult.Fix(here, 15.0)
        }
        vm.locate()
        advanceTimeBy(NearbyViewModel.TIMEOUT_MS - 1)
        assertEquals(NearbyState.Locating, vm.state.value)
        advanceTimeBy(2)
        assertEquals(NearbyState.Failed(NearbyFailure.NO_FIX), vm.state.value)
        assertTrue(stopped)
        slow = false
        vm.locate()
        runCurrent()
        assertTrue(vm.state.value is NearbyState.Found)
    }

    @Test fun farStationsAreFoundWhereNoStopIsNear() = nearbyTest {
        val station = place("estación", 4.6300).copy(kind = PlaceKind.ESTACION)
        val vm = viewModel(Catalog { origin, radius -> nearbyPlaces(listOf(near, station), origin, radius) }) {
            LocationResult.Fix(Coordinates(4.7000, -74.0800), 15.0)
        }
        vm.locate()
        runCurrent()
        val found = vm.state.value as NearbyState.Found
        assertEquals(listOf(station), found.places.stations.map { it.place })
        assertTrue(found.places.stops.isEmpty())
    }

    @Test fun filterSurvivesNewRequestsAndInterruptionsUntilTheRiderLeaves() = nearbyTest {
        var wait = false
        val vm = viewModel {
            if (wait) awaitCancellation()
            LocationResult.Fix(here, 15.0)
        }
        vm.locate()
        runCurrent()
        vm.setFilter(PlaceKind.ESTACION)
        vm.locate()
        runCurrent()
        assertEquals(PlaceKind.ESTACION, vm.filter.value)
        wait = true
        vm.locate()
        runCurrent()
        vm.cancelRequest()
        assertEquals(PlaceKind.ESTACION, vm.filter.value)
        vm.clear()
        assertEquals(null, vm.filter.value)
    }

    @Test fun nothingNearbyIsReported() = nearbyTest {
        assertEquals(NearbyFailure.NOTHING_NEARBY, failureOf({ LocationResult.Fix(Coordinates(6.25, -75.56), 15.0) }))
    }

    @Test fun catalogFailureIsReported() = nearbyTest {
        assertEquals(NearbyFailure.CATALOG_UNAVAILABLE,
            failureOf({ LocationResult.Fix(here, 15.0) }, Catalog { _, _ -> throw IOException() }))
    }

    @Test fun leavingTheAppStopsARequestButKeepsFinishedResults() = nearbyTest {
        var stopped = false
        var wait = true
        val vm = viewModel {
            if (wait) try { awaitCancellation() } finally { stopped = true }
            LocationResult.Fix(here, 15.0)
        }
        vm.locate()
        runCurrent()
        vm.cancelRequest()
        runCurrent()
        assertTrue(stopped)
        assertEquals(NearbyState.Idle, vm.state.value)

        wait = false
        vm.locate()
        runCurrent()
        vm.cancelRequest()
        assertTrue(vm.state.value is NearbyState.Found)
        vm.clear()
        assertEquals(NearbyState.Idle, vm.state.value)
    }
}
