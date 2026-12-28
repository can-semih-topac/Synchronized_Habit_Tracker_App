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
package org.isoron.uhabits.core.models.sqlite

import kotlinx.coroutines.test.runTest
import org.isoron.platform.time.getToday
import org.isoron.uhabits.core.BaseUnitTest
import org.isoron.uhabits.core.commands.DeleteHabitsCommand
import org.isoron.uhabits.core.commands.PauseHabitsCommand
import org.isoron.uhabits.core.database.HabitExtrasRepository
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.HabitExtras
import org.isoron.uhabits.core.models.Importance
import org.isoron.uhabits.core.models.NumericalHabitType
import org.isoron.uhabits.core.models.Pause
import org.isoron.uhabits.core.test.HabitFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HabitExtrasTest : BaseUnitTest() {

    @Test
    fun extrasSurviveReload() = runTest {
        val db = buildMemoryDatabase()
        assertTrue(HabitExtrasRepository.readAll(db).isEmpty())
        val factory = SQLModelFactory(db)
        val list = SQLiteHabitList(factory)
        val fixtures = HabitFixtures(factory, list)
        val a = fixtures.createEmptyHabit()
        val b = fixtures.createEmptyHabit()
        val today = getToday()
        val expected = HabitExtras(
            importance = Importance().withValueForAllTime(5).withValueFrom(today, 1),
            pauses = listOf(Pause(today.minus(9), today.minus(3))),
            archivedOn = today
        )
        a.extras = expected
        list.update(listOf(a))

        val reloaded = SQLiteHabitList(SQLModelFactory(db))
        assertEquals(expected, reloaded.getById(a.id!!)!!.extras)
        assertEquals(HabitExtras(), reloaded.getById(b.id!!)!!.extras)

        DeleteHabitsCommand(list, listOf(a)).run()
        assertEquals(setOf(b.uuid), HabitExtrasRepository.readAll(db).keys)
    }

    @Test
    fun pausedNumericalHabitKeepsItsScore() = runTest {
        val h = fixtures.createEmptyNumericalHabit(NumericalHabitType.AT_LEAST)
        val today = getToday()
        for (d in 0..40) h.originalEntries.add(Entry(today.minus(d), 500000))
        h.recompute()
        val before = h.scores[today].value
        PauseHabitsCommand(habitList, listOf(h), null).run()
        org.isoron.platform.time.setToday(today.plus(20))
        h.recompute()
        assertEquals(before, h.scores[today.plus(20)].value, 1e-9)
    }
}
