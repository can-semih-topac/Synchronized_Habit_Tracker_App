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

import kotlinx.coroutines.test.runTest
import org.isoron.platform.time.LocalDate
import org.isoron.platform.time.getToday
import org.isoron.uhabits.core.BaseUnitTest
import org.isoron.uhabits.core.commands.ArchiveHabitsCommand
import org.isoron.uhabits.core.commands.PauseHabitsCommand
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.Habit
import org.isoron.uhabits.core.models.HabitType
import org.isoron.uhabits.core.models.Importance
import org.isoron.uhabits.core.models.PaletteColor
import org.isoron.uhabits.core.models.Reminder
import org.isoron.uhabits.core.models.WeekdayList
import org.isoron.uhabits.core.models.Willpower
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLiteHabitList
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineTest : BaseUnitTest() {
    private var now = 1_000L
    private val today get() = getToday()

    private inner class Device(val name: String, val db: org.isoron.platform.io.Database) {
        val factory = SQLModelFactory(db)
        val habits = SQLiteHabitList(factory)
        var clockError = 0L
        val engine = SyncEngine(factory, habits, name) { now + clockError }

        fun create(name: String, vararg daysAgo: Int): Habit {
            val habit = factory.buildHabit()
            habit.name = name
            habits.add(habit)
            for (d in daysAgo) mark(habit, d)
            return habit
        }

        fun mark(habit: Habit, daysAgo: Int, value: Int = Entry.YES_MANUAL, notes: String = "") {
            habit.originalEntries.add(Entry(today.minus(daysAgo), value, notes))
            habit.recompute()
        }

        fun find(name: String) = habits.single { it.name == name }
        fun value(habit: String, daysAgo: Int) = find(habit).originalEntries.get(today.minus(daysAgo)).value
        fun record() { now += 10; engine.recordLocalChanges() }
        fun file(): Map<String, Register> { record(); return SyncFormat.decode(SyncFormat.encode(engine.export())) }
        fun names() = habits.sortedBy { it.position }.map { it.name }
        fun snapshot() = takeSnapshot(habits)
    }

    private suspend fun device(name: String) = Device(name, buildMemoryDatabase())

    private suspend fun pair(setup: Device.() -> Unit): Pair<Device, Device> {
        val a = device("a")
        val b = device("b")
        a.setup()
        a.engine.join(emptyMap(), emptyList(), true)
        b.engine.join(a.file(), emptyList(), false)
        exchange(a, b)
        return a to b
    }

    private fun exchange(a: Device, b: Device) {
        val fileA = a.file()
        val fileB = b.file()
        a.engine.merge(fileB)
        b.engine.merge(fileA)
        assertEquals(a.engine.export(), b.engine.export())
        assertEquals(a.snapshot(), b.snapshot())
        assertEquals(a.names(), b.names())
        // Nothing left to say
        a.record()
        b.record()
        assertFalse(a.engine.merge(b.file()))
        assertFalse(b.engine.merge(a.file()))
        assertEquals(a.engine.export(), b.engine.export())
    }

    @Test
    fun everythingIsCopied() = runTest {
        val (a, b) = pair {
            val h = create("Read", 0, 1, 5)
            mark(h, 2, Entry.NO, "tab\there\nand \\n line | pipe")
            h.question = "Did you read?"
            h.color = PaletteColor(7)
            h.reminder = Reminder(8, 30, WeekdayList(5))
            h.category = "Mind"
            h.extras = h.extras.copy(importance = Importance().withValueForAllTime(2).withValueFrom(today, 5))
            habits.update(h)
            val n = create("Run")
            n.type = HabitType.NUMERICAL
            n.targetValue = 2.5
            n.unit = "km"
            habits.update(n)
            mark(n, 3, 2500)
            PauseHabitsCommand(habits, listOf(n), today.plus(3)).run()
            ArchiveHabitsCommand(habits, listOf(h)).run()
        }
        assertEquals(2, b.habits.size())
        val read = b.find("Read")
        assertEquals(a.find("Read").extras, read.extras)
        assertTrue(read.isArchived)
        assertEquals("tab\there\nand \\n line | pipe", read.originalEntries.get(today.minus(2)).notes)
        assertEquals(a.find("Read").scores[today], read.scores[today])
        assertEquals(Willpower.compute(a.habits).days, Willpower.compute(b.habits).days)

        // The data is really in the database
        val reopened = Device("b", b.db)
        assertEquals(b.snapshot(), reopened.snapshot())
        assertEquals(b.engine.export(), reopened.engine.export())
        assertTrue(reopened.engine.isJoined)
    }

    @Test
    fun differentDaysAreBothKept() = runTest {
        val (a, b) = pair { create("Read") }
        a.mark(a.find("Read"), 1)
        b.mark(b.find("Read"), 2)
        exchange(a, b)
        assertEquals(Entry.YES_MANUAL, a.value("Read", 1))
        assertEquals(Entry.YES_MANUAL, a.value("Read", 2))
    }

    @Test
    fun lastChangeOfADayWins() = runTest {
        val (a, b) = pair { create("Read", 1) }
        a.mark(a.find("Read"), 1, Entry.NO)
        a.record()
        b.mark(b.find("Read"), 1, Entry.SKIP)
        b.record()
        a.mark(a.find("Read"), 0)
        exchange(a, b)
        assertEquals(Entry.SKIP, a.value("Read", 1))
        assertEquals(Entry.YES_MANUAL, b.value("Read", 0))
    }

    @Test
    fun erasedDaysStayErased() = runTest {
        val (a, b) = pair { create("Read", 1, 2) }
        a.mark(a.find("Read"), 1, Entry.UNKNOWN)
        b.find("Read").originalEntries.clear()
        exchange(a, b)
        assertEquals(Entry.UNKNOWN, a.value("Read", 1))
        assertEquals(Entry.UNKNOWN, a.value("Read", 2))
    }

    @Test
    fun wrongClockDoesNotBlockLaterChanges() = runTest {
        val (a, b) = pair { create("Read") }
        a.clockError = 1_000_000_000
        a.mark(a.find("Read"), 0, Entry.NO)
        exchange(a, b)
        b.mark(b.find("Read"), 0, Entry.YES_MANUAL)
        exchange(a, b)
        assertEquals(Entry.YES_MANUAL, a.value("Read", 0))
    }

    @Test
    fun differentFieldsAreBothKept() = runTest {
        val (a, b) = pair { create("Read") }
        a.find("Read").let { it.color = PaletteColor(3); a.habits.update(it) }
        b.find("Read").let { it.name = "Read more"; b.habits.update(it) }
        exchange(a, b)
        assertEquals(PaletteColor(3), b.find("Read more").color)
    }

    @Test
    fun deletedHabitDoesNotComeBack() = runTest {
        val (a, b) = pair { create("Read", 1, 2); create("Run", 1) }
        val old = b.file()
        a.habits.remove(a.find("Read"))
        b.mark(b.find("Read"), 0)
        exchange(a, b)
        assertEquals(listOf("Run"), b.names())
        a.engine.merge(old)
        assertEquals(listOf("Run"), a.names())
        assertEquals(1, a.engine.export().keys.count { it.startsWith("h/") && a.engine.export()[it]!!.value == null })
    }

    @Test
    fun orderIsSynchronized() = runTest {
        val (a, b) = pair { create("1"); create("2"); create("3") }
        b.habits.moveBefore(b.find("3"), b.find("1"))
        exchange(a, b)
        assertEquals(listOf("3", "1", "2"), a.names())
        // Deleting in one device must not undo a new order in the other
        a.habits.moveBefore(a.find("2"), a.find("3"))
        a.record()
        b.habits.remove(b.find("1"))
        exchange(a, b)
        assertEquals(listOf("2", "3"), b.names())
        a.create("4")
        b.create("5")
        exchange(a, b)
        assertEquals(setOf("4", "5"), a.names().drop(2).toSet())
    }

    @Test
    fun sameNamesAreMatchedWhenJoining() = runTest {
        val a = device("a")
        a.create("Read", 1, 2)
        a.engine.join(emptyMap(), emptyList(), true)
        for (preferLocal in listOf(true, false)) {
            val b = device("b$preferLocal")
            val habit = b.create(" read ", 2, 3)
            habit.extras = habit.extras.copy(importance = Importance().withValueForAllTime(4))
            b.habits.update(habit)
            b.mark(habit, 1, Entry.NO)
            b.create("Only here", 7)
            val file = a.file()
            val matches = b.engine.findMatches(file)
            assertEquals(1, matches.size)
            assertEquals(1, b.engine.countConflictingDays(file, matches))
            b.engine.join(file, matches, preferLocal)
            assertEquals(2, b.habits.size())
            val merged = assertNotNull(b.habits.getByUUID(a.find("Read").uuid))
            assertEquals(if (preferLocal) Entry.NO else Entry.YES_MANUAL, merged.originalEntries.get(today.minus(1)).value)
            assertEquals(Entry.YES_MANUAL, merged.originalEntries.get(today.minus(2)).value)
            assertEquals(Entry.YES_MANUAL, merged.originalEntries.get(today.minus(3)).value)
            assertEquals(if (preferLocal) 4 else 3, merged.extras.importance.on(today))
            val reopened = Device("x", b.db)
            assertEquals(b.snapshot(), reopened.snapshot())
        }
    }

    @Test
    fun habitsAreKeptApartIfNotMatched() = runTest {
        val (a, _) = pair { create("Read", 1) }
        val c = device("c")
        c.create("Read", 2)
        c.engine.join(a.file(), emptyList(), false)
        exchange(a, c)
        assertEquals(listOf("Read", "Read"), a.names())
    }

    @Test
    fun localHabitSurvivesJoiningEvenIfDeletedElsewhere() = runTest {
        val (a, _) = pair { create("Read", 1); create("Run") }
        val c = device("c")
        val habit = c.create("Read", 1, 2)
        habit.uuid = a.find("Read").uuid
        c.habits.update(habit)
        a.habits.remove(a.find("Read"))
        c.engine.join(a.file(), emptyList(), false)
        exchange(a, c)
        assertEquals(Entry.YES_MANUAL, a.value("Read", 2))
    }

    @Test
    fun unknownFieldsArePreserved() = runTest {
        val (a, b) = pair { create("Read") }
        val key = "h/${a.find("Read").uuid}/future"
        a.engine.merge(mapOf(key to Register("x", 5, "z")))
        a.record()
        b.engine.merge(a.file())
        assertEquals("x", b.engine.export()[key]?.value)
    }

    @Test
    fun formatRejectsNewerVersions() {
        assertFailsWith<UnsupportedSyncFormatException> { SyncFormat.decode("aliskanlikplus-sync\t2\n") }
        assertFailsWith<UnsupportedSyncFormatException> { SyncFormat.decode("") }
        val registers = mapOf("a" to Register(null, 1, "d"), "b" to Register("", 2, "d"))
        assertEquals(registers, SyncFormat.decode(SyncFormat.encode(registers)))
        assertNull(SyncFormat.decode(SyncFormat.encode(registers))["a"]!!.value)
    }

    @Test
    fun randomChangesConverge() = runTest {
        for (seed in 1..15) {
            val random = Random(seed)
            val (a, b) = pair { repeat(4) { create("h$it", 1, 2, 3) } }
            val c = device("c")
            c.engine.join(a.file(), emptyList(), false)
            val devices = listOf(a, b, c)
            repeat(80) { step ->
                val d = devices.random(random)
                val all = d.habits.toList()
                val h = all.randomOrNull(random)
                when (random.nextInt(12)) {
                    0 -> d.create("new$step", random.nextInt(10))
                    1 -> if (h != null && all.size > 2) d.habits.remove(h)
                    2 -> h?.let { it.name = "n$step"; d.habits.update(it) }
                    3 -> if (all.size > 1) { val (x, y) = all.shuffled(random); d.habits.moveBefore(x, y) }
                    4 -> d.engine.merge(devices.random(random).file())
                    5 -> d.record()
                    else -> h?.let { d.mark(it, random.nextInt(8), random.nextInt(-1, 4), if (random.nextBoolean()) "x" else "") }
                }
            }
            repeat(2) { for (x in devices) for (y in devices) if (x != y) x.engine.merge(y.file()) }
            for (d in listOf(b, c)) {
                assertEquals(a.engine.export(), d.engine.export(), "seed $seed")
                assertEquals(a.snapshot(), d.snapshot(), "seed $seed")
                assertEquals(a.names(), d.names(), "seed $seed")
                assertEquals(d.snapshot(), Device("r", d.db).snapshot(), "seed $seed")
            }
        }
    }

    @Test
    fun entryDatesAreExact() = runTest {
        val (a, b) = pair { create("Read") }
        val date = LocalDate(1999, 12, 31)
        a.find("Read").originalEntries.add(Entry(date, Entry.YES_MANUAL))
        exchange(a, b)
        assertEquals(Entry.YES_MANUAL, b.find("Read").originalEntries.get(date).value)
    }
}
