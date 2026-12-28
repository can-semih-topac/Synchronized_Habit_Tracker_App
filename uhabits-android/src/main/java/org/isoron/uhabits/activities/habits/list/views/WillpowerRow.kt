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
package org.isoron.uhabits.activities.habits.list.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import org.isoron.platform.gui.toInt
import org.isoron.platform.time.getToday
import org.isoron.uhabits.R
import org.isoron.uhabits.activities.common.views.RingView
import org.isoron.uhabits.core.models.Willpower
import org.isoron.uhabits.core.preferences.Preferences
import org.isoron.uhabits.core.ui.screens.habits.willpower.WillpowerPresenter
import org.isoron.uhabits.utils.currentTheme
import org.isoron.uhabits.utils.dim
import org.isoron.uhabits.utils.dp
import org.isoron.uhabits.utils.isRTL
import org.isoron.uhabits.utils.sres
import kotlin.math.roundToInt

/**
 * Read-only row, pinned above the habits, which shows the overall score and how successful each
 * day was. A line separates it from the list.
 */
class WillpowerRow(context: Context, prefs: Preferences) : LinearLayout(context) {
    private val color = currentTheme().color(WillpowerPresenter.COLOR).toInt()
    private val ring = RingView(context)
    private val label = TextView(context)
    private val panel = DailySuccessView(context, prefs, color)

    init {
        orientation = VERTICAL
        visibility = GONE

        val card = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = dp(1f)
            setBackgroundResource(R.drawable.ripple)
            setOnClickListener { this@WillpowerRow.performClick() }
        }
        ring.apply {
            val size = dp(22f).toInt()
            layoutParams = LayoutParams(size, size).apply {
                setMargins(dp(5f).toInt(), 0, dp(4f).toInt(), 0)
            }
            setThickness(dp(4f))
            setPrecision(0.01f)
            setColor(color)
        }
        label.apply {
            layoutParams = LayoutParams(0, WRAP_CONTENT, 1f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color)
        }
        card.addView(ring)
        card.addView(label)
        card.addView(panel)

        val margin = dp(3f).toInt()
        addView(
            card,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(margin, margin, margin, 0) }
        )
        val divider = View(context).apply { setBackgroundColor(color) }
        addView(
            divider,
            LayoutParams(MATCH_PARENT, dp(2f).toInt()).apply {
                setMargins(margin, dp(6f).toInt(), margin, dp(6f).toInt())
            }
        )
    }

    fun setWillpower(willpower: Willpower, isVisible: Boolean) {
        visibility = if (isVisible) VISIBLE else GONE
        ring.setPercentage(willpower.scoreToday.toFloat())
        label.text = resources.getString(
            R.string.willpower_with_score,
            (willpower.scoreToday * 100).roundToInt()
        )
        panel.willpower = willpower
        panel.invalidate()
    }

    fun setButtonCount(count: Int) {
        if (panel.columnCount == count) return
        panel.columnCount = count
        // This is called while the parent is being laid out, when new requests are ignored
        post { panel.requestLayout() }
    }

    fun setDataOffset(offset: Int) {
        panel.dataOffset = offset
        panel.invalidate()
    }
}

@SuppressLint("ViewConstructor")
private class DailySuccessView(
    context: Context,
    private val prefs: Preferences,
    private val activeColor: Int
) : View(context) {
    var willpower = Willpower(emptyList())
    var columnCount = 0
    var dataOffset = 0

    private val inactiveColor = sres.getColor(R.attr.contrast60)
    private val paint = TextPaint().apply {
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        textSize = dim(R.dimen.smallerTextSize)
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            columnCount * dim(R.dimen.checkmarkWidth).toInt(),
            dim(R.dimen.checkmarkHeight).toInt()
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val today = getToday()
        val columnWidth = dim(R.dimen.checkmarkWidth).toInt()
        val baseline = height / 2f - (paint.ascent() + paint.descent()) / 2
        val isFromRight = prefs.isCheckmarkSequenceReversed != isRTL()
        repeat(columnCount) { index ->
            val day = willpower.get(today.minus(index + dataOffset))
            val success = day?.success
            val text = if (success == null) "–" else "${(success * 100).roundToInt()}%"
            val column = if (isFromRight) columnCount - 1 - index else index
            paint.color = if (day?.isMostlyDone == true) activeColor else inactiveColor
            canvas.drawText(text, (column + 0.5f) * columnWidth, baseline, paint)
        }
    }
}
