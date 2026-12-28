/*
 * Copyright (C) 2026 Can Semih Topaç
 *
 * This file is part of Alışkanlık+, which is based on Loop Habit Tracker.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.core.models

import org.isoron.platform.time.LocalDate

/**
 * Importance of a habit over time, from 1 (lowest) to 5 (highest).
 *
 * The first entry has no date and applies to the whole past. An empty list means the user has
 * never chosen an importance.
 */
data class Importance(val changes: List<Change> = emptyList()) {
    data class Change(val from: LocalDate?, val value: Int)

    val isChosen: Boolean
        get() = changes.isNotEmpty()

    fun on(date: LocalDate): Int =
        changes.lastOrNull { it.from == null || it.from <= date }?.value ?: DEFAULT

    /** Uses [value] for the entire history. */
    fun withValueForAllTime(value: Int) = Importance(listOf(Change(null, value.coerceIn(MIN, MAX))))

    /** Uses [value] from [date] onwards, keeping what applied before. */
    fun withValueFrom(date: LocalDate, value: Int): Importance {
        val base = changes.ifEmpty { listOf(Change(null, DEFAULT)) }
        val kept = base.filter { it.from == null || it.from < date }
        val newValue = value.coerceIn(MIN, MAX)
        return if (kept.last().value == newValue) {
            Importance(kept)
        } else {
            Importance(kept + Change(date, newValue))
        }
    }

    fun serialize(): String = changes.joinToString(";") { "${it.from?.daysSince2000 ?: ""}:${it.value}" }

    companion object {
        const val MIN = 1
        const val MAX = 5
        const val DEFAULT = 3

        fun parse(text: String): Importance = Importance(
            text.split(";").filter { it.isNotBlank() }.map {
                val (from, value) = it.split(":")
                Change(from.toIntOrNull()?.let { d -> LocalDate(d) }, value.toInt())
            }
        )
    }
}

/**
 * Period during which a habit is suspended. Both ends are included; an open pause has no [end].
 */
data class Pause(val start: LocalDate, val end: LocalDate?) {
    fun contains(date: LocalDate) = date >= start && (end == null || date <= end)

    companion object {
        fun serialize(pauses: List<Pause>): String =
            pauses.joinToString(";") { "${it.start.daysSince2000}:${it.end?.daysSince2000 ?: ""}" }

        fun parse(text: String): List<Pause> =
            text.split(";").filter { it.isNotBlank() }.map {
                val (start, end) = it.split(":")
                Pause(LocalDate(start.toInt()), end.toIntOrNull()?.let { d -> LocalDate(d) })
            }
    }
}

/**
 * Habit attributes that do not exist in Loop Habit Tracker. They are stored in a separate table,
 * so that backups can still be opened by the original app.
 */
data class HabitExtras(
    val importance: Importance = Importance(),
    val pauses: List<Pause> = emptyList(),
    val archivedOn: LocalDate? = null
) {
    fun isPausedOn(date: LocalDate) = pauses.any { it.contains(date) }

    /** Pause that is active on the given date, or that is about to start. */
    fun currentPause(today: LocalDate): Pause? = pauses.lastOrNull { it.end == null || it.end >= today }

    fun pause(start: LocalDate, end: LocalDate?) = copy(pauses = pauses + Pause(start, end))

    /** Ends the current pause, so that [today] counts again. */
    fun resume(today: LocalDate): HabitExtras {
        val current = currentPause(today) ?: return this
        val others = pauses - current
        val yesterday = today.minus(1)
        return copy(
            pauses = if (yesterday < current.start) others else others + current.copy(end = yesterday)
        )
    }
}
