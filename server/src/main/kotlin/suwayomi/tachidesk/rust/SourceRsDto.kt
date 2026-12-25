package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The JSON of the source-rs service. The names mirror the `source-api` crate in extension-rust, change both together.

@Serializable
internal class MangaPageDto(
    val mangas: List<MangaDto>,
    @SerialName("has_next") val hasNext: Boolean,
)

@Serializable
internal class MangaDto(
    val url: String,
    val title: String,
    val thumbnail: String?,
)

@Serializable
internal class DetailsDto(
    val title: String,
    val author: String,
    val genres: List<String>,
    val status: String,
    val description: String,
    val thumbnail: String?,
)

@Serializable
internal class ChapterDto(
    val url: String,
    val name: String,
    @SerialName("uploaded_at") val uploadedAt: String?,
    val official: Boolean,
    val number: Int?,
)

/** An on/off preference of a source. */
@Serializable
internal class SwitchDto(
    val key: String,
    val title: String,
    val summary: String,
    val default: Boolean,
)

@Serializable
internal sealed interface FilterDto {
    @Serializable
    @SerialName("Select")
    class Select(
        val name: String,
        val options: List<String>,
        val state: Int,
    ) : FilterDto

    @Serializable
    @SerialName("Text")
    class Text(
        val name: String,
        val state: String,
    ) : FilterDto

    @Serializable
    @SerialName("CheckGroup")
    class CheckGroup(
        val name: String,
        val options: List<String>,
        val state: List<Boolean>,
    ) : FilterDto

    @Serializable
    @SerialName("TriGroup")
    class TriGroup(
        val name: String,
        val options: List<String>,
        val state: List<TriStateDto>,
    ) : FilterDto
}

/** In the order of the `STATE_` constants of [eu.kanade.tachiyomi.source.model.Filter.TriState]. */
@Serializable
internal enum class TriStateDto { IGNORE, INCLUDE, EXCLUDE }

/** A filter the user changed. Only the state that fits the filter at [position] is set. */
@Serializable
internal class FilterChangeDto(
    val position: Int,
    val selectState: Int? = null,
    val textState: String? = null,
    val checkBoxState: Boolean? = null,
    val triState: TriStateDto? = null,
    val groupChange: FilterChangeDto? = null,
)
