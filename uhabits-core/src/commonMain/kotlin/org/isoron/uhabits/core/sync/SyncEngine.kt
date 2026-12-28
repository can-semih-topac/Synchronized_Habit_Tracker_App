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

import org.isoron.platform.Synchronized
import org.isoron.platform.io.query
import org.isoron.platform.io.run
import org.isoron.platform.io.transaction
import org.isoron.platform.time.LocalDate
import org.isoron.uhabits.core.commands.CommandRunner
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory

/** Habit that was created separately in two devices, but which seems to be the same. */
data class HabitMatch(val name: String, val localUuid: String, val remoteUuid: String)

/**
 * Keeps track of what changed in this device, and combines it with what changed in others.
 *
 * Changes are found by comparing the habits with the registers written previously. This way,
 * nothing is missed, no matter which part of the app made the change.
 *
 * No commands may run while a method of this class does. See [CommandRunner.runExclusively].
 */
class SyncEngine(
    private val modelFactory: SQLModelFactory,
    private val habitList: HabitList,
    private val device: String,
    private val clock: () -> Long
) {
    private val db = modelFactory.database
    private val registers = HashMap<String, Register>()
    private var lastTime = 0L

    /** Whether the data of this device has already been combined with the data of the others. */
    var isJoined = false
        private set

    init {
        db.run(
            "CREATE TABLE IF NOT EXISTS SyncRegisters (key TEXT PRIMARY KEY, value TEXT, " +
                "time INTEGER NOT NULL, device TEXT NOT NULL)"
        )
        loadRegisters()
    }

    private fun loadRegisters() {
        registers.clear()
        isJoined = false
        db.query("SELECT key, value, time, device FROM SyncRegisters") {
            val key = it.getText(0)
            if (key == JOINED_KEY) {
                isJoined = true
            } else {
                registers[key] = Register(it.getTextOrNull(1), it.getLong(2), it.getText(3))
            }
        }
        lastTime = maxOf(lastTime, registers.values.maxOfOrNull { it.time } ?: 0L)
    }

    private fun <T> transaction(block: () -> T): T = try {
        db.transaction(block)
    } catch (e: Throwable) {
        // The registers in memory must be the same as the ones in the database
        loadRegisters()
        throw e
    }

    @Synchronized
    fun export(): Map<String, Register> = HashMap(registers)

    /** Updates the registers of the data that changed in this device since the last call. */
    @Synchronized
    fun recordLocalChanges() {
        if (!isJoined) return
        val current = takeSnapshot(habitList)
        val changes = HashMap<String, Register?>()
        val time = nextTime()

        for ((key, value) in current) {
            if (registers[key]?.value != value) changes[key] = Register(value, time, device)
        }
        for ((key, register) in registers) {
            if (register.value == null || key in current || key == SyncKeys.ORDER) continue
            val habitKey = SyncKeys.habit(SyncKeys.uuidOf(key) ?: continue)
            when {
                key == habitKey -> changes[key] = Register(null, time, device)
                // The register of the habit itself is enough
                habitKey !in current -> changes[key] = null
                // Fields that are unknown to this version must be kept
                key.startsWith(SyncKeys.ENTRY_PREFIX) -> changes[key] = Register(null, time, device)
            }
        }

        val order = currentOrder()
        val expectedOrder = completeOrder(order) { key -> if (key in changes) changes[key] else registers[key] }
        if (order != expectedOrder) {
            changes[SyncKeys.ORDER] = Register(order.joinToString(","), time, device)
        }
        if (changes.isEmpty()) return
        transaction { store(changes) }
    }

    /**
     * Combines the registers of other devices with the ones in this device. Returns true if the
     * habits in this device changed.
     */
    @Synchronized
    fun merge(remote: Map<String, Register>): Boolean {
        check(isJoined)
        recordLocalChanges()
        val changes = HashMap<String, Register?>()
        for ((key, register) in remote) {
            val current = registers[key]
            if (current == null || register > current) changes[key] = register
        }
        discardDeleted(changes)
        if (changes.isEmpty()) return false
        return transaction {
            store(changes)
            applyToHabits(changes.keys)
        }
    }

    /** Finds habits that exist in both sides, but which were created separately. */
    @Synchronized
    fun findMatches(remote: Map<String, Register>): List<HabitMatch> {
        val remoteUuids = aliveHabits(remote).toMutableList()
        val local = habitList.filter { it.uuid != null && it.uuid !in remoteUuids }
        remoteUuids.removeAll { uuid -> habitList.any { it.uuid == uuid } }
        val result = mutableListOf<HabitMatch>()
        for (habit in local) {
            val match = remoteUuids.firstOrNull { uuid ->
                val name = remote[SyncKeys.field(uuid, HabitField.NAME.key)]?.value ?: ""
                val type = remote[SyncKeys.field(uuid, HabitField.TYPE.key)]?.value
                normalize(name) == normalize(habit.name) && type == HabitField.TYPE.read(habit)
            } ?: continue
            remoteUuids.remove(match)
            result.add(HabitMatch(habit.name, habit.uuid!!, match))
        }
        return result
    }

    /** Number of days that have different values in this device and in the others. */
    @Synchronized
    fun countConflictingDays(remote: Map<String, Register>, matches: List<HabitMatch>): Int {
        val newUuids = matches.associate { it.localUuid to it.remoteUuid }
        return takeSnapshot(habitList).count { (key, value) ->
            if (!key.startsWith(SyncKeys.ENTRY_PREFIX)) return@count false
            val uuid = SyncKeys.uuidOf(key)!!
            val remoteKey = "${SyncKeys.ENTRY_PREFIX}${newUuids[uuid] ?: uuid}/${SyncKeys.suffixOf(key)}"
            val remoteValue = remote[remoteKey]?.value
            remoteValue != null && remoteValue != value
        }
    }

    /**
     * Combines the data of this device with the data of the others for the first time. When data
     * was changed is not known, so anything that exists in only one of the sides is kept, and
     * [preferLocal] decides what happens to the rest.
     */
    @Synchronized
    fun join(remote: Map<String, Register>, matches: List<HabitMatch>, preferLocal: Boolean) {
        transaction {
            for (match in matches) {
                val habit = habitList.getByUUID(match.localUuid) ?: continue
                modelFactory.extrasRepository.delete(match.localUuid)
                habit.uuid = match.remoteUuid
                habitList.update(habit)
            }

            db.run("DELETE FROM SyncRegisters")
            registers.clear()
            lastTime = maxOf(lastTime, remote.values.maxOfOrNull { it.time } ?: 0L)
            val time = nextTime()
            val changes = HashMap<String, Register?>(remote)
            for ((key, value) in takeSnapshot(habitList)) {
                val remoteValue = remote[key]?.value
                if (remoteValue == value) continue
                if (remoteValue == null || preferLocal) changes[key] = Register(value, time, device)
            }
            val localOrder = currentOrder()
            val remoteOrder = remote[SyncKeys.ORDER]?.value?.split(",")?.filter { it.isNotEmpty() } ?: emptyList()
            val order = if (preferLocal) (localOrder + remoteOrder) else (remoteOrder + localOrder)
            changes[SyncKeys.ORDER] = Register(order.distinct().joinToString(","), time, device)

            discardDeleted(changes)
            store(changes)
            store(mapOf(JOINED_KEY to Register("1", 0, device)))
            applyToHabits(registers.keys)
        }
        isJoined = true
    }

    private fun nextTime(): Long {
        lastTime = maxOf(clock(), lastTime + 1)
        return lastTime
    }

    /** Removes the details of the habits that are deleted once the changes are made. */
    private fun discardDeleted(changes: MutableMap<String, Register?>) {
        val deleted = (registers.keys + changes.keys).filterTo(HashSet()) { key ->
            key.startsWith(SyncKeys.HABIT_PREFIX) && SyncKeys.suffixOf(key) == null &&
                (if (key in changes) changes[key] else registers[key])?.value == null
        }
        if (deleted.isEmpty()) return
        fun isDetail(key: String): Boolean {
            val uuid = SyncKeys.uuidOf(key) ?: return false
            return SyncKeys.habit(uuid) != key && SyncKeys.habit(uuid) in deleted
        }
        changes.keys.removeAll { isDetail(it) }
        for (key in registers.keys) if (isDetail(key)) changes[key] = null
    }

    private fun store(changes: Map<String, Register?>) {
        val insert = db.prepareStatement(
            "INSERT OR REPLACE INTO SyncRegisters(key, value, time, device) VALUES (?, ?, ?, ?)"
        )
        val delete = db.prepareStatement("DELETE FROM SyncRegisters WHERE key = ?")
        for ((key, register) in changes) {
            if (register == null) {
                delete.reset()
                delete.bindText(1, key)
                delete.step()
                registers.remove(key)
                continue
            }
            insert.reset()
            insert.bindText(1, key)
            if (register.value != null) insert.bindText(2, register.value) else insert.bindNull(2)
            insert.bindLong(3, register.time)
            insert.bindText(4, register.device)
            insert.step()
            if (key != JOINED_KEY) registers[key] = register
            lastTime = maxOf(lastTime, register.time)
        }
        insert.finalize()
        delete.finalize()
    }

    /** Modifies the habits so that they match the given registers. Returns true if something changed. */
    private fun applyToHabits(keys: Set<String>): Boolean {
        val current = takeSnapshot(habitList)
        val alive = aliveHabits(registers)
        var hasChanged = false

        for (habit in habitList.toList()) {
            if (habit.uuid == null || habit.uuid in alive) continue
            habitList.remove(habit)
            hasChanged = true
        }

        val differences = HashMap<String, MutableList<String>>()
        for (key in keys) {
            val register = registers[key] ?: continue
            if (current[key] == register.value) continue
            val uuid = SyncKeys.uuidOf(key) ?: continue
            if (uuid in alive) differences.getOrPut(uuid) { mutableListOf() }.add(key)
        }
        for ((uuid, differentKeys) in differences) {
            hasChanged = true
            val existing = habitList.getByUUID(uuid)
            val habit = existing ?: modelFactory.buildHabit().also { it.uuid = uuid }
            for (key in differentKeys) {
                if (!key.startsWith(SyncKeys.HABIT_PREFIX)) continue
                val field = HabitField.byKey[SyncKeys.suffixOf(key)] ?: continue
                field.write(habit, registers.getValue(key).value ?: continue)
            }
            if (existing == null) habitList.add(habit) else habitList.update(habit)
            for (key in differentKeys) {
                if (!key.startsWith(SyncKeys.ENTRY_PREFIX)) continue
                val date = LocalDate(SyncKeys.suffixOf(key)!!.toInt())
                habit.originalEntries.add(entryFromSyncValue(date, registers.getValue(key).value))
            }
            habit.recompute()
            habit.observable.notifyListeners()
        }

        val order = currentOrder()
        val newOrder = completeOrder(order) { registers[it] }
        if (order != newOrder) {
            hasChanged = true
            val habits = newOrder.mapNotNull { habitList.getByUUID(it) }
            for ((position, habit) in habits.withIndex()) habit.position = position
            habitList.update(habits)
        }
        if (hasChanged) habitList.resort()
        return hasChanged
    }

    private fun currentOrder(): List<String> =
        habitList.sortedBy { it.position }.mapNotNull { it.uuid }

    /**
     * Restricts the saved order to the given habits. The ones that it does not have go to the end,
     * oldest first, so that every device places them in the same way.
     */
    private fun completeOrder(existing: List<String>, registerOf: (String) -> Register?): List<String> {
        val existingSet = existing.toSet()
        val saved = registerOf(SyncKeys.ORDER)?.value?.split(",") ?: emptyList()
        val known = saved.filter { it in existingSet }
        val unknown = (existing - known.toSet()).sortedWith(
            compareBy({ registerOf(SyncKeys.habit(it))?.time ?: 0L }, { it })
        )
        return known + unknown
    }

    private fun aliveHabits(registers: Map<String, Register>): Set<String> =
        registers.entries.filter { (key, register) ->
            key.startsWith(SyncKeys.HABIT_PREFIX) && SyncKeys.suffixOf(key) == null && register.value != null
        }.mapTo(LinkedHashSet()) { SyncKeys.uuidOf(it.key)!! }

    private fun normalize(name: String) = name.trim().lowercase()

    companion object {
        private const val JOINED_KEY = "joined"
    }
}
