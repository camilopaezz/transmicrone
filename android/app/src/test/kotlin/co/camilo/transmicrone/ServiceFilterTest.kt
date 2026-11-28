package co.camilo.transmicrone

import co.camilo.transmicrone.domain.ServiceFilter
import co.camilo.transmicrone.domain.ServicioOption
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceFilterTest {
    private fun s(painted: String, destino: String) = ServicioOption(painted, destino, emptyList(), null)

    private val dorado = listOf(
        s("1", "Universidades"),
        s("16-3", "Álamos"),
        s("16-14", "Aeropuerto"),
        s("K16", "PElDorado"),
        s("M86", "KR 7 CLL 107A"),
        s("M86-K86", "K86 Aeropuerto El Dorado"),
        s("K86", "Aeropuerto || Portal ElDorado"),
        s("S43", "San Mateo"),
    )

    private fun codes(query: String) = ServiceFilter.filter(dorado, query).map { it.painted }

    @Test
    fun blankQueryKeepsEveryServiceInOrder() {
        assertEquals(dorado, ServiceFilter.filter(dorado, "  "))
    }

    @Test
    fun codePrefixIgnoresCaseAndFindsCompoundParts() {
        assertEquals(listOf("M86-K86", "K86"), codes("k8"))
    }

    @Test
    fun exactCodeRanksFirst() {
        assertEquals(listOf("K86", "M86-K86"), codes("K86"))
    }

    @Test
    fun hyphensAndSpacesAreOptional() {
        assertEquals(listOf("16-3"), codes("163"))
        assertEquals(listOf("16-3"), codes("16 3"))
        assertEquals(listOf("16-3"), codes("16-3"))
        assertEquals(listOf("M86", "M86-K86"), codes("M 86"))
        assertEquals(listOf("M86-K86"), codes("M86 K8"))
    }

    @Test
    fun destinationWordsMatchWithoutAccents() {
        assertEquals(listOf("16-3"), codes("alamos"))
        assertEquals(listOf("16-14", "M86-K86", "K86"), codes("aero"))
    }

    @Test
    fun everyWordMustMatch() {
        assertEquals(listOf("M86-K86"), codes("aero dorado"))
        assertEquals(emptyList<String>(), codes("k86 mateo"))
    }

    @Test
    fun codeMatchesComeBeforeDestinationMatches() {
        assertEquals(listOf("1", "16-3", "16-14", "M86"), codes("1"))
    }
}
