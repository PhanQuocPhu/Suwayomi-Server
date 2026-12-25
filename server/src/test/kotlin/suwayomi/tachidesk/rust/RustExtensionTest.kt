package suwayomi.tachidesk.rust

import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import suwayomi.tachidesk.manga.impl.extension.Extension
import suwayomi.tachidesk.manga.impl.util.source.GetSource
import suwayomi.tachidesk.manga.model.table.ExtensionTable
import suwayomi.tachidesk.manga.model.table.SourceTable
import suwayomi.tachidesk.test.ApplicationTest

class RustExtensionTest : ApplicationTest() {
    private val pkgNames = listOf("weebcentral-rust", "mangadex-rust")

    @AfterEach
    fun cleanUp() {
        pkgNames.forEach { Extension.uninstallExtension(it) }
        transaction { ExtensionTable.deleteWhere { pkgName inList pkgNames } }
    }

    private fun installed() =
        transaction {
            ExtensionTable
                .selectAll()
                .where { ExtensionTable.pkgName inList pkgNames }
                .associate { it[ExtensionTable.pkgName] to it[ExtensionTable.isInstalled] }
        }

    private fun sourceExists(id: Long) = transaction { SourceTable.selectAll().where { SourceTable.id eq id }.count() == 1L }

    @Test
    fun `is offered only when a service is configured, and registering again keeps the state`() {
        RustExtension.register(null)
        assertTrue(installed().isEmpty())

        RustExtension.register("http://service")
        assertEquals(pkgNames.associateWith { false }, installed())

        runBlocking { Extension.installExtension("mangadex-rust") }
        RustExtension.register("http://service")
        assertEquals(mapOf("weebcentral-rust" to false, "mangadex-rust" to true), installed())
    }

    @Test
    fun `installs and uninstalls without a JAR`() =
        runBlocking {
            RustExtension.register("http://service")

            RustSource.all().forEach { source ->
                Extension.installExtension(source.pkgName)
                assertTrue(sourceExists(source.id))
                assertTrue(GetSource.getSourceOrNull(source.id) is RustSource)

                Extension.uninstallExtension(source.pkgName)
                assertFalse(sourceExists(source.id))
                assertEquals(null, GetSource.getSourceOrNull(source.id))
            }
        }
}
