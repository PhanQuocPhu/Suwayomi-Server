package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import eu.kanade.tachiyomi.source.Source
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import suwayomi.tachidesk.graphql.types.KotlinExtensionMode
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The JAR extension behind a Rust source. It is loaded when the port fails and unloaded after [idleTime] without use. */
internal class KotlinFallback(
    private val sourceId: Long,
    private val idleTime: Duration = 10.minutes,
) {
    private val logger = KotlinLogging.logger {}

    // Guards the fields below.
    private val mutex = Mutex()
    private var loaded: KotlinExtensions.LoadedSource? = null
    private var users = 0
    private var unloading: Job? = null

    /** Runs [rust]. If it fails and the JAR extension is available, the result comes from [kotlin] instead. */
    suspend fun <T : Any> run(
        operation: String,
        rust: suspend () -> T,
        kotlin: suspend (Source) -> T,
    ): T =
        try {
            rust()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val source = acquire() ?: throw e
            logger.warn(e) { "$source: the Rust port failed at $operation, using the Kotlin extension" }
            try {
                kotlin(source)
            } finally {
                withContext(NonCancellable) { release() }
            }
        }

    private suspend fun acquire(): Source? =
        mutex.withLock {
            if (KotlinExtensions.mode != KotlinExtensionMode.ON_DEMAND) return null
            unloading?.cancel()
            loaded = loaded ?: load()
            loaded?.source?.also { users++ }
        }

    private suspend fun load() =
        try {
            KotlinExtensions.load(sourceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Could not load the Kotlin extension of source $sourceId" }
            null
        }

    private suspend fun release() =
        mutex.withLock {
            users--
            if (users > 0) return
            unloading =
                scope.launch {
                    delay(idleTime)
                    mutex.withLock {
                        loaded?.unload()
                        loaded = null
                        logger.info { "Unloaded the idle Kotlin extension of source $sourceId" }
                    }
                }
        }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
