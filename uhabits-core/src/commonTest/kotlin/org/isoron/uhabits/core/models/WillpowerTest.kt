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
import org.isoron.platform.time.getToday
import org.isoron.platform.time.setToday
import org.isoron.uhabits.core.BaseUnitTest
import org.isoron.uhabits.core.commands.ArchiveHabitsCommand
import org.isoron.uhabits.core.commands.PauseHabitsCommand
import org.isoron.uhabits.core.commands.ResumeHabitsCommand
import org.isoron.uhabits.core.commands.UnarchiveHabitsCommand
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WillpowerTest : BaseUnitTest() {

    private val today get() = getToday()

    private fun habit(frequency: Frequency = Frequency.DAILY, doneDaysAgo: Iterable<Int>): Habit {
        val habit = modelFactory.buildHabit()
        habit.frequency = frequency
        habitList.add(habit)
        for (d in doneDaysAgo) habit.originalEntries.add(Entry(today.minus(d), Entry.YES_MANUAL))
        habit.recompute()
        return habit
    }

    private fun score() = Willpower.compute(habitList).scoreToday

    private fun assertClose(expected: Double, actual: Double, tolerance: Double = 0.0005) {
        assertTrue(abs(expected - actual) < tolerance, "expected $expected but was $actual")
    }

    @Test
    fun emptyListHasNoScore() {
        assertEquals(0.0, score())
        habit(doneDaysAgo = emptyList())
        assertEquals(0.0, score())
        assertTrue(Willpower.compute(habitList).days.isEmpty())
    }

    @Test
    fun perfectDaysMatchPlan() {
        repeat(3) { habit(doneDaysAgo = 0..29) }
        assertClose(0.912, score())
        assertClose(0.433, Willpower.compute(habitList).days[6].score)
    }

    @Test
    fun longerStreaksCostMoreWhenBroken() {
        fun lossAfter(length: Int): Double {
            habitList.removeAll()
            repeat(9) { habit(doneDaysAgo = 1..length + 1) }
            habit(doneDaysAgo = 2..length + 1)
            val days = Willpower.compute(habitList).days
            return days[length].score / days[length - 1].score
        }
        val short = lossAfter(7)
        val medium = lossAfter(30)
        val long = lossAfter(60)
        assertTrue(short > medium && medium > long)
        // A tenth of the importance is lost with a full streak
        assertClose(0.9, long, 0.01)
    }

    @Test
    fun losingEverythingIsCapped() {
        repeat(3) { habit(doneDaysAgo = 2..80) }
        val days = Willpower.compute(habitList).days
        val before = days[days.size - 3].score
        val after = days[days.size - 2].score
        assertTrue(after < before * 0.5)
        assertTrue(after > before * 0.45)
    }

    @Test
    fun todayCannotLowerTheScore() {
        habit(doneDaysAgo = 1..40)
        val days = Willpower.compute(habitList).days
        assertEquals(days[days.size - 2].score, days.last().score)
    }

    @Test
    fun importanceChangesTheCostOfMissing() {
        val a = habit(doneDaysAgo = 1..30)
        val b = habit(doneDaysAgo = (1..30).filter { it != 5 })
        a.extras = a.extras.copy(importance = Importance().withValueForAllTime(1))
        b.extras = b.extras.copy(importance = Importance().withValueForAllTime(5))
        val importantMissed = score()
        a.extras = a.extras.copy(importance = Importance().withValueForAllTime(5))
        b.extras = b.extras.copy(importance = Importance().withValueForAllTime(1))
        assertTrue(score() > importantMissed)
    }

    @Test
    fun importanceChangeKeepsThePast() {
        habit(doneDaysAgo = 0..40)
        val b = habit(doneDaysAgo = (0..40).filter { it % 3 == 0 })
        val before = Willpower.compute(habitList)
        b.extras = b.extras.copy(importance = Importance().withValueFrom(today.minus(10), 5))
        val after = Willpower.compute(habitList)
        assertEquals(before.get(today.minus(11)), after.get(today.minus(11)))
        assertTrue(after.scoreToday < before.scoreToday)
    }

    @Test
    fun deletingErasesTheWholeEffect() {
        habit(doneDaysAgo = 0..40)
        val expected = Willpower.compute(habitList).days
        val bad = habit(doneDaysAgo = listOf(60, 30, 29))
        assertTrue(Willpower.compute(habitList).days != expected)
        habitList.remove(bad)
        assertEquals(expected, Willpower.compute(habitList).days)
    }

    @Test
    fun completingAPastDayRepairsTheScore() {
        habit(doneDaysAgo = 0..70)
        val expected = score()
        val broken = habit(doneDaysAgo = (0..70).filter { it != 10 })
        assertTrue(score() < expected)
        broken.originalEntries.add(Entry(today.minus(10), Entry.YES_MANUAL))
        broken.recompute()
        assertClose(expected, score(), 1e-9)
    }

    @Test
    fun weeklyTargetFillsTheFreeDay() {
        // Six times per week, done in the first six days; today is the free day
        habit(Frequency(6, 7), doneDaysAgo = 1..6)
        val days = Willpower.compute(habitList).days
        assertEquals(1.0, days.last().success)
        assertTrue(days.last().score > days[days.size - 2].score)
    }

    @Test
    fun weeklyTargetWaitsWhileItIsReachable() {
        // Three times per week. Yesterday was empty, but there is still time
        val h = habit(Frequency(3, 7), doneDaysAgo = listOf(2))
        var days = Willpower.compute(habitList).days
        assertNull(days[days.size - 2].success)
        assertEquals(days[0].score, days[1].score)

        // Five days later without doing anything else, the target became impossible
        setToday(today.plus(5))
        h.recompute()
        days = Willpower.compute(habitList).days
        assertEquals(0.0, days[1].success)
    }

    @Test
    fun numericalHabitGetsPartialCredit() {
        val h = fixtures.createEmptyNumericalHabit(NumericalHabitType.AT_LEAST)
        h.targetValue = 20.0
        for (d in 1..10) h.originalEntries.add(Entry(today.minus(d), if (d == 1) 10000 else 20000))
        h.recompute()
        val days = Willpower.compute(listOf(h)).days
        assertEquals(1.0, days[days.size - 3].success)
        assertEquals(0.5, days[days.size - 2].success)
    }

    @Test
    fun pausedHabitHasNoEffectUntilResumed() {
        habit(doneDaysAgo = 1..70)
        val paused = habit(doneDaysAgo = 1..70)
        val scoreBefore = score()
        PauseHabitsCommand(habitList, listOf(paused), null).run()
        assertNotNull(paused.extras.currentPause(today))
        setToday(today.plus(20))
        for (h in habitList) h.recompute()

        // The other habit was missed, the paused one was not counted
        val days = Willpower.compute(habitList).days
        habitList.remove(paused)
        val alone = Willpower.compute(habitList).days
        assertClose(alone.last().score, days.last().score, 1e-9)
        assertTrue(days.last().score < scoreBefore)
        habitList.add(paused)

        ResumeHabitsCommand(habitList, listOf(paused)).run()
        assertNull(paused.extras.currentPause(today))
        assertTrue(paused.extras.isPausedOn(today.minus(1)))
        assertFalse(paused.extras.isPausedOn(today))

        // Habit score and streak survive the pause, and the pause does not add to the length
        assertTrue(paused.scores[today.minus(1)].value > 0.95)
        paused.originalEntries.add(Entry(today, Entry.YES_MANUAL))
        paused.recompute()
        assertEquals(71, paused.streaks.getBest(1)[0].length)
    }

    @Test
    fun everythingPausedFreezesTheScore() {
        val h = habit(doneDaysAgo = 1..30)
        val expected = score()
        PauseHabitsCommand(habitList, listOf(h), null).run()
        setToday(today.plus(50))
        h.recompute()
        assertEquals(expected, score())
    }

    @Test
    fun pauseStartsTomorrowIfAlreadyDone() {
        val h = habit(doneDaysAgo = 0..5)
        PauseHabitsCommand(habitList, listOf(h), today.plus(7)).run()
        assertFalse(h.extras.isPausedOn(today))
        assertTrue(h.extras.isPausedOn(today.plus(7)))
        assertFalse(h.extras.isPausedOn(today.plus(8)))
        ResumeHabitsCommand(habitList, listOf(h)).run()
        assertEquals(emptyList(), h.extras.pauses)
    }

    @Test
    fun archivedHabitKeepsPastEffectOnly() {
        habit(doneDaysAgo = 1..70)
        val h = habit(doneDaysAgo = 1..70)
        ArchiveHabitsCommand(habitList, listOf(h)).run()
        setToday(today.plus(10))
        for (x in habitList) x.recompute()
        val days = Willpower.compute(habitList).days
        habitList.remove(h)
        assertClose(Willpower.compute(habitList).scoreToday, days.last().score, 1e-9)
        habitList.add(h)
        UnarchiveHabitsCommand(habitList, listOf(h)).run()
        assertTrue(h.extras.isPausedOn(today.minus(1)))
        assertFalse(h.extras.isPausedOn(today))
    }

    @Test
    fun streaksOfGoodDays() {
        habit(doneDaysAgo = (0..20).filter { it != 10 })
        assertEquals(listOf(10, 10), Willpower.compute(habitList).streaks().map { it.length })
    }

    @Test
    fun extrasSerialization() {
        val d = LocalDate(2026, 12, 28)
        val importance = Importance().withValueForAllTime(4).withValueFrom(d, 2)
        assertEquals(importance, Importance.parse(importance.serialize()))
        assertEquals(4, importance.on(d.minus(1)))
        assertEquals(2, importance.on(d))
        assertEquals(3, Importance.parse("").on(d))
        val pauses = listOf(Pause(d, d.plus(3)), Pause(d.plus(9), null))
        assertEquals(pauses, Pause.parse(Pause.serialize(pauses)))
        assertEquals(emptyList(), Pause.parse(""))
    }
}
