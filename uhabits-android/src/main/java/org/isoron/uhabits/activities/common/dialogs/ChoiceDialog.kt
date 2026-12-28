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

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.isoron.uhabits.R
import org.isoron.uhabits.utils.dismissCurrentAndShow
import org.isoron.uhabits.utils.dp
import org.isoron.uhabits.utils.sres

data class Choice(val title: String, val description: String? = null)

/** Shows each choice as a separate box. The dialog closes when one of them is touched. */
fun Context.showChoiceDialog(
    title: String,
    choices: List<Choice>,
    message: String? = null,
    selected: Int = -1,
    onPicked: (Int) -> Unit
) {
    val list = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20f).toInt(), dp(12f).toInt(), dp(20f).toInt(), 0)
    }
    if (message != null) {
        list.addView(
            TextView(this).apply {
                text = message
                textSize = 15f
                setTextColor(sres.getColor(R.attr.contrast80))
                setLineSpacing(0f, 1.15f)
                setPadding(dp(4f).toInt(), 0, dp(4f).toInt(), dp(12f).toInt())
            }
        )
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle(title)
        .setView(ScrollView(this).apply { addView(list) })
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    for ((i, choice) in choices.withIndex()) {
        val view = buildChoiceView(choice, i == selected)
        view.setOnClickListener {
            dialog.dismiss()
            onPicked(i)
        }
        val params = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        params.bottomMargin = list.dp(8f).toInt()
        list.addView(view, params)
    }
    dialog.dismissCurrentAndShow()
}

private fun Context.buildChoiceView(choice: Choice, isChecked: Boolean): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.choice_background)
        isSelected = isChecked
        isFocusable = true
        minimumHeight = dp(52f).toInt()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f).toInt(), dp(12f).toInt(), dp(16f).toInt(), dp(12f).toInt())
        addView(
            TextView(context).apply {
                text = choice.title
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(sres.getColor(if (isChecked) R.attr.aboutScreenColor else R.attr.contrast100))
            }
        )
        if (choice.description != null) {
            addView(
                TextView(context).apply {
                    text = choice.description
                    textSize = 14f
                    setTextColor(sres.getColor(R.attr.contrast80))
                    setPadding(0, dp(2f).toInt(), 0, 0)
                }
            )
        }
    }
