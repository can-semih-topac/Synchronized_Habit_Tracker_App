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
package org.isoron.uhabits.core.sync

import org.isoron.platform.time.LocalDate
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.Frequency
import org.isoron.uhabits.core.models.Habit
import org.isoron.uhabits.core.models.HabitType
import org.isoron.uhabits.core.models.Importance
import org.isoron.uhabits.core.models.NumericalHabitType
import org.isoron.uhabits.core.models.PaletteColor
import org.isoron.uhabits.core.models.Pause
import org.isoron.uhabits.core.models.Reminder
import org.isoron.uhabits.core.models.WeekdayList

/** Keys that identify each piece of data. */
internal object SyncKeys {
    const val ORDER = "order"
    const val ENTRY_PREFIX = "e/"
    const val HABIT_PREFIX = "h/"

    fun habit(uuid: String) = "$HABIT_PREFIX$uuid"
    fun field(uuid: String, name: String) = "$HABIT_PREFIX$uuid/$name"
    fun entry(uuid: String, date: LocalDate) = "$ENTRY_PREFIX$uuid/${date.daysSince2000}"

    /** UUID of the habit to which the key belongs, or null if it does not belong to a habit. */
    fun uuidOf(key: String): String? {
        if (!key.startsWith(HABIT_PREFIX) && !key.startsWith(ENTRY_PREFIX)) return null
        return key.substring(2).substringBefore('/')
    }

    /** Name of the field or number of the day, or null if the key represents the habit itself. */
    fun suffixOf(key: String): String? =
        key.substring(2).substringAfter('/', "").ifEmpty { null }
}

/** Fields of a habit which are synchronized independently of each other. */
internal enum class HabitField(
    val key: String,
    val read: (Habit) -> String,
    val write: (Habit, String) -> Unit
) {
    NAME("name", { it.name }, { h, v -> h.name = v }),
    QUESTION("question", { it.question }, { h, v -> h.question = v }),
    DESCRIPTION("description", { it.description }, { h, v -> h.description = v }),
    CATEGORY("category", { it.category }, { h, v -> h.category = v }),
    COLOR("color", { it.color.paletteIndex.toString() }, { h, v -> h.color = PaletteColor(v.toInt()) }),
    UNIT("unit", { it.unit }, { h, v -> h.unit = v }),
    TYPE("type", { it.type.value.toString() }, { h, v -> h.type = HabitType.fromInt(v.toInt()) }),
    TARGET_VALUE("targetValue", { it.targetValue.toString() }, { h, v -> h.targetValue = v.toDouble() }),
    TARGET_TYPE(
        "targetType",
        { it.targetType.value.toString() },
        { h, v -> h.targetType = NumericalHabitType.fromInt(v.toInt()) }
    ),
    FREQUENCY(
        "frequency",
        { "${it.frequency.numerator}/${it.frequency.denominator}" },
        { h, v ->
            val (numerator, denominator) = v.split("/").map { it.toInt() }
            h.frequency = Frequency(numerator, denominator)
        }
    ),
    REMINDER(
        "reminder",
        { habit -> habit.reminder?.let { "${it.hour}:${it.minute}:${it.days.toInteger()}" } ?: "" },
        { h, v ->
            h.reminder = if (v.isEmpty()) {
                null
            } else {
                val (hour, minute, days) = v.split(":").map { it.toInt() }
                Reminder(hour, minute, WeekdayList(days))
            }
        }
    ),

    // The date is part of the same value, because it only makes sense for archived habits
    ARCHIVED(
        "archived",
        { "${if (it.isArchived) 1 else 0}:${it.extras.archivedOn?.daysSince2000 ?: ""}" },
        { h, v ->
            val (isArchived, date) = v.split(":")
            h.isArchived = isArchived == "1"
            h.extras = h.extras.copy(archivedOn = date.toIntOrNull()?.let { LocalDate(it) })
        }
    ),
    IMPORTANCE(
        "importance",
        { it.extras.importance.serialize() },
        { h, v -> h.extras = h.extras.copy(importance = Importance.parse(v)) }
    ),
    PAUSES(
        "pauses",
        { Pause.serialize(it.extras.pauses) },
        { h, v -> h.extras = h.extras.copy(pauses = Pause.parse(v)) }
    );

    companion object {
        val byKey = entries.associateBy { it.key }
    }
}

/** Value of an entry, or null if it holds the same information as a missing entry. */
internal fun Entry.toSyncValue(): String? =
    if (value == Entry.UNKNOWN && notes.isEmpty()) null else "$value|$notes"

internal fun entryFromSyncValue(date: LocalDate, value: String?): Entry {
    if (value == null) return Entry(date, Entry.UNKNOWN)
    return Entry(date, value.substringBefore('|').toInt(), value.substringAfter('|'))
}

/** Current values of all the data in the given habits, except their order. */
internal fun takeSnapshot(habits: Iterable<Habit>): MutableMap<String, String> {
    val result = HashMap<String, String>()
    for (habit in habits) {
        val uuid = habit.uuid ?: continue
        result[SyncKeys.habit(uuid)] = "1"
        for (field in HabitField.entries) result[SyncKeys.field(uuid, field.key)] = field.read(habit)
        for (entry in habit.originalEntries.getKnown()) {
            result[SyncKeys.entry(uuid, entry.date)] = entry.toSyncValue() ?: continue
        }
    }
    return result
}
