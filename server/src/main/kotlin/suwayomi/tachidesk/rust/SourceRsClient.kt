package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.await
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import uy.kohesive.injekt.injectLazy
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Calls the source-rs service for the source it knows as [path]. */
internal class SourceRsClient(
    client: OkHttpClient,
    private val serviceUrl: String?,
    private val path: String,
) {
    private val json: Json by injectLazy()

    // The service answers only once the site did, and requests to one site wait for each other there.
    private val client = client.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()

    suspend fun popular(
        page: Int,
        switchesOn: Set<String>,
    ): MangaPageDto = call("popular", page = page, switchesOn = switchesOn)

    suspend fun latest(
        page: Int,
        switchesOn: Set<String>,
    ): MangaPageDto = call("latest", page = page, switchesOn = switchesOn)

    suspend fun search(
        query: String,
        page: Int,
        filters: List<FilterChangeDto>,
        switchesOn: Set<String>,
    ): MangaPageDto = call("search", query, page, filters, switchesOn)

    suspend fun details(
        mangaUrl: String,
        switchesOn: Set<String>,
    ): DetailsDto = call("details", mangaUrl, switchesOn = switchesOn)

    suspend fun chapters(mangaUrl: String): List<ChapterDto> = call("chapters", mangaUrl)

    suspend fun pages(chapterUrl: String): List<String> = call("pages", chapterUrl)

    suspend fun filters(): List<FilterDto> = call("filters")

    suspend fun switches(): List<SwitchDto> = call("switches")

    private suspend inline fun <reified T> call(
        operation: String,
        arg: String = "",
        page: Int = 1,
        filters: List<FilterChangeDto> = emptyList(),
        switchesOn: Set<String> = emptySet(),
    ): T {
        val url = url(operation, arg, page, filters, switchesOn)
        return client.newCall(GET(url, cache = CacheControl.FORCE_NETWORK)).await().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw IOException("source-rs $operation failed (${response.code}): $body")
            json.decodeFromString<T>(body)
        }
    }

    private fun url(
        operation: String,
        arg: String,
        page: Int,
        filters: List<FilterChangeDto>,
        switchesOn: Set<String>,
    ): HttpUrl =
        checkNotNull(serviceUrl?.ifBlank { null }) { "SOURCE_RS_URL is not set, source \"$path\" cannot run" }
            .toHttpUrl()
            .newBuilder()
            .addPathSegment(path)
            .addPathSegment(operation)
            .addQueryParameter("arg", arg)
            .addQueryParameter("page", page.toString())
            .apply {
                if (filters.isNotEmpty()) addQueryParameter("filters", json.encodeToString(filters))
                if (switchesOn.isNotEmpty()) addQueryParameter("pref", switchesOn.joinToString(","))
            }.build()
}
