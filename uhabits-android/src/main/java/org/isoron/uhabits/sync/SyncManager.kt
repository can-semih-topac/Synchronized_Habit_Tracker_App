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
package org.isoron.uhabits.sync

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.tatarka.inject.annotations.Inject
import org.isoron.uhabits.AndroidDirFinder
import org.isoron.uhabits.core.AppScope
import org.isoron.uhabits.core.commands.Command
import org.isoron.uhabits.core.commands.CommandRunner
import org.isoron.uhabits.core.commands.SyncCommand
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.models.ModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory
import org.isoron.uhabits.core.sync.HabitMatch
import org.isoron.uhabits.core.sync.Register
import org.isoron.uhabits.core.sync.SyncEngine
import org.isoron.uhabits.core.sync.SyncSession
import org.isoron.uhabits.core.sync.SyncStorage
import org.isoron.uhabits.core.sync.UnsupportedSyncFormatException
import org.isoron.uhabits.inject.AppContext
import org.isoron.uhabits.utils.DatabaseUtils
import java.io.IOException
import java.util.UUID

enum class SyncStatus {
    OFF,
    SYNCING,
    UP_TO_DATE,
    OFFLINE,
    SIGN_IN_REQUIRED,
    APP_UPDATE_REQUIRED,
    FAILED
}

/** What was found in the other devices, before this device joins them. */
class SyncPreview(val remote: Map<String, Register>, val matches: List<HabitMatch>)

/** Keeps the habits of this device equal to the ones in the user's other devices. */
@AppScope
@Inject
class SyncManager(
    @param:AppContext private val context: Context,
    private val commandRunner: CommandRunner,
    private val habitList: HabitList,
    private val modelFactory: ModelFactory
) : CommandRunner.Listener {
    private val storage = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutex = Mutex()
    private val listeners = mutableListOf<Listener>()
    private var pendingSync: Job? = null

    val authorizer = GoogleAuthorizer(context)
    var remoteStorage: SyncStorage = DriveStorage(authorizer)

    private val device: String by lazy {
        storage.getString(DEVICE, null) ?: UUID.randomUUID().toString().replace("-", "").also {
            storage.edit { putString(DEVICE, it) }
        }
    }
    private val engine by lazy {
        SyncEngine(modelFactory as SQLModelFactory, habitList, device) { System.currentTimeMillis() }
    }
    private val session by lazy {
        SyncSession(engine, remoteStorage, device) { block -> commandRunner.runExclusively(block) }
    }

    val isEnabled: Boolean
        get() = storage.getBoolean(ENABLED, false)

    /** When everything was last known to be up to date, or zero if it never was. */
    val lastSyncTime: Long
        get() = storage.getLong(LAST_SYNC, 0)

    /** Details about the last failure, to be shown to the user. */
    var lastError: String? = null
        private set

    var status = if (isEnabled) SyncStatus.SYNCING else SyncStatus.OFF
        private set(value) {
            if (field == value) return
            field = value
            for (listener in listeners.toList()) listener.onSyncStatusChanged()
        }

    fun startListening() = commandRunner.addListener(this)

    fun stopListening() = commandRunner.removeListener(this)

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    override fun onCommandFinished(command: Command) {
        if (command is SyncCommand || !isEnabled) return
        if (status != SyncStatus.OFFLINE) status = SyncStatus.SYNCING
        // In case the app is closed before the changes are sent
        SyncJobService.scheduleOnce(context)
        pendingSync?.cancel()
        pendingSync = scope.launch {
            delay(DELAY_AFTER_CHANGE)
            // From here on, the next change must not interrupt it
            scope.launch { sync() }
        }
    }

    /** Synchronizes with the other devices now. Returns true if everything is up to date. */
    suspend fun sync(): Boolean = withContext(scope.coroutineContext) {
        mutex.withLock {
            if (!isEnabled) return@withLock false
            val isPending = pendingSync?.isActive == true
            status = try {
                withContext(Dispatchers.IO) {
                    check(engine.isJoined) { "This device has to be connected again" }
                    session.sync(
                        onWorkFound = { scope.launch { if (mutex.isLocked) status = SyncStatus.SYNCING } },
                        onHabitsChanged = {
                            withContext(Dispatchers.Main) { commandRunner.notifyListeners(SyncCommand) }
                        }
                    )
                }
                storage.edit { putLong(LAST_SYNC, System.currentTimeMillis()) }
                if (!isPending) SyncJobService.cancelOnce(context)
                if (pendingSync?.isActive == true) SyncStatus.SYNCING else SyncStatus.UP_TO_DATE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusOf(e)
            }
            status == SyncStatus.UP_TO_DATE
        }
    }

    /**
     * Looks at what is in the other devices, without modifying anything.
     *
     * @throws SignInRequiredException if the user needs to sign in first
     */
    suspend fun preview(): SyncPreview = withContext(Dispatchers.IO) {
        if (engine.isJoined) return@withContext SyncPreview(emptyMap(), emptyList())
        val remote = session.readAll()
        SyncPreview(remote, engine.findMatches(remote))
    }

    suspend fun countConflictingDays(preview: SyncPreview, matches: List<HabitMatch>): Int =
        withContext(Dispatchers.Default) { engine.countConflictingDays(preview.remote, matches) }

    /** Starts synchronizing, after saving a copy of the data of this device. */
    suspend fun enable(preview: SyncPreview, matches: List<HabitMatch>, preferLocal: Boolean) {
        withContext(Dispatchers.IO) {
            if (engine.isJoined) return@withContext
            commandRunner.runExclusively {
                val folder = AndroidDirFinder(context).getFilesDir("Backups")
                    ?: throw IOException("No place to save a backup")
                DatabaseUtils.saveDatabaseCopy(context, folder)
                engine.join(preview.remote, matches, preferLocal)
            }
        }
        storage.edit { putBoolean(ENABLED, true) }
        status = SyncStatus.SYNCING
        SyncJobService.schedulePeriodic(context)
        commandRunner.notifyListeners(SyncCommand)
        scope.launch { sync() }
    }

    /** Stops synchronizing. Everything is kept in this device and in the others. */
    fun disable() {
        pendingSync?.cancel()
        storage.edit { putBoolean(ENABLED, false) }
        SyncJobService.cancelAll(context)
        status = SyncStatus.OFF
    }

    /** Synchronizes in the background, unless that is already happening. */
    fun requestSync() {
        if (!mutex.isLocked) scope.launch { sync() }
    }

    fun statusOf(e: Exception): SyncStatus {
        Log.w("SyncManager", "Could not synchronize", e)
        lastError = e.message ?: e.javaClass.simpleName
        return when (e) {
            is SignInRequiredException -> SyncStatus.SIGN_IN_REQUIRED
            is UnsupportedSyncFormatException -> SyncStatus.APP_UPDATE_REQUIRED
            is IOException -> SyncStatus.OFFLINE
            else -> SyncStatus.FAILED
        }
    }

    interface Listener {
        fun onSyncStatusChanged()
    }

    companion object {
        private const val DEVICE = "device"
        private const val ENABLED = "enabled"
        private const val LAST_SYNC = "lastSync"
        private const val DELAY_AFTER_CHANGE = 2_000L
    }
}
