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
package org.isoron.uhabits.core.database

import org.isoron.platform.io.Database
import org.isoron.platform.io.query
import org.isoron.platform.io.querySingle
import org.isoron.platform.io.run
import org.isoron.platform.time.LocalDate
import org.isoron.uhabits.core.models.HabitExtras
import org.isoron.uhabits.core.models.Importance
import org.isoron.uhabits.core.models.Pause

/**
 * Stores [HabitExtras], indexed by habit UUID. The table is created on demand, and is not part of
 * the numbered migrations, because those belong to Loop Habit Tracker.
 */
class HabitExtrasRepository(private val db: Database) {

    private var isTableReady = false

    private fun createTable() {
        if (isTableReady) return
        db.run(
            "CREATE TABLE IF NOT EXISTS $TABLE (uuid TEXT PRIMARY KEY, importance TEXT NOT NULL, " +
                "pauses TEXT NOT NULL, archived_on INTEGER)"
        )
        isTableReady = true
    }

    fun findAll(): Map<String, HabitExtras> {
        createTable()
        return readAll(db)
    }

    fun save(uuid: String, extras: HabitExtras) {
        createTable()
        db.run("INSERT OR REPLACE INTO $TABLE(uuid, importance, pauses, archived_on) VALUES (?, ?, ?, ?)") {
            bindText(1, uuid)
            bindText(2, extras.importance.serialize())
            bindText(3, Pause.serialize(extras.pauses))
            val archivedOn = extras.archivedOn
            if (archivedOn != null) bindInt(4, archivedOn.daysSince2000) else bindNull(4)
        }
    }

    fun delete(uuid: String) {
        createTable()
        db.run("DELETE FROM $TABLE WHERE uuid = ?") { bindText(1, uuid) }
    }

    fun deleteAll() {
        createTable()
        db.run("DELETE FROM $TABLE")
    }

    companion object {
        private const val TABLE = "HabitExtras"

        /** Reads the extras in a database that may have been created by Loop Habit Tracker. */
        fun readAll(db: Database): Map<String, HabitExtras> {
            val exists = db.querySingle(
                "SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = '$TABLE'"
            ) { it.getInt(0) }
            if (exists != 1) return emptyMap()
            val result = mutableMapOf<String, HabitExtras>()
            db.query("SELECT uuid, importance, pauses, archived_on FROM $TABLE") {
                result[it.getText(0)] = HabitExtras(
                    importance = Importance.parse(it.getText(1)),
                    pauses = Pause.parse(it.getText(2)),
                    archivedOn = it.getIntOrNull(3)?.let { d -> LocalDate(d) }
                )
            }
            return result
        }
    }
}
