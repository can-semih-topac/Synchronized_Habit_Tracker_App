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
package org.isoron.uhabits.core.ui.screens.habits.willpower

import org.isoron.platform.time.DayOfWeek
import org.isoron.platform.time.LocalDate
import org.isoron.platform.time.getToday
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.models.PaletteColor
import org.isoron.uhabits.core.models.Score
import org.isoron.uhabits.core.models.Streak
import org.isoron.uhabits.core.models.Willpower
import org.isoron.uhabits.core.preferences.Preferences
import org.isoron.uhabits.core.ui.screens.habits.show.views.HistoryCardState
import org.isoron.uhabits.core.ui.screens.habits.show.views.OverviewCardState
import org.isoron.uhabits.core.ui.screens.habits.show.views.ScoreCardPresenter
import org.isoron.uhabits.core.ui.screens.habits.show.views.ScoreCardState
import org.isoron.uhabits.core.ui.screens.habits.show.views.StreakCardState
import org.isoron.uhabits.core.ui.views.HistoryChart.Square
import org.isoron.uhabits.core.ui.views.Theme

data class WillpowerState(
    val theme: Theme,
    val color: PaletteColor,
    val overview: OverviewCardState,
    val scores: ScoreCardState,
    val history: HistoryCardState,
    val streaks: StreakCardState
)

object WillpowerPresenter {
    val COLOR = PaletteColor(11)
    private const val STREAK_COUNT = 10

    fun buildState(habits: HabitList, preferences: Preferences, theme: Theme): WillpowerState =
        buildState(
            willpower = Willpower.compute(habits),
            today = getToday(),
            firstWeekday = preferences.firstWeekday,
            firstWeekdayInt = preferences.firstWeekdayInt,
            spinnerPosition = preferences.scoreCardSpinnerPosition,
            theme = theme
        )

    fun buildState(
        willpower: Willpower,
        today: LocalDate,
        firstWeekday: DayOfWeek,
        firstWeekdayInt: Int,
        spinnerPosition: Int,
        theme: Theme
    ): WillpowerState {
        val scoreToday = willpower.scoreToday
        fun differenceSince(days: Int) =
            (scoreToday - (willpower.get(today.minus(days))?.score ?: 0.0)).toFloat()

        val bucketSize = ScoreCardPresenter.BUCKET_SIZES[spinnerPosition]
        val newestFirst = willpower.days.asReversed()
        val scores = ScoreCardPresenter.groupScores(
            newestFirst.map { Score(it.date, it.score) },
            bucketSize,
            firstWeekdayInt
        )
        val longest = willpower.streaks()
            .sortedWith(compareByDescending<Streak> { it.length }.thenByDescending { it.end })
            .take(STREAK_COUNT)
            .sortedByDescending { it.end }
        return WillpowerState(
            theme = theme,
            color = COLOR,
            overview = OverviewCardState(
                color = COLOR,
                scoreMonthDiff = differenceSince(30),
                scoreYearDiff = differenceSince(365),
                scoreToday = scoreToday.toFloat(),
                totalCount = willpower.days.count { it.isMostlyDone }.toLong(),
                theme = theme
            ),
            scores = ScoreCardState(
                scores = scores,
                bucketSize = bucketSize,
                spinnerPosition = spinnerPosition,
                color = COLOR,
                theme = theme
            ),
            history = HistoryCardState(
                color = COLOR,
                firstWeekday = firstWeekday,
                series = newestFirst.map { getSquare(it) },
                defaultSquare = Square.OFF,
                notesIndicators = newestFirst.map { false },
                theme = theme,
                today = today
            ),
            streaks = StreakCardState(color = COLOR, bestStreaks = longest, theme = theme)
        )
    }

    private fun getSquare(day: Willpower.Day): Square {
        val success = day.success ?: return Square.HATCHED
        return when {
            day.isMostlyDone -> Square.ON
            success >= 0.5 -> Square.DIMMED
            success > 0 -> Square.GREY
            else -> Square.OFF
        }
    }
}
