/*
 * Copyright (C) 2016-2025 Álinson Santos Xavier <git@axavier.org>
 *
 * This file is part of Loop Habit Tracker.
 *
 * Loop Habit Tracker is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * Loop Habit Tracker is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.activities.common.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import org.isoron.platform.time.JavaLocalDateFormatter
import org.isoron.platform.time.LocalDate
import org.isoron.platform.time.getToday
import org.isoron.uhabits.R
import org.isoron.uhabits.core.models.Score
import org.isoron.uhabits.utils.InterfaceUtils.dpToPixels
import org.isoron.uhabits.utils.InterfaceUtils.getDimension
import org.isoron.uhabits.utils.StyledResources
import java.util.LinkedList
import java.util.Locale
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ScoreChart : ScrollableChart {
    private var pGrid: Paint? = null
    private var em = 0f
    private var dateFormatter: JavaLocalDateFormatter? = null
    private var pText: Paint? = null
    private var pGraph: Paint? = null
    private var rect: RectF? = null
    private var prevRect: RectF? = null
    private var baseSize = 0
    private var internalPaddingTop = 0
    private var columnWidth = 0f
    private var columnHeight = 0
    private var nColumns = 0
    private var textColor = 0
    private var gridColor = 0
    private var bubbleColor = 0
    private var bubbleTextColor = 0
    private var scores: List<Score>? = null
    private var primaryColor = 0

    @Deprecated("")
    private var bucketSize = 7
    private var internalBackgroundColor = 0
    private var internalDrawingCache: Bitmap? = null
    private var cacheCanvas: Canvas? = null
    private var isTransparencyEnabled = false
    private var skipYear = 0
    private var previousYearText: String? = null
    private var previousMonthText: String? = null

    /** Point touched by the user. Its value stays visible until another place is touched. */
    private var touchedDate: LocalDate? = null

    /** Point under a stylus or mouse. Its value is visible only while the pointer is near. */
    private var hoveredDate: LocalDate? = null
    private val pBubble = Paint(Paint.ANTI_ALIAS_FLAG)

    constructor(context: Context?) : super(context) {
        init()
    }

    constructor(context: Context?, attrs: AttributeSet?) : super(context, attrs) {
        init()
    }

    fun populateWithRandomData() {
        val random = Random()
        val newScores = LinkedList<Score>()
        var previous = 0.5
        val today = getToday()
        for (i in 1..99) {
            val step = 0.1
            var current = previous + random.nextDouble() * step * 2 - step
            current = max(0.0, min(1.0, current))
            newScores.add(Score(today.minus(i), current))
            previous = current
        }
        scores = newScores
    }

    fun setBucketSize(bucketSize: Int) {
        this.bucketSize = bucketSize
        postInvalidate()
    }

    fun setIsTransparencyEnabled(enabled: Boolean) {
        isTransparencyEnabled = enabled
        postInvalidate()
    }

    fun setColor(primaryColor: Int) {
        this.primaryColor = primaryColor
        postInvalidate()
    }

    fun setScores(scores: List<Score>) {
        this.scores = scores
        postInvalidate()
    }

    override fun onSingleTapUp(e: MotionEvent): Boolean {
        val date = dateAt(e.x, e.y)
        touchedDate = if (date == touchedDate) null else date
        invalidate()
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val date = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_EXIT -> null
            else -> dateAt(event.x, event.y)
        }
        if (date != hoveredDate) {
            hoveredDate = date
            invalidate()
        }
        return true
    }

    private fun dateAt(x: Float, y: Float): LocalDate? {
        if (nColumns == 0 || y > internalPaddingTop + columnHeight) return null
        val column = (x / columnWidth).toInt().coerceIn(0, nColumns - 1)
        return scores?.getOrNull(nColumns - column - 1 + dataOffset)?.date
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val activeCanvas: Canvas?
        if (isTransparencyEnabled) {
            if (internalDrawingCache == null) initCache(width, height)
            activeCanvas = cacheCanvas
            internalDrawingCache!!.eraseColor(Color.TRANSPARENT)
        } else {
            activeCanvas = canvas
        }
        if (scores == null) return
        rect!![0f, 0f, nColumns * columnWidth] = columnHeight.toFloat()
        rect!!.offset(0f, internalPaddingTop.toFloat())
        drawGrid(activeCanvas, rect)
        pText!!.color = textColor
        pGraph!!.color = primaryColor
        prevRect!!.setEmpty()
        previousMonthText = ""
        previousYearText = ""
        skipYear = 0
        for (k in 0 until nColumns) {
            val offset = nColumns - k - 1 + dataOffset
            if (offset >= scores!!.size) continue
            val score = scores!![offset].value
            val date = scores!![offset].date
            val height = (columnHeight * score).toInt()
            rect!![0f, 0f, baseSize.toFloat()] = baseSize.toFloat()
            rect!!.offset(
                k * columnWidth + (columnWidth - baseSize) / 2,
                (
                    internalPaddingTop + columnHeight - height - baseSize / 2
                    ).toFloat()
            )
            if (!prevRect!!.isEmpty) {
                drawLine(activeCanvas, prevRect, rect)
                drawMarker(activeCanvas, prevRect)
            }
            if (k == nColumns - 1) drawMarker(activeCanvas, rect)
            prevRect!!.set(rect!!)
            rect!![0f, 0f, columnWidth] = columnHeight.toFloat()
            rect!!.offset(k * columnWidth, internalPaddingTop.toFloat())
            drawFooter(activeCanvas, rect, date)
        }
        if (activeCanvas !== canvas) canvas.drawBitmap(internalDrawingCache!!, 0f, 0f, null)
        drawSelection(canvas)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(
        width: Int,
        height: Int,
        oldWidth: Int,
        oldHeight: Int
    ) {
        var height = height
        if (height < 9) height = 200
        val maxTextSize = getDimension(context, R.dimen.tinyTextSize)
        val textSize = height * 0.06f
        pText!!.textSize = min(textSize, maxTextSize)
        em = pText!!.fontSpacing
        val footerHeight = (3 * em).toInt()
        internalPaddingTop = em.toInt()
        baseSize = (height - footerHeight - internalPaddingTop) / 8
        columnWidth = baseSize.toFloat()
        columnWidth = max(columnWidth, maxDayWidth * 1.5f)
        columnWidth = max(columnWidth, maxMonthWidth * 1.2f)
        nColumns = (width / columnWidth).toInt()
        columnWidth = width.toFloat() / nColumns
        setScrollerBucketSize(columnWidth.toInt())
        columnHeight = 8 * baseSize
        val minStrokeWidth = dpToPixels(context, 1f)
        pGraph!!.textSize = baseSize * 0.5f
        pGraph!!.strokeWidth = baseSize * 0.1f
        pGrid!!.strokeWidth = min(minStrokeWidth, baseSize * 0.05f)
        if (isTransparencyEnabled) initCache(width, height)
    }

    private fun drawFooter(canvas: Canvas?, rect: RectF?, date: LocalDate) {
        val df = dateFormatter ?: return
        val yearText = date.year.toString()
        val monthText = df.shortMonthName(date)
        val dayText = date.day.toString()
        val text: String
        var shouldPrintYear = true
        if (yearText == previousYearText) shouldPrintYear = false
        if (bucketSize >= 365 && date.year % 2 != 0) shouldPrintYear = false
        if (skipYear > 0) {
            skipYear--
            shouldPrintYear = false
        }
        if (shouldPrintYear) {
            previousYearText = yearText
            previousMonthText = ""
            pText!!.textAlign = Paint.Align.CENTER
            canvas!!.drawText(
                yearText,
                rect!!.centerX(),
                rect.bottom + em * 2.2f,
                pText!!
            )
            skipYear = 1
        }
        if (bucketSize < 365) {
            if (monthText != previousMonthText) {
                previousMonthText = monthText
                text = monthText
            } else {
                text = dayText
            }
            pText!!.textAlign = Paint.Align.CENTER
            canvas!!.drawText(
                text,
                rect!!.centerX(),
                rect.bottom + em * 1.2f,
                pText!!
            )
        }
    }

    private fun drawGrid(canvas: Canvas?, rGrid: RectF?) {
        val nRows = 5
        val rowHeight = rGrid!!.height() / nRows
        pText!!.textAlign = Paint.Align.LEFT
        pText!!.color = textColor
        pGrid!!.color = gridColor
        for (i in 0 until nRows) {
            canvas!!.drawText(
                String.format("%d%%", 100 - i * 100 / nRows),
                rGrid.left + 0.5f * em,
                rGrid.top + 1f * em,
                pText!!
            )
            canvas.drawLine(
                rGrid.left,
                rGrid.top,
                rGrid.right,
                rGrid.top,
                pGrid!!
            )
            rGrid.offset(0f, rowHeight)
        }
        canvas!!.drawLine(rGrid.left, rGrid.top, rGrid.right, rGrid.top, pGrid!!)
    }

    private fun drawLine(canvas: Canvas?, rectFrom: RectF?, rectTo: RectF?) {
        pGraph!!.color = primaryColor
        canvas!!.drawLine(
            rectFrom!!.centerX(),
            rectFrom.centerY(),
            rectTo!!.centerX(),
            rectTo.centerY(),
            pGraph!!
        )
    }

    /** Emphasizes the selected point, and writes its value and date in a bubble next to it. */
    private fun drawSelection(canvas: Canvas) {
        val date = hoveredDate ?: touchedDate ?: return
        val offset = scores!!.indexOfFirst { it.date == date }
        val column = nColumns - 1 - (offset - dataOffset)
        if (offset < 0 || column !in 0 until nColumns) return
        val value = scores!![offset].value
        val x = (column + 0.5f) * columnWidth
        val y = internalPaddingTop + columnHeight * (1 - value.toFloat())
        val radius = baseSize * 0.3f
        pBubble.color = primaryColor
        canvas.drawCircle(x, y, radius, pBubble)

        val valueText = String.format("%d%%", (value * 100).roundToInt())
        val dateText = describe(date)
        val valueSize = getDimension(context, R.dimen.regularTextSize)
        val dateSize = getDimension(context, R.dimen.smallTextSize)
        val padding = dpToPixels(context, 8f)
        pBubble.textAlign = Paint.Align.CENTER
        pBubble.textSize = valueSize
        pBubble.isFakeBoldText = true
        var bubbleWidth = pBubble.measureText(valueText)
        pBubble.textSize = dateSize
        pBubble.isFakeBoldText = false
        bubbleWidth = max(bubbleWidth, pBubble.measureText(dateText)) + 2 * padding
        val bubbleHeight = (valueSize + dateSize) * 1.2f + padding

        // Stay above the point where possible, and always inside the chart
        val left = (x - bubbleWidth / 2).coerceIn(0f, max(0f, width - bubbleWidth))
        var top = y - radius - padding / 2 - bubbleHeight
        if (top < 0) top = y + radius + padding / 2
        val corner = dpToPixels(context, 8f)
        pBubble.color = bubbleColor
        canvas.drawRoundRect(left, top, left + bubbleWidth, top + bubbleHeight, corner, corner, pBubble)
        pBubble.color = bubbleTextColor
        val center = left + bubbleWidth / 2
        val valueBaseline = top + padding / 2 + valueSize
        pBubble.textSize = valueSize
        pBubble.isFakeBoldText = true
        canvas.drawText(valueText, center, valueBaseline, pBubble)
        pBubble.textSize = dateSize
        pBubble.isFakeBoldText = false
        canvas.drawText(dateText, center, valueBaseline + dateSize * 1.25f, pBubble)
    }

    private fun describe(date: LocalDate): String {
        val month = dateFormatter?.shortMonthName(date)
        return when {
            bucketSize >= 365 -> "${date.year}"
            bucketSize >= 28 -> "$month ${date.year}"
            else -> "${date.day} $month ${date.year}"
        }
    }

    private fun drawMarker(canvas: Canvas?, rect: RectF?) {
        rect!!.inset(baseSize * 0.225f, baseSize * 0.225f)
        setModeOrColor(pGraph, XFERMODE_CLEAR, internalBackgroundColor)
        canvas!!.drawOval(rect, pGraph!!)
        rect.inset(baseSize * 0.1f, baseSize * 0.1f)
        setModeOrColor(pGraph, XFERMODE_SRC, primaryColor)
        canvas.drawOval(rect, pGraph!!)

//        rect.inset(baseSize * 0.1f, baseSize * 0.1f);
//        setModeOrColor(pGraph, XFERMODE_CLEAR, backgroundColor);
//        canvas.drawOval(rect, pGraph);
        if (isTransparencyEnabled) pGraph!!.xfermode = XFERMODE_SRC
    }

    private val maxDayWidth: Float
        private get() {
            val df = dateFormatter ?: return 0f
            var maxDayWidth = 0f
            for (i in 1..12) {
                val date = LocalDate(2020, i, 1)
                val monthWidth = pText!!.measureText(df.shortMonthName(date))
                maxDayWidth = max(maxDayWidth, monthWidth)
            }
            return maxDayWidth
        }
    private val maxMonthWidth: Float
        private get() {
            val df = dateFormatter ?: return 0f
            var maxMonthWidth = 0f
            for (i in 1..12) {
                val date = LocalDate(2020, i, 1)
                val monthWidth = pText!!.measureText(df.shortMonthName(date))
                maxMonthWidth = max(maxMonthWidth, monthWidth)
            }
            return maxMonthWidth
        }

    private fun init() {
        initPaints()
        initColors()
        initDateFormats()
        initRects()
    }

    private fun initCache(width: Int, height: Int) {
        if (internalDrawingCache != null) internalDrawingCache!!.recycle()
        val newDrawingCache = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        internalDrawingCache = newDrawingCache
        cacheCanvas = Canvas(newDrawingCache)
    }

    private fun initColors() {
        val res = StyledResources(context)
        primaryColor = Color.BLACK
        textColor = res.getColor(R.attr.contrast60)
        gridColor = res.getColor(R.attr.contrast20)
        bubbleColor = res.getColor(R.attr.contrast80)
        bubbleTextColor = res.getColor(R.attr.contrast0)
        internalBackgroundColor = res.getColor(R.attr.cardBgColor)
    }

    private fun initDateFormats() {
        dateFormatter = JavaLocalDateFormatter(Locale.getDefault())
    }

    private fun initPaints() {
        pText = Paint()
        pText!!.isAntiAlias = true
        pGraph = Paint()
        pGraph!!.textAlign = Paint.Align.CENTER
        pGraph!!.isAntiAlias = true
        pGrid = Paint()
        pGrid!!.isAntiAlias = true
    }

    private fun initRects() {
        rect = RectF()
        prevRect = RectF()
    }

    private fun setModeOrColor(p: Paint?, mode: PorterDuffXfermode, color: Int) {
        if (isTransparencyEnabled) p!!.xfermode = mode else p!!.color = color
    }

    companion object {
        private val XFERMODE_CLEAR = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        private val XFERMODE_SRC = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
}
