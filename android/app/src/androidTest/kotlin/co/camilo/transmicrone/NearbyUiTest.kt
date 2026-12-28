package co.camilo.transmicrone

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import co.camilo.transmicrone.domain.*
import co.camilo.transmicrone.ui.NearbyFailure
import co.camilo.transmicrone.ui.NearbyState
import co.camilo.transmicrone.ui.search.CatalogSearchScreen
import co.camilo.transmicrone.ui.setup.SetupScreen
import co.camilo.transmicrone.ui.theme.TransmicroneTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NearbyUiTest {
    @get:Rule val compose = createComposeRule()

    private val station = Place("estacion:TM0101", PlaceKind.ESTACION, "León XIII", "leon xiii", "Soacha", "TM0101", emptyList())
    private val stop = Place("paradero:123A00", PlaceKind.PARADERO, "Parque Nacional", "parque nacional", "KR 7 - CL 39", "123A00", emptyList())
    private val found = NearbyState.Found(NearbyPlaces(listOf(NearbyPlace(station, 1_240.0)), listOf(NearbyPlace(stop, 83.0))), approximate = false)

    @Test fun setupShowsDistancesPicksAPlaceAndLetsSearchWin() {
        val nearby = mutableStateOf<NearbyState>(NearbyState.Idle)
        val query = mutableStateOf("")
        val picked = mutableListOf<Place>()
        var asked = 0
        compose.setContent { TransmicroneTheme {
            SetupScreen(query.value, if (query.value.isBlank()) emptyList() else listOf(station), null, emptySet(), true, false,
                onQuery = {}, onPick = { error("search pick") }, onToggle = {}, onSave = {}, onBack = {},
                nearby = nearby.value, onNearby = { asked++ }, onPickNearby = { picked += it })
        } }
        compose.onNodeWithText("Buscar cerca de mí").performClick()
        compose.runOnIdle { assertEquals(1, asked); nearby.value = NearbyState.Locating }
        compose.onNodeWithText("Buscando tu ubicación…").assertIsNotEnabled()
        compose.runOnIdle { nearby.value = found }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("a 80 m"))
        compose.onNodeWithText("a 80 m").performClick()
        compose.runOnIdle { assertEquals(listOf(stop), picked); query.value = "leon" }
        compose.onAllNodesWithText("a 80 m").assertCountEquals(0)
        compose.onNodeWithText("León XIII").assertIsDisplayed()
    }

    @Test fun everyFailureKeepsTheActionAndOffersSettingsWhereTheyHelp() {
        val nearby = mutableStateOf<NearbyState>(NearbyState.Idle)
        val opened = mutableListOf<NearbyFailure>()
        compose.setContent { TransmicroneTheme {
            CatalogSearchScreen("", CatalogResults(), false, false, {}, {}, {},
                nearby = nearby.value, onNearbySettings = { opened += it })
        } }
        NearbyFailure.entries.forEach { reason ->
            compose.runOnIdle { nearby.value = NearbyState.Failed(reason) }
            compose.onNodeWithText("Buscar cerca de mí").assertIsDisplayed()
            when (reason) {
                NearbyFailure.PERMISSION_BLOCKED -> compose.onNodeWithText("Abrir ajustes").performClick()
                NearbyFailure.LOCATION_OFF -> compose.onNodeWithText("Activar ubicación").performClick()
                else -> Unit
            }
        }
        compose.runOnIdle { assertEquals(listOf(NearbyFailure.PERMISSION_BLOCKED, NearbyFailure.LOCATION_OFF), opened) }
    }

    @Test fun searchOpensANearbyPlaceAndMarksApproximateDistances() {
        val opened = mutableListOf<CatalogEntry>()
        compose.setContent { TransmicroneTheme {
            CatalogSearchScreen("", CatalogResults(), false, false, {}, { opened += it }, {},
                nearby = found.copy(approximate = true))
        } }
        compose.onNodeWithText("Tu ubicación es aproximada. Las distancias pueden variar.").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("a unos 1,2 km"))
        compose.onNodeWithText("a unos 1,2 km").performClick()
        compose.runOnIdle { assertEquals(listOf(CatalogEntry.Location(station)), opened) }
    }

    /** Forty stops in walking range and no station closer than 2 km. */
    private val dense = NearbyState.Found(NearbyPlaces(
        List(8) { NearbyPlace(station.copy(placeId = "estacion:$it", name = "Troncal $it"), 2_100.0 + 400 * it) },
        List(40) { NearbyPlace(stop.copy(placeId = "paradero:$it", name = "Parada $it"), 20.0 * (it + 1)) },
    ), approximate = false)

    @Test fun stationsStayAboveManyStopsAndTheFilterListsMore() {
        val filter = mutableStateOf<PlaceKind?>(null)
        compose.setContent { TransmicroneTheme {
            CatalogSearchScreen("", CatalogResults(), false, false, {}, {}, {},
                nearby = dense, nearbyFilter = filter.value, onNearbyFilter = { filter.value = it })
        } }
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.onNodeWithText("Todos").assert(radio).assertIsSelected()
        compose.onNodeWithText("Estaciones de TransMilenio").assertIsDisplayed()
        // The first station needs no scrolling, and its real distance shows.
        compose.onNodeWithText("Troncal 0").assertIsDisplayed()
        compose.onNodeWithText("a 2,1 km").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Parada 0"))
        compose.onAllNodesWithText("Troncal 3").assertCountEquals(0)

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Todos"))
        compose.onNodeWithText("TransMilenio").performClick().assertIsSelected()
        compose.onNodeWithText("Todos").assertIsNotSelected()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Troncal 7"))
        compose.onAllNodesWithText("Paraderos del SITP").assertCountEquals(0)

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("SITP"))
        compose.onNodeWithText("SITP").performClick().assertIsSelected()
        compose.onNodeWithText("Parada 0").assertIsDisplayed()
        compose.onAllNodesWithText("Estaciones de TransMilenio").assertCountEquals(0)
    }

    @Test fun noStopsNearbyStillShowsStationsAndSaysSo() {
        val message = "No hay paraderos cerca de ti. Puedes buscar por nombre o código."
        val filter = mutableStateOf<PlaceKind?>(null)
        compose.setContent { TransmicroneTheme {
            SetupScreen("", emptyList(), null, emptySet(), true, false,
                onQuery = {}, onPick = {}, onToggle = {}, onSave = {}, onBack = {},
                // One station, so the message would be on screen if the filter still listed it.
                nearby = dense.copy(places = NearbyPlaces(stations = dense.places.stations.take(1))),
                nearbyFilter = filter.value, onNearbyFilter = { filter.value = it })
        } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Troncal 0"))
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(message))
        compose.runOnIdle { filter.value = PlaceKind.ESTACION }
        compose.onAllNodesWithText(message).assertCountEquals(0)
    }

    @Test fun aStationKeepsItsNameWhenAStopSharesIt() {
        val portal = station.copy(name = "Portal Suba", disambiguator = "Suba")
        val sameName = stop.copy(name = "Portal Suba", disambiguator = "AC 145 - AV. Ciudad de Cali")
        compose.setContent { TransmicroneTheme {
            SetupScreen("", emptyList(), null, emptySet(), true, false,
                onQuery = {}, onPick = {}, onToggle = {}, onSave = {}, onBack = {},
                nearby = NearbyState.Found(NearbyPlaces(
                    listOf(NearbyPlace(portal, 200.0)), listOf(NearbyPlace(sameName, 90.0))), approximate = false))
        } }
        val list = compose.onNode(hasScrollAction())
        list.performScrollToNode(hasText("Portal Suba") and hasText("Estación TransMilenio · Suba"))
        // The stop still leads with its address, which tells stops sharing a name apart.
        list.performScrollToNode(hasText("AC 145 - AV. Ciudad de Cali") and hasText("Paradero SITP · Portal Suba"))
    }

    @Test fun rowsNameTheirSystemInNearbyAndInSearchAtDoubleFontScale() {
        val query = mutableStateOf("")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) { TransmicroneTheme {
                CatalogSearchScreen(query.value, CatalogResults(places = listOf(station, stop)), false, false, {}, {}, {}, nearby = found)
            } }
        }
        val list = compose.onNode(hasScrollAction())
        fun rowsNameTheirSystem() {
            list.performScrollToNode(hasText("León XIII") and hasText("Estación TransMilenio · Soacha · TM0101"))
            list.performScrollToNode(hasText("Parque Nacional") and hasText("Paradero SITP · KR 7 - CL 39 · 123A00"))
        }
        listOf("Todos", "TransMilenio", "SITP").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
        rowsNameTheirSystem()
        compose.runOnIdle { query.value = "le" }
        rowsNameTheirSystem()
    }
}
