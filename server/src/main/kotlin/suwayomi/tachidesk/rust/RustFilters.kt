package suwayomi.tachidesk.rust

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import eu.kanade.tachiyomi.source.model.Filter

// Each filter remembers its default, so that only what the user changed is sent to the service.

private class SelectFilter(
    name: String,
    options: List<String>,
    val default: Int,
) : Filter.Select<String>(name, options.toTypedArray(), default)

private class TextFilter(
    name: String,
    val default: String,
) : Filter.Text(name, default)

private class CheckBoxFilter(
    name: String,
    val default: Boolean,
) : Filter.CheckBox(name, default)

private class TriStateFilter(
    name: String,
    val default: TriStateDto,
) : Filter.TriState(name, default.ordinal)

private class GroupFilter(
    name: String,
    filters: List<Filter<*>>,
) : Filter.Group<Filter<*>>(name, filters)

internal fun FilterDto.toFilter(): Filter<*> =
    when (this) {
        is FilterDto.Select -> SelectFilter(name, options, state)
        is FilterDto.Text -> TextFilter(name, state)
        is FilterDto.CheckGroup -> GroupFilter(name, options.zip(state, ::CheckBoxFilter))
        is FilterDto.TriGroup -> GroupFilter(name, options.zip(state, ::TriStateFilter))
    }

/** What differs from the defaults. The filters must come from [toFilter]. */
internal fun List<Filter<*>>.changes(): List<FilterChangeDto> =
    flatMapIndexed { position, filter ->
        when (filter) {
            is SelectFilter -> {
                listOfNotNull(FilterChangeDto(position, selectState = filter.state).takeIf { filter.state != filter.default })
            }

            is TextFilter -> {
                listOfNotNull(FilterChangeDto(position, textState = filter.state).takeIf { filter.state != filter.default })
            }

            is CheckBoxFilter -> {
                listOfNotNull(FilterChangeDto(position, checkBoxState = filter.state).takeIf { filter.state != filter.default })
            }

            is TriStateFilter -> {
                val state = TriStateDto.entries[filter.state]
                listOfNotNull(FilterChangeDto(position, triState = state).takeIf { state != filter.default })
            }

            is GroupFilter -> {
                filter.state.changes().map { FilterChangeDto(position, groupChange = it) }
            }

            else -> {
                error("Filter \"${filter.name}\" does not belong to a Rust source")
            }
        }
    }
