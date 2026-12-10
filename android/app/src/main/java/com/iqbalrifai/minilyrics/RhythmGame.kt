package com.iqbalrifai.minilyrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Easter-egg rhythm minigame (tap the © py7hon credit name in About x7), Guitar Hero style:
 * notes travel down a 4-lane fretboard toward the hit line; tap or
 * hold the lane buttons at the bottom as notes cross it.
 *
 * Pattern comes from the current song's lyric word timings when
 * available, else line timings, else a beat grid phase-aligned to
 * the next lyric line, else a demo pattern when nothing is playing.
 * Notes are hit against a smoothed song clock slewed to the shared
 * MediaSession anchor (+ lyric offset + adjustable latency), starting
 * at the current playback position -- never from zero.
 */
class RhythmGameView(ctx: Context) : View(ctx) {
    private data class Note(val timeMs: Long, val lane: Int,
                            var state: Int = 0) // 0 pending 1 hit 2 missed

    private val laneColors = intArrayOf(
        0xFF30D158.toInt(), 0xFFFF453A.toInt(),
        0xFFFFD60A.toInt(), 0xFF0A84FF.toInt())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var notes: List<Note> = emptyList()
    private var title = ""
    private var demo = false
    private var demoStartElapsed = 0L
    private var score = 0
    private var combo = 0
    private var maxCombo = 0
    private var misses = 0
    private var hits = 0
    private var judgement = ""
    private var judgementAt = 0L
    private val laneHeld = BooleanArray(4)
    private var finished = false
    private var framePosted = false
    // Smoothed song clock (ms): advances by vsync dt, slews toward
    // the shared MediaSession anchor so anchor re-poll jumps do not
    // jerk notes off the beat. Snaps only on seek/track change.
    private var songClockMs = 0.0
    private var clockInit = false
    private var lastFrameNanos = 0L
    private val prefs = Prefs(ctx)

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            advanceClock(frameTimeNanos)
            updateMisses()
            invalidate()
            if (isAttachedToWindow) postFrame()
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        startGame()
    }

    private fun postFrame() {
        if (!framePosted) {
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); postFrame()
    }

    override fun onDetachedFromWindow() {
        if (framePosted) {
            Choreographer.getInstance().removeFrameCallback(frame)
            framePosted = false
        }
        super.onDetachedFromWindow()
    }

    private fun startGame() {
        score = 0; combo = 0; maxCombo = 0; misses = 0; hits = 0
        judgement = ""; finished = false
        laneHeld.fill(false)
        // Same position the lyrics use: shared anchor + lyric offset.
        val pos = OverlayService.interpolatedSharedPositionMs() +
            OverlayService.sharedOffsetMs
        songClockMs = pos.toDouble(); clockInit = true
        lastFrameNanos = 0L
        val lines = OverlayService.sharedLines
        val wordNotes = mutableListOf<Note>()
        var wordIndex = 0
        for (line in lines) for (w in line.words) {
            if (w.startMs >= pos + APPROACH_MS) {
                // Deterministic lane from word position/text so the
                // pattern follows the lyric rhythm, not randomness.
                val lane = abs((wordIndex * 7 +
                    w.text.hashCode()) % 4)
                wordNotes.add(Note(w.startMs, lane))
            }
            wordIndex++
        }
        // Thin very dense word timings to a playable density.
        val thinned = mutableListOf<Note>()
        var lastTime = Long.MIN_VALUE
        for (n in wordNotes) {
            if (n.timeMs - lastTime >= 280) {
                thinned.add(n); lastTime = n.timeMs
            }
        }
        // Line-timing fallback: notes on lyric line starts (the vocal
        // beat) when word timings are too sparse.
        val lineNotes = mutableListOf<Note>()
        var lineIndex = 0; var lastLineTime = Long.MIN_VALUE
        for (line in lines) {
            if (line.startMs >= pos + APPROACH_MS &&
                line.startMs - lastLineTime >= 350) {
                lineNotes.add(Note(line.startMs,
                    abs((lineIndex * 7 + line.text.hashCode()) % 4)))
                lastLineTime = line.startMs
            }
            lineIndex++
        }
        when {
            OverlayService.nowTitle.isNotBlank() && thinned.size >= 8 -> {
                demo = false
                title = "${OverlayService.nowTitle} — " +
                    OverlayService.nowArtist
                notes = thinned
            }
            OverlayService.nowTitle.isNotBlank() && lineNotes.size >= 8 -> {
                demo = false
                title = "${OverlayService.nowTitle} — " +
                    OverlayService.nowArtist
                notes = lineNotes
            }
            OverlayService.nowTitle.isNotBlank() &&
                OverlayService.nowDurationMs > pos + 10_000 -> {
                // Beat grid (120 BPM) phase-aligned to the next lyric
                // line start, not an arbitrary pos+2000 phase.
                demo = false
                title = "${OverlayService.nowTitle} — " +
                    OverlayService.nowArtist
                val beat = 500L
                val list = mutableListOf<Note>()
                val phase = lines.firstOrNull { it.startMs > pos }
                    ?.startMs ?: pos
                var t = phase
                while (t < pos + APPROACH_MS) t += beat
                var i = 0
                while (t < OverlayService.nowDurationMs - 500 &&
                    list.size < 400) {
                    list.add(Note(t, (i * 3 + i / 4) % 4))
                    t += beat; i++
                }
                notes = list
            }
            else -> {
                demo = true
                title = L.rhythmDemo
                demoStartElapsed = SystemClock.elapsedRealtime()
                val list = mutableListOf<Note>()
                var t = 2000L
                var i = 0
                while (t < 62_000) {
                    list.add(Note(t, (i * 3 + i / 4) % 4))
                    t += if (i % 8 == 7) 1000 else 500
                    i++
                }
                notes = list
            }
        }
        invalidate()
    }

    private fun advanceClock(frameTimeNanos: Long) {
        if (demo) return
        val target = (OverlayService.interpolatedSharedPositionMs() +
            OverlayService.sharedOffsetMs).toDouble()
        val dtMs = if (lastFrameNanos == 0L) 16.0
            else ((frameTimeNanos - lastFrameNanos) / 1e6)
                .coerceIn(0.0, 50.0)
        lastFrameNanos = frameTimeNanos
        if (!clockInit || abs(target - songClockMs) > 600) {
            songClockMs = target; clockInit = true; return
        }
        val speed = if (OverlayService.sharedPlaying)
            OverlayService.sharedAnchorSpeed.toDouble() else 0.0
        val predicted = songClockMs + dtMs * speed
        val error = target - predicted
        songClockMs = predicted +
            error.coerceIn(-dtMs * 0.2, dtMs * 0.2)
    }

    /** Hit/draw time: smoothed song clock + latency calibration. */
    private fun nowMs(): Long = if (demo)
        SystemClock.elapsedRealtime() - demoStartElapsed
        else songClockMs.toLong() + prefs.rhythmLatencyMs

    private fun updateMisses() {
        if (finished) return
        val now = nowMs()
        var changed = false
        for (n in notes) {
            if (n.state == 0 && now - n.timeMs > HIT_WINDOW_MS) {
                n.state = 2; misses++; combo = 0; changed = true
                judgement = L.rhythmMiss
                judgementAt = SystemClock.elapsedRealtime()
            }
        }
        if (notes.isNotEmpty() && notes.all { it.state != 0 }) {
            finished = true; changed = true
        }
        if (changed) invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (finished) {
            if (event.action == MotionEvent.ACTION_DOWN) startGame()
            return true
        }
        val laneW = width / 4f
        // Latency calibration: tap - / + in the top corners.
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            event.y < 56f * resources.displayMetrics.density) {
            when {
                event.x < width * 0.18f -> {
                    prefs.rhythmLatencyMs -= 10; invalidate(); return true
                }
                event.x > width * 0.82f -> {
                    prefs.rhythmLatencyMs += 10; invalidate(); return true
                }
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val lane = (event.getX(idx) / laneW).toInt().coerceIn(0, 3)
                laneHeld[lane] = true
                // Judge at the touch's own timestamp, not whenever
                // this handler happens to run.
                val ageMs = (SystemClock.uptimeMillis() -
                    event.eventTime).coerceIn(0, 250)
                hitLane(lane, nowMs() - ageMs)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_CANCEL -> {
                val idx = event.actionIndex
                val lane = (event.getX(idx) / laneW).toInt().coerceIn(0, 3)
                laneHeld[lane] = false
                if (event.actionMasked == MotionEvent.ACTION_CANCEL)
                    laneHeld.fill(false)
            }
        }
        invalidate()
        return true
    }

    private fun hitLane(lane: Int, now: Long) {
        val note = notes.filter { it.state == 0 && it.lane == lane }
            .minByOrNull { abs(it.timeMs - now) } ?: return
        val dt = abs(note.timeMs - now)
        if (dt > HIT_WINDOW_MS) return
        note.state = 1; hits++; combo++
        maxCombo = maxOf(maxCombo, combo)
        val perfect = dt <= 80
        score += (if (perfect) 300 else 100) + combo * 10
        judgement = if (perfect) "PERFECT" else "GOOD"
        judgementAt = SystemClock.elapsedRealtime()
        if (notes.all { it.state != 0 }) finished = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w == 0f || h == 0f) return
        val density = resources.displayMetrics.density
        val laneW = w / 4f
        val hitY = h - 150f * density
        val topY = 120f * density
        val now = nowMs()

        // Fretboard lanes.
        for (lane in 0 until 4) {
            paint.style = Paint.Style.FILL
            paint.color = if (laneHeld[lane])
                Color.argb(70, Color.red(laneColors[lane]),
                    Color.green(laneColors[lane]),
                    Color.blue(laneColors[lane]))
                else Color.argb(24, 255, 255, 255)
            canvas.drawRect(lane * laneW, topY, (lane + 1) * laneW, h, paint)
            paint.color = Color.argb(90, 255, 255, 255)
            paint.strokeWidth = 1f * density
            canvas.drawLine(lane * laneW, topY, lane * laneW, h, paint)
        }
        // Hit line.
        paint.color = Color.WHITE
        paint.strokeWidth = 3f * density
        canvas.drawLine(0f, hitY, w, hitY, paint)

        // Notes travel down toward the hit line (2 s approach).
        for (n in notes) {
            if (n.state == 1) continue
            val dt = n.timeMs - now
            if (dt > APPROACH_MS || dt < -HIT_WINDOW_MS) continue
            val frac = 1f - dt.toFloat() / APPROACH_MS
            val y = topY + frac * (hitY - topY)
            val cx = (n.lane + 0.5f) * laneW
            val r = 26f * density
            paint.style = Paint.Style.FILL
            paint.color = if (n.state == 2)
                Color.argb(90, 255, 255, 255) else laneColors[n.lane]
            canvas.drawCircle(cx, y, r, paint)
            paint.style = Paint.Style.STROKE
            paint.color = Color.WHITE
            paint.strokeWidth = 3f * density
            canvas.drawCircle(cx, y, r, paint)
        }

        // Lane buttons at the bottom (tap/hold).
        for (lane in 0 until 4) {
            val cx = (lane + 0.5f) * laneW
            val cy = h - 70f * density
            paint.style = Paint.Style.FILL
            paint.color = if (laneHeld[lane]) laneColors[lane]
                else Color.argb(60, Color.red(laneColors[lane]),
                    Color.green(laneColors[lane]),
                    Color.blue(laneColors[lane]))
            canvas.drawCircle(cx, cy, 34f * density, paint)
            paint.style = Paint.Style.STROKE
            paint.color = laneColors[lane]
            paint.strokeWidth = 4f * density
            canvas.drawCircle(cx, cy, 34f * density, paint)
        }

        // Header: title, score/combo/miss, hint/judgement.
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.WHITE
        paint.textSize = 22f * density
        paint.isFakeBoldText = true
        canvas.drawText(L.rhythmTitle, w / 2, 44f * density, paint)
        paint.isFakeBoldText = false
        paint.textSize = 15f * density
        paint.color = Ui.SECONDARY
        val shownTitle = if (title.length > 48)
            title.take(47) + "…" else title
        canvas.drawText(shownTitle, w / 2, 70f * density, paint)
        paint.color = Color.WHITE
        paint.textSize = 17f * density
        paint.textSize = 13f * density
        paint.color = Ui.SECONDARY
        canvas.drawText("-  ${prefs.rhythmLatencyMs} ms  +",
            w / 2, 24f * density, paint)
        paint.color = Color.WHITE
        paint.textSize = 17f * density
        canvas.drawText(
            "${L.rhythmScore} $score   ${L.rhythmCombo} $combo" +
                "   ${L.rhythmMiss} $misses",
            w / 2, 98f * density, paint)
        val judgeAge = SystemClock.elapsedRealtime() - judgementAt
        if (judgement.isNotBlank() && judgeAge < 700) {
            paint.textSize = 28f * density
            paint.isFakeBoldText = true
            paint.color = if (judgement == L.rhythmMiss)
                0xFFFF453A.toInt() else 0xFF30D158.toInt()
            canvas.drawText(judgement, w / 2, hitY - 90f * density, paint)
            paint.isFakeBoldText = false
        } else if (!finished) {
            paint.textSize = 13f * density
            paint.color = Ui.SECONDARY
            canvas.drawText(L.rhythmHint, w / 2,
                hitY - 90f * density, paint)
        }
        if (finished) {
            paint.textSize = 26f * density
            paint.isFakeBoldText = true
            paint.color = Color.WHITE
            canvas.drawText("${L.rhythmScore} $score", w / 2,
                h / 2, paint)
            paint.isFakeBoldText = false
            paint.textSize = 16f * density
            paint.color = Ui.SECONDARY
            canvas.drawText(
                "${L.rhythmCombo} $maxCombo · ${L.rhythmMiss} $misses",
                w / 2, h / 2 + 34f * density, paint)
            canvas.drawText(L.rhythmRestart, w / 2,
                h / 2 + 66f * density, paint)
        }
    }

    companion object {
        private const val APPROACH_MS = 2000L
        private const val HIT_WINDOW_MS = 180L
    }
}
