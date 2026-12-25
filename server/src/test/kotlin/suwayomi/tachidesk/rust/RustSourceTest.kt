package suwayomi.tachidesk.rust

import com.sun.net.httpserver.HttpServer
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.sourcePreferences
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import suwayomi.tachidesk.manga.impl.Source
import suwayomi.tachidesk.manga.impl.util.source.GetSource
import suwayomi.tachidesk.test.ApplicationTest
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress

class RustSourceTest : ApplicationTest() {
    private val requests = mutableListOf<String>()
    private val replies = mutableMapOf<String, Pair<Int, String>>()
    private val service =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                requests += exchange.requestURI.toString()
                val (code, body) = replies[exchange.requestURI.path.substringAfterLast('/')] ?: (404 to "")
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
    private val source = RustSource.all("http://127.0.0.1:${service.address.port}").first { it.pkgName == "weebcentral-rust" }

    @AfterEach
    fun stop() = service.stop(0)

    @Test
    fun `has the id and name of the JAR extension, so it shares its library and download folder`() {
        val port = RustSource.find(JAR_WEEB_CENTRAL_ID)!!

        assertEquals("weebcentral-rust", port.pkgName)
        assertEquals("Weeb Central (EN)", port.toString())
    }

    @Test
    fun `without a service it fails with the reason instead of falling back`() {
        listOf(null, "").forEach { serviceUrl ->
            val source = RustSource.all(serviceUrl).first()
            val error = assertThrows<IllegalStateException> { runBlocking { source.getPopularManga(1) } }
            assertTrue(error.message!!.contains("SOURCE_RS_URL"))
        }
    }

    @Test
    fun `search stores urls the way the extension does`() =
        runBlocking {
            replies["search"] =
                200 to """{"mangas":[{"url":"https://weebcentral.com/series/A/B","title":"T","thumbnail":null}],"has_next":true}"""

            val result = source.getSearchManga(2, "a&b", FilterList())

            assertEquals("/weebcentral/search?arg=a%26b&page=2", requests.single())
            assertEquals("/series/A/B", result.mangas.single().url)
            assertTrue(result.hasNextPage)
        }

    @Test
    fun `update maps details and chapters`() =
        runBlocking {
            replies["details"] =
                200 to
                """{"title":"T","author":"A","genres":["X","Y"],"status":"Hiatus","description":"D","thumbnail":null}"""
            replies["chapters"] =
                200 to
                """[{"url":"https://weebcentral.com/chapters/C","name":"S2 Chapter 1","uploaded_at":"1970-01-01T00:00:01Z","official":true,"number":7}]"""
            val manga = SManga.create().apply { url = "/series/A/B" }

            val update = source.getMangaUpdate(manga, emptyList(), fetchDetails = true, fetchChapters = true)

            assertEquals("/series/A/B", update.manga.url)
            assertEquals("X, Y", update.manga.genre)
            assertEquals(SManga.ON_HIATUS, update.manga.status)
            val chapter = update.chapters.single()
            assertEquals("/chapters/C", chapter.url)
            assertEquals(1000L, chapter.date_upload)
            assertEquals("Official", chapter.scanlator)
            assertEquals(7f, chapter.chapter_number)
        }

    @Test
    fun `service errors reach the user with their reason`() {
        replies["pages"] = 502 to "parse error: site changed"

        val error =
            assertThrows<IOException> {
                runBlocking { source.getPageList(SChapter.create().apply { url = "/chapters/C" }) }
            }

        assertTrue(error.message!!.contains("site changed"))
    }

    @Test
    fun `search sends only the filters the user changed`() =
        runBlocking {
            replies["filters"] = 200 to FILTERS
            replies["search"] = 200 to """{"mangas":[],"has_next":false}"""

            val untouched = source.getFilterList()
            source.getSearchManga(1, "", untouched)
            assertEquals(null, filtersOfLastRequest())

            val filters = source.getFilterList()
            (filters[0] as Filter.Select<*>).state = 0
            (filters[1] as Filter.Text).state = "a&b"
            ((filters[2] as Filter.Group<*>).state[1] as Filter.CheckBox).state = false
            ((filters[3] as Filter.Group<*>).state[0] as Filter.TriState).state = Filter.TriState.STATE_EXCLUDE
            ((filters[3] as Filter.Group<*>).state[1] as Filter.TriState).state = Filter.TriState.STATE_INCLUDE
            source.getSearchManga(1, "", filters)

            assertEquals(
                """[{"position":0,"selectState":0},{"position":1,"textState":"a&b"},""" +
                    """{"position":2,"groupChange":{"position":1,"checkBoxState":false}},""" +
                    """{"position":3,"groupChange":{"position":0,"triState":"EXCLUDE"}},""" +
                    """{"position":3,"groupChange":{"position":1,"triState":"INCLUDE"}}]""",
                filtersOfLastRequest(),
            )
        }

    @Test
    fun `filters start at their defaults even after a search changed them`() {
        replies["filters"] = 200 to FILTERS
        (source.getFilterList()[0] as Filter.Select<*>).state = 0

        val filters = source.getFilterList()

        assertEquals(listOf("Sort", "Author", "Status", "Tags"), filters.map { it.name })
        assertEquals(listOf("Best", "New"), (filters[0] as Filter.Select<*>).displayValues)
        assertEquals(1, filters[0].state)
        assertEquals(listOf(false, true), (filters[2] as Filter.Group<*>).state.map { (it as Filter.CheckBox).state })
    }

    @Test
    fun `a switch reaches the service once the user turns it on`() =
        runBlocking {
            replies["switches"] = 200 to """[{"key":"pref_clean_title","title":"Clean title","summary":"S","default":false}]"""
            replies["popular"] = 200 to """{"mangas":[],"has_next":false}"""
            GetSource.registerSource(source.id to source)
            try {
                val preference = Source.getSourcePreferencesRaw(source.id).single()
                assertEquals("Clean title", preference.title)
                assertEquals(false, preference.currentValue)
                source.getPopularManga(1)
                assertEquals("/weebcentral/popular?arg=&page=1", requests.last())

                Source.setSourcePreference(source.id, 0, "true")
                source.getPopularManga(1)
                assertEquals("/weebcentral/popular?arg=&page=1&pref=pref_clean_title", requests.last())

                preference.saveNewValue(false)
                source.getPopularManga(1)
                assertEquals("/weebcentral/popular?arg=&page=1", requests.last())
            } finally {
                (source as ConfigurableSource).sourcePreferences().edit().clear().commit()
                GetSource.unregisterSource(source.id)
            }
        }

    @Test
    fun `a manga without genres keeps those it had`() =
        runBlocking {
            replies["details"] =
                200 to """{"title":"T","author":"A","genres":[],"status":"","description":"","thumbnail":null}"""

            val update = source.getMangaUpdate(SManga.create().apply { url = "/series/A/B" }, emptyList(), true, false)

            assertNull(update.manga.genre)
        }

    private fun filtersOfLastRequest() = "http://service${requests.last()}".toHttpUrl().queryParameter("filters")

    companion object {
        /** Id of the Weeb Central JAR extension. Existing library entries point at it. */
        private const val JAR_WEEB_CENTRAL_ID = 2131019126180322627L

        private const val FILTERS =
            """[{"type":"Select","name":"Sort","options":["Best","New"],"state":1},{"type":"Text","name":"Author","state":""},""" +
                """{"type":"CheckGroup","name":"Status","options":["Ongoing","Complete"],"state":[false,true]},""" +
                """{"type":"TriGroup","name":"Tags","options":["Action","Drama"],"state":["IGNORE","IGNORE"]}]"""
    }
}
