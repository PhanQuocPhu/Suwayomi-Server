package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import suwayomi.tachidesk.graphql.types.KotlinExtensionMode
import suwayomi.tachidesk.manga.impl.util.PackageTools
import suwayomi.tachidesk.manga.impl.util.source.GetSource
import suwayomi.tachidesk.manga.model.table.ExtensionTable
import suwayomi.tachidesk.manga.model.table.SourceTable
import suwayomi.tachidesk.server.ApplicationDirs
import suwayomi.tachidesk.server.serverConfig
import uy.kohesive.injekt.injectLazy
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.div

/** Decides when the JAR extensions may run, by the setting `kotlinExtensionMode`. */
object KotlinExtensions {
    private val applicationDirs: ApplicationDirs by injectLazy()

    internal val mode get() = serverConfig.kotlinExtensionMode.value

    val areOff get() = mode == KotlinExtensionMode.OFF

    fun checkAllowed() = check(!areOff) { "Kotlin extensions are turned off (kotlinExtensionMode)" }

    /** Sources are picked again on their next use, and nothing keeps the loaded JARs in memory. */
    fun onModeChange() {
        GetSource.unregisterAllSources()
        // Not closed, as a download may still run code of a JAR. The garbage collector closes them.
        PackageTools.jarLoaderMap.clear()
    }

    /** Whether a JAR extension that has this source is installed. */
    internal fun has(sourceId: Long) = extensionOf(sourceId) != null

    /** The source from its JAR extension, or null when that is not installed. */
    internal suspend fun load(sourceId: Long): LoadedSource? {
        val extension = extensionOf(sourceId) ?: return null
        val jar = Path(applicationDirs.extensionsRoot) / (extension[ExtensionTable.apkName]!!.substringBefore(".apk") + ".jar")
        val source =
            when (val instance = PackageTools.loadExtensionSources(jar, extension[ExtensionTable.classFQName])) {
                is Source -> instance
                is SourceFactory -> instance.createSources().first { it.id == sourceId }
                else -> error("Unknown source class type! ${instance.javaClass}")
            }
        return LoadedSource(source, jar)
    }

    // An extension without an APK name is not a JAR extension.
    private fun extensionOf(sourceId: Long): ResultRow? =
        transaction {
            (SourceTable innerJoin ExtensionTable)
                .selectAll()
                .where { (SourceTable.id eq sourceId) and ExtensionTable.apkName.isNotNull() }
                .firstOrNull()
        }

    internal class LoadedSource(
        val source: Source,
        private val jar: Path,
    ) {
        fun unload() {
            PackageTools.jarLoaderMap.remove(jar.absolutePathString())
        }
    }
}
