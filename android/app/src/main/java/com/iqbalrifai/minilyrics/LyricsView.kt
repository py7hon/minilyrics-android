package com.iqbalrifai.minilyrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Canvas karaoke renderer replicating MiniLyrics V2 effects (Direct2D -> Android Canvas).
 *
 * Performance: the overlay drives this view from a Choreographer (vsync) loop and
 * feeds it an interpolated playback position every frame. onDraw therefore must
 * not allocate: paints are configured once, word widths / row wrapping / ellipsized
 * side lines are cached per (line, width, font size), particles use static tables,
 * and the active line is found by binary search with a same-line fast path.
 */
/**
 * Frame-time stats for the AOD/full-lyrics draw path, shown in Debug
 * settings so scroll/transition lag can be verified on a real device.
 * Ring buffer of the last 120 drawFull durations; no allocation per frame.
 */
object PerfStats {
    private val buf = LongArray(120)
    private var idx = 0
    @Volatile var frames = 0L; private set
    @Synchronized fun record(ns: Long) {
        buf[idx] = ns; idx = (idx + 1) % buf.size; frames++
    }
    @Synchronized fun summary(): String {
        val n = minOf(frames, buf.size.toLong()).toInt()
        if (n == 0) return L.perfNoData
        val sorted = buf.copyOf(n).sortedArray()
        val avgMs = sorted.average() / 1e6
        val p95Ms = sorted[minOf(n - 1, (n * 0.95).toInt())] / 1e6
        val maxMs = sorted[n - 1] / 1e6
        return L.perfSummary(avgMs, p95Ms, maxMs, frames)
    }
}

class LyricsView(ctx: Context) : View(ctx) {
    // No explicit hardware layer: layer invalidation combined with
    // per-frame shadow-layer changes blanked text on some devices.
    // The overlay window itself is hardware accelerated.
    init { setLayerType(LAYER_TYPE_NONE, null) }
    /**
     * Floating overlay only: render ringkas mode in software. Every
     * built-in effect blanked during transitions on device while state
     * and alpha were correct in the debug log, which points at the
     * hardware-canvas presentation of the shared draw path (nested
     * scale transforms + shadow layers in a translucent overlay
     * window). A software canvas draws exactly what the code asks.
     * Full-lyrics AOD stays hardware accelerated for scroll perf.
     */
    var useSoftwareLayer: Boolean = false
        set(v) { field = v; applyLayerType() }
    private fun applyLayerType() {
        setLayerType(if (useSoftwareLayer && !fullMode)
            LAYER_TYPE_SOFTWARE else LAYER_TYPE_NONE, null)
    }
    var lines: List<Line> = emptyList()
        set(value) {
            // Preserve scroll when the same track is republished (e.g. after
            // transliteration/translation arrives). Resetting fullScrollInit
            // here snapped the list and read as flicker/drift while scrolling.
            val sameTrack = field.isNotEmpty() && value.isNotEmpty() &&
                field.size == value.size &&
                field.first().startMs == value.first().startMs &&
                field.first().text == value.first().text &&
                field.last().startMs == value.last().startMs
            field = value
            prefixMaxEnd = ActiveLines.prefixMaxEnd(value)
            sideCacheFirst = Int.MIN_VALUE
            if (!sameTrack) {
                fullBlocks = emptyArray()
                fullLayoutChecksum = Int.MIN_VALUE
                fullScrollInit = false; fullScrollVel = 0f
                ringkasTopInit = false
                ringkasBlockY = FloatArray(0)
                fullAlpha = FloatArray(0)
                lastRingkasPos = Long.MIN_VALUE
            }
        }
    var positionMs: Long = 0
    var offsetMs: Long = 0
    var effect: String = "star_bounce"
        set(v) {
            if (field != v) {
                // Code-syntax measures words in monospace; switching
                // to/from it must rebuild the measured layout.
                if (field == "code_syntax" || v == "code_syntax") {
                    fullBlocks = emptyArray()
                    fullLayoutChecksum = Int.MIN_VALUE
                }
                field = v
            }
        }
    var instrumentalStyle: String = "dots"
        set(v) {
            if (field != v) {
                field = v
                // Reserved instrumental rows are part of the layout.
                fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE
            }
        }
    /** ASS template for custom:<id> effects; parsed once when set. */
    var customTemplate: String = ""
        set(v) {
            if (field != v) {
                field = v
                customStyle = if (v.isBlank()) null else AssParser.parse(v).style
            }
        }
    private var customStyle: AssStyle? = null
    var fontActiveSp: Int = Config.FONT_ACTIVE
        set(value) { if (field != value) { field = value
            fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE } }
    /** Cap lyric column width on tablet/TV (0 = full width, phone). */
    var contentMaxWidthDp: Int = 0
        set(v) { if (field != v) { field = v
            fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE } }
    var statusText: String = ""
    var playing: Boolean = true
    var theme: ThemeColors = ThemeColors(Config.ACTIVE, Config.KARAOKE, Config.SIDE,
        Config.SUB, Config.KARAOKE, Config.CARD_BG)
        set(v) { field = v; applyTheme() }
    var showCard: Boolean = false
    var showTranslit: Boolean = true
        set(v) { field = v
            fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE }
    var showTranslation: Boolean = true
        set(v) { field = v
            fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE }
    /**
     * Full-lyrics mode (AOD, Apple Music style): every line in a spring-
     * scrolling list, active line centered-ish. The floating overlay keeps
     * this off (ringkas prev/active/next). Tap a line to seek (onSeekLine),
     * drag to scroll manually (auto-scroll resumes after a few seconds).
     */
    var fullMode: Boolean = false
        set(v) { if (field != v) { field = v; fullScrollInit = false
            fullScrollVel = 0f; applyShadows(); applyLayerType(); invalidate() } }
    /**
     * Text shadow layers are the most expensive part of drawing many lines
     * per frame (offscreen blur per glyph run) and are invisible on the
     * AOD black background, so full mode drops them entirely. The floating
     * overlay keeps shadows for readability over other apps.
     */
    private fun applyShadows() {
        // No shadow layers anywhere: shadow + nested transforms in a
        // hardware-accelerated translucent overlay is a known blanking
        // path, and every effect shares it. Readability over other
        // apps comes from drawHaloText's dark offset copy instead.
        paint.clearShadowLayer(); sidePaint.clearShadowLayer()
        statusPaint.clearShadowLayer(); bgPaint.clearShadowLayer()
        starPaint.clearShadowLayer()
    }

    /** Text with a dark offset copy underneath (shadow-layer replacement). */
    private fun drawHaloText(canvas: Canvas, text: String, x: Float,
                             y: Float, p: Paint) {
        if (!fullMode) {
            val savedColor = p.color; val savedAlpha = p.alpha
            p.color = Color.BLACK
            p.alpha = min(170, savedAlpha)
            canvas.drawText(text, x + 1.5f * density, y + 1.5f * density, p)
            p.color = savedColor; p.alpha = savedAlpha
        }
        canvas.drawText(text, x, y, p)
    }

    /** Reset every paint field that could leak between words/effects. */
    private fun resetPaints() {
        for (p in arrayOf(paint, sidePaint, statusPaint, subPaint,
                bgPaint, starPaint, cardPaint)) {
            p.alpha = 255; p.style = Paint.Style.FILL; p.strokeWidth = 0f
            p.clearShadowLayer()
        }
        drawAlphaCap = 255
    }
    var onSeekLine: ((Long) -> Unit)? = null
    /** Fired only when header-compact threshold is crossed while scrolling. */
    var onFullHeaderCompact: ((Boolean) -> Unit)? = null
    private var baseTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private var boldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private var italicFace: Typeface =
        Typeface.create("sans-serif", Typeface.BOLD_ITALIC)
    fun setFont(base: Typeface, bold: Typeface = Typeface.create(base, Typeface.BOLD)) {
        baseTypeface = base
        boldFace = bold
        paint.typeface = bold
        sidePaint.typeface = base; statusPaint.typeface = base; subPaint.typeface = base
        italicFace = Typeface.create(bold, Typeface.BOLD_ITALIC)
        bgPaint.typeface = italicFace
        fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE
        invalidate()
    }
    private fun applyTheme() {
        sidePaint.color = theme.side; statusPaint.color = theme.side
        subPaint.color = theme.sub; invalidate()
    }
    fun refreshLines() {
        fullBlocks = emptyArray(); fullLayoutChecksum = Int.MIN_VALUE
        sideCacheFirst = Int.MIN_VALUE; invalidate() }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val sidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Config.FONT_SIDE * density * 0.85f
        color = Config.SIDE
        textAlign = Paint.Align.LEFT
    }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Config.FONT_SIDE * density * 0.85f * 1.2f
        color = Config.SIDE
        textAlign = Paint.Align.CENTER
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Config.FONT_SUB * density * 0.85f
        color = Config.SUB
        textAlign = Paint.Align.LEFT
    }
    // Morphe-style backing/secondary vocals: smaller, dimmer, italic, own timing.
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD_ITALIC)
    }
    private val boldTypeface get() = boldFace
    // Code-syntax effect always renders monospace, like an editor,
    // whatever lyric font the user picked for other effects.
    private val monoBold: Typeface =
        Typeface.create("monospace", Typeface.BOLD)
    private val mainTypeface get() =
        if (effect == "code_syntax") monoBold else boldFace
    private val italicTypeface get() = italicFace // cached: was created per line per frame
    private var drawAlphaCap = 255
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val clipRect = RectF()
    private val hsv = FloatArray(3)

    // --- ringkas (overlay / AOD ringkas) side-line cache + stack state ---
    // Active blocks reuse the measured FullBlock layouts below, so ringkas
    // and full mode share one layout: backing row on top, main rows, then
    // transliteration/translation, heights measured (no overlap).
    private var prevSideText = ""
    private var nextSideText = ""
    private var prevAlign = 0; private var nextAlign = 0
    private var prevType = VocalType.SOLO; private var nextType = VocalType.SOLO
    private var prevWidth = 0f; private var nextWidth = 0f
    private var sideCacheFirst = Int.MIN_VALUE
    private var sideCacheLast = Int.MIN_VALUE
    private var sideCacheWidth = 0
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var ringkasTop = 0f
    private var ringkasTopInit = false
    private var ringkasScale = 1f
    private var lastStackKey = ""
    private var stackAnimStartNs = 0L
    private var stackFromTop = 0f
    private var stackFromScale = 1f
    private var lastRingkasPos = Long.MIN_VALUE
    // Per-line animated stack position (relative to ringkasTop, unscaled).
    // NaN = not currently in the stack. Animating each block to its
    // measured target slot is what stops two active lines (with backing
    // rows on top) overlapping while one joins/leaves the stack.
    private var ringkasBlockY = FloatArray(0)

    // --- full-lyrics (AOD) cached layouts + spring scroll state ---
    private class FullBlock(
        val top: Float, val height: Float,
        val wordWidths: FloatArray, val rowStarts: IntArray, val rowWidths: FloatArray,
        val bgWidths: FloatArray, val bgRowStarts: IntArray, val bgRowWidths: FloatArray,
        val subRows: Array<String>, val subRowWidths: FloatArray,
        val translitRowCount: Int,
        // Pre-joined row strings: inactive lines draw one drawText per row
        // instead of one per word (the main full-lyrics scroll cost).
        val rowTexts: Array<String>, val bgRowTexts: Array<String>,
        // Right edge of the main lyric block; backing rows align to it.
        val mainRightEdge: Float,
        // Reserved instrumental row above this line (height 0 = none),
        // so the indicator never draws over a lyric line in full mode.
        val gapTop: Float = 0f, val gapHeight: Float = 0f,
        val gapStartMs: Long = 0L, val gapEndMs: Long = 0L,
        // Per-word transliteration (ruby) above each main word;
        // rubySpans[j] = how many words rubyTexts[j] covers.
        val rubyTexts: Array<String> = emptyArray(),
        val rubySpans: IntArray = IntArray(0)) {
        val hasRuby: Boolean get() = rubyTexts.any { it.isNotBlank() }
    }
    private var fullBlocks: Array<FullBlock> = emptyArray()
    private var prefixMaxEnd = LongArray(0)
    private var fullLayoutChecksum = Int.MIN_VALUE
    private var fullLayoutWidth = 0
    private var fullContentHeight = 0f
    private var fullScroll = 0f
    private var fullScrollVel = 0f
    private var fullScrollInit = false
    private var lastFullFrameNs = 0L
    private var manualScrollUntilMs = 0L
    private var fullTouching = false
    private var headerCompactState = false
    private var lastFullIdx = 0
    // Smoothed per-line alpha in full mode. Snapping alpha/scale the
    // frame a line became active/inactive read as flicker; alpha now
    // eases and there is no per-block scale transform to resample text.
    private var fullAlpha = FloatArray(0)
    private var touchDownY = 0f
    private var touchLastY = 0f
    private var touchDownMs = 0L
    private var touchLastMs = 0L
    private var touchMoved = false

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val tt = t.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val av = (a shr shift) and 0xFF; val bv = (b shr shift) and 0xFF
            return (av + (bv - av) * tt).toInt()
        }
        return Color.argb(ch(24), ch(16), ch(8), ch(0))
    }

    private fun ellipsize(text: String, maxW: Float): String {
        if (text.isBlank() || sidePaint.measureText(text) <= maxW) return text
        var t = text
        while (t.length > 4 && sidePaint.measureText(t) > maxW) t = t.dropLast(1)
        return if (t != text) t + "…" else t
    }

    private fun alignedX(align: Int, rowW: Float, w: Float): Float = when (align) {
        -1 -> BLOCK_MARGIN_DP * density
        1 -> w - BLOCK_MARGIN_DP * density - rowW
        else -> (w - rowW) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Keep the active line at the same anchor fraction when the
        // window resizes (rotation, immersive bars, foldable): shift
        // scroll by the anchor movement instead of jumping, then the
        // per-frame ease settles on the identical target.
        if (fullScrollInit && oldh > 0 && h != oldh)
            fullScroll -= (h - oldh) * ANCHOR_FRACTION
        if (w != oldw) sideCacheWidth = 0
    }

    private var lastLoggedDisplay = ""
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        // Paint state must never leak across frames/effects.
        resetPaints()
        // Centered max-width lyric column on tablet/TV; phone full width.
        val maxW = if (contentMaxWidthDp > 0)
            contentMaxWidthDp * density else width.toFloat()
        val w = min(width.toFloat(), maxW)
        val xOffset = (width - w) / 2f
        val pos = OffsetCalibration.apply(positionMs, offsetMs)
        val activeSize = fontActiveSp * density * 0.72f
        val saveCount = canvas.save()
        // Clip is exactly the full view, every frame: a clip left over
        // from a special-effect word must never shrink later lines.
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        if (xOffset != 0f) canvas.translate(xOffset, 0f)
        try {
            if (lines.isEmpty()) {
                drawHaloText(canvas, statusText.ifBlank { L.waitingSong }, w / 2, height / 2f, statusPaint)
            } else if (fullMode) drawFull(canvas, w, pos, activeSize)
            else drawRingkas(canvas, w, pos, activeSize)
        } catch (e: Exception) {
            // Never a blank frame: plain fallback line if layout/effect
            // rendering throws on a device-specific path.
            try {
                // Unwind any nested save/clip/transform the failing path
                // left behind before drawing the fallback line.
                canvas.restoreToCount(saveCount)
                canvas.save()
                canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
                if (xOffset != 0f) canvas.translate(xOffset, 0f)
                resetPaints()
                val range = ActiveLines.displayRange(lines, pos, prefixMaxEnd)
                val line = lines.getOrNull(range.last)
                if (line != null) {
                    paint.textSize = activeSize; paint.color = theme.active
                    paint.alpha = 255
                    val text = ellipsize(line.text, w - 16 * density)
                    drawHaloText(canvas, text,
                        alignedX(line.align, paint.measureText(text), w),
                        height / 2f, paint)
                }
                AodLog.log(context, "overlay draw fallback: ${e.javaClass.simpleName}")
            } catch (e2: Exception) { /* give up this frame only */ }
        } finally {
            // Balanced no matter which nested save/clip path ran.
            canvas.restoreToCount(saveCount)
        }
    }

    /**
     * Ringkas mode (floating overlay, AOD ringkas): every still-singing
     * line stacked at full prominence — a new line starting never skips
     * the previous one before it finishes. Block heights are the measured
     * FullBlock layouts (backing row on top, main, transliteration,
     * translation), so slots never overlap.
     *
     * Transitions: each block eases to its measured slot instead of the
     * whole stack re-laying out instantly. A finished line keeps its slot
     * while it fades out, then the lines below ease up into the empty
     * space; a joining line starts below the current stack bottom and
     * eases in with the others, spacing preserved. The fit scale eases
     * too, and prev/next side lines hide while the stack is moving, so
     * nothing crosses over a backing row or sub-line mid-transition.
     */
    private fun drawRingkas(canvas: Canvas, w: Float, pos: Long, activeSize: Float) {
        ensureFullLayout(w, activeSize)
        if (fullBlocks.isEmpty()) return
        val gap = if (instrumentalStyle == "off") null
            else ActiveLines.instrumentalGap(lines, pos)
        if (gap != null) {
            // Instrumental gap: keep a lyric line on screen with the
            // indicator under it, Apple Music style. Replacing the line
            // with dots/note alone (whose edge fade starts at alpha 0)
            // made every >3 s gap look like the lyrics vanished.
            val range = ActiveLines.displayRange(lines, pos, prefixMaxEnd)
            val keepIdx = if (pos < lines.first().startMs) 0 else range.last
            val keep = lines[keepIdx]
            val keepH = fullBlocks[keepIdx].height - BLOCK_GAP_DP * density
            val top = (height - keepH) / 2f - activeSize * 0.9f
            drawBlock(canvas, fullBlocks[keepIdx], keep, w, top, pos,
                activeSize, alphaFactor = 0.85f,
                active = pos < ActiveLines.effectiveEnd(keep))
            drawInstrumental(canvas, w, top + keepH + activeSize * 0.9f,
                pos, gap, activeSize)
            val next = lines.firstOrNull { it.startMs > pos }
            if (next != null && next !== keep) {
                sidePaint.color = lerpColor(theme.side,
                    theme.voiceColor(next.vocalType), 0.55f)
                sidePaint.alpha = 170
                val text = ellipsize(next.text, w - 16 * density)
                val y = top + keepH + activeSize * 2.1f
                if (y < height - activeSize * 0.3f) canvas.drawText(text,
                    alignedX(next.align, sidePaint.measureText(text), w),
                    y, sidePaint)
                sidePaint.alpha = 255
            }
            return
        }
        if (ringkasBlockY.size != lines.size)
            ringkasBlockY = FloatArray(lines.size) { Float.NaN }
        // Seek / track jump: snap instead of easing across the song.
        if (lastRingkasPos != Long.MIN_VALUE &&
            (pos < lastRingkasPos - 500L || pos > lastRingkasPos + 2500L)) {
            ringkasBlockY.fill(Float.NaN); ringkasTopInit = false
        }
        lastRingkasPos = pos
        val range = ActiveLines.displayRange(lines, pos, prefixMaxEnd)
        var anyActive = false
        for (i in range) if (ActiveLines.isActive(lines[i], pos)) {
            anyActive = true; break
        }
        // Never empty: RingkasTransition falls back to the most recent
        // line, so a transition can never draw a blank frame.
        val display = RingkasTransition.displayIndices(lines, pos,
            prefixMaxEnd) { i -> !ringkasBlockY[i].isNaN() }
        val logKey = display.joinToString(",") + "|" + effect
        if (logKey != lastLoggedDisplay) {
            lastLoggedDisplay = logKey
            AodLog.log(context, "overlay line pos=$pos display=$display " +
                "alpha=" + display.map {
                    "%.2f".format(RingkasTransition.alphaFactor(lines[it], pos, anyActive))
                } + " win=${width}x$height effect=$effect")
        }
        fun blockH(i: Int) = fullBlocks[i].height - BLOCK_GAP_DP * density
        var totalH = 0f
        for ((n, i) in display.withIndex()) {
            if (n > 0) totalH += STACK_GAP_DP * density
            totalH += blockH(i)
        }
        // Measured slots snap immediately: easing each block through
        // intermediate Y positions (then clamping) is exactly where
        // glyphs left the fixed window during transitions on device.
        // Slots are measured, so snapping cannot overlap blocks. Only
        // the whole-stack top/scale ease, clamped inside the window
        // every frame so the scaled stack is always fully visible.
        val targetScale = EffectRender.stackScale(totalH, height.toFloat())
        val targetTop = EffectRender.stackTop(totalH, targetScale,
            height.toFloat())
        // Deterministic 300 ms smoothstep from the Y/scale captured at
        // the line change, then hold exactly still. The old per-frame
        // exponential ease (dt from draw-time nanoTime, target shifting
        // as sub-lines/anchor jittered) moved the stack up-down every
        // frame -- the "mendat-mendut" pulsing reported on device.
        val stackKey = display.joinToString(",") + "|" +
            totalH.toInt() + "|" + height
        val nowNs = System.nanoTime()
        if (!ringkasTopInit) {
            ringkasScale = targetScale; ringkasTop = targetTop
            ringkasTopInit = true; lastStackKey = stackKey
            stackAnimStartNs = 0L
        } else if (stackKey != lastStackKey) {
            lastStackKey = stackKey
            stackFromTop = ringkasTop; stackFromScale = ringkasScale
            stackAnimStartNs = nowNs
        }
        if (stackAnimStartNs != 0L) {
            val t = ((nowNs - stackAnimStartNs) / 300_000_000f)
                .coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            ringkasTop = stackFromTop + (targetTop - stackFromTop) * smooth
            ringkasScale = stackFromScale +
                (targetScale - stackFromScale) * smooth
            if (t >= 1f) {
                ringkasTop = targetTop; ringkasScale = targetScale
                stackAnimStartNs = 0L
            }
        } else {
            ringkasTop = targetTop; ringkasScale = targetScale
        }
        ringkasScale = ringkasScale.coerceIn(0.3f, 1f)
        val maxTop = max(0f, height - totalH * ringkasScale)
        ringkasTop = ringkasTop.coerceIn(0f, maxTop)
        var slotY = 0f
        for (i in display) {
            ringkasBlockY[i] = slotY
            slotY += blockH(i) + STACK_GAP_DP * density
        }
        // Forget blocks that left the stack so they re-enter cleanly.
        for (i in ringkasBlockY.indices)
            if (i !in display) ringkasBlockY[i] = Float.NaN
        val transitioning = display.size > 1
        if (showCard) {
            cardPaint.color = theme.card; cardPaint.alpha = 190
            clipRect.set(4 * density, ringkasTop - 14 * density, w - 4 * density,
                ringkasTop + totalH * ringkasScale + 14 * density)
            canvas.drawRoundRect(clipRect, 16 * density, 16 * density, cardPaint)
        }
        // Side lines only when the settled stack leaves room for them.
        if (!transitioning && totalH * ringkasScale < height * 0.72f) {
            val firstShown = display.first(); val lastShown = display.last()
            if (sideCacheFirst != firstShown || sideCacheLast != lastShown ||
                sideCacheWidth != width) {
                sideCacheFirst = firstShown; sideCacheLast = lastShown
                sideCacheWidth = width
                val sideMaxW = w - 16 * density
                val prev = lines.getOrNull(firstShown - 1)
                val next = lines.getOrNull(lastShown + 1)
                prevSideText = ellipsize(prev?.text ?: "", sideMaxW)
                nextSideText = ellipsize(next?.text ?: "", sideMaxW)
                prevAlign = prev?.align ?: 0; nextAlign = next?.align ?: 0
                prevType = prev?.vocalType ?: VocalType.SOLO
                nextType = next?.vocalType ?: VocalType.SOLO
                prevWidth = sidePaint.measureText(prevSideText)
                nextWidth = sidePaint.measureText(nextSideText)
            }
            val lineH = activeSize * 1.45f
            if (prevSideText.isNotBlank()) {
                sidePaint.color = lerpColor(theme.side,
                    theme.voiceColor(prevType), 0.55f)
                sidePaint.alpha = 130
                val y = ringkasTop - lineH * 0.45f
                if (y > activeSize * 0.7f) drawHaloText(canvas, prevSideText,
                    alignedX(prevAlign, prevWidth, w), y, sidePaint)
            }
            if (nextSideText.isNotBlank()) {
                sidePaint.color = lerpColor(theme.side,
                    theme.voiceColor(nextType), 0.55f)
                sidePaint.alpha = 130
                val y = ringkasTop + totalH * ringkasScale + lineH * 0.85f
                if (y < height - activeSize * 0.3f) drawHaloText(canvas,
                    nextSideText, alignedX(nextAlign, nextWidth, w), y, sidePaint)
            }
            sidePaint.alpha = 255
        }
        canvas.save()
        if (ringkasScale < 1f) {
            canvas.translate(w / 2, ringkasTop)
            canvas.scale(ringkasScale, ringkasScale)
            canvas.translate(-w / 2, -ringkasTop)
        }
        for (i in display) {
            val line = lines[i]
            val end = ActiveLines.effectiveEnd(line)
            // Apple Music crossfade, never blank (see
            // RingkasTransition): alpha is floored at 0.55, entering
            // lines start at 0.70, and scale/slide stay subtle.
            var blockScale = 1f; var blockDy = 0f
            val alphaFactor = RingkasTransition.alphaFactor(line, pos, anyActive)
            when {
                ActiveLines.isActive(line, pos) -> {
                    val t = ((pos - line.startMs).toFloat() / ENTER_MS)
                        .coerceIn(0f, 1f)
                    val smooth = t * t * (3f - 2f * t)
                    blockScale = 0.97f + 0.03f * smooth
                    blockDy = (1f - smooth) * 3f * density
                }
                anyActive -> { // leaving while another line sings
                    val t = ((pos - end).toFloat() / LEAVE_FADE_MS)
                        .coerceIn(0f, 1f)
                    val smooth = t * t * (3f - 2f * t)
                    blockScale = 1f - 0.03f * smooth
                    blockDy = -smooth * 2f * density
                }
                else -> blockScale = 0.96f // gap: stay dim, never vanish
            }
            val blockTop = ringkasTop + ringkasBlockY[i]
            blockScale = blockScale.coerceIn(0.9f, 1f)
            blockDy = blockDy.coerceIn(-activeSize * 0.4f, activeSize * 0.4f)
            if (blockScale == 1f && blockDy == 0f) {
                drawBlock(canvas, fullBlocks[i], line, w, blockTop, pos,
                    activeSize, alphaFactor = alphaFactor, active = pos < end)
            } else {
                val centerY = blockTop + blockH(i) / 2f
                val blockSave = canvas.save()
                try {
                    canvas.translate(w / 2, centerY + blockDy)
                    canvas.scale(blockScale, blockScale)
                    canvas.translate(-w / 2, -centerY)
                    drawBlock(canvas, fullBlocks[i], line, w, blockTop, pos,
                        activeSize, alphaFactor = alphaFactor, active = pos < end)
                } finally {
                    canvas.restoreToCount(blockSave)
                }
            }
        }
        canvas.restore()
    }

    /**
     * One measured lyric block, shared by ringkas and full mode.
     * Order top to bottom: backing vocal (above the main lyric,
     * right-aligned to the main block's right edge), main rows,
     * transliteration, translation. Active blocks get per-word karaoke
     * effects; inactive blocks draw pre-joined rows in one drawText each.
     * Backing vocal is Apple Music fade only, never the star.
     */
    /** Ruby reading centered over its word (or word group), shrunk to
     *  fit the word width so neighbouring readings never collide. */
    private fun drawRuby(canvas: Canvas, block: FullBlock, j: Int,
                         wordX: Float, mainBaseY: Float, effSize: Float,
                         color: Int, alpha: Int) {
        val text = block.rubyTexts.getOrNull(j).orEmpty()
        if (text.isBlank()) return
        val span = block.rubySpans.getOrElse(j) { 1 }
        var groupW = 0f
        for (k in j until min(j + span, block.wordWidths.size))
            groupW += block.wordWidths[k]
        val baseRubySize = effSize * 0.34f
        subPaint.textSize = baseRubySize
        val measured = subPaint.measureText(text)
        val fitW = groupW + effSize * 0.24f
        if (measured > fitW && measured > 0f)
            subPaint.textSize = max(effSize * 0.20f,
                baseRubySize * fitW / measured)
        val tw = subPaint.measureText(text)
        subPaint.color = color
        subPaint.alpha = alpha.coerceIn(0, 255)
        drawHaloText(canvas, text, wordX + (groupW - tw) / 2f,
            mainBaseY - effSize * 0.94f, subPaint)
        subPaint.textSize = Config.FONT_SUB * density * 0.85f
        subPaint.color = theme.sub
    }

    private fun drawBlock(canvas: Canvas, block: FullBlock, line: Line, w: Float,
                          y0: Float, pos: Long, activeSize: Float,
                          alphaFactor: Float, active: Boolean) {
        val effSize = if (line.isBg) activeSize * 0.72f else activeSize
        // Reset paint state per block: style/stroke/shadow/alpha from a
        // previous word or effect must not carry into this line.
        paint.style = Paint.Style.FILL; paint.strokeWidth = 0f
        paint.clearShadowLayer(); paint.alpha = 255
        bgPaint.style = Paint.Style.FILL; bgPaint.strokeWidth = 0f
        bgPaint.clearShadowLayer()
        subPaint.style = Paint.Style.FILL; subPaint.strokeWidth = 0f
        subPaint.clearShadowLayer()
        drawAlphaCap = (255 * alphaFactor).toInt()
            .let { if (line.isBg) min(it, 175) else it }
        // Ringkas main text alpha floor (full mode dims far lines by design).
        if (!fullMode && !line.isBg)
            drawAlphaCap = max(drawAlphaCap, EffectRender.MIN_WORD_ALPHA)
        paint.textSize = effSize
        val wantFace = if (line.isBg) italicTypeface else mainTypeface
        if (paint.typeface !== wantFace) paint.typeface = wantFace
        val margin = BLOCK_MARGIN_DP * density
        // Solo / duet singer 2 / group each keep their own colour, also
        // when several lines are active at once.
        val voiceColor = theme.voiceColor(line.vocalType)
        val rubyH = if (block.hasRuby) effSize * 0.46f else 0f
        val rowH = effSize * 1.28f + rubyH
        val mainH = max(block.rowStarts.size, 1) * rowH
        val bgH = if (line.backing.isNotEmpty())
            block.bgRowStarts.size * effSize * 0.78f + effSize * 0.30f else 0f

        // Backing vocal on top, right-aligned to the lyric block.
        if (line.backing.isNotEmpty()) {
            if (bgPaint.textSize != effSize * 0.62f) bgPaint.textSize = effSize * 0.62f
            var bgY = y0 + effSize * 0.62f
            if (active) {
                for (r in block.bgRowStarts.indices) {
                    val start = block.bgRowStarts[r]
                    val end = if (r + 1 < block.bgRowStarts.size)
                        block.bgRowStarts[r + 1] else line.backing.size
                    var x = BackingLayout.rowX(block.mainRightEdge,
                        block.bgRowWidths[r], w, margin)
                    for (j in start until end) {
                        val word = line.backing[j]
                        val p = when {
                            pos >= word.endMs -> 1f
                            pos <= word.startMs -> 0f
                            else -> (pos - word.startMs).toFloat() /
                                max(1, word.endMs - word.startMs)
                        }
                        bgPaint.color = when {
                            p >= 1f -> voiceColor
                            p > 0f -> lerpColor(theme.active, voiceColor, p)
                            else -> theme.active
                        }
                        val fadeIn = if (p > 0f) 0.35f + 0.65f * p else 0.35f
                        val tail = ((word.endMs +
                            ActiveLines.BACKING_FADE_TAIL_MS - pos).toFloat() /
                            ActiveLines.BACKING_FADE_TAIL_MS).coerceIn(0f, 1f)
                        bgPaint.alpha = (225f * alphaFactor * fadeIn *
                            if (p >= 1f) tail else 1f).toInt().coerceIn(0, 255)
                        drawHaloText(canvas, word.text, x, bgY, bgPaint)
                        x += block.bgWidths[j]
                    }
                    bgY += effSize * 0.78f
                }
            } else {
                val bgSung = line.backing.last().endMs <= pos
                bgPaint.color = if (bgSung) voiceColor else theme.active
                bgPaint.alpha = (225f * alphaFactor *
                    if (bgSung) 0.55f else 0.35f).toInt().coerceIn(0, 255)
                for (r in block.bgRowTexts.indices) {
                    drawHaloText(canvas, block.bgRowTexts[r],
                        BackingLayout.rowX(block.mainRightEdge,
                            block.bgRowWidths[r], w, margin), bgY, bgPaint)
                    bgY += effSize * 0.78f
                }
            }
        }

        // Main rows under the backing vocal.
        var baseY = y0 + bgH + rubyH + effSize * 0.95f
        if (active) {
            var activeWordIdx = -1
            for (j in line.words.indices) {
                if (pos >= line.words[j].startMs) activeWordIdx = j
                if (pos < line.words[j].endMs) break
            }
            var prevCenterX = 0f
            for (r in block.rowStarts.indices) {
                val start = block.rowStarts[r]
                val end = if (r + 1 < block.rowStarts.size)
                    block.rowStarts[r + 1] else line.words.size
                var x = if (line.isBg) block.mainRightEdge - block.rowWidths[r]
                    else alignedX(line.align, block.rowWidths[r], w)
                for (j in start until end) {
                    val word = line.words[j]
                    val p = when {
                        pos >= word.endMs -> 1f
                        pos <= word.startMs -> 0f
                        else -> (pos - word.startMs).toFloat() /
                            max(1, word.endMs - word.startMs)
                    }
                    val isActiveWord = j == activeWordIdx && pos < word.endMs
                    drawRuby(canvas, block, j, x, baseY, effSize,
                        if (p > 0f) voiceColor else theme.sub,
                        (235f * alphaFactor *
                            if (p > 0f) 1f else 0.75f).toInt())
                    drawWord(canvas, word, x, baseY, block.wordWidths[j], p,
                        isActiveWord && !line.isBg, effSize, j, voiceColor)
                    if (isActiveWord && !line.isBg && effect == "karaoke_jadul") {
                        drawBall(canvas, prevCenterX, x + block.wordWidths[j] / 2,
                            baseY - effSize * 0.95f - rubyH, p, effSize, voiceColor)
                    }
                    if (isActiveWord && !line.isBg && effect == "star_bounce") {
                        drawStar(canvas, prevCenterX, x + block.wordWidths[j] / 2,
                            baseY - effSize * 0.95f - rubyH, p, effSize, voiceColor)
                    }
                    prevCenterX = x + block.wordWidths[j] / 2
                    x += block.wordWidths[j]
                }
                baseY += rowH
            }
        } else {
            val sung = pos >= line.endMs
            paint.color = when {
                // Editor look: finished lines stay readable plain,
                // upcoming lines read as dim comments.
                effect == "code_syntax" && sung -> CodeSyntax.PLAIN
                effect == "code_syntax" -> CodeSyntax.COMMENT
                sung -> voiceColor
                effect == "karaoke_jadul" -> Color.WHITE
                else -> theme.active
            }
            paint.alpha = if (effect == "fade" && !sung)
                min(217, drawAlphaCap) else drawAlphaCap
            for (r in block.rowTexts.indices) {
                val x = if (line.isBg) block.mainRightEdge - block.rowWidths[r]
                    else alignedX(line.align, block.rowWidths[r], w)
                if (block.hasRuby) {
                    val start = block.rowStarts[r]
                    val end = if (r + 1 < block.rowStarts.size)
                        block.rowStarts[r + 1] else line.words.size
                    var wx = x
                    for (j in start until end) {
                        drawRuby(canvas, block, j, wx, baseY, effSize,
                            if (sung) voiceColor else theme.sub,
                            (220f * alphaFactor).toInt())
                        wx += block.wordWidths[j]
                    }
                }
                drawHaloText(canvas, block.rowTexts[r], x, baseY, paint)
                baseY += rowH
            }
        }

        var subY = y0 + bgH + mainH + activeSize * 0.50f
        for (r in block.subRows.indices) {
            subPaint.alpha = ((if (r < block.translitRowCount) 235 else 200) *
                alphaFactor).toInt()
            drawHaloText(canvas, block.subRows[r],
                alignedX(line.align, block.subRowWidths[r], w), subY, subPaint)
            subY += activeSize * 0.58f
        }
        subPaint.alpha = 255
        paint.alpha = 255
        drawAlphaCap = 255
    }

    // ================= full-lyrics mode (AOD, Apple Music style) =================

    private fun wrapWords(words: List<Word>, p: Paint, maxW: Float):
            Triple<FloatArray, IntArray, FloatArray> {
        val widths = FloatArray(words.size)
        val starts = ArrayList<Int>(4); val rowWs = ArrayList<Float>(4)
        var rowStart = 0; var rowW = 0f
        for (i in words.indices) {
            val ww = p.measureText(words[i].text)
            widths[i] = ww
            if (i > rowStart && rowW + ww > maxW) {
                starts.add(rowStart); rowWs.add(rowW); rowStart = i; rowW = 0f
            }
            rowW += ww
        }
        if (words.isNotEmpty()) { starts.add(rowStart); rowWs.add(rowW) }
        return Triple(widths,
            IntArray(starts.size) { starts[it] },
            FloatArray(rowWs.size) { rowWs[it] })
    }

    /** Wrap a plain sub-line (transliteration/translation); layout-time only.
     *  Token widths are measured once and summed, instead of re-measuring
     *  the growing candidate string for every token. */
    private fun wrapPlain(text: String, maxW: Float): Pair<Array<String>, FloatArray> {
        if (text.isBlank()) return Pair(emptyArray(), FloatArray(0))
        val rows = ArrayList<String>(2)
        val spaceW = subPaint.measureText(" ")
        var cur = ""; var curW = 0f
        fun flush() { if (cur.isNotBlank()) rows.add(cur.trim()); cur = ""; curW = 0f }
        for (tok in text.trim().split(Regex("\\s+"))) {
            var t = tok
            var tw = subPaint.measureText(t)
            while (tw > maxW && t.length > 1) {
                var n = 1
                while (n < t.length && subPaint.measureText(t.substring(0, n + 1)) <= maxW) n++
                if (cur.isNotBlank()) flush()
                rows.add(t.substring(0, n)); t = t.substring(n)
                tw = subPaint.measureText(t)
            }
            if (cur.isNotEmpty() && curW + spaceW + tw > maxW) {
                flush(); cur = t; curW = tw
            } else {
                cur = if (cur.isEmpty()) t else "$cur $t"
                curW = if (curW == 0f) tw else curW + spaceW + tw
            }
        }
        flush()
        return Pair(rows.toTypedArray(),
            FloatArray(rows.size) { subPaint.measureText(rows[it]) })
    }

    private fun ensureFullLayout(w: Float, activeSize: Float) {
        // Cheap checksum (lengths only, no allocation) so transliteration /
        // translation arriving after first layout triggers a rebuild.
        var checksum = lines.size * 131 + width * 17 + fontActiveSp * 7 +
            instrumentalStyle.hashCode() +
            (if (showTranslit) 1 else 0) + (if (showTranslation) 2 else 0)
        for (l in lines) checksum += l.translit.length * 31 + l.translation.length * 13 +
            l.backing.size * 7 + l.words.size
        if (fullBlocks.size == lines.size && checksum == fullLayoutChecksum &&
            fullLayoutWidth == width) return
        // Anchor preservation: if block heights change (sub-lines arriving,
        // width change), shift scroll by the active block's top delta so
        // the visible lyrics do not jump up/down.
        val anchorIdx = lastFullIdx.coerceIn(0, max(0, fullBlocks.size - 1))
        val oldAnchorTop = if (fullBlocks.isNotEmpty() && fullScrollInit)
            fullBlocks[anchorIdx].top else null
        fullLayoutChecksum = checksum; fullLayoutWidth = width
        val maxW = w - 2 * BLOCK_MARGIN_DP * density
        val blocks = ArrayList<FullBlock>(lines.size)
        var top = 0f
        for ((index, line) in lines.withIndex()) {
            // Reserve a measured row for the instrumental indicator in
            // gaps over 3 s so it sits between lines without overlapping.
            var gapTop = 0f; var gapHeight = 0f
            var gapStartMs = 0L; var gapEndMs = 0L
            if (instrumentalStyle != "off") {
                val prevEnd = if (index == 0) 0L
                    else ActiveLines.effectiveEnd(lines[index - 1])
                if (line.startMs - prevEnd > 3000L &&
                    (index > 0 || line.startMs > 3000L)) {
                    gapTop = top
                    gapHeight = activeSize * 1.7f
                    gapStartMs = prevEnd; gapEndMs = line.startMs
                    top += gapHeight
                }
            }
            val effSize = if (line.isBg) activeSize * 0.72f else activeSize
            paint.textSize = effSize
            paint.typeface = if (line.isBg) italicTypeface else mainTypeface
            val (ww, rs, rw) = wrapWords(line.words, paint, maxW)
            bgPaint.textSize = effSize * 0.62f
            val (bw, brs, brw) = wrapWords(line.backing, bgPaint, maxW)
            val ruby = if (showTranslit && Romanize.needsTranslit(line.text))
                WordTranslit.align(line.words, line.translit)
                else line.words.map { "" to 1 }
            val hasRuby = ruby.any { it.first.isNotBlank() }
            val translit = if (showTranslit && !hasRuby)
                wrapPlain(line.translit, maxW)
                else Pair(emptyArray<String>(), FloatArray(0))
            val translation = if (showTranslation) wrapPlain(line.translation, maxW)
                else Pair(emptyArray<String>(), FloatArray(0))
            val subRows = translit.first + translation.first
            val subWidths = translit.second + translation.second
            val mainH = max(rs.size, 1) * (effSize * 1.28f +
                if (hasRuby) effSize * 0.46f else 0f)
            val bgH = if (line.backing.isNotEmpty())
                brs.size * effSize * 0.78f + effSize * 0.30f else 0f
            val subH = if (subRows.isNotEmpty())
                subRows.size * activeSize * 0.58f + activeSize * 0.18f else 0f
            val height = bgH + mainH + subH + BLOCK_GAP_DP * density
            fun rowTexts(words: List<Word>, starts: IntArray): Array<String> =
                Array(starts.size) { r ->
                    val a = starts[r]
                    val b = if (r + 1 < starts.size) starts[r + 1] else words.size
                    val sb = StringBuilder()
                    for (j in a until b) sb.append(words[j].text)
                    sb.toString()
                }
            val mainRightEdge = if (line.isBg) w - BLOCK_MARGIN_DP * density
                else BackingLayout.mainRightEdge(line.align, rw, w,
                    BLOCK_MARGIN_DP * density)
            blocks.add(FullBlock(top, height, ww, rs, rw, bw, brs, brw,
                subRows, subWidths, translit.first.size,
                rowTexts(line.words, rs), rowTexts(line.backing, brs),
                mainRightEdge, gapTop, gapHeight, gapStartMs, gapEndMs,
                ruby.map { it.first }.toTypedArray(),
                IntArray(ruby.size) { ruby[it].second }))
            top += height
        }
        fullBlocks = blocks.toTypedArray()
        fullContentHeight = top
        if (oldAnchorTop != null && fullBlocks.isNotEmpty()) {
            val ni = anchorIdx.coerceIn(0, fullBlocks.size - 1)
            fullScroll += fullBlocks[ni].top - oldAnchorTop
        }
    }

    private fun drawFull(canvas: Canvas, w: Float, pos: Long, activeSize: Float) {
        val frameStartNs = System.nanoTime()
        ensureFullLayout(w, activeSize)
        if (fullBlocks.isEmpty()) return
        val range = ActiveLines.displayRange(lines, pos, prefixMaxEnd)
        // Anchor on the whole active set: scroll targets the midpoint of
        // the still-singing lines, so it never jumps past a previous line
        // that has not finished. In a gap, anchor the most recent line.
        var firstActive = -1; var lastActive = -1
        for (i in range) if (ActiveLines.isActive(lines[i], pos)) {
            if (firstActive < 0) firstActive = i
            lastActive = i
        }
        val anchorFirst = if (firstActive >= 0) firstActive else range.last
        val anchorLast = if (lastActive >= 0) lastActive else range.last
        lastFullIdx = anchorFirst
        val spanTop = fullBlocks[anchorFirst].top
        val spanBottom = fullBlocks[anchorLast].top +
            fullBlocks[anchorLast].height - BLOCK_GAP_DP * density
        val minScroll = -height * 0.38f
        val maxScroll = max(minScroll, fullContentHeight - height * 0.55f)
        val target = ((spanTop + spanBottom) / 2f - height * ANCHOR_FRACTION)
            .coerceIn(minScroll, maxScroll)
        val nowNs = System.nanoTime()
        val dt = if (lastFullFrameNs == 0L) 0.016f
            else ((nowNs - lastFullFrameNs) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFullFrameNs = nowNs
        val nowMs = android.os.SystemClock.elapsedRealtime()
        if (!fullScrollInit) {
            fullScroll = target; fullScrollVel = 0f; fullScrollInit = true
        } else if (fullTouching) {
            // finger drives fullScroll directly in onTouchEvent
        } else if (nowMs < manualScrollUntilMs) {
            if (fullScrollVel != 0f) {
                fullScroll += fullScrollVel * dt
                fullScrollVel *= kotlin.math.exp(-3.2f * dt)
                if (abs(fullScrollVel) < 8f) fullScrollVel = 0f
            }
        } else {
            val k = 1f - kotlin.math.exp(-5.2f * dt)
            fullScroll += (target - fullScroll) * k
            fullScrollVel = 0f
            if (abs(target - fullScroll) < 0.35f) fullScroll = target
        }
        if (fullScroll < minScroll) { fullScroll = minScroll; fullScrollVel = 0f }
        if (fullScroll > maxScroll) { fullScroll = maxScroll; fullScrollVel = 0f }
        headerCompactState = fullScroll > 24 * density
        // Strict viewport culling: only blocks intersecting the screen.
        val viewTop = fullScroll
        val viewBottom = fullScroll + height
        var lo = 0; var hi = fullBlocks.size - 1; var first = fullBlocks.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (fullBlocks[mid].top + fullBlocks[mid].height >= viewTop) {
                first = mid; hi = mid - 1
            } else lo = mid + 1
        }
        if (first > 0 && fullBlocks[first].gapHeight > 0f &&
            fullBlocks[first].gapTop + fullBlocks[first].gapHeight >= viewTop)
            first--
        for (i in first until fullBlocks.size) {
            val block = fullBlocks[i]
            if (block.top > viewBottom) break
            val line = lines[i]
            // Every still-singing line is active at full prominence;
            // finished lines inside the range dim like other inactive ones.
            val isActiveLine = ActiveLines.isActive(line, pos) ||
                (firstActive < 0 && i == range.last)
            val centerDist = abs((block.top + block.height / 2f - fullScroll) -
                height * ANCHOR_FRACTION)
            val falloff = (centerDist / max(1f, height * 0.62f)).coerceIn(0f, 1f)
            val targetAlpha = if (isActiveLine) 1f else 1f - falloff * 0.68f
            // Ease alpha toward its target and never scale the block:
            // snapping alpha/scale on the frame a line became active
            // (and resampling scaled text every frame) was the AOD
            // transition flicker.
            if (fullAlpha.size != lines.size)
                fullAlpha = FloatArray(lines.size) { Float.NaN }
            val prevAlpha = fullAlpha[i]
            val alphaFactor = if (prevAlpha.isNaN()) targetAlpha else {
                val k = 1f - kotlin.math.exp(-8f * dt)
                val next = prevAlpha + (targetAlpha - prevAlpha) * k
                if (abs(targetAlpha - next) < 0.004f) targetAlpha else next
            }
            fullAlpha[i] = alphaFactor
            drawBlock(canvas, block, line, w, block.top - fullScroll, pos,
                activeSize, alphaFactor, isActiveLine)
        }
        val gap = if (instrumentalStyle == "off") null
            else ActiveLines.instrumentalGap(lines, pos)
        if (gap != null) {
            // Draw only inside the reserved layout row above the next
            // line; if there is no reserved row, draw nothing rather
            // than overlapping a lyric line or the header.
            val nextIdx = lines.indexOfFirst { it.startMs > pos }
            val block = fullBlocks.getOrNull(nextIdx)
            if (block != null && block.gapHeight > 0f &&
                block.gapStartMs == gap.first && block.gapEndMs == gap.second) {
                val y = block.gapTop + block.gapHeight / 2f - fullScroll
                if (y > -activeSize && y < height + activeSize)
                    drawInstrumental(canvas, w, y, pos, gap, activeSize)
            }
        }
        PerfStats.record(System.nanoTime() - frameStartNs)
    }

    /**
     * Instrumental indicator timed to gap progress: three dots filling
     * sequentially (Apple Music style) or a pulsing/floating music note.
     */
    private fun drawInstrumental(canvas: Canvas, w: Float, centerY: Float,
                                 pos: Long, gap: Pair<Long, Long>,
                                 activeSize: Float) {
        val progress = ((pos - gap.first).toFloat() /
            max(1L, gap.second - gap.first)).coerceIn(0f, 1f)
        val edgeFade = RingkasTransition.indicatorAlpha(
            min(progress * 6f, (1f - progress) * 6f))
        if (instrumentalStyle == "note") {
            val pulse = sin(pos / 320.0).toFloat()
            starPaint.textSize = activeSize * (1.1f + 0.12f * pulse)
            starPaint.color = theme.voice1
            starPaint.alpha = (230f * edgeFade).toInt().coerceIn(0, 255)
            canvas.drawText("♪", w / 2,
                centerY + activeSize * 0.35f + pulse * 4 * density, starPaint)
            starPaint.alpha = 255
            return
        }
        val radius = activeSize * 0.16f
        val spacing = radius * 3.2f
        for (i in 0..2) {
            val fill = (progress * 3f - i).coerceIn(0f, 1f)
            val pulse = 0.85f + 0.15f * sin(pos / 280.0 - i * 0.9).toFloat()
            cardPaint.color = theme.voice1
            cardPaint.alpha = ((70f + 185f * fill) * edgeFade).toInt()
                .coerceIn(0, 255)
            canvas.drawCircle(w / 2 + (i - 1) * spacing, centerY,
                radius * (0.75f + 0.45f * fill) * pulse, cardPaint)
        }
        cardPaint.alpha = 255
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!fullMode || lines.isEmpty()) return super.onTouchEvent(event)
        val nowMs = android.os.SystemClock.elapsedRealtime()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                fullTouching = true; touchMoved = false
                touchDownY = event.y; touchLastY = event.y
                touchDownMs = nowMs; touchLastMs = nowMs
                fullScrollVel = 0f
                manualScrollUntilMs = nowMs + 3500L
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - touchLastY
                if (abs(event.y - touchDownY) > 12 * density) touchMoved = true
                if (touchMoved) {
                    val minScroll = -height * 0.38f
                    val maxScroll = max(minScroll, fullContentHeight - height * 0.55f)
                    fullScroll = (fullScroll - dy).coerceIn(minScroll, maxScroll)
                    val dtMs = max(1L, nowMs - touchLastMs)
                    fullScrollVel = -dy / dtMs * 1000f
                    manualScrollUntilMs = nowMs + 3500L
                    invalidate()
                }
                touchLastY = event.y; touchLastMs = nowMs
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fullTouching = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!touchMoved && nowMs - touchDownMs < 450L &&
                    event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                    // Tap a line -> seek playback to it.
                    val contentY = event.y + fullScroll
                    var lo = 0; var hi = fullBlocks.size - 1; var hit = -1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        val b = fullBlocks[mid]
                        if (contentY < b.top) hi = mid - 1
                        else if (contentY > b.top + b.height) lo = mid + 1
                        else { hit = mid; break }
                    }
                    if (hit in lines.indices) {
                        onSeekLine?.invoke(lines[hit].startMs)
                        manualScrollUntilMs = nowMs + 300L
                        fullScrollVel = 0f
                    }
                } else {
                    manualScrollUntilMs = nowMs + 3500L
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun drawWord(canvas: Canvas, word: Word, xIn: Float, baseYIn: Float, ww: Float,
                         p: Float, isActive: Boolean, fontSize: Float, wordIdx: Int = 0,
                         voiceColor: Int = theme.karaoke) {
        // Reset paint state per word: nothing leaks between words/effects.
        paint.style = Paint.Style.FILL; paint.strokeWidth = 0f
        paint.clearShadowLayer(); paint.alpha = 255
        paint.textSize = fontSize
        // Glyphs always inside the overlay window (ringkas). Full mode
        // intentionally draws partially off-screen rows while scrolling.
        val (x, baseY) = if (fullMode) xIn to baseYIn
            else EffectRender.clampOrigin(xIn, baseYIn, ww, fontSize,
                width.toFloat(), height.toFloat())
        if (effect.startsWith("custom:")) {
            customStyle?.let {
                drawCustomWord(canvas, word, x, baseY, ww, p, isActive,
                    fontSize, voiceColor, it)
                return
            }
        }
        val arc = sin(p * PI).toFloat()
        // Shared, clamped geometry/alpha for every built-in effect.
        val tr = EffectRender.forEffect(effect, p, wordIdx, density,
            fontSize, isActive)
        val dx = tr.dx; val dy = tr.dy
        val scaleX = tr.scaleX; val scaleY = tr.scaleY; val rot = tr.rot
        val glow = tr.glow
        var color = when {
            p >= 1f -> voiceColor
            isActive -> lerpColor(theme.active, voiceColor, p)
            else -> theme.active
        }
        if (isActive) when (effect) {
            "shimmer" -> color = lerpColor(Color.WHITE, voiceColor, p)
            "neon" -> { hsv[0] = (p * 360f) % 360f; hsv[1] = 0.75f; hsv[2] = 1f; color = Color.HSVToColor(hsv) }
            "fade" -> { val sm = p * p * (3f - 2f * p)
                color = lerpColor(theme.active, voiceColor, sm) }
            "sweep", "none", "underline_sweep", "highlight_box" -> color = theme.active
            "rainbow" -> { hsv[0] = (wordIdx * 47f + p * 180f) % 360f; hsv[1] = 0.85f; hsv[2] = 1f
                color = Color.HSVToColor(hsv) }
            "glitch" -> color = if ((p * 12).toInt() % 2 == 0) Color.rgb(255, 0, 90) else Color.rgb(0, 229, 255)
            "typewriter" -> color = voiceColor
            "neon_pulse" -> color = lerpColor(voiceColor, Color.WHITE, arc * 0.6f)
            "fire" -> color = lerpColor(Color.rgb(255, 140, 0), Color.rgb(255, 40, 0), p)
            "ice" -> color = lerpColor(Color.rgb(170, 235, 255), Color.WHITE, p)
            "blur_focus" -> color = lerpColor(theme.side, voiceColor, p)
            "karaoke_jadul" -> color = Color.WHITE
        }
        // Opaque colour + floored alpha: paint alpha multiplication can
        // never make main text transparent in ringkas mode.
        color = color or 0xFF000000.toInt()
        val wordAlpha = if (fullMode) min(tr.alpha, drawAlphaCap)
            else EffectRender.effectiveAlpha(drawAlphaCap, tr.alpha)
        if (effect == "code_syntax") {
            // Typing JS in an editor: monospace syntax colours, the
            // active word appears letter by letter, upcoming words
            // are not on screen yet, blinking block cursor sits at
            // the typing point.
            paint.typeface = monoBold
            if (!isActive && p < 1f) return // not typed yet
            val syntax = CodeSyntax.colorFor(word.text)
            val shown = if (isActive) {
                val n = CodeSyntax.typedChars(word.text.length, p)
                word.text.substring(0, n)
            } else word.text
            paint.color = if (isActive)
                lerpColor(syntax, Color.WHITE, arc * 0.25f) else syntax
            paint.alpha = wordAlpha
            if (shown.isNotEmpty())
                drawHaloText(canvas, shown, x, baseY, paint)
            if (isActive &&
                CodeSyntax.cursorVisible(SystemClock.uptimeMillis())) {
                val caretX = x + paint.measureText(shown)
                paint.color = CodeSyntax.CURSOR
                paint.alpha = 220
                canvas.drawRect(caretX, baseY - fontSize * 0.82f,
                    caretX + fontSize * 0.52f, baseY + fontSize * 0.18f,
                    paint)
            }
            paint.alpha = 255
            return
        }
        if (effect == "karaoke_jadul") {
            // Old-school karaoke VCD: bold white text, dark outline,
            // colour wipe left-to-right in the singer's voice colour.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = fontSize * 0.16f
            paint.color = Color.BLACK; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (p >= 1f) voiceColor else Color.WHITE
            paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            if (isActive && p > 0f && p < 1f) {
                canvas.save()
                clipRect.set(x, baseY - fontSize, x + ww * p, baseY + fontSize * 0.4f)
                canvas.clipRect(clipRect)
                paint.color = voiceColor
                canvas.drawText(word.text, x, baseY, paint)
                canvas.restore()
            }
            paint.alpha = 255
            return
        }
        paint.color = color; paint.alpha = wordAlpha
        // Fast path: no transform/glow/special effect -> plain drawText,
        // no save/restore/translate per word.
        if (!glow && dx == 0f && dy == 0f && rot == 0f &&
            scaleX == 1f && scaleY == 1f &&
            !(isActive && effect in SPECIAL_EFFECTS)) {
            drawHaloText(canvas, word.text, x, baseY, paint)
            paint.alpha = 255
            return
        }
        // No shadow layers (blanking path in translucent HW overlays);
        // glow reads through colour + halo copy in the else branch.
        val wordSave = canvas.save()
        val cx = x + ww / 2; val cy = baseY - fontSize * 0.35f
        canvas.translate(cx + dx, cy + dy)
        if (rot != 0f) canvas.rotate(rot)
        if (scaleX != 1f || scaleY != 1f) canvas.scale(scaleX, scaleY)
        canvas.translate(-cx, -cy)
        if (isActive && effect == "highlight_box") {
            cardPaint.color = voiceColor; cardPaint.alpha = (70 + 110 * p).toInt()
            clipRect.set(x - 3 * density, baseY - fontSize * 0.95f,
                x + ww + 3 * density, baseY + fontSize * 0.32f)
            canvas.drawRoundRect(clipRect, 8 * density, 8 * density, cardPaint)
            paint.color = theme.active; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.save()
            clipRect.set(x - 3 * density, baseY - fontSize, x + ww * p, baseY + fontSize * 0.4f)
            canvas.clipRect(clipRect)
            paint.color = Color.WHITE; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.restore()
        } else if (isActive && effect == "typewriter") {
            val chars = (word.text.length * p).toInt().coerceIn(0, word.text.length)
            paint.color = theme.active; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            paint.color = voiceColor; paint.alpha = wordAlpha
            if (chars > 0) canvas.drawText(word.text.substring(0, chars), x, baseY, paint)
            val caretX = x + paint.measureText(word.text.substring(0, chars))
            paint.color = voiceColor
            canvas.drawRect(caretX, baseY - fontSize * 0.8f, caretX + 2.5f * density,
                baseY + fontSize * 0.15f, paint)
        } else if (isActive && effect == "glitch") {
            paint.alpha = wordAlpha; paint.color = Color.rgb(255, 0, 90)
            canvas.drawText(word.text, x - 2.5f * density, baseY, paint)
            paint.color = Color.rgb(0, 229, 255)
            canvas.drawText(word.text, x + 2.5f * density, baseY, paint)
            paint.color = Color.WHITE; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
        } else if (isActive && effect == "underline_sweep") {
            paint.color = theme.active; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.save()
            clipRect.set(x, baseY - fontSize, x + ww * p, baseY + fontSize * 0.4f)
            canvas.clipRect(clipRect)
            paint.color = voiceColor; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.restore()
            paint.color = voiceColor; paint.alpha = wordAlpha
            canvas.drawRect(x, baseY + fontSize * 0.16f, x + ww * p,
                baseY + fontSize * 0.16f + 3f * density, paint)
        } else if (isActive && (effect == "sweep" || effect == "glow")) {
            // ASS \kf-style left-to-right fill
            paint.color = theme.active; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.save()
            clipRect.set(x, baseY - fontSize, x + ww * p, baseY + fontSize * 0.4f)
            canvas.clipRect(clipRect)
            paint.color = voiceColor; paint.alpha = wordAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.restore()
        } else {
            drawHaloText(canvas, word.text, x, baseY, paint)
        }
        canvas.restoreToCount(wordSave)
        paint.alpha = 255; paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f; paint.clearShadowLayer()
    }

    /**
     * Custom KaraFX/ASS effect on one word. Template colours override the
     * singer colour; without \1c the solo/duet/group colour is used.
     * Backing vocals never reach here (Apple fade, top-right).
     */
    private fun drawCustomWord(canvas: Canvas, word: Word, x: Float,
                               baseY: Float, ww: Float, p: Float,
                               isActive: Boolean, fontSize: Float,
                               voiceColor: Int, style: AssStyle) {
        val durationMs = max(1L, word.endMs - word.startMs)
        val elapsedMs = (p * durationMs).toLong()
        // Evaluate 	 transforms at the word's elapsed time.
        var scaleX = style.scaleX; var scaleY = style.scaleY
        var rotation = style.rotation; var alpha = style.alpha
        var primary = style.primaryColor ?: voiceColor
        var outlineW = style.outlineWidth
        var shadow = style.shadowDepth; var blur = style.blur
        var moveDx = style.moveDx; var moveDy = style.moveDy
        var posDx = style.posDx; var posDy = style.posDy
        for (t in style.transforms) {
            val rawTp = ((elapsedMs - t.startMs).toFloat() /
                max(1L, t.endMs - t.startMs)).coerceIn(0f, 1f)
            // accel -1 = ease in-out (GUI editor), else ASS power curve.
            val tp = when {
                t.accel < 0f -> rawTp * rawTp * (3f - 2f * rawTp)
                t.accel == 1f -> rawTp
                else -> Math.pow(rawTp.toDouble(), t.accel.toDouble()).toFloat()
            }
            if (tp <= 0f) continue
            // Only fields the transform explicitly sets are animated, so
            // independent property tracks do not fight each other.
            val tags = t.target.changedTags
            if ("fscx" in tags) scaleX += (t.target.scaleX - scaleX) * tp
            if ("fscy" in tags) scaleY += (t.target.scaleY - scaleY) * tp
            if ("frz" in tags || "fr" in tags)
                rotation += (t.target.rotation - rotation) * tp
            if ("alpha" in tags || "1a" in tags)
                alpha += ((t.target.alpha - alpha) * tp).toInt()
            if ("1c" in tags || "c" in tags)
                t.target.primaryColor?.let { primary = lerpColor(primary, it, tp) }
            if ("bord" in tags)
                outlineW += (t.target.outlineWidth - outlineW) * tp
            if ("shad" in tags) shadow += (t.target.shadowDepth - shadow) * tp
            if ("blur" in tags || "be" in tags)
                blur += (t.target.blur - blur) * tp
            if ("move" in tags) {
                moveDx += (t.target.moveDx - moveDx) * tp
                moveDy += (t.target.moveDy - moveDy) * tp
            }
            if ("pos" in tags) {
                posDx += (t.target.posDx - posDx) * tp
                posDy += (t.target.posDy - posDy) * tp
            }
        }
        var fade = 1f
        if (style.fadeInMs > 0 && isActive)
            fade = min(fade, elapsedMs.toFloat() / style.fadeInMs)
        if (style.fadeOutMs > 0 && p >= 1f)
            fade = min(fade, 0.35f) // sung words settle dimmer after fade-out
        val drawAlpha = (drawAlphaCap * (alpha / 255f) * fade)
            .toInt().coerceIn(0, 255)
        val moveP = if (isActive) p else if (p >= 1f) 1f else 0f
        val dx = ((posDx + moveDx * moveP) * density * 0.5f)
            .coerceIn(-fontSize, fontSize)
        val dy = ((posDy + moveDy * moveP) * density * 0.5f)
            .coerceIn(-fontSize, fontSize)
        val savedFace = paint.typeface
        val fontName = style.fontName?.lowercase()
        val family = when {
            fontName == null -> null
            "serif" in fontName && "sans" !in fontName -> "serif"
            "mono" in fontName -> "monospace"
            "cursive" in fontName || "script" in fontName -> "cursive"
            "sans" in fontName -> "sans-serif"
            else -> null // unknown family: keep selected font
        }
        if (family != null || style.bold != null || style.italic != null) {
            val typeStyle = (if (style.bold != false) Typeface.BOLD else 0) or
                (if (style.italic == true) Typeface.ITALIC else 0)
            paint.typeface = if (family != null) Typeface.create(family, typeStyle)
                else Typeface.create(savedFace, typeStyle)
        }
        // No shadow layers even for ASS blur/shadow (blanking path);
        // outline + halo carry the look. blur/shadow values still parse.
        paint.clearShadowLayer()
        val customSave = canvas.save()
        val cx = x + ww / 2; val cy = baseY - fontSize * 0.35f
        canvas.translate(cx + dx, cy + dy)
        if (rotation != 0f) canvas.rotate(rotation.coerceIn(-180f, 180f))
        val sx = (scaleX / 100f * style.fontScale).coerceIn(0.5f, 1.6f)
        val sy = (scaleY / 100f * style.fontScale).coerceIn(0.5f, 1.6f)
        if (sx != 1f || sy != 1f) canvas.scale(sx, sy)
        canvas.translate(-cx, -cy)
        if (outlineW > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = outlineW * density
            paint.color = style.outlineColor ?: Color.BLACK
            paint.alpha = drawAlpha
            canvas.drawText(word.text, x, baseY, paint)
            paint.style = Paint.Style.FILL
        }
        if (style.karaokeFill && isActive) {
            val fillP = style.karaokeMs?.let {
                (elapsedMs.toFloat() / max(1L, it)).coerceIn(0f, 1f)
            } ?: p
            paint.color = style.secondaryColor ?: theme.active
            paint.alpha = drawAlpha
            canvas.drawText(word.text, x, baseY, paint)
            canvas.save()
            clipRect.set(x, baseY - fontSize, x + ww * fillP,
                baseY + fontSize * 0.4f)
            canvas.clipRect(clipRect)
            paint.color = primary
            canvas.drawText(word.text, x, baseY, paint)
            canvas.restore()
        } else {
            paint.color = if (p <= 0f && !isActive)
                style.secondaryColor ?: theme.active else primary
            paint.alpha = drawAlpha
            canvas.drawText(word.text, x, baseY, paint)
        }
        canvas.restoreToCount(customSave)
        paint.alpha = 255; paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f; paint.clearShadowLayer()
        paint.typeface = savedFace
    }

    private fun drawStar(canvas: Canvas, prevCx: Float, currCx: Float, baseY: Float,
                         p: Float, fontSize: Float, voiceColor: Int) {
        val t = p.coerceIn(0f, 1f)
        val easeX = sin(t * PI / 2).toFloat()
        val fromX = if (prevCx == 0f) currCx - 20 * density else prevCx
        val starX = fromX + (currCx - fromX) * easeX
        val bounceH = sin(t * PI).toFloat() * (fontSize * 0.48f).coerceIn(10 * density, 18 * density)
        val alpha = if (t <= 0.70f) 1f else 1f - ((t - 0.70f) / 0.30f).let { it * it }
        starPaint.textSize = (fontSize * 0.50f).coerceIn(12 * density, 22 * density)
        starPaint.color = voiceColor; starPaint.alpha = (255 * alpha).toInt()
        canvas.drawText("★", starX.coerceIn(0f, width.toFloat()),
            max(0f, baseY - bounceH), starPaint)
        // sparkle particles (upstream particle table, approximated on Canvas; capped at 5)
        if (t > 0.01f && t < 0.99f) {
            val arc = sin(t * PI).toFloat()
            starPaint.textSize = fontSize * 0.38f
            starPaint.alpha = (255 * arc * 0.9f).toInt()
            for (i in PARTICLE_GLYPHS.indices) {
                val rad = Math.toRadians(PARTICLE_ANGLES[i])
                val dist = t * PARTICLE_DISTS[i] * density
                canvas.drawText(PARTICLE_GLYPHS[i],
                    currCx + (cos(rad) * dist).toFloat(),
                    baseY + fontSize * 0.4f + (sin(rad) * dist).toFloat() - arc * 8 * density,
                    starPaint)
            }
        }
        starPaint.alpha = 255
    }

    /** Bouncing ball over the active word, old karaoke VCD style. */
    private fun drawBall(canvas: Canvas, prevCx: Float, currCx: Float,
                         baseY: Float, p: Float, fontSize: Float,
                         voiceColor: Int) {
        val t = p.coerceIn(0f, 1f)
        val fromX = if (prevCx == 0f) currCx - 20 * density else prevCx
        val ballX = fromX + (currCx - fromX) * sin(t * PI / 2).toFloat()
        val bounceH = sin(t * PI).toFloat() *
            (fontSize * 0.42f).coerceIn(8 * density, 16 * density)
        val radius = (fontSize * 0.16f).coerceIn(4 * density, 8 * density)
        cardPaint.color = Color.WHITE; cardPaint.alpha = 255
        val bx = ballX.coerceIn(0f, width.toFloat())
        val by = max(0f, baseY - bounceH)
        canvas.drawCircle(bx, by, radius + 1.5f * density, cardPaint)
        cardPaint.color = voiceColor
        canvas.drawCircle(bx, by, radius, cardPaint)
    }

    private companion object {
        const val BLOCK_MARGIN_DP = 20f
        const val BLOCK_GAP_DP = 30f // gap under each block in full mode
        const val STACK_GAP_DP = 12f // gap between stacked active blocks
        const val ANCHOR_FRACTION = 0.42f // active line anchor in full mode
        const val ENTER_MS = 420f // entering line settles to full alpha/scale
        const val LEAVE_FADE_MS = 450L // finished line dims in its slot
        val SPECIAL_EFFECTS = setOf("highlight_box", "typewriter", "glitch",
            "underline_sweep", "sweep", "glow")
        val PARTICLE_GLYPHS = arrayOf("✦", "✧", "✦", "✧", "✦")
        val PARTICLE_ANGLES = doubleArrayOf(-135.0, -45.0, -90.0, 140.0, 40.0)
        val PARTICLE_DISTS = floatArrayOf(22f, 24f, 28f, 18f, 20f)
    }
}
