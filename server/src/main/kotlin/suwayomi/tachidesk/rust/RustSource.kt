package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.sourcePreferences
import kotlinx.coroutines.runBlocking
import kotlin.time.Instant

/**
 * A source that runs in the source-rs service.
 *
 * Name and language are those of the JAR extension it replaces. They give it the same id and download folder, so it takes
 * over the library as it is. Updates and page lists come from that extension when the service fails, see [KotlinFallback].
 */
open class RustSource(
    serviceUrl: String?,
    path: String,
    override val name: String,
    override val lang: String,
    override val baseUrl: String,
    val iconUrl: String,
    val extensionName: String,
) : HttpSource() {
    val pkgName = "$path-rust"

    override val supportsLatest = true

    internal val service by lazy { SourceRsClient(network.client, serviceUrl, path) }

    private val fallback by lazy { KotlinFallback(id) }

    /** Keys of the switches that are on. */
    protected open val switchesOn: Set<String> get() = emptySet()

    override fun headersBuilder() = super.headersBuilder().add("Referer", "$baseUrl/")

    /** Asks every time: callers change the filters they get, and the service answers without going to the site. */
    override fun getFilterList() = FilterList(runBlocking { service.filters() }.map { it.toFilter() })

    override suspend fun getPopularManga(page: Int): MangasPage = service.popular(page, switchesOn).toMangasPage()

    override suspend fun getLatestUpdates(page: Int): MangasPage = service.latest(page, switchesOn).toMangasPage()

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage = service.search(query, page, filters.changes(), switchesOn).toMangasPage()

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate =
        fallback.run(
            "update of ${manga.url}",
            rust = {
                SMangaUpdate(
                    manga = if (fetchDetails) service.details(manga.url, switchesOn).toSManga(manga.url) else manga,
                    chapters = if (fetchChapters) service.chapters(manga.url).map { it.toSChapter() } else chapters,
                )
            },
            kotlin = { it.getMangaUpdate(manga, chapters, fetchDetails, fetchChapters) },
        )

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        fallback.run(
            "page list of ${chapter.url}",
            rust = { service.pages(chapter.url).mapIndexed { index, url -> Page(index, imageUrl = url) } },
            kotlin = { it.getPageList(chapter) },
        )

    private fun MangaPageDto.toMangasPage() =
        MangasPage(
            mangas.map {
                SManga.create().apply {
                    setUrlWithoutDomain(it.url)
                    title = it.title
                    thumbnail_url = it.thumbnail
                }
            },
            hasNext,
        )

    private fun DetailsDto.toSManga(mangaUrl: String) =
        SManga.create().also {
            it.url = mangaUrl
            it.title = title
            it.author = author
            // null keeps the genres the library already has, an empty text would erase them.
            it.genre = genres.joinToString().ifEmpty { null }
            it.description = description
            it.thumbnail_url = thumbnail
            it.status =
                when (status) {
                    "Ongoing" -> SManga.ONGOING
                    "Completed" -> SManga.COMPLETED
                    "Hiatus" -> SManga.ON_HIATUS
                    "Cancelled" -> SManga.CANCELLED
                    else -> SManga.UNKNOWN
                }
            it.initialized = true
        }

    private fun ChapterDto.toSChapter() =
        SChapter.create().also {
            it.setUrlWithoutDomain(url)
            it.name = name
            it.date_upload = uploadedAt?.let(Instant::parseOrNull)?.toEpochMilliseconds() ?: 0L
            it.scanlator = if (official) "Official" else "Unknown"
            number?.let { number -> it.chapter_number = number.toFloat() }
        }

    companion object {
        private const val ICONS = "https://cdn.jsdelivr.net/gh/keiyoushi/extensions-source@main/src"

        // shortcut: ported sources are listed by hand, ask the service for its list once there are several
        fun all(serviceUrl: String? = System.getenv("SOURCE_RS_URL")): List<RustSource> =
            listOf(
                ConfigurableRustSource(
                    serviceUrl,
                    "weebcentral",
                    "Weeb Central",
                    "en",
                    "https://weebcentral.com",
                    "$ICONS/en/weebcentral/res/mipmap-xxxhdpi/ic_launcher.png",
                    "Weeb Central (Rust)",
                ),
                RustSource(
                    serviceUrl,
                    "mangadex",
                    "MangaDex (Rust)",
                    "all",
                    "https://mangadex.org",
                    "$ICONS/all/mangadex/res/mipmap-xxxhdpi/ic_launcher.png",
                    "MangaDex (Rust)",
                ),
            )

        /** The Rust source with this id, or null when the id belongs to another kind of source. */
        fun find(
            sourceId: Long,
            serviceUrl: String? = System.getenv("SOURCE_RS_URL"),
        ): RustSource? = all(serviceUrl).find { it.id == sourceId }
    }
}

/** A [RustSource] with switches the user can set. A class of its own, as the server offers settings by type. */
class ConfigurableRustSource(
    serviceUrl: String?,
    path: String,
    name: String,
    lang: String,
    baseUrl: String,
    iconUrl: String,
    extensionName: String,
) : RustSource(serviceUrl, path, name, lang, baseUrl, iconUrl, extensionName),
    ConfigurableSource {
    // shortcut: a switch the user never set counts as off, look at its default once a source has one that starts on
    override val switchesOn: Set<String>
        get() = sourcePreferences().all.filterValues { it.toString() == "true" }.keys

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        runBlocking { service.switches() }.forEach { switch ->
            SwitchPreferenceCompat(screen.context)
                .apply {
                    key = switch.key
                    title = switch.title
                    summary = switch.summary
                    setDefaultValue(switch.default)
                }.let(screen::addPreference)
        }
    }
}
