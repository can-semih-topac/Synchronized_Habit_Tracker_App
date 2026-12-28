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
package org.isoron.uhabits.lock

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import org.isoron.uhabits.R
import org.isoron.uhabits.utils.InterfaceUtils
import org.isoron.uhabits.utils.dp
import org.isoron.uhabits.utils.sres

/** Covers the whole screen while the app is locked. */
@SuppressLint("ViewConstructor")
class LockView(context: Context, onUnlock: () -> Unit) : LinearLayout(context) {
    init {
        id = R.id.appLock
        orientation = VERTICAL
        gravity = Gravity.CENTER
        elevation = dp(100f)
        // Nothing below may be touched
        isClickable = true
        setBackgroundColor(sres.getColor(R.attr.windowBackgroundColor))
        addView(
            TextView(context).apply {
                typeface = InterfaceUtils.getFontAwesome(context)
                setText(R.string.fa_lock)
                textSize = 48f
                gravity = Gravity.CENTER
                setTextColor(sres.getColor(R.attr.aboutScreenColor))
            }
        )
        addView(
            TextView(context).apply {
                setText(R.string.app_lock_locked)
                textSize = 18f
                gravity = Gravity.CENTER
                setTextColor(sres.getColor(R.attr.contrast100))
                setPadding(0, dp(16f).toInt(), 0, dp(24f).toInt())
            }
        )
        addView(
            MaterialButton(context).apply {
                setText(R.string.app_lock_unlock)
                isAllCaps = false
                letterSpacing = 0f
                textSize = 16f
                cornerRadius = dp(24f).toInt()
                setBackgroundColor(sres.getColor(R.attr.aboutScreenColor))
                setTextColor(sres.getColor(R.attr.contrast0))
                setOnClickListener { onUnlock() }
            },
            LayoutParams(WRAP_CONTENT, dp(56f).toInt())
        )
    }
}
