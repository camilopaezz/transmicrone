package co.camilo.transmicrone

import co.camilo.transmicrone.data.catalog.JsonCatalogRepository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Rider-style queries against the packaged catalog the app ships. */
class CatalogSearchTest {
    private val repo = JsonCatalogRepository(Json { ignoreUnknownKeys = true }, gzip = true) {
        File("src/main/assets/catalog.json.gz").inputStream()
    }

    private fun first(query: String) = runBlocking { repo.search(query).firstOrNull()?.placeId }

    @Test fun missingArticleFindsStationFirst() {
        assertEquals("estacion:TM0135", first("Portal Dorado"))
        assertEquals("estacion:TM0135", first("portal el dorado"))
        assertEquals("estacion:TM0135", first("PORTAL DORADO"))
        assertEquals("estacion:TM0135", runBlocking { repo.explore("portal dorado").places.first().placeId })
    }

    @Test fun wordsMatchInAnyOrderAndAcrossNameAndCorridor() {
        assertEquals("estacion:TM0135", first("dorado portal"))
        assertEquals("estacion:TM0135", first("portal dorado calle 26"))
    }

    @Test fun articlesAndJoinedWordsAreInterchangeable() {
        assertEquals("estacion:TM0087", first("portal americas"))
        assertTrue(runBlocking { repo.search("portal de las americas") }.any { it.placeId == "estacion:TM0087" })
        // `Eldorado` stops and `El Dorado` station both answer either spelling.
        val joined = runBlocking { repo.search("portal eldorado").map { it.name } }
        assertTrue(joined.any { it.startsWith("Portal El Dorado") })
        assertTrue(joined.contains("Portal Eldorado"))
    }

    @Test fun abbreviationsMatchFullWords() {
        assertTrue(runBlocking { repo.search("avenida el dorado") }.any { it.placeId == "estacion:TM0066" })
        assertEquals("CL 72 Bis", runBlocking { repo.search("carrera 7 calle 72") }.first().disambiguator?.substringAfter(" - "))
        assertTrue(runBlocking { repo.search("centro comercial nuestro bogota") }.any { it.placeId == "estacion:TM0135" })
        assertEquals("AV. 1 Mayo", runBlocking { repo.search("primero de mayo") }.first().name)
    }

    @Test fun typosStillFindStation() {
        assertEquals("estacion:TM0135", first("protal dorado"))
        assertEquals("estacion:TM0135", first("portal dorao"))
        assertTrue(runBlocking { repo.search("ricuarte") }.any { it.name.startsWith("Ricaurte") })
        assertTrue(runBlocking { repo.search("aeropuerto el dorado") }.any { it.name == "Aeropueto el Dorado" })
    }

    @Test fun exactTextStillRanksAboveWordMatches() {
        // Stops named exactly `Portal Eldorado` stay ahead of the word match on the station.
        val names = runBlocking { repo.search("portal eldorado").map { it.name } }
        assertEquals("Portal Eldorado", names.first())
        assertTrue(runBlocking { repo.search("zzqqxx") }.isEmpty())
    }

    @Test fun finishedNumbersKeepTheirValue() {
        // `72` must not answer both `7` and `72`.
        for ((query, wrong) in listOf(
            "carrera 7 calle 72" to "CL 72 – KR 81A",
            "calle 72 carrera 7" to "CL 72 – KR 81A",
            "carrera 7a calle 7" to "CL 106 - KR 7A",
        )) {
            val places = runBlocking { repo.search(query, limit = Int.MAX_VALUE) }
            assertTrue(query, places.none { it.disambiguator == wrong })
        }
        assertTrue(runBlocking { repo.search("kr 7a cl 106") }.any { it.disambiguator == "CL 106 - KR 7A" })
        // The last number may still be incomplete.
        assertTrue(runBlocking { repo.search("calle 2") }.any { it.disambiguator.orEmpty().contains("26") })
    }

    @Test fun codesDoNotMatchAcrossNeighbouringWords() {
        // `KR 3C E 489A13` must not answer the service code `E48`.
        assertTrue(runBlocking { repo.explore("e48").places }.isEmpty())
    }

    @Test fun servicesMatchDestinationWords() {
        val services = runBlocking { repo.explore("portal dorado").services }
        // Destinations named after the portal come before ones that only mention both words apart.
        val first = services.first().option.destino.split("||").map { it.trim() }
        assertTrue(first.toString(), first.any { it.startsWith("Portal El") || it.startsWith("Portal Eldorado") })
    }
}
