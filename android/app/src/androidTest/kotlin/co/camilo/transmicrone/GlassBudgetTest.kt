package co.camilo.transmicrone

import android.os.Build
import android.util.Log
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import co.camilo.transmicrone.data.local.AppSettings
import co.camilo.transmicrone.domain.*
import co.camilo.transmicrone.ui.BoardView
import co.camilo.transmicrone.ui.RouteState
import co.camilo.transmicrone.ui.StopArrivals
import co.camilo.transmicrone.ui.key
import co.camilo.transmicrone.ui.common.GlassEffectKey
import co.camilo.transmicrone.ui.common.LocalGlassBlurAllowed
import co.camilo.transmicrone.ui.home.HomeScreen
import co.camilo.transmicrone.ui.search.CatalogDetailsScreen
import co.camilo.transmicrone.ui.search.CatalogSearchScreen
import co.camilo.transmicrone.ui.settings.SettingsScreen
import co.camilo.transmicrone.ui.setup.SetupScreen
import co.camilo.transmicrone.ui.theme.TransmicroneTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * The blur budget (android-glass-ui PERFORMANCE.md → Measuring): every live glass effect carries
 * [GlassEffectKey]. Proves structure, not render cost.
 */
class GlassBudgetTest {
    @get:Rule val compose = createComposeRule()

    private val service = ServicioOption("E48", "CAD", listOf(13266), null)
    private val place = Place("estacion:TM0101", PlaceKind.ESTACION, "León XIII", "leon xiii", "Soacha", "TM0101",
        List(10) { ServicioOption("E$it", "Destino $it", listOf(13000 + it), null) })
    private val places = List(30) { i -> Place("estacion:$i", PlaceKind.ESTACION, "Estación $i", "estacion", null, "TM$i", emptyList()) }
    private val board = Board("1", "estacion:0", PlaceKind.ESTACION, "TM0", "Ricaurte - NQS", null, emptyList())
    private val arrivals = List(40) { i -> Arrival("E48", "CAD $i", i, i, "Entre 2 y 4 min", "200 mts", Occupancy.UNKNOWN, null) }
    private val routes = listOf("Norte", "Sur").mapIndexed { direction, name ->
        ServiceRoute("$direction", List(40) { i -> RouteStop("$direction:$i", if (i == 39) name else "Parada $direction/$i") })
    }
    private val catalogService = CatalogEntry.Service(ServicioOption("E48", "Norte||Sur", listOf(1), null), emptyList())

    private fun effects(): List<SemanticsNode> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(GlassEffectKey), useUnmergedTree = true).fetchSemanticsNodes()

    /** Checks count, size and bounds of the live effects, except the size of [large]; returns their summed layout area in dp². */
    private fun audit(screen: String, expected: Int, large: String? = null): Float {
        compose.waitForIdle()
        val found = effects()
        assertEquals("$screen: glass effects", expected, found.size)
        val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().first().boundsInRoot
        val density = compose.density.density
        found.forEach { node ->
            val bounds = node.boundsInRoot
            if (large == null || node.config.getOrNull(SemanticsProperties.TestTag) != large) {
                assertTrue("$screen: an effect spans the window width", bounds.width < root.width)
                assertTrue("$screen: an effect covers a quarter of the window", bounds.width * bounds.height < root.width * root.height / 4)
            }
            assertTrue("$screen: an effect has no size", bounds.width > 0f && bounds.height > 0f)
        }
        val area = found.sumOf { (it.boundsInRoot.width * it.boundsInRoot.height).toDouble() }.toFloat() / (density * density)
        Log.i("GlassBudget", "$screen effects=${found.size} area=${area.toInt()}dp2")
        return area
    }

    private fun screens(blur: Boolean, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalGlassBlurAllowed provides blur) {
                TransmicroneTheme(darkTheme = true, dynamicColor = false, content = content)
            }
        }
    }

    private fun expect(blur: Boolean, count: Int) = if (blur) count else 0

    private fun home(blur: Boolean) {
        screens(blur) { HomeScreen(listOf(BoardView(board, arrivals), BoardView(board.copy(boardId = "2"), arrivals)), 0, {}, {}, {}, {}) }
        compose.mainClock.advanceTimeBy(6_000)
        // Brand capsule, search/settings capsule, dock.
        audit("home-top", expect(blur, 3))
        // The board picker is its own window and has no source: solid fill, no effect.
        compose.onNodeWithTag("board-title-selector").performTouchInput { click(center) }
        compose.onNodeWithTag("board-picker-list").assertExists()
        audit("home-picker", expect(blur, 3))
        compose.onAllNodes(isSelectable() and hasAnyAncestor(hasTestTag("board-picker-list")))[0].performClick()
        compose.onNodeWithTag("board-picker-list").assertDoesNotExist()
        compose.onNodeWithTag("arrival-viewport").performScrollToIndex(18)
        audit("home-scrolled", expect(blur, 3))
    }

    @Test fun homeWithinBudget() { assumeBlur(); home(true) }
    @Test fun homeWithoutBlur() = home(false)

    @Test fun homeSnackbarIsTheRecordedFourthEffect() {
        assumeBlur()
        screens(true) {
            val host = remember { SnackbarHostState() }
            LaunchedEffect(Unit) { host.showSnackbar("Mensaje", duration = SnackbarDuration.Indefinite) }
            HomeScreen(listOf(BoardView(board, arrivals)), 0, {}, {}, {}, {}, snackbarHostState = host)
        }
        compose.onNodeWithTag("floating-snackbar").assertExists()
        audit("home-snackbar", 4)
    }

    private fun emptyHome(blur: Boolean) {
        screens(blur) { HomeScreen(emptyList(), 0, {}, {}, {}, {}) }
        audit("home-empty", expect(blur, 2))
    }

    @Test fun emptyHomeWithinBudget() { assumeBlur(); emptyHome(true) }
    @Test fun emptyHomeWithoutBlur() = emptyHome(false)

    private fun search(blur: Boolean) {
        screens(blur) { CatalogSearchScreen("Estación", CatalogResults(places = places), false, false, {}, {}, {}) }
        audit("search-top", expect(blur, 2))
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Estación 29"))
        audit("search-scrolled", expect(blur, 2))
    }

    @Test fun searchWithinBudget() { assumeBlur(); search(true) }
    @Test fun searchWithoutBlur() = search(false)

    private fun serviceDetails(blur: Boolean) {
        screens(blur) { CatalogDetailsScreen(catalogService, {}, {}, {}, {}, RouteState.Loaded(routes)) }
        // Back circle, title capsule, direction dock.
        audit("service-details-top", expect(blur, 3))
        compose.onNode(hasScrollAction()).performScrollToIndex(18)
        audit("service-details-scrolled", expect(blur, 3))
    }

    @Test fun serviceDetailsWithinBudget() { assumeBlur(); serviceDetails(true) }
    @Test fun serviceDetailsWithoutBlur() = serviceDetails(false)

    private fun stopArrivals(blur: Boolean) {
        val selection = SelectedServicio("E48", "Norte||Sur", listOf(1))
        val open = StopArrivals(catalogService.option.key(), routes[0].catalogId, 1, place, ServiceArrivals(selection,
            CachedService(selection.serviceKey(), arrivals.take(3), java.time.Instant.now()), ServiceStatus.Updated))
        screens(blur) { CatalogDetailsScreen(catalogService, {}, {}, {}, {}, RouteState.Loaded(routes), stopArrivals = open) }
        compose.onNodeWithTag("stop-arrivals").assertIsDisplayed()
        // Back circle, title capsule, and the sheet, a recorded large effect. The covered dock adds none.
        audit("stop-arrivals", expect(blur, 3), large = "stop-arrivals")
    }

    @Test fun stopArrivalsWithinBudget() { assumeBlur(); stopArrivals(true) }
    @Test fun stopArrivalsWithoutBlur() = stopArrivals(false)

    private fun placeDetails(blur: Boolean) {
        screens(blur) { CatalogDetailsScreen(CatalogEntry.Location(place), {}, {}, {}, {}) }
        // Back circle, title capsule, add-board panel.
        audit("place-details", expect(blur, 3))
    }

    @Test fun placeDetailsWithinBudget() { assumeBlur(); placeDetails(true) }
    @Test fun placeDetailsWithoutBlur() = placeDetails(false)

    private fun setup(blur: Boolean) {
        val picked = mutableStateOf<Place?>(null)
        screens(blur) {
            val chosen = picked.value
            if (chosen == null) SetupScreen("Estación", places, null, emptySet(), true, false, {}, {}, {}, {}, {})
            else SetupScreen("", emptyList(), chosen, setOf(chosen.servicios.first().key()), true, false, {}, {}, {}, {}, {})
        }
        audit("setup-place-top", expect(blur, 2))
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Estación 29"))
        audit("setup-place-scrolled", expect(blur, 2))
        compose.runOnIdle { picked.value = place }
        // Back circle, title capsule, save panel.
        audit("setup-services-top", expect(blur, 3))
        compose.onNode(hasScrollAction()).performScrollToIndex(8)
        audit("setup-services-scrolled", expect(blur, 3))
    }

    @Test fun setupWithinBudget() { assumeBlur(); setup(true) }
    @Test fun setupWithoutBlur() = setup(false)

    private fun settings(blur: Boolean) {
        val boards = List(8) { BoardView(board.copy(boardId = "$it", displayName = "Tablero $it")) }
        screens(blur) { SettingsScreen(AppSettings(), boards, false, {}, {}, onMove = { _, _ -> }, onBack = {},
            snackbarHostState = remember { SnackbarHostState() }) }
        audit("settings-top", expect(blur, 2))
        compose.onNode(hasScrollAction()).performScrollToIndex(6)
        audit("settings-scrolled", expect(blur, 2))
    }

    @Test fun settingsWithinBudget() { assumeBlur(); settings(true) }
    @Test fun settingsWithoutBlur() = settings(false)

    // Haze uses RenderEffect blur from API 31; older devices always render the solid state.
    private fun assumeBlur() = assumeTrue(Build.VERSION.SDK_INT >= 31)
}
