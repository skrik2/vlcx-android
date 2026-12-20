/*
 * HighlightMarkersView.kt
 *
 * Copyright © 2026 VLC authors and VideoLAN
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; either version 2 of the License, or (at your option)
 * any later version.
 */

package org.videolan.vlc.gui.video.highlights

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import org.videolan.vlc.R

/**
 * Draws highlight start markers above the player seek bar.
 * Segments and points use different colors; markers of highlights containing the
 * current playback position are drawn bigger with an outline.
 */
class HighlightMarkersView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var markers: List<ResolvedHighlight> = emptyList()
    private var durationMs: Long = 0L
    private var currentTimeMs: Long = 0L
    private val density = resources.displayMetrics.density
    private val rect = RectF()

    private val segmentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.highlight_segment)
        style = Paint.Style.FILL
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.highlight_point)
        style = Paint.Style.FILL
    }
    private val activeOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.highlight_active)
        style = Paint.Style.STROKE
        strokeWidth = density * 1.5f
    }
    private val darkOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99000000.toInt()
        style = Paint.Style.STROKE
        strokeWidth = density * 1.2f
    }

    fun setData(items: List<ResolvedHighlight>, duration: Long) {
        if (markers != items || durationMs != duration) {
            markers = items
            durationMs = duration
            invalidate()
        }
    }

    fun setCurrentTime(timeMs: Long) {
        if (currentTimeMs != timeMs) {
            currentTimeMs = timeMs
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val duration = durationMs
        if (duration <= 0L || markers.isEmpty()) return
        val left = paddingLeft.toFloat()
        val right = width - paddingRight.toFloat()
        if (right <= left || height <= 0) return
        val span = right - left
        val height = height.toFloat()

        for (marker in markers) {
            val ratio = (marker.startMs.toDouble() / duration.toDouble()).coerceIn(0.0, 1.0)
            val x = left + (span * ratio).toFloat()
            val active = marker.endMs > marker.startMs &&
                    currentTimeMs >= marker.startMs && currentTimeMs < marker.endMs
            val paint = if (marker.isSegment) segmentPaint else pointPaint
            val barWidth = density * if (active) 5.5f else 3.5f
            val barHeight = if (active) height else height * 0.68f
            val top = (height - barHeight) / 2f
            rect.set(x - barWidth / 2f, top, x + barWidth / 2f, top + barHeight)
            val radius = barWidth / 2f
            paint.alpha = if (active) 255 else 235
            canvas.drawRoundRect(rect, radius, radius, paint)
            canvas.drawRoundRect(rect, radius, radius, darkOutlinePaint)
            if (active) {
                rect.inset(-density, -density * 0.5f)
                canvas.drawRoundRect(rect, radius + density, radius + density, activeOutlinePaint)
            }
        }
    }
}
