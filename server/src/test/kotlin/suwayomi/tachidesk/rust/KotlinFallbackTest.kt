package suwayomi.tachidesk.rust

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import suwayomi.tachidesk.graphql.types.KotlinExtensionMode
import suwayomi.tachidesk.manga.impl.extension.Extension
import suwayomi.tachidesk.manga.impl.util.PackageTools
import suwayomi.tachidesk.manga.impl.util.source.GetSource
import suwayomi.tachidesk.manga.model.table.ExtensionTable
import suwayomi.tachidesk.manga.model.table.SourceTable
import suwayomi.tachidesk.server.serverConfig
import suwayomi.tachidesk.test.ApplicationTest
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Stands in for the class inside the JAR extension. The JAR loader finds it on the class path of the tests. */
class FakeJarSource : HttpSource() {
    override val name = "Weeb Central"
    override val lang = "en"
    override val baseUrl = "https://weebcentral.com"
    override val supportsLatest = true

    override suspend fun getPageList(chapter: SChapter) = listOf(Page(0, imageUrl = "from-kotlin"))

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ) = SMangaUpdate(manga, listOf(SChapter.create().apply { url = "from-kotlin" }))
}

class KotlinFallbackTest : ApplicationTest() {
    private val chapter = SChapter.create().apply { url = "/chapters/C" }

    @BeforeEach
    fun installPort() {
        RustExtension.register("http://service")
        runBlocking { Extension.installExtension(PORT) }
    }

    @AfterEach
    fun cleanUp() {
        serverConfig.kotlinExtensionMode.value = KotlinExtensionMode.ON_DEMAND
        KotlinExtensions.onModeChange()
        Extension.uninstallExtension(PORT)
        transaction {
            SourceTable.deleteWhere { id eq ID }
            ExtensionTable.deleteWhere { pkgName inList listOf(PORT, "mangadex-rust", JAR) }
        }
    }

    /** What installing the JAR extension leaves in the database. */
    private fun installJar() {
        RustExtension.handOverSources(listOf(ID))
        transaction {
            val extension =
                ExtensionTable.insertAndGetId {
                    it[name] = "Weeb Central"
                    it[pkgName] = JAR
                    it[apkName] = "fake.apk"
                    it[classFQName] = FakeJarSource::class.java.name
                    it[versionName] = "1.6.1"
                    it[versionCode] = 1
                    it[extensionLib] = "1.6"
                    it[lang] = "en"
                    it[isInstalled] = true
                }
            SourceTable.insert {
                it[id] = ID
                it[name] = "Weeb Central"
                it[lang] = "en"
                it[SourceTable.extension] = extension.value
            }
        }
    }

    private fun isJarLoaded() = PackageTools.jarLoaderMap.keys.any { it.endsWith("fake.jar") }

    private fun source() = runBlocking { GetSource.getSourceOrNull(ID) }

    /** The tests may run where SOURCE_RS_URL points at a real service. */
    private fun failingPort() = RustSource.find(ID, serviceUrl = null)!!

    private fun ownerOfSource() =
        transaction {
            (SourceTable innerJoin ExtensionTable)
                .selectAll()
                .where { SourceTable.id eq ID }
                .map { it[ExtensionTable.pkgName] }
        }

    @Test
    fun `updates and page lists come from the JAR extension when the port fails`() =
        runBlocking {
            installJar()
            assertTrue(source() is RustSource)
            assertTrue(!isJarLoaded(), "loaded before it is needed")
            val source = failingPort()

            assertEquals("from-kotlin", source.getPageList(chapter).single().imageUrl)
            val update = source.getMangaUpdate(SManga.create().apply { url = "/series/A" }, emptyList(), true, true)
            assertEquals("from-kotlin", update.chapters.single().url)
            assertTrue(isJarLoaded())
        }

    @Test
    fun `the reason of the port stays when there is nothing to fall back to`() {
        val withoutJar = assertThrows<IllegalStateException> { runBlocking { failingPort().getPageList(chapter) } }
        assertTrue(withoutJar.message!!.contains("SOURCE_RS_URL"))

        installJar()
        serverConfig.kotlinExtensionMode.value = KotlinExtensionMode.OFF
        val turnedOff = assertThrows<IllegalStateException> { runBlocking { failingPort().getPageList(chapter) } }
        assertTrue(turnedOff.message!!.contains("SOURCE_RS_URL"))
        assertTrue(!isJarLoaded())
    }

    @Test
    fun `the mode picks which version runs`() {
        installJar()

        serverConfig.kotlinExtensionMode.value = KotlinExtensionMode.ON
        KotlinExtensions.onModeChange()
        assertEquals("FakeJarSource", source()!!.javaClass.simpleName)

        serverConfig.kotlinExtensionMode.value = KotlinExtensionMode.OFF
        KotlinExtensions.onModeChange()
        assertTrue(source() is RustSource)
        assertTrue(!isJarLoaded())

        Extension.uninstallExtension(PORT)
        assertNull(source(), "no JAR may run without a port")
    }

    @Test
    fun `the source stays while one of the two extensions is installed`() {
        assertEquals(listOf(PORT), ownerOfSource())

        installJar()
        assertEquals(listOf(JAR), ownerOfSource())

        Extension.uninstallExtension(JAR)
        assertEquals(listOf(PORT), ownerOfSource())
        assertTrue(source() is RustSource)

        installJar()
        Extension.uninstallExtension(PORT)
        assertEquals(listOf(JAR), ownerOfSource())
        assertEquals("FakeJarSource", source()!!.javaClass.simpleName)
    }

    @Test
    fun `a source row with the id ports used to have is replaced`() {
        transaction {
            val extension = ExtensionTable.selectAll().where { ExtensionTable.pkgName eq PORT }.first()[ExtensionTable.id]
            SourceTable.deleteWhere { id eq ID }
            SourceTable.insert {
                it[id] = 3527942443229503815
                it[name] = "Weeb Central (Rust)"
                it[lang] = "en"
                it[SourceTable.extension] = extension
            }
        }

        RustExtension.register("http://service")

        assertEquals(listOf(PORT), ownerOfSource())
        assertEquals(0, transaction { SourceTable.selectAll().where { SourceTable.id eq 3527942443229503815 }.count() })
    }

    @Test
    fun `an idle JAR extension is unloaded, one in use is not`() =
        runBlocking {
            installJar()
            val fallback = KotlinFallback(ID, idleTime = 50.milliseconds)
            val finish = CompletableDeferred<Unit>()
            val fail: suspend () -> String = { throw IOException("port") }

            val longCall =
                async {
                    fallback.run("a", fail) {
                        finish.await()
                        "done"
                    }
                }
            assertEquals("short", fallback.run("b", fail) { "short" })
            delay(300)
            assertTrue(isJarLoaded())

            finish.complete(Unit)
            assertEquals("done", longCall.await())
            withTimeout(5.seconds) { while (isJarLoaded()) delay(20) }

            assertEquals("again", fallback.run("c", fail) { "again" })
            assertTrue(isJarLoaded())
        }

    companion object {
        private const val PORT = "weebcentral-rust"
        private const val JAR = "eu.kanade.tachiyomi.extension.en.weebcentral"
        private const val ID = 2131019126180322627L
    }
}
