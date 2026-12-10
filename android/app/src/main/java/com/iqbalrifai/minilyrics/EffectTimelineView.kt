package com.iqbalrifai.minilyrics

import android.view.View

/**
 * After Effects-style property timeline: ruler with playhead, one lane
 * per property track, keyframe diamonds that can be selected and
 * dragged in time. Tap a lane to select the track and move the
 * playhead; drag the ruler to scrub. Zoom narrows the visible window
 * around the playhead for phone use.
 */
class EffectTimelineView(ctx: android.content.Context) : View(ctx) {
    var state: KeyframeEffectState? = null
    var labelFor: (String) -> String = { it }
    var playheadMs = 0
    var visibleMs = KeyframeEffectState.DURATION_MS
    var selectedTrack = "scale"
    var selectedKey: EffectKeyframe? = null
    var onSelect: ((String, EffectKeyframe?) -> Unit)? = null
    var onKeyframeMoved: (() -> Unit)? = null
    var onScrub: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = v * density
    private val paint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val textPaint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * density }
    private var dragKey: EffectKeyframe? = null
    private var scrubbing = false

    private fun labelWidth() = dp(108)
    private fun rulerHeight() = dp(30)
    private fun laneHeight() = dp(40)
    private fun windowStart(): Int {
        val maxStart = KeyframeEffectState.DURATION_MS - visibleMs
        return (playheadMs - visibleMs / 2).coerceIn(0, maxOf(0, maxStart))
    }
    private fun xFor(ms: Int): Float {
        val laneW = width - labelWidth() - dp(8)
        return labelWidth() + laneW * (ms - windowStart()) / visibleMs
    }
    private fun msFor(x: Float): Int {
        val laneW = width - labelWidth() - dp(8)
        return (windowStart() + (x - labelWidth()) / laneW * visibleMs)
            .toInt().coerceIn(0, KeyframeEffectState.DURATION_MS)
    }
    private fun laneY(index: Int) = rulerHeight() + index * laneHeight()

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val st = state ?: return
        // Ruler: second labels (0, 0.5s, 1.0s, 1.5s, 2.0s at full
        // zoom); the step adapts so labels never crowd when zoomed in.
        val step = when {
            visibleMs >= 2000 -> 500
            visibleMs >= 1000 -> 250
            else -> 125
        }
        textPaint.color = Ui.SECONDARY
        paint.color = 0xFF48484A.toInt(); paint.strokeWidth = 1f
        paint.style = android.graphics.Paint.Style.STROKE
        var tick = (windowStart() / step) * step
        while (tick <= windowStart() + visibleMs) {
            val x = xFor(tick)
            if (x >= labelWidth() - dp(2)) {
                canvas.drawLine(x, rulerHeight() - dp(7), x,
                    rulerHeight(), paint)
                val label = if (tick == 0) "0" else String.format(
                    java.util.Locale.US, "%.2fs", tick / 1000f)
                    .replace(Regex("0s$"), "s")
                val tw = textPaint.measureText(label)
                val lx = (x - tw / 2).coerceIn(labelWidth(),
                    maxOf(labelWidth(), width - dp(8) - tw))
                canvas.drawText(label, lx, dp(14), textPaint)
            }
            tick += step
        }
        for ((index, track) in KeyframeEffectState.TRACKS.withIndex()) {
            val top = laneY(index)
            val midY = top + laneHeight() / 2
            if (track == selectedTrack) {
                paint.color = Ui.CARD2; paint.style =
                    android.graphics.Paint.Style.FILL
                canvas.drawRoundRect(0f, top + dp(2), width.toFloat(),
                    top + laneHeight() - dp(2), dp(10), dp(10), paint)
            }
            textPaint.color = if (track == selectedTrack) Ui.TEXT
                else Ui.SECONDARY
            canvas.drawText(labelFor(track), dp(6), midY + dp(4), textPaint)
            paint.color = 0xFF48484A.toInt()
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = 1f
            canvas.drawLine(labelWidth(), midY, width - dp(8), midY, paint)
            if (index < KeyframeEffectState.TRACKS.lastIndex) {
                paint.color = 0xFF2C2C2E.toInt()
                canvas.drawLine(labelWidth(), top + laneHeight(),
                    width - dp(8), top + laneHeight(), paint)
            }
            for (key in st.tracks[track].orEmpty()) {
                val x = xFor(key.timeMs)
                if (x < labelWidth() - dp(10) || x > width) continue
                val r = if (key === selectedKey) dp(9) else dp(8)
                val path = android.graphics.Path().apply {
                    moveTo(x, midY - r); lineTo(x + r, midY)
                    lineTo(x, midY + r); lineTo(x - r, midY); close()
                }
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = if (key === selectedKey) Ui.ACCENT_TEXT
                    else 0xFFFFD60A.toInt()
                canvas.drawPath(path, paint)
                if (key === selectedKey) {
                    paint.style = android.graphics.Paint.Style.STROKE
                    paint.color = Ui.TEXT; paint.strokeWidth = 1.5f * density
                    canvas.drawPath(path, paint)
                }
            }
        }
        // Playhead line with a handle in the ruler.
        val px = xFor(playheadMs)
        paint.color = Ui.ACCENT_TEXT; paint.strokeWidth = 2f * density
        paint.style = android.graphics.Paint.Style.STROKE
        canvas.drawLine(px, rulerHeight() - dp(4), px,
            height.toFloat(), paint)
        paint.style = android.graphics.Paint.Style.FILL
        canvas.drawRoundRect(px - dp(7), dp(4), px + dp(7),
            rulerHeight() - dp(2), dp(6), dp(6), paint)
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        val st = state ?: return super.onTouchEvent(event)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                // Diamond hit test first.
                for ((index, track) in KeyframeEffectState.TRACKS.withIndex()) {
                    val midY = laneY(index) + laneHeight() / 2
                    for (key in st.tracks[track].orEmpty()) {
                        if (kotlin.math.abs(event.x - xFor(key.timeMs)) < dp(22) &&
                            kotlin.math.abs(event.y - midY) < dp(22)) {
                            selectedTrack = track; selectedKey = key
                            dragKey = key
                            onSelect?.invoke(track, key)
                            invalidate(); return true
                        }
                    }
                }
                if (event.y < rulerHeight()) {
                    scrubbing = true; onScrub?.invoke(msFor(event.x))
                    return true
                }
                val index = ((event.y - rulerHeight()) / laneHeight())
                    .toInt().coerceIn(0, KeyframeEffectState.TRACKS.lastIndex)
                selectedTrack = KeyframeEffectState.TRACKS[index]
                selectedKey = st.tracks[selectedTrack]
                    ?.minByOrNull { kotlin.math.abs(it.timeMs - playheadMs) }
                onSelect?.invoke(selectedTrack, selectedKey)
                scrubbing = true; onScrub?.invoke(msFor(event.x))
                invalidate(); return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val key = dragKey
                if (key != null) {
                    val list = st.tracks[selectedTrack].orEmpty()
                        .sortedBy { it.timeMs }
                    val idx = list.indexOf(key)
                    val minT = if (idx > 0) list[idx - 1].timeMs + 10 else 0
                    val maxT = if (idx in 0 until list.lastIndex)
                        list[idx + 1].timeMs - 10
                    else KeyframeEffectState.DURATION_MS
                    key.timeMs = msFor(event.x).coerceIn(minT, maxOf(minT, maxT))
                    onScrub?.invoke(key.timeMs)
                    invalidate(); return true
                }
                if (scrubbing) { onScrub?.invoke(msFor(event.x)); return true }
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragKey != null) {
                    st.tracks[selectedTrack]?.sortBy { it.timeMs }
                    dragKey = null; onKeyframeMoved?.invoke()
                }
                scrubbing = false
                performClick(); return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick(); return true
    }
}
