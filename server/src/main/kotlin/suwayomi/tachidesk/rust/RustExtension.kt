package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import suwayomi.tachidesk.graphql.types.KotlinExtensionMode
import suwayomi.tachidesk.manga.impl.util.source.GetSource
import suwayomi.tachidesk.manga.model.dataclass.ContentWarning
import suwayomi.tachidesk.manga.model.table.ExtensionTable
import suwayomi.tachidesk.manga.model.table.SourceTable

/**
 * Extensions that run in the source-rs service.
 *
 * A port has the source id of the JAR extension it replaces, so both share one library. There can only be one source row
 * per id. It belongs to the JAR extension while that is installed, and to the port otherwise.
 */
object RustExtension {
    /** Offers every ported extension for installation. Rows without a store are left alone by the store refresh. */
    fun register(serviceUrl: String? = System.getenv("SOURCE_RS_URL")) {
        if (serviceUrl.isNullOrBlank()) return
        transaction {
            RustSource.all().filter { row(it.pkgName) == null }.forEach { source ->
                ExtensionTable.insert {
                    it[name] = source.extensionName
                    it[pkgName] = source.pkgName
                    it[iconUrl] = source.iconUrl
                    it[versionName] = "0.1.0"
                    it[versionCode] = 1
                    it[extensionLib] = "rust"
                    it[lang] = source.lang
                    it[contentWarning] = ContentWarning.MIXED.ordinal
                }
            }
        }
        claimSources()
    }

    /** Returns false when [pkgName] is not a Rust extension. */
    fun install(pkgName: String): Boolean {
        val source = RustSource.all().find { it.pkgName == pkgName } ?: return false
        transaction {
            val extension = checkNotNull(row(pkgName)) { "Could not find extension for $pkgName" }
            check(!extension[ExtensionTable.isInstalled]) { "Extension \"$pkgName\" already installed" }

            ExtensionTable.update({ ExtensionTable.pkgName eq pkgName }) { it[isInstalled] = true }
            claimSources()
        }
        GetSource.unregisterSource(source.id)
        return true
    }

    /** Returns false when [pkgName] is not a Rust extension. */
    fun uninstall(pkgName: String): Boolean {
        val source = RustSource.all().find { it.pkgName == pkgName } ?: return false
        transaction {
            val extension = row(pkgName) ?: return@transaction
            SourceTable.deleteWhere { SourceTable.extension eq extension[ExtensionTable.id] }
            ExtensionTable.update({ ExtensionTable.pkgName eq pkgName }) { it[isInstalled] = false }
        }
        GetSource.unregisterSource(source.id)
        return true
    }

    /** The port that runs this source, or null when the JAR extension does. */
    fun sourceToRun(sourceId: Long): RustSource? {
        val source = RustSource.find(sourceId) ?: return null
        val isInstalled = transaction { row(source.pkgName)?.get(ExtensionTable.isInstalled) } ?: false
        if (!isInstalled) return null
        return source.takeUnless { KotlinExtensions.mode == KotlinExtensionMode.ON && KotlinExtensions.has(sourceId) }
    }

    /** Gives the installed ports their source row where no JAR extension has it. Call it after uninstalling one. */
    fun claimSources() =
        transaction {
            RustSource.all().forEach { source ->
                val extension = row(source.pkgName)?.takeIf { it[ExtensionTable.isInstalled] } ?: return@forEach
                val extensionId = extension[ExtensionTable.id]
                // Ports used to have an id of their own.
                SourceTable.deleteWhere { (SourceTable.extension eq extensionId) and (id neq source.id) }
                if (SourceTable.selectAll().where { SourceTable.id eq source.id }.empty()) {
                    SourceTable.insert {
                        it[id] = source.id
                        it[name] = source.name
                        it[lang] = source.lang
                        it[this.extension] = extensionId
                        it[contentWarning] = extension[ExtensionTable.contentWarning]
                    }
                }
            }
        }

    /** Makes room for the source rows of a JAR extension that is being installed. */
    fun handOverSources(sourceIds: Collection<Long>) {
        val ported = RustSource.all().filter { it.id in sourceIds }
        transaction {
            ported.forEach { source ->
                val extension = row(source.pkgName) ?: return@forEach
                SourceTable.deleteWhere { (SourceTable.id eq source.id) and (this.extension eq extension[ExtensionTable.id]) }
            }
        }
        ported.forEach { GetSource.unregisterSource(it.id) }
    }

    private fun row(pkgName: String): ResultRow? =
        ExtensionTable.selectAll().where { ExtensionTable.pkgName eq pkgName }.firstOrNull()
}
