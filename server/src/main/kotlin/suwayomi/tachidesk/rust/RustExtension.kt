package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import suwayomi.tachidesk.manga.impl.util.source.GetSource
import suwayomi.tachidesk.manga.model.dataclass.ContentWarning
import suwayomi.tachidesk.manga.model.table.ExtensionTable
import suwayomi.tachidesk.manga.model.table.SourceTable

/** Extensions that run in the source-rs service. They have their own package and source ids, and never a JAR. */
object RustExtension {
    /** Offers every ported extension for installation. Rows without a store are left alone by the store refresh. */
    fun register(serviceUrl: String? = System.getenv("SOURCE_RS_URL")) {
        if (serviceUrl.isNullOrBlank()) return
        transaction {
            RustSource.all().filter { row(it.pkgName) == null }.forEach { source ->
                ExtensionTable.insert {
                    it[name] = source.name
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
    }

    /** Returns false when [pkgName] is not a Rust extension. */
    fun install(pkgName: String): Boolean {
        val source = RustSource.all().find { it.pkgName == pkgName } ?: return false
        transaction {
            val extension = checkNotNull(row(pkgName)) { "Could not find extension for $pkgName" }
            check(!extension[ExtensionTable.isInstalled]) { "Extension \"$pkgName\" already installed" }

            SourceTable.insert {
                it[id] = source.id
                it[name] = source.name
                it[lang] = source.lang
                it[this.extension] = extension[ExtensionTable.id]
                it[contentWarning] = extension[ExtensionTable.contentWarning]
            }
            ExtensionTable.update({ ExtensionTable.pkgName eq pkgName }) { it[isInstalled] = true }
        }
        return true
    }

    /** Returns false when [pkgName] is not a Rust extension. */
    fun uninstall(pkgName: String): Boolean {
        val source = RustSource.all().find { it.pkgName == pkgName } ?: return false
        transaction {
            SourceTable.deleteWhere { SourceTable.id eq source.id }
            ExtensionTable.update({ ExtensionTable.pkgName eq pkgName }) { it[isInstalled] = false }
        }
        GetSource.unregisterSource(source.id)
        return true
    }

    private fun row(pkgName: String): ResultRow? =
        ExtensionTable.selectAll().where { ExtensionTable.pkgName eq pkgName }.firstOrNull()
}
