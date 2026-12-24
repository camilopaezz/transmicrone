package co.camilo.transmicrone

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
    private val found = NearbyState.Found(listOf(NearbyPlace(stop, 83.0), NearbyPlace(station, 1_240.0)), approximate = false)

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
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("a 1,2 km"))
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
}
