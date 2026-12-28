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
package org.isoron.uhabits.activities.common.dialogs

import android.app.DatePickerDialog
import android.content.Context
import androidx.appcompat.app.AlertDialog
import org.isoron.platform.time.LocalDate
import org.isoron.platform.time.getToday
import org.isoron.uhabits.R
import org.isoron.uhabits.utils.dismissCurrentAndShow
import java.util.Calendar

/**
 * Asks for how long habits should be paused. The callback receives the last day of the pause, or
 * null if the user will resume the habits manually.
 */
fun Context.showPauseDialog(onConfirmed: (LocalDate?) -> Unit) {
    val today = getToday()
    val options = arrayOf(
        getString(R.string.pause_until_resumed),
        getString(R.string.pause_one_week),
        getString(R.string.pause_two_weeks),
        getString(R.string.pause_pick_date)
    )
    AlertDialog.Builder(this)
        .setTitle(R.string.pause_habit)
        .setItems(options) { _, which ->
            when (which) {
                0 -> onConfirmed(null)
                1 -> onConfirmed(today.plus(6))
                2 -> onConfirmed(today.plus(13))
                else -> showResumeDatePicker(today, onConfirmed)
            }
        }
        .setNegativeButton(android.R.string.cancel, null)
        .create()
        .dismissCurrentAndShow()
}

private fun Context.showResumeDatePicker(today: LocalDate, onConfirmed: (LocalDate?) -> Unit) {
    val initial = today.plus(7)
    val dialog = DatePickerDialog(
        this,
        { _, year, month, day -> onConfirmed(LocalDate(year, month + 1, day).minus(1)) },
        initial.year,
        initial.month - 1,
        initial.day
    )
    val tomorrow = today.plus(1)
    dialog.setTitle(R.string.pause_pick_date_title)
    dialog.datePicker.minDate = Calendar.getInstance().apply {
        clear()
        set(tomorrow.year, tomorrow.month - 1, tomorrow.day)
    }.timeInMillis
    dialog.dismissCurrentAndShow()
}
