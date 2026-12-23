package co.camilo.transmicrone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.ui.search.ServiceDetailsHeader
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasClickAction
import co.camilo.transmicrone.domain.Arrival
import co.camilo.transmicrone.domain.ArrivalIdentity
import co.camilo.transmicrone.domain.Board
import co.camilo.transmicrone.domain.CachedService
import co.camilo.transmicrone.domain.Occupancy
import co.camilo.transmicrone.domain.ServiceArrivals
import co.camilo.transmicrone.domain.ServiceStatus
import co.camilo.transmicrone.domain.serviceKey
import co.camilo.transmicrone.domain.CatalogEntry
import co.camilo.transmicrone.domain.SelectedServicio
import co.camilo.transmicrone.domain.CatalogResults
import co.camilo.transmicrone.domain.Place
import co.camilo.transmicrone.domain.PlaceKind
import co.camilo.transmicrone.domain.ServicioOption
import co.camilo.transmicrone.domain.ServiceOperatingHours
import co.camilo.transmicrone.domain.OperatingWindow
import co.camilo.transmicrone.domain.ServiceRoute
import co.camilo.transmicrone.domain.RouteStop
import co.camilo.transmicrone.ui.RouteState
import co.camilo.transmicrone.ui.ServiceLookupState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import co.camilo.transmicrone.ui.search.CatalogDetailsScreen
import co.camilo.transmicrone.ui.search.CatalogSearchScreen
import co.camilo.transmicrone.ui.setup.SetupScreen
import co.camilo.transmicrone.ui.theme.TransmicroneTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CatalogUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun emptySearchOffersSavedServicesAndPlaces() {
        val boards = listOf(
            Board("1", "estacion:0", PlaceKind.ESTACION, "TM0", "León XIII", null,
                listOf(SelectedServicio("E48", "CAD", listOf(13266)), SelectedServicio("K43", "ElDorado", listOf(1)))),
            Board("2", "estacion:1", PlaceKind.ESTACION, "TM1", "Casa", null,
                listOf(SelectedServicio("E48", "CAD", listOf(13266)))),
        )
        val queries = mutableListOf<String>()
        compose.setContent { TransmicroneTheme {
            CatalogSearchScreen("", CatalogResults(), false, false, { queries += it }, {}, {}, boards)
        } }
        compose.onNodeWithText("Tus servicios").assertIsDisplayed()
        compose.onNodeWithText("K43").performClick()
        // A renamed board keeps its label but searches by the place code.
        compose.onNodeWithText("Casa").performClick()
        compose.runOnIdle { assertEquals(listOf("K43", "TM1"), queries) }
        // Duplicate services across boards appear once.
        compose.onAllNodesWithText("E48").assertCountEquals(1)
    }

    private val option = ServicioOption("E48", "CAD||Portal Norte", listOf(1), null)
    private val place = Place("estacion:TM0101", PlaceKind.ESTACION, "León XIII", "leon xiii", "Soacha", "TM0101", listOf(option))

    @Test
    fun wrappedDestinationSegmentsShareTheirTopAndBottomEdges() {
        compose.setContent {
            TransmicroneTheme {
                Box(Modifier.width(280.dp)) {
                    ServiceDetailsHeader(CatalogEntry.Service(option, emptyList()), listOf(
                        ServiceRoute("a", listOf(RouteStop("1", "Origin"), RouteStop("2", "Santo Domingo"))),
                        ServiceRoute("b", listOf(RouteStop("3", "Origin"), RouteStop("4", "Sur"))),
                    ), 0, {})
                }
            }
        }
        val first = compose.onNodeWithContentDescription("Hacia Santo Domingo").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithContentDescription("Hacia Sur").fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, second.top, 1f)
        assertEquals(first.bottom, second.bottom, 1f)
    }

    @Test
    fun publishedHoursRemainVisibleWhenNetworkRouteFails() {
        val service = CatalogEntry.Service(option, listOf(place), listOf(
            ServiceOperatingHours("12444", "E48", "CAD", "2026-10-13T01:00:00Z",
                listOf(OperatingWindow("L-V", "04:00", "10:00"), OperatingWindow("S", "04:30", "10:00"))),
        ))
        compose.setContent {
            TransmicroneTheme {
                CatalogDetailsScreen(service, onBack = {}, onPlace = {}, onService = {}, onAdd = {},
                    routeState = RouteState.Failed)
            }
        }
        compose.onNodeWithText("Horario de operación").assertDoesNotExist()
        compose.onNodeWithText("Consultado el", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Horario publicado del servicio.", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Lunes a viernes").assertIsDisplayed()
        compose.onNodeWithText("04:00 – 10:00").assertIsDisplayed()
        compose.onNodeWithText("Sábados").assertIsDisplayed()
        compose.onNodeWithText("04:30 – 10:00").assertIsDisplayed()
    }

    @Test
    fun selectedRouteShowsOnlyItsOwnPublishedHours() {
        val service = CatalogEntry.Service(option, listOf(place), listOf(
            ServiceOperatingHours("a", "E48", "CAD", null, listOf(OperatingWindow("L-V", "04:00", "10:00"))),
            ServiceOperatingHours("b", "E48", "Portal Norte", null, listOf(OperatingWindow("D-F", "05:00", "22:00"))),
        ))
        compose.setContent {
            TransmicroneTheme {
                CatalogDetailsScreen(service, onBack = {}, onPlace = {}, onService = {}, onAdd = {},
                    routeState = RouteState.Loaded(listOf(
                        ServiceRoute("a", listOf(RouteStop("1", "Origin"), RouteStop("2", "CAD"))),
                        ServiceRoute("b", listOf(RouteStop("1", "Origin"), RouteStop("3", "Portal Norte"))),
                    )), routeIndex = 1)
            }
        }
        compose.onNodeWithText("Domingos y festivos").assertIsDisplayed()
        compose.onNodeWithText("05:00 – 22:00").assertIsDisplayed()
        compose.onNodeWithText("04:00 – 10:00").assertDoesNotExist()
    }

    @Test
    fun destinationSegmentsSwitchTheHeaderHoursAndRouteWithoutCheckmarks() {
        val index = mutableStateOf(0)
        val service = CatalogEntry.Service(option, listOf(place), listOf(
            ServiceOperatingHours("a", "E48", "CAD", null, listOf(OperatingWindow("L-V", "04:00", "10:00"))),
            ServiceOperatingHours("b", "E48", "Portal Norte", null, listOf(OperatingWindow("D-F", "05:00", "22:00"))),
        ))
        compose.setContent {
            TransmicroneTheme {
                CatalogDetailsScreen(service, onBack = {}, onPlace = {}, onService = {}, onAdd = {},
                    routeState = RouteState.Loaded(listOf(
                        ServiceRoute("a", listOf(RouteStop("1", "South origin"), RouteStop("2", "CAD terminal stop"))),
                        ServiceRoute("b", listOf(RouteStop("3", "North origin"), RouteStop("4", "Northern terminal stop"))),
                    )), routeIndex = index.value, onSelectRoute = { index.value = it })
            }
        }
        compose.onNodeWithContentDescription("Hacia CAD").assertIsSelected()
        compose.onNodeWithContentDescription("Hacia Portal Norte").assertIsNotSelected().performClick()
        compose.onNodeWithContentDescription("Hacia Portal Norte").assertIsSelected()
        compose.onNodeWithContentDescription("Hacia Portal Norte")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick().assertIsSelected()
        compose.onNodeWithText("Desde North origin").assertIsDisplayed()
        compose.onNodeWithText("05:00 – 22:00").assertIsDisplayed()
        compose.onNodeWithText("04:00 – 10:00").assertDoesNotExist()
        compose.onNodeWithText("✓", substring = true).assertDoesNotExist()
    }

    @Test
    fun detailsServiceTapDisplaysFailureAndRetriesTheTappedService() {
        val entry = CatalogEntry.Location(place)
        val lookup = mutableStateOf<ServiceLookupState?>(null)
        var retried: ServicioOption? = null
        compose.setContent {
            TransmicroneTheme {
                CatalogDetailsScreen(entry, onBack = {}, onPlace = {}, onAdd = {},
                    onService = { lookup.value = ServiceLookupState(it, listOf(entry), failed = true) },
                    serviceLookup = lookup.value,
                    onRetryService = {
                        retried = lookup.value!!.option
                        lookup.value = lookup.value!!.copy(failed = false)
                    })
            }
        }
        compose.onNodeWithText("E48").performClick()
        compose.onNodeWithText("No se pudo abrir el servicio E48.").assertIsDisplayed()
        compose.onNodeWithText("Reintentar").performClick()
        compose.runOnIdle { assertEquals(option, retried) }
        compose.onNodeWithText("No se pudo abrir el servicio E48.").assertDoesNotExist()
        compose.onNodeWithText("Abriendo servicio E48…").assertIsDisplayed()
        compose.onNodeWithText("León XIII").assertIsDisplayed()
    }

    @Test
    fun setupSearchFailureCanRetry() {
        var searches = 0
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("leon", emptyList(), null, emptySet(), true, false,
                    onQuery = { searches++ }, onPick = {}, onToggle = {}, onSave = {}, onBack = {},
                    searchFailed = true)
            }
        }
        compose.onNodeWithText("No se pudo buscar. Inténtalo de nuevo.").assertIsDisplayed()
        compose.onNodeWithText("Reintentar").performClick()
        compose.runOnIdle { assertEquals(1, searches) }
    }

    @Test
    fun saveFailureKeepsEditorAvailable() {
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("", emptyList(), place, setOf(option.painted + "\u0001" + option.destino), true, false,
                    onQuery = {}, onPick = {}, onToggle = {}, onSave = {}, onBack = {}, saveFailed = true)
            }
        }
        compose.onNodeWithText("No se pudo guardar el tablero. Inténtalo de nuevo.").assertIsDisplayed()
        compose.onNodeWithText("Guardar tablero").assertIsEnabled()
        compose.onNodeWithText("Hacia CAD").assertIsDisplayed()
    }

    @Test
    fun pairedCatalogDestinationsHaveLabelsWithoutRawDelimiter() {
        val service = CatalogEntry.Service(option, listOf(place))
        compose.setContent {
            TransmicroneTheme {
                CatalogSearchScreen("E48", CatalogResults(services = listOf(service)), false, false,
                    onQuery = {}, onDetails = {}, onBack = {})
            }
        }
        compose.onNodeWithText("Hacia CAD").assertIsDisplayed()
        compose.onNodeWithText("Hacia Portal Norte").assertIsDisplayed()
        compose.onNodeWithText("CAD||Portal Norte").assertDoesNotExist()
    }

    @Test
    fun failedRouteDoesNotShowTheRemovedServedPlacesSection() {
        val service = CatalogEntry.Service(option, listOf(place))
        compose.setContent {
            TransmicroneTheme {
                CatalogDetailsScreen(service, onBack = {}, onPlace = {}, onService = {}, onAdd = {},
                    routeState = RouteState.Failed)
            }
        }
        compose.onNodeWithText("Lugares atendidos por el servicio").assertDoesNotExist()
        compose.onNodeWithText("León XIII").assertDoesNotExist()
        compose.onNodeWithText("No se pudo cargar el recorrido.").assertIsDisplayed()
        compose.onNodeWithText("CAD||Portal Norte").assertDoesNotExist()
    }

    @Test
    fun routeStopOpensArrivalsSheetAndLinksToItsPlace() {
        fun place(code: String, name: String) = Place("estacion:$code", PlaceKind.ESTACION, name, name, null, code, emptyList())
        val option = ServicioOption("B46", "P Norte", listOf(13268), null)
        val route = ServiceRoute("r", listOf(
            RouteStop("TM0103", "San Mateo", place = place("TM0103", "San Mateo")),
            RouteStop("TM0101", "León XIII", place = place("TM0101", "León XIII")),
            RouteStop("TM0029", "Portal Norte", place = place("TM0029", "Portal Norte")),
        ))
        var open by mutableStateOf<co.camilo.transmicrone.ui.StopArrivals?>(null)
        var visited: Place? = null
        compose.setContent {
            TransmicroneTheme(dynamicColor = false) {
                CatalogDetailsScreen(CatalogEntry.Service(option, emptyList()), onBack = {}, onPlace = { visited = it }, onService = {}, onAdd = {},
                    routeState = RouteState.Loaded(listOf(route)), savedPlaceIds = setOf("estacion:TM0101"),
                    stopArrivals = open, onCloseStop = { open = null },
                    onOpenStop = { opened, index ->
                        val selection = SelectedServicio("B46", "P Norte", listOf(13268))
                        val bus = Arrival("B46", "P Norte", 13268, null, "Entre 2 y 4 min", "800 m", Occupancy.MEDIO, null,
                            ArrivalIdentity.VEHICLE, "1", "T100", java.time.Instant.now())
                        open = co.camilo.transmicrone.ui.StopArrivals("B46\u0001P Norte", opened.catalogId, index, opened.stops[index].place!!,
                            ServiceArrivals(selection, CachedService(selection.serviceKey(),
                                listOf("1", "2", "3", "4").map { bus.copy(vehicleId = it, label = "T10$it") }, java.time.Instant.now()), ServiceStatus.Updated))
                    })
            }
        }
        // The shortcut comes first, then the same station in the route.
        compose.onAllNodesWithText("León XIII")[0].performClick()
        compose.waitForIdle()
        assertEquals(1, open?.stopIndex)
        // Same card and description as the home board, with several buses overflowing the sheet.
        compose.onNodeWithContentDescription("T101,", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Próximos buses").assertIsDisplayed()
        // Scrolling the cards back to their top leaves the sheet open; pulling them further closes it.
        compose.onNodeWithText("Ver estación").performScrollTo()
        compose.onNodeWithContentDescription("T101,", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("stop-arrivals").assertIsDisplayed()
        compose.onNodeWithText("Próximos buses").performScrollTo()
        compose.onNodeWithContentDescription("T101,", substring = true).performTouchInput { swipeDown(startY = top + 1, endY = bottom + height) }
        compose.onNodeWithTag("stop-arrivals").assertDoesNotExist()
        compose.onAllNodesWithText("León XIII")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Ver estación").performScrollTo().performClick()
        assertEquals("estacion:TM0101", visited?.placeId)
        // The route stays usable behind the sheet: another stop replaces the first.
        compose.onNode(hasText("San Mateo") and hasClickAction()).performClick()
        compose.waitForIdle()
        assertEquals(0, open?.stopIndex)
        // The first stop's cards were scrolled to their end; this one starts at its top.
        compose.onNodeWithText("Próximos buses").assertIsDisplayed()
        compose.onNodeWithTag("stop-arrivals").performTouchInput { swipeDown() }
        compose.onNodeWithTag("stop-arrivals").assertDoesNotExist()
        assertEquals(null, open)
        // Back closes the sheet before leaving the service, and so does tapping the open stop.
        compose.onNode(hasText("San Mateo") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("stop-arrivals").assertDoesNotExist()
        compose.onNode(hasText("San Mateo") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("San Mateo") and hasClickAction()).performClick()
        compose.onNodeWithTag("stop-arrivals").assertDoesNotExist()
    }

    @Test
    fun openedStopStaysAboveTheSheetWhileItLoads() {
        val option = ServicioOption("B46", "P Norte", listOf(13268), null)
        val route = ServiceRoute("r", (1..30).map {
            RouteStop("S$it", "Parada $it", place = Place("estacion:S$it", PlaceKind.ESTACION, "Parada $it", "Parada $it", null, "S$it", emptyList()))
        })
        var open by mutableStateOf<co.camilo.transmicrone.ui.StopArrivals?>(null)
        compose.setContent {
            TransmicroneTheme(dynamicColor = false) {
                CatalogDetailsScreen(CatalogEntry.Service(option, emptyList()), onBack = {}, onPlace = {}, onService = {}, onAdd = {},
                    routeState = RouteState.Loaded(listOf(route, route.copy(catalogId = "back"))), stopArrivals = open, onCloseStop = { open = null },
                    onOpenStop = { opened, index ->
                        open = co.camilo.transmicrone.ui.StopArrivals("B46\u0001P Norte", opened.catalogId, index, opened.stops[index].place!!,
                            ServiceArrivals(SelectedServicio("B46", "P Norte", listOf(13268)), null, ServiceStatus.Pending))
                    })
            }
        }
        // The loading indicator never idles, so step the clock instead of waiting for it.
        compose.mainClock.autoAdvance = false
        val rows = compose.onAllNodes(hasText("Parada", substring = true) and hasClickAction()).fetchSemanticsNodes()
        val dock = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton)).fetchSemanticsNodes()
        assertEquals(2, dock.size)
        val screen = dock.minOf { it.boundsInRoot.top }
        val lowest = rows.indexOfLast { it.boundsInRoot.bottom < screen - 1 }
        compose.onAllNodes(hasText("Parada", substring = true) and hasClickAction())[lowest].performClick()
        compose.mainClock.advanceTimeBy(3_000)
        val row = compose.onNode(hasText("Parada", substring = true) and isSelected()).fetchSemanticsNode().boundsInRoot
        val sheet = compose.onNodeWithTag("stop-arrivals").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("row $row, sheet $sheet", row.bottom <= sheet.top)
    }
}
