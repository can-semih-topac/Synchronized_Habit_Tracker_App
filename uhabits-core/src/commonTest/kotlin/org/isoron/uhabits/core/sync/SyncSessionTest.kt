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
import org.isoron.platform.time.getToday
import org.isoron.uhabits.core.BaseUnitTest
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.Habit
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLiteHabitList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SyncSessionTest : BaseUnitTest() {
    private var now = 1_000L

    private class FakeStorage : SyncStorage {
        val files = LinkedHashMap<SyncFile, String>()
        var reads = 0
        var creations = 0
        var isOffline = false

        override suspend fun list(): List<SyncFile> {
            if (isOffline) throw IllegalStateException("offline")
            return files.keys.toList()
        }

        override suspend fun read(file: SyncFile): String? {
            reads++
            return files[file]
        }

        override suspend fun create(name: String, content: String): SyncFile {
            val file = SyncFile("id${creations++}", name)
            files[file] = content
            return file
        }

        override suspend fun delete(file: SyncFile) {
            files.remove(file)
        }
    }

    private inner class Device(name: String, db: org.isoron.platform.io.Database, val storage: FakeStorage) {
        val factory = SQLModelFactory(db)
        val habits = SQLiteHabitList(factory)
        val engine = SyncEngine(factory, habits, name) { now++ }
        val session = SyncSession(engine, storage, name) { it() }
        var changes = 0

        fun create(name: String): Habit = factory.buildHabit().also {
            it.name = name
            habits.add(it)
        }

        suspend fun sync() = session.sync { changes++ }
        suspend fun join() = engine.join(session.readAll(), emptyList(), false)
    }

    private suspend fun SyncSession.sync(onHabitsChanged: suspend () -> Unit) = sync({}, onHabitsChanged)

    @Test
    fun devicesExchangeFiles() = runTest {
        val storage = FakeStorage()
        val database = buildMemoryDatabase()
        val a = Device("a", database, storage)
        val b = Device("b", buildMemoryDatabase(), storage)
        a.create("Read")
        a.join()
        a.sync()
        b.join()
        b.sync()
        a.sync()
        assertEquals(listOf("Read"), b.habits.map { it.name })
        assertEquals(2, storage.files.size)

        val today = getToday()
        b.habits.first().originalEntries.add(Entry(today, Entry.YES_MANUAL))
        b.sync()
        a.sync()
        assertEquals(1, a.changes)
        assertEquals(Entry.YES_MANUAL, a.habits.first().originalEntries.get(today).value)

        // Both are up to date, so nothing is transferred, not even after a restart
        b.sync()
        val creations = storage.creations
        val reads = storage.reads
        repeat(3) {
            a.sync()
            b.sync()
        }
        assertEquals(reads, storage.reads)
        Device("a", database, storage).sync()
        assertEquals(creations, storage.creations)
        assertEquals(2, storage.files.size)

        // The device creates its file again if it disappears
        storage.files.clear()
        a.sync()
        assertEquals(1, storage.files.size)
    }

    @Test
    fun offlineChangesAreSentLater() = runTest {
        val storage = FakeStorage()
        val a = Device("a", buildMemoryDatabase(), storage)
        val b = Device("b", buildMemoryDatabase(), storage)
        a.create("Read")
        a.join()
        a.sync()
        b.join()
        storage.isOffline = true
        b.create("Run")
        assertFailsWith<IllegalStateException> { b.sync() }
        storage.isOffline = false
        b.sync()
        a.sync()
        assertEquals(setOf("Read", "Run"), a.habits.map { it.name }.toSet())
    }

    @Test
    fun filesOfNewerVersionsStopTheSync() = runTest {
        val storage = FakeStorage()
        val a = Device("a", buildMemoryDatabase(), storage)
        a.create("Read")
        a.join()
        storage.create("state-b", "aliskanlikplus-sync\t2\n")
        assertFailsWith<UnsupportedSyncFormatException> { a.sync() }
        assertTrue(storage.files.none { it.key.name == "state-a" })
        assertEquals(1, a.habits.size())
    }
}
