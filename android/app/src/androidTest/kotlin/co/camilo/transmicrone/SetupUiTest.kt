package co.camilo.transmicrone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.domain.BoardWindow
import co.camilo.transmicrone.domain.Place
import co.camilo.transmicrone.domain.PlaceKind
import co.camilo.transmicrone.domain.ServicioOption
import co.camilo.transmicrone.ui.key
import co.camilo.transmicrone.ui.setup.SetupScreen
import co.camilo.transmicrone.ui.theme.TransmicroneTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalTime

class SetupUiTest {
    @get:Rule val compose = createComposeRule()

    private val service = ServicioOption("E48", "CAD", listOf(13266), null)
    private val place = Place("estacion:TM0101", PlaceKind.ESTACION, "León XIII", "leon xiii", "Soacha", "TM0101", listOf(service))

    @Test
    fun editBackExitsAndChangeOpensPlaceSearch() {
        var changed = 0
        var exited = false
        val selected = setOf(service.key())
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("leon", listOf(place), place, selected, true, false,
                    onQuery = {}, onPick = {}, onToggle = {}, onSave = {},
                    onBack = { exited = true }, isEditing = true,
                    onChangePlace = { changed++ })
            }
        }
        compose.onNodeWithText("Editar tablero").assertIsDisplayed()
        compose.onNodeWithText("Cambiar").performClick()
        compose.onNodeWithContentDescription("Atrás").performClick()
        compose.runOnIdle {
            assertEquals(1, changed)
            assertTrue(exited)
        }
        compose.onNodeWithText("1 servicio seleccionado").assertIsDisplayed()
        compose.onNodeWithText("Guardar tablero").assertIsEnabled()
    }

    @Test
    fun serviceIsOneAccessibleToggleAndDisabledSaveExplainsSelection() {
        val selected = mutableStateOf(emptySet<String>())
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("", emptyList(), place, selected.value, true, false,
                    onQuery = {}, onPick = {}, onToggle = { selected.value = setOf(it) },
                    onSave = {}, onBack = {})
            }
        }
        compose.onNodeWithText("Elige al menos un servicio.").assertIsDisplayed()
        compose.onNodeWithText("Guardar tablero").assertIsNotEnabled()
        // The service and the board's time window are one toggle each.
        compose.onAllNodes(isToggleable(), useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText("CAD").performClick()
        compose.onNodeWithText("1 servicio seleccionado").assertIsDisplayed()
        compose.onNodeWithText("Guardar tablero").assertIsEnabled()
    }

    @Test
    fun timeWindowShowsItsTimesOnceEnabledAndClearsWhenDisabled() {
        val window = mutableStateOf<BoardWindow?>(null)
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("", emptyList(), place, setOf(service.key()), true, false,
                    onQuery = {}, onPick = {}, onToggle = {}, onSave = {}, onBack = {},
                    window = window.value, onWindow = { window.value = it })
            }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Mostrar a cierta hora"))
        compose.onNodeWithText("Desde").assertDoesNotExist()
        compose.onNodeWithText("Mostrar a cierta hora").performClick()
        compose.runOnIdle {
            assertEquals(BoardWindow(LocalTime.of(6, 0), LocalTime.of(9, 0)), window.value)
            window.value = BoardWindow(LocalTime.of(22, 0), LocalTime.of(1, 0))
        }
        compose.onNodeWithText("Del día siguiente").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Listo").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(BoardWindow(LocalTime.of(22, 0), LocalTime.of(1, 0)), window.value) }
        compose.onNodeWithText("Mostrar a cierta hora").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(null, window.value) }
        compose.onNodeWithText("Hasta").assertDoesNotExist()
    }

    @Test
    fun timePickerStaysOpenWhenRotatingScrollsItsRowAway() {
        val height = mutableStateOf(2000.dp)
        val window = BoardWindow(LocalTime.of(6, 0), LocalTime.of(10, 0))
        compose.setContent {
            TransmicroneTheme {
                Box(Modifier.heightIn(max = height.value)) {
                    SetupScreen("", emptyList(), place, setOf(service.key()), true, false,
                        onQuery = {}, onPick = {}, onToggle = {}, onSave = {}, onBack = {}, window = window)
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("Hasta"))
        compose.onNodeWithText("Hasta").performClick()
        compose.onNodeWithText("Listo").assertIsDisplayed()
        compose.runOnIdle { height.value = 240.dp }
        list.performScrollToIndex(0)
        compose.onNodeWithText("Mostrar a cierta hora").assertDoesNotExist()
        compose.onNodeWithText("Listo").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Listo").assertDoesNotExist()
    }

    @Test
    fun editingShowsInitialSelectionsFirstWithoutReorderingOnToggle() {
        val laterService = ServicioOption("K43", "Portal Norte", listOf(13267), null)
        val editingPlace = place.copy(servicios = listOf(service, laterService))
        val selected = mutableStateOf(setOf(laterService.key()))
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("", emptyList(), editingPlace, selected.value, true, false,
                    onQuery = {}, onPick = {},
                    onToggle = { key -> selected.value = if (key in selected.value) selected.value - key else selected.value + key },
                    onSave = {}, onBack = {}, isEditing = true)
            }
        }
        fun assertSelectedServiceStayedFirst() {
            val first = compose.onNodeWithText("Portal Norte").fetchSemanticsNode().boundsInRoot.top
            val second = compose.onNodeWithText("CAD").fetchSemanticsNode().boundsInRoot.top
            assertTrue("The initially selected service should stay before CAD", first < second)
        }
        assertSelectedServiceStayedFirst()
        compose.onNodeWithText("Portal Norte").performClick()
        assertSelectedServiceStayedFirst()
        compose.onNodeWithText("CAD").performClick()
        assertSelectedServiceStayedFirst()
    }

    @Test
    fun stopsSharingNameAndAddressShowDistinctCodes() {
        val first = place.copy(placeId = "paradero:167B02", kind = PlaceKind.PARADERO,
            name = "Uniagraria", disambiguator = "AC 170 - KR 54A", queryParadero = "167B02")
        val second = first.copy(placeId = "paradero:167A02", queryParadero = "167A02")
        var picked: Place? = null
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("uniagraria", listOf(first, second), null, emptySet(), true, false,
                    onQuery = {}, onPick = { picked = it }, onToggle = {}, onSave = {}, onBack = {})
            }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(androidx.compose.ui.test.hasText("Código 167B02", substring = true))
        compose.onNodeWithText("Código 167B02", substring = true).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(androidx.compose.ui.test.hasText("Código 167A02", substring = true))
        compose.onNodeWithText("Código 167A02", substring = true).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(second, picked) }
    }

    @Test
    fun searchResultsRemainReachableAtDoubleFontScale() {
        var picked: Place? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                TransmicroneTheme {
                    SetupScreen("leon", listOf(place), null, emptySet(), true, false,
                        onQuery = {}, onPick = { picked = it }, onToggle = {}, onSave = {}, onBack = {})
                }
            }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(androidx.compose.ui.test.hasText("León XIII"))
        compose.onNodeWithText("León XIII").performClick()
        compose.runOnIdle { assertEquals(place, picked) }
    }

    @Test
    fun longServiceListsFilterByCodeOrDestinationAndKeepHiddenSelections() {
        val fillers = (1..12).map { ServicioOption("16-$it", "Barrio $it", listOf(20000 + it), null) }
        val k86 = ServicioOption("K86", "Aeropuerto", listOf(13300), null)
        val longPlace = place.copy(servicios = listOf(service) + fillers + k86)
        val selected = setOf(service.key())
        compose.setContent {
            TransmicroneTheme {
                SetupScreen("", emptyList(), longPlace, selected, true, false,
                    onQuery = {}, onPick = {}, onToggle = {}, onSave = {}, onBack = {})
            }
        }
        compose.onNodeWithText("Agregar tablero").assertDoesNotExist()
        compose.onNodeWithContentDescription("Servicio o destino").performTextInput("aero")
        compose.onNodeWithText("1 de 14 servicios").assertIsDisplayed()
        compose.onNodeWithText("Aeropuerto").assertIsDisplayed()
        compose.onNodeWithText("Barrio 1").assertDoesNotExist()
        compose.onNodeWithText("1 seleccionado no aparece en la búsqueda").assertIsDisplayed()
        compose.onNodeWithText("Ver todos").performClick()
        compose.onNodeWithText("¿Qué servicios tomas?").assertIsDisplayed()

        compose.onNodeWithContentDescription("Servicio o destino").performTextInput("zzz")
        compose.onNodeWithText("Ningún servicio coincide con «zzz».").assertIsDisplayed()
    }
}
