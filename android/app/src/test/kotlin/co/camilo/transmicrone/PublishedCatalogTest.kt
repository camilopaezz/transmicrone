package co.camilo.transmicrone

import co.camilo.transmicrone.data.catalog.PublishedCatalogRepository
import co.camilo.transmicrone.domain.Coordinates
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.zip.GZIPOutputStream

class PublishedCatalogTest {
    @get:Rule val directory = TemporaryFolder()

    private val bundledDate = "2026-10-02T04:51:04Z"
    private val publishedDate = "2026-11-11T18:00:42Z"
    private val version = "20261111T180040Z-43073559253-1"
    private val artifactPath = "/catalog/versions/$version/catalog.json.gz"
    private val cache: File get() = File(directory.root, "catalog.json.gz")

    @Test fun verifiedUpdateIsUsedOfflineOnNextStart() = runBlocking {
        MockWebServer().use { server ->
            val bytes = gzip(catalog(publishedDate, "Published"))
            server.enqueue(manifest(server, bytes))
            server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
            val running = repository(server)
            assertEquals("Bundled", running.place("paradero:123")?.name)

            running.checkForUpdate()

            assertTrue(bytes.contentEquals(cache.readBytes()))
            assertEquals("Bundled", running.place("paradero:123")?.name)
            val commit = requireNotNull(running.prepareLatest())
            assertEquals("Bundled", running.place("paradero:123")?.name)
            commit()
            assertEquals("Published", running.place("paradero:123")?.name)
            assertEquals(null, running.prepareLatest())
            assertEquals("/catalog/current.json", server.takeRequest().path)
            val request = server.takeRequest()
            assertEquals(artifactPath, request.path)
            assertEquals("transminuto-catalog/1.0", request.getHeader("User-Agent"))

            val restarted = repository(server, now = start.plus(Duration.ofHours(7)))
            assertEquals(publishedDate, restarted.generatedAt())
            assertEquals("Published", restarted.search("published").single().name)
            val service = restarted.explore("E48").services.single()
            assertEquals("12444", service.operatingHours.single().catalogId)
            assertEquals("123", restarted.routes(service.option).single().stops.single().code)

            server.enqueue(manifest(server, bytes))
            restarted.checkForUpdate()
            assertEquals(3, server.requestCount)
            assertEquals(null, restarted.prepareLatest())
        }
    }

    @Test fun successfulChecksAreThrottledButFailuresRetry() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            assertThrows(IOException::class.java) { repository(server).checkForUpdate() }

            server.enqueue(manifest(server, gzip(catalog(bundledDate, "Same")), bundledDate))
            repository(server).checkForUpdate()
            assertEquals(2, server.requestCount)

            repository(server, now = start.plus(Duration.ofHours(5))).checkForUpdate()
            assertEquals(2, server.requestCount)

            // A clock moved backwards does not suppress checks indefinitely.
            server.enqueue(manifest(server, gzip(catalog(bundledDate, "Same")), bundledDate))
            repository(server, now = start.minus(Duration.ofHours(1))).checkForUpdate()
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun brokenDownloadsKeepLastGoodCatalog() {
        MockWebServer().use { server ->
            val previous = gzip(catalog(publishedDate, "Previous"))
            cache.writeBytes(previous)
            val latest = "2026-11-18T00:00:00Z"
            val valid = gzip(catalog(latest, "New"))
            val invalid = listOf(
                valid.copyOf(valid.size - 1) to valid,
                valid.copyOf().apply { this[10] = (this[10].toInt() xor 1).toByte() } to valid,
                gzip(catalog(latest, "Invalid index", serviceIndex = 1)).let { it to it },
                gzip(catalog(latest, "Wrong schema").replace("\"schema_version\":1", "\"schema_version\":2")).let { it to it },
                previous to previous,
            )
            for ((body, declared) in invalid) {
                server.enqueue(manifest(server, declared, latest))
                server.enqueue(MockResponse().setBody(Buffer().write(body)))
                val repository = repository(server)
                assertThrows(IllegalArgumentException::class.java) { repository.checkForUpdate() }
                assertEquals(null, repository.prepareLatest())
                assertTrue(previous.contentEquals(cache.readBytes()))
                assertEquals("Previous", repository(server).place("paradero:123")?.name)
                assertFalse(File(directory.root, "catalog.json.gz.pending").exists())
            }
        }
    }

    @Test fun unsupportedManifestAndForeignArtifactAreRejectedBeforeDownload() {
        MockWebServer().use { server ->
            val bytes = gzip(catalog(publishedDate, "Published"))
            server.enqueue(manifest(server, bytes, schema = 2))
            server.enqueue(manifest(server, bytes, url = "https://example.com$artifactPath"))

            repeat(2) {
                assertThrows(IllegalArgumentException::class.java) { repository(server).checkForUpdate() }
            }
            assertEquals(2, server.requestCount)
            assertFalse(cache.exists())
        }
    }

    @Test fun unavailablePublisherAndCorruptCacheLeaveTheBundleUsable() {
        MockWebServer().use { server ->
            cache.writeText("invalid gzip")
            server.enqueue(MockResponse().setResponseCode(503))

            val repository = repository(server)
            assertThrows(IOException::class.java) { repository.checkForUpdate() }
            assertEquals("Bundled", repository.place("paradero:123")?.name)
        }
    }

    @Test fun nearbyFallsBackToPackagedPositionsWhenTheDownloadHasNone() = runBlocking {
        MockWebServer().use { server ->
            val positioned = { name: String, date: String, lat: Double ->
                catalog(date, name).replace("\"query_paradero\"", "\"lat\":$lat,\"lon\":-74.08,\"query_paradero\"")
            }
            var bundledReads = 0
            fun open() = PublishedCatalogRepository(
                openBundled = { bundledReads++; positioned("Bundled", bundledDate, 4.60).byteInputStream() },
                cache = cache, catalogUrl = server.url("/catalog/"), now = { start },
            )
            val origin = Coordinates(4.60, -74.08)

            cache.writeBytes(gzip(catalog(publishedDate, "Published")))
            val old = open().nearby(origin, 500.0).stops.single()
            assertEquals("Published", old.place.name)
            assertEquals(0.0, old.meters, 0.1)

            // A download with its own positions uses them and never parses the packaged ones.
            cache.writeBytes(gzip(positioned("Published", publishedDate, 4.601)))
            val current = open()
            current.place("paradero:123")
            bundledReads = 0
            assertEquals(111.0, current.nearby(origin, 500.0).stops.single().meters, 1.0)
            assertEquals(0, bundledReads)
        }
    }

    @Test fun stationsGetPackagedPositionsWhenTheDownloadHasNone() = runBlocking {
        MockWebServer().use { server ->
            fun stations(date: String, name: String, position: String) = catalog(date, name)
                .replace("\"place_id\":\"paradero:123\",\"kind\":\"paradero\"", "\"place_id\":\"estacion:TM0101\",\"kind\":\"estacion\"$position")
            cache.writeBytes(gzip(stations(publishedDate, "Published", "")))
            val repository = PublishedCatalogRepository(
                openBundled = { stations(bundledDate, "Bundled", ",\"lat\":4.65,\"lon\":-74.08").byteInputStream() },
                cache = cache, catalogUrl = server.url("/catalog/"), now = { start },
            )
            // About 5.6 km away, far outside the radius for stops.
            val station = repository.nearby(Coordinates(4.60, -74.08), 1_500.0).stations.single()
            assertEquals("Published", station.place.name)
            assertEquals(5_560.0, station.meters, 5.0)
        }
    }

    @Test fun newerBundleTakesPrecedenceOverAnOlderCacheAndManifest() {
        MockWebServer().use { server ->
            val oldDate = "2026-09-30T00:00:00Z"
            val bytes = gzip(catalog(oldDate, "Old"))
            cache.writeBytes(bytes)
            server.enqueue(manifest(server, bytes, oldDate))

            val repository = repository(server)
            repository.checkForUpdate()
            assertEquals("Bundled", repository.place("paradero:123")?.name)
            assertEquals(1, server.requestCount)
        }
    }

    private val start = Instant.parse("2026-11-20T12:00:00Z")

    private fun repository(server: MockWebServer, now: Instant = start) = PublishedCatalogRepository(
        openBundled = { catalog(bundledDate, "Bundled").byteInputStream() },
        cache = cache,
        catalogUrl = server.url("/catalog/"),
        now = { now },
    )

    private fun catalog(date: String, name: String, serviceIndex: Int = 0) = """
        {"schema_version":1,"generated_at":"$date",
         "servicios":[{"painted":"E48","destino":"CAD","route_ids":[7]}],
         "places":[{"place_id":"paradero:123","kind":"paradero","name":"$name","fold":"${name.lowercase()}",
                    "query_paradero":"123","servicio_indices":[$serviceIndex]}],
         "service_hours":[{"catalog_id":"12444","painted":"E48","destino":"CAD"}],
         "service_routes":[{"catalog_id":"12444","painted":"E48","destino":"CAD",
                            "stops":[{"code":"123","name":"$name"}]}]}
    """.trimIndent()

    private fun manifest(
        server: MockWebServer,
        bytes: ByteArray,
        date: String = publishedDate,
        schema: Int = 1,
        url: String = server.url(artifactPath).toString(),
    ): MockResponse {
        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        return MockResponse().setBody("""
            {"schema_version":$schema,"catalog_schema_version":1,"generated_at":"$date","version":"$version",
             "checked_at":"2026-11-11T18:00:40.872840+00:00",
             "catalog":{"url":"$url","bytes":${bytes.size},"sha256":"$sha256"}}
        """.trimIndent())
    }

    private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { bytes ->
        GZIPOutputStream(bytes).use { it.write(text.toByteArray()) }
    }.toByteArray()
}
