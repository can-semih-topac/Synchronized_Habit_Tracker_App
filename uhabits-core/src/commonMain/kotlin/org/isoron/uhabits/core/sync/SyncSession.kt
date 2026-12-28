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

data class SyncFile(val id: String, val name: String)

/** Place, accessible to all devices, where each one leaves its data. Files are never modified. */
interface SyncStorage {
    suspend fun list(): List<SyncFile>

    /** Returns the contents of the file, or null if it does not exist anymore. */
    suspend fun read(file: SyncFile): String?
    suspend fun create(name: String, content: String): SyncFile
    suspend fun delete(file: SyncFile)
}

/**
 * Exchanges data with the other devices.
 *
 * Every device keeps a single file with everything that it knows, including what it learned from
 * the others. Since no device writes to the file of another one, they never overwrite each other.
 *
 * @param runExclusively runs a block while nothing else modifies the habits
 */
class SyncSession(
    private val engine: SyncEngine,
    private val storage: SyncStorage,
    private val device: String,
    private val runExclusively: suspend (suspend () -> Unit) -> Unit
) {
    private val seenFiles = HashSet<String>()
    private var uploadedFile: SyncFile? = null
    private var uploadedState: Map<String, Register>? = null

    /** Data of all devices, to be used when this one joins them. */
    suspend fun readAll(): Map<String, Register> = mergeRegisters(readStates(storage.list()))

    /**
     * Receives and sends whatever is necessary.
     *
     * @param onWorkFound called if there is something to transfer
     * @param onHabitsChanged called if the habits were modified by the data of another device
     */
    suspend fun sync(onWorkFound: () -> Unit = {}, onHabitsChanged: suspend () -> Unit = {}) {
        val (ownFiles, otherFiles) = storage.list().partition { it.name == fileName(device) }
        val newFiles = otherFiles.filter { it.id !in seenFiles }
        if (newFiles.isNotEmpty()) onWorkFound()
        val states = readStates(newFiles)

        var hasChanged = false
        var state: Map<String, Register> = emptyMap()
        runExclusively {
            if (states.isEmpty()) engine.recordLocalChanges() else hasChanged = engine.merge(mergeRegisters(states))
            state = engine.export()
        }
        seenFiles.addAll(newFiles.map { it.id })
        seenFiles.retainAll(otherFiles.map { it.id }.toSet())
        if (hasChanged) onHabitsChanged()

        if (uploadedFile !in ownFiles) findUploadedState(ownFiles)
        if (state != uploadedState) {
            onWorkFound()
            uploadedFile = storage.create(fileName(device), SyncFormat.encode(state))
            uploadedState = state
        }
        for (file in ownFiles) if (file != uploadedFile) storage.delete(file)
    }

    /** Finds out what was sent before the app was restarted. */
    private suspend fun findUploadedState(ownFiles: List<SyncFile>) {
        uploadedFile = ownFiles.firstOrNull()
        uploadedState = uploadedFile?.let { storage.read(it) }?.let { SyncFormat.decode(it) }
    }

    private suspend fun readStates(files: List<SyncFile>) =
        files.mapNotNull { storage.read(it) }.map { SyncFormat.decode(it) }

    private fun fileName(device: String) = "state-$device"
}
