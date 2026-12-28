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
package org.isoron.uhabits.core.commands

import org.isoron.platform.time.LocalDate
import org.isoron.platform.time.getToday
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.Habit
import org.isoron.uhabits.core.models.HabitList

/**
 * Suspends habits until [lastDay] (included), or until they are resumed if it is null. If the
 * habit has already been performed today, the pause starts tomorrow, so that today still counts.
 */
data class PauseHabitsCommand(
    val habitList: HabitList,
    val selected: List<Habit>,
    val lastDay: LocalDate?
) : Command {
    override fun run() {
        val today = getToday()
        for (h in selected) {
            val todayValue = h.originalEntries.get(today).value
            val isDoneToday = if (h.isNumerical) todayValue > Entry.SKIP else todayValue == Entry.YES_MANUAL
            val start = if (isDoneToday) today.plus(1) else today
            if (lastDay != null && lastDay < start) continue
            h.extras = h.extras.resume(today).pause(start, lastDay)
            h.recompute()
        }
        habitList.update(selected)
        habitList.resort()
    }
}
