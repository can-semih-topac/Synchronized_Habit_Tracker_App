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
import org.isoron.platform.time.getFirstWeekday
import org.isoron.platform.time.getToday
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Overall score computed from all habits. It is never stored: it only depends on the habits, their
 * entries, their importance and their pauses, so every device obtains the same value.
 *
 * @param days one element per day, from the first entry of any habit until today (oldest first)
 */
class Willpower(val days: List<Day>) {

    /**
     * @param score score at the end of the day, between 0 and 1
     * @param success weighted fraction of the habits performed on that day, or null if no habit
     * counted on that day
     */
    data class Day(val date: LocalDate, val score: Double, val success: Double?) {
        val isMostlyDone: Boolean
            get() = success != null && success >= MOSTLY_DONE - EPSILON
    }

    val scoreToday: Double
        get() = days.lastOrNull()?.score ?: 0.0

    fun get(date: LocalDate): Day? {
        val first = days.firstOrNull() ?: return null
        return days.getOrNull(first.date.daysUntil(date))
    }

    /** Runs of days whose success was at least [MOSTLY_DONE]. Days without habits are ignored. */
    fun streaks(): List<Streak> {
        val result = mutableListOf<Streak>()
        var start: LocalDate? = null
        var end: LocalDate? = null
        var ignored = 0
        var ignoredSinceEnd = 0
        fun close() {
            start?.let { result.add(Streak(it, end!!, ignored)) }
            start = null
            ignored = 0
            ignoredSinceEnd = 0
        }
        for (day in days) {
            when {
                day.success == null -> if (start != null) ignoredSinceEnd++
                day.isMostlyDone -> {
                    if (start == null) start = day.date
                    ignored += ignoredSinceEnd
                    ignoredSinceEnd = 0
                    end = day.date
                }
                // Today is not over yet
                day != days.last() -> close()
            }
        }
        close()
        return result
    }

    private enum class Status { DONE, MISSED, NOT_COUNTED }

    private class HabitDay(val status: Status, val progress: Double)

    private class Tracker(val habit: Habit, val firstDay: LocalDate, val lastDay: LocalDate, today: LocalDate) {
        var streak = 0
        val dayCount = firstDay.daysUntil(today) + 1
        private val firstWeekday = getFirstWeekday()

        fun evaluate(date: LocalDate, today: LocalDate): HabitDay {
            if (date < firstDay || date > lastDay || habit.extras.isPausedOn(date)) return NOT_COUNTED
            val entry = habit.computedEntries.get(date)
            if (entry.value == Entry.SKIP) return NOT_COUNTED
            if (entry.completed) return HabitDay(Status.DONE, 1.0)
            return if (habit.isNumerical) evaluateNumerical(date, today) else evaluateBoolean(date, today)
        }

        private fun evaluateBoolean(date: LocalDate, today: LocalDate): HabitDay {
            val isStillPossible = date < today && canStillBeCovered(date, today)
            return if (isStillPossible) NOT_COUNTED else MISSED
        }

        /**
         * Whether some period of the habit that includes [date] has not finished yet, and the
         * remaining days are enough to reach the target.
         */
        private fun canStillBeCovered(date: LocalDate, today: LocalDate): Boolean {
            val target = habit.frequency.numerator
            val length = habit.frequency.denominator
            if (target >= length || date.daysUntil(today) >= length) return false
            for (offset in 0 until length) {
                val begin = date.minus(offset)
                val end = begin.plus(length - 1)
                if (end < today) continue
                var available = 0
                var current = begin
                while (current <= end) {
                    val value = habit.originalEntries.get(current).value
                    if (current >= today || value == Entry.YES_MANUAL) available++
                    current = current.plus(1)
                }
                if (available >= target) return true
            }
            return false
        }

        private fun evaluateNumerical(date: LocalDate, today: LocalDate): HabitDay {
            val start = EntryList.periodStart(date, firstWeekday, habit.frequency)
            val isDaily = habit.frequency.denominator <= 1
            val isAtMost = habit.targetType == NumericalHabitType.AT_MOST
            var sum = 0.0
            var current = start
            while (current <= today && EntryList.periodStart(current, firstWeekday, habit.frequency) == start) {
                val value = habit.originalEntries.get(current).value
                if (value != Entry.SKIP) sum += max(0, value) / 1000.0
                current = current.plus(1)
            }
            val isCurrentPeriod = current > today
            if (!isDaily && isCurrentPeriod && !isAtMost) return NOT_COUNTED
            val target = when (habit.frequency.denominator) {
                in Int.MIN_VALUE..1, 7, 30 -> habit.targetValue
                in 2..6 -> habit.targetValue / habit.frequency.denominator * 7
                else -> habit.targetValue / habit.frequency.denominator * 30
            }
            val progress = when {
                target <= 0 -> 0.0
                isAtMost -> 1 - (sum - target) / target
                else -> sum / target
            }
            return HabitDay(Status.MISSED, progress.coerceIn(0.0, 1.0))
        }
    }

    companion object {
        /** Streak length, in days, after which a habit does not become more valuable. */
        const val FULL_STREAK = 60

        /** Success needed for a day to count as mostly done. */
        const val MOSTLY_DONE = 0.8
        const val MOSTLY_DONE_BOOST = 1.25
        const val ALL_DONE_BOOST = 1.5

        /** Maximum fraction of the score that can be lost in a single day by breaking streaks. */
        const val MAX_DAILY_LOSS = 0.5

        private const val EPSILON = 1e-9

        /** Same speed used by [Score.compute] for daily habits. */
        private val STEP = 1 - 0.5.pow(1 / 13.0)

        private val NOT_COUNTED = HabitDay(Status.NOT_COUNTED, 0.0)
        private val MISSED = HabitDay(Status.MISSED, 0.0)

        private fun streakRatio(streak: Int) = min(streak, FULL_STREAK) / FULL_STREAK.toDouble()

        fun compute(habits: Iterable<Habit>, today: LocalDate = getToday()): Willpower {
            val trackers = habits.mapNotNull { habit ->
                val known = habit.originalEntries.getKnown().filter { it.value != Entry.UNKNOWN && it.date <= today }
                if (known.isEmpty()) return@mapNotNull null
                val lastDay = when {
                    !habit.isArchived -> today
                    else -> habit.extras.archivedOn?.minus(1) ?: known.first().date
                }
                Tracker(habit, known.last().date, lastDay, today)
            }
            val firstDay = trackers.minOfOrNull { it.firstDay } ?: return Willpower(emptyList())

            val days = ArrayList<Day>(firstDay.daysUntil(today) + 1)
            var score = 0.0
            var date = firstDay
            while (date <= today) {
                var importanceSum = 0.0
                var weightSum = 0.0
                var progressSum = 0.0
                var brokenSum = 0.0
                var isAllDone = true
                for (tracker in trackers) {
                    val day = tracker.evaluate(date, today)
                    if (day.status == Status.NOT_COUNTED) continue
                    val importance = tracker.habit.extras.importance.on(date).toDouble()
                    val ratio = streakRatio(tracker.streak)
                    val weight = importance * (1 + ratio)
                    importanceSum += importance
                    weightSum += weight
                    progressSum += weight * day.progress
                    if (day.status == Status.DONE) {
                        tracker.streak++
                    } else {
                        isAllDone = false
                        brokenSum += importance * ratio
                        tracker.streak = 0
                    }
                }
                if (weightSum == 0.0) {
                    days.add(Day(date, score, null))
                } else {
                    val success = progressSum / weightSum
                    val boost = when {
                        success <= score -> 1.0
                        isAllDone -> ALL_DONE_BOOST
                        success >= MOSTLY_DONE - EPSILON -> MOSTLY_DONE_BOOST
                        else -> 1.0
                    }
                    val moved = score + STEP * boost * (success - score)
                    score = if (date == today) {
                        // The day is not over yet, so nothing can be lost
                        max(score, moved)
                    } else {
                        moved * (1 - min(MAX_DAILY_LOSS, brokenSum / importanceSum))
                    }
                    days.add(Day(date, score, success))
                }
                date = date.plus(1)
            }
            return Willpower(days)
        }
    }
}
