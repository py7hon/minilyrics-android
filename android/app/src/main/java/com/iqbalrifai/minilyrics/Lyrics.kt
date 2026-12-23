package com.iqbalrifai.minilyrics

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Word(val text: String, val startMs: Long, val endMs: Long)

/** Who sings a line; each type has its own colour (see ThemeColors). */
object VocalType {
    const val SOLO = 0    // single singer (also duet singer 1 colour)
    const val DUET_1 = 1  // duet singer 1, left
    const val DUET_2 = 2  // duet singer 2, right
    const val GROUP = 3   // group / both singers, centered
}
/**
 * align: -1 = duet singer 1 (left), +1 = duet singer 2 (right), 0 = solo/group (center).
 * backing: Morphe-style secondary/background vocal words attached to this main line,
 * shown simultaneously under it (smaller, dimmer, italic, own word timing).
 * isBg: standalone background-vocal line with no overlapping main line.
 */
data class Line(val startMs: Long, val endMs: Long, val words: List<Word>, val sub: String = "",
                val agent: String = "", val align: Int = 0, val isBg: Boolean = false,
                val backing: List<Word> = emptyList(),
                var translit: String = "", var translation: String = "",
                val vocalType: Int = VocalType.SOLO) {
    val text: String get() = words.joinToString("") { it.text }.trim()
    val backingText: String get() = backing.joinToString("") { it.text }.trim()
}
data class LyricsResult(val provider: String, val lines: List<Line>, val wordSync: Boolean)

/**
 * Which lines are singing at a position. Overlapping lines (duet entries,
 * a long line under the next entry, backing vocals) are all active at once:
 * the previous line is never skipped just because a new line started.
 */
object ActiveLines {
    /** Backing vocals fade out over this tail after their last word. */
    const val BACKING_FADE_TAIL_MS = 350L

    /** A line is finished only when its main and backing vocals are done. */
    fun effectiveEnd(line: Line): Long {
        var end = line.endMs
        var backingEnd = Long.MIN_VALUE
        for (w in line.backing) if (w.endMs > backingEnd) backingEnd = w.endMs
        if (backingEnd > end) end = backingEnd
        return if (backingEnd >= line.endMs) end + BACKING_FADE_TAIL_MS else end
    }

    fun isActive(line: Line, posMs: Long): Boolean =
        posMs >= line.startMs && posMs < effectiveEnd(line)

    /** Prefix maximum of effectiveEnd; lets the backward scan stop early. */
    fun prefixMaxEnd(lines: List<Line>): LongArray {
        val out = LongArray(lines.size)
        var max = Long.MIN_VALUE
        for (i in lines.indices) {
            val end = effectiveEnd(lines[i])
            if (end > max) max = end
            out[i] = max
        }
        return out
    }

    /**
     * Range to display at [posMs]: earliest still-active line through the
     * latest started line. Lines inside the range may already be finished
     * (a short entry between two overlapping ones) — check [isActive] per
     * line for prominence. In a gap with nothing singing, the range is the
     * most recent line alone, so it stays on screen until the next entry.
     * Before the first line, the first line is shown as upcoming.
     */
    fun displayRange(lines: List<Line>, posMs: Long,
                     prefixMaxEnd: LongArray? = null): IntRange {
        if (lines.isEmpty()) return IntRange.EMPTY
        var lo = 0; var hi = lines.size - 1; var latest = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= posMs) { latest = mid; lo = mid + 1 }
            else hi = mid - 1
        }
        if (latest < 0) return 0..0
        var first = latest
        if (prefixMaxEnd != null && prefixMaxEnd.size == lines.size) {
            while (first > 0 && prefixMaxEnd[first - 1] > posMs) first--
        } else {
            for (i in 0 until latest) {
                if (isActive(lines[i], posMs)) { first = i; break }
            }
        }
        return first..latest
    }

    /**
     * Instrumental gap containing [posMs] as (gapStart, gapEnd), or null.
     * A gap is >3 s with no line singing: before the first line, or
     * between one line's effective end and the next line's start.
     */
    fun instrumentalGap(lines: List<Line>, posMs: Long): Pair<Long, Long>? {
        if (lines.isEmpty()) return null
        val first = lines.first()
        if (posMs < first.startMs)
            return if (first.startMs > 3000L) 0L to first.startMs else null
        val range = displayRange(lines, posMs)
        if (range.any { isActive(lines[it], posMs) }) return null
        val prev = lines[range.last]
        val next = lines.getOrNull(range.last + 1) ?: return null
        val gapStart = effectiveEnd(prev)
        return if (posMs >= gapStart && next.startMs - gapStart > 3000L)
            gapStart to next.startMs else null
    }
}

/**
 * Ringkas (overlay) transition rules, pure so they can be frame-tested.
 *
 * Guarantee: a line change never produces a blank frame. The entering
 * line starts clearly visible, the leaving line dims in its slot
 * instead of fading to nothing, a short gap keeps the last line on
 * screen, and an instrumental gap keeps a line on screen next to the
 * indicator. The previous curve broke this twice: entering from 45%
 * alpha with already-dimmed unsung words read as "lyrics gone" over
 * other apps, and an instrumental gap (>3 s between a line's last word
 * and the next line — common with word-synced lyrics) replaced the
 * lyric with dots/note whose edge fade started at alpha 0.
 */
object RingkasTransition {
    const val ENTER_MS = 420f
    const val LEAVE_FADE_MS = 450L
    /** No displayed line ever drops below this alpha factor. */
    const val MIN_ALPHA = 0.85f

    private fun smooth(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /** Alpha factor for one displayed line at [posMs]. */
    fun alphaFactor(line: Line, posMs: Long, anyActive: Boolean): Float {
        val end = ActiveLines.effectiveEnd(line)
        return when {
            ActiveLines.isActive(line, posMs) ->
                0.85f + 0.15f * smooth((posMs - line.startMs) / ENTER_MS)
            anyActive -> // leaving while another line sings
                1f - 0.15f * smooth((posMs - end) / LEAVE_FADE_MS.toFloat())
            else -> 0.85f // gap / before first line: stay, never vanish
        }.coerceAtLeast(MIN_ALPHA)
    }

    /** Instrumental indicator alpha: floored, never fades through zero. */
    fun indicatorAlpha(edgeFade: Float): Float =
        0.85f + 0.15f * edgeFade.coerceIn(0f, 1f)

    /**
     * Lines to draw in ringkas mode, in order. Never empty while lines
     * exist: active lines, plus a just-finished line still dimming in
     * its slot ([hasSlot]), else the most recent line as fallback.
     */
    fun displayIndices(lines: List<Line>, posMs: Long,
                       prefixMaxEnd: LongArray?,
                       hasSlot: (Int) -> Boolean): List<Int> {
        if (lines.isEmpty()) return emptyList()
        val range = ActiveLines.displayRange(lines, posMs, prefixMaxEnd)
        var anyActive = false
        for (i in range) if (ActiveLines.isActive(lines[i], posMs)) {
            anyActive = true; break
        }
        val out = ArrayList<Int>(4)
        val from = maxOf(0, range.last - 5)
        for (i in from..range.last) {
            val line = lines[i]
            val end = ActiveLines.effectiveEnd(line)
            val leaving = anyActive && !ActiveLines.isActive(line, posMs) &&
                posMs >= end && posMs < end + LEAVE_FADE_MS && hasSlot(i)
            if (ActiveLines.isActive(line, posMs) || leaving ||
                (!anyActive && i == range.last)) out.add(i)
        }
        if (out.isEmpty()) out.add(range.last.coerceIn(0, lines.size - 1))
        return out
    }

    /**
     * Clamp a block's stack Y so at least 60% of it stays inside the
     * viewport while it eases to its slot (a joining line used to start
     * a full block below its slot, off the bottom of the overlay).
     */
    fun clampBlockY(y: Float, blockH: Float, stackTop: Float,
                    viewHeight: Float): Float {
        val minY = -stackTop - blockH * 0.4f
        val maxY = viewHeight - stackTop - blockH * 0.6f
        return if (maxY < minY) y else y.coerceIn(minY, maxY)
    }
}

/**
 * Pure geometry/alpha rules for built-in effect rendering, shared by
 * every effect so they can be bounds-tested on the JVM.
 *
 * Device evidence (v1.18 debug log, effect=wave): display indices and
 * alpha factors were correct while glyphs visually vanished during
 * transitions, for every built-in effect. So the blanking lived in the
 * common Canvas path, not in state logic: unclamped per-word
 * transforms, paint state leaking between words/effects, shadow
 * layers under hardware acceleration, and stack slots easing through
 * positions outside the fixed overlay window. These rules clamp all
 * of that: offsets within a fraction of the font size, scales near 1,
 * word origins inside the view, main-text alpha never below 217.
 */
object EffectRender {
    const val MIN_WORD_ALPHA = 217 // 0.85 * 255, rounded up

    data class Transform(val dx: Float, val dy: Float,
                         val scaleX: Float, val scaleY: Float,
                         val rot: Float, val alpha: Int, val glow: Boolean)

    fun clampTransform(dx: Float, dy: Float, scaleX: Float, scaleY: Float,
                       rot: Float, alpha: Int, glow: Boolean,
                       fontSize: Float, allowSpin: Boolean = false): Transform {
        val maxOff = fontSize * 0.9f
        val r = if (allowSpin) {
            var v = rot % 360f
            if (v > 180f) v -= 360f
            if (v < -180f) v += 360f
            v
        } else rot.coerceIn(-40f, 40f)
        return Transform(
            dx.coerceIn(-maxOff, maxOff), dy.coerceIn(-maxOff, maxOff),
            scaleX.coerceIn(0.8f, 1.4f), scaleY.coerceIn(0.8f, 1.4f),
            r, alpha.coerceIn(MIN_WORD_ALPHA, 255), glow)
    }

    /** Geometry/alpha for one built-in effect at word progress [p]. */
    fun forEffect(effect: String, pIn: Float, wordIdx: Int,
                  density: Float, fontSize: Float,
                  isActive: Boolean): Transform {
        val p = pIn.coerceIn(0f, 1f)
        val arc = kotlin.math.sin(p * Math.PI).toFloat()
        var dx = 0f; var dy = 0f; var scaleX = 1f; var scaleY = 1f
        var rot = 0f; var alpha = 255; var glow = false
        if (effect == "fade" && !isActive) alpha = if (p >= 1f) 255 else 217
        if (isActive) when (effect) {
            "star_bounce" -> { dy = -arc * 3.5f * density; scaleX = 1 + arc * 0.05f; scaleY = scaleX }
            "pop" -> { scaleX = 1 + arc * 0.14f; scaleY = scaleX; dy = -arc * 3f * density }
            "pulse" -> { scaleX = 1 + 0.06f * kotlin.math.sin(p * 2 * Math.PI).toFloat(); scaleY = scaleX }
            "zoom" -> { scaleX = 1 + 0.18f * kotlin.math.sin(minOf(p * 1.15f, 1f) * Math.PI).toFloat(); scaleY = scaleX }
            "wave" -> dy = -arc * 4f * density
            "bounce" -> dy = -kotlin.math.abs(kotlin.math.sin(p * Math.PI * 1.5)).toFloat() * (1 - p) * 8f * density - arc * 1f * density
            "slide" -> dx = -40f * density * (1 - p)
            "rise" -> { dy = 8f * density * (1 - p); alpha = (217 + 38 * p).toInt() }
            "tilt" -> rot = -12f * arc
            "stretch" -> { scaleX = 1 + arc * 0.30f; scaleY = 1 - arc * 0.20f }
            "shake" -> dx = 6f * density * kotlin.math.sin(p * 40f) * (1 - p)
            "float" -> dy = -3f * density * kotlin.math.sin(p * 2 * Math.PI).toFloat()
            "fade" -> { val sm = p * p * (3f - 2f * p)
                alpha = (217 + 38 * sm).toInt()
                scaleX = 0.96f + 0.04f * sm; scaleY = scaleX }
            "glow" -> glow = true
            "rainbow" -> dy = -arc * 2f * density
            "glitch" -> { dx = (if ((p * 24).toInt() % 2 == 0) 3f else -3f) * density * (1 - p)
                dy = (if ((p * 17).toInt() % 2 == 0) -2f else 2f) * density * (1 - p) }
            "neon_pulse" -> { glow = true; scaleX = 1 + 0.05f * kotlin.math.sin(p * 4 * Math.PI).toFloat(); scaleY = scaleX }
            "fire" -> { glow = true; dy = -arc * 3f * density - 1f * density * kotlin.math.sin(p * 30f) }
            "ice" -> { glow = true; dy = -arc * 1.5f * density }
            "bounce_word" -> dy = -kotlin.math.abs(kotlin.math.sin(p * Math.PI * 2)).toFloat() * (1 - p * 0.5f) * 6f * density
            "elastic" -> { val e = kotlin.math.sin(p * Math.PI * 3).toFloat() * (1 - p)
                scaleX = 1 + e * 0.14f; scaleY = 1 - e * 0.09f }
            "spin" -> rot = 360f * (1 - p) * arc
            "blur_focus" -> { alpha = (217 + 38 * p).toInt(); glow = p < 0.85f }
            else -> { /* colour-only effects: shimmer/neon/sweep/none/
                         typewriter/underline_sweep/highlight_box/karaoke_jadul */ }
        }
        return clampTransform(dx, dy, scaleX, scaleY, rot, alpha, glow,
            fontSize, allowSpin = effect == "spin")
    }

    /** Effective main-word alpha: never below the visible floor. */
    fun effectiveAlpha(alphaCap: Int, wordAlpha: Int): Int =
        minOf(alphaCap, wordAlpha).coerceIn(MIN_WORD_ALPHA, 255)

    /** Clamp a word origin so its glyphs stay inside the view. */
    fun clampOrigin(x: Float, baseY: Float, wordWidth: Float,
                    fontSize: Float, viewWidth: Float,
                    viewHeight: Float): Pair<Float, Float> {
        val maxX = maxOf(0f, viewWidth - wordWidth)
        val minBase = fontSize * 0.8f
        val maxBase = maxOf(minBase, viewHeight - fontSize * 0.25f)
        return x.coerceIn(0f, maxX) to baseY.coerceIn(minBase, maxBase)
    }

    /** Fit scale for a measured stack inside the fixed window height. */
    fun stackScale(totalHeight: Float, viewHeight: Float): Float =
        if (totalHeight <= 0f || viewHeight <= 0f) 1f
        else minOf(1f, viewHeight * 0.92f / totalHeight).coerceIn(0.3f, 1f)

    /** Stack top, always keeping the whole scaled stack in the window. */
    fun stackTop(totalHeight: Float, scale: Float, viewHeight: Float): Float {
        val scaled = totalHeight * scale
        val centered = (viewHeight - scaled) / 2f
        return centered.coerceIn(0f, maxOf(0f, viewHeight - scaled))
    }
}

/**
 * Backing vocals (including parenthetical segments) sit above the main
 * lyric, right-aligned to the main block's right edge. The edge follows
 * solo/duet alignment and the widest wrapped row, so the backing row
 * tracks the lyric instead of the screen edge.
 */
object BackingLayout {
    fun mainRightEdge(align: Int, rowWidths: FloatArray,
                      viewWidth: Float, margin: Float): Float {
        var right = margin
        for (rowW in rowWidths) {
            val x = when (align) {
                -1 -> margin
                1 -> viewWidth - margin - rowW
                else -> (viewWidth - rowW) / 2f
            }
            if (x + rowW > right) right = x + rowW
        }
        return right
    }

    /** X for a backing row: right edge on the main block, clamped on-screen. */
    fun rowX(mainRightEdge: Float, rowWidth: Float,
             viewWidth: Float, margin: Float): Float {
        val maxX = maxOf(margin, viewWidth - margin - rowWidth)
        return (mainRightEdge - rowWidth).coerceIn(margin, maxX)
    }
}

/**
 * "Code syntax" karaoke effect: lyrics typed letter by letter like
 * JavaScript in a code editor — monospace, VS Code Dark+ syntax
 * colours per word, editor line highlight and a blinking block
 * cursor at the typing point. Upcoming words are not shown yet;
 * they appear as they are "typed". Colours are stable per word
 * (same word, same colour on every line). Pure logic so it is
 * unit-testable on the JVM.
 */
object CodeSyntax {
    const val PLAIN = 0xFF9CDCFE.toInt()    // JS variables, light blue
    const val KEYWORD = 0xFF569CD6.toInt()  // JS keywords, blue
    const val STRING = 0xFFCE9178.toInt()   // JS strings, orange
    const val FUNCTION = 0xFFDCDCAA.toInt() // JS functions, pale yellow
    const val NUMBER = 0xFFB5CEA8.toInt()   // JS numbers, pale green
    const val TYPE = 0xFF4EC9B0.toInt()     // JS classes/types, teal
    const val COMMENT = 0xFF6A9955.toInt()  // JS comments, green
    const val CURSOR = 0xFFAEAFAD.toInt()   // editor caret grey

    private val KEYWORDS = setOf(
        "const", "let", "var", "function", "return", "if", "else",
        "for", "while", "async", "await", "new", "class", "extends",
        "import", "from", "export", "default", "typeof", "instanceof",
        "in", "of", "true", "false", "null", "undefined", "this",
        "try", "catch", "finally", "throw", "switch", "case", "break",
        "continue", "delete", "yield", "static", "get", "set",
        "console", "log", "love", "heart", "forever")

    // Weighted role cycle for ordinary lyric words.
    private val ROLES = intArrayOf(
        PLAIN, KEYWORD, STRING, PLAIN, FUNCTION, PLAIN, TYPE, KEYWORD)

    fun colorFor(word: String): Int {
        val w = word.trim().trim(',', '.', ';', ':', '!', '?', '"', '\'',
            '(', ')', '[', ']', '{', '}')
        if (w.isEmpty()) return PLAIN
        if (w.any { it.isDigit() }) return NUMBER
        val lower = w.lowercase()
        if (lower in KEYWORDS) return KEYWORD
        if (w[0].isUpperCase() && w.drop(1).any { it.isLowerCase() })
            return TYPE
        var hash = 0
        for (ch in lower) hash = hash * 31 + ch.code
        return ROLES[(hash and Int.MAX_VALUE) % ROLES.size]
    }

    /** Editor block cursor blink: ~530 ms on, ~530 ms off. */
    fun cursorVisible(nowMs: Long): Boolean = (nowMs / 530L) % 2L == 0L

    /**
     * How many letters of the active word are "typed" at word
     * progress [p]: at least the first letter as soon as the word
     * starts, the whole word by its end.
     */
    fun typedChars(wordLength: Int, p: Float): Int {
        if (wordLength <= 0) return 0
        val n = kotlin.math.ceil(p.coerceIn(0f, 1f) * wordLength).toInt()
        return n.coerceIn(if (p > 0f) 1 else 0, wordLength)
    }
}

object Config {
    val EFFECTS = listOf("star_bounce","zoom","pulse","wave","bounce","slide","rise","tilt",
        "stretch","shake","shimmer","neon","float","pop","fade","sweep","glow","none",
        // v1.4 additions (beyond MiniLyrics V2's original 18)
        "rainbow","glitch","typewriter","neon_pulse","fire","ice","bounce_word",
        "elastic","spin","blur_focus","underline_sweep","highlight_box",
        "karaoke_jadul","code_syntax")
    // Defaults from MiniLyrics V2 config.toml (Catppuccin Mocha)
    const val FONT_ACTIVE = 30; const val FONT_SIDE = 14; const val FONT_SUB = 14
    const val FONT_TITLE = 20; const val FONT_ARTIST = 15
    const val ACTIVE = 0xFFCDD6F4.toInt(); const val KARAOKE = 0xFFCBA6F7.toInt()
    const val KARAOKE_V2 = 0xFFF38BA8.toInt(); const val SIDE = 0xFFA6ADC8.toInt()
    const val SUB = 0xFFBAC2DE.toInt(); const val TITLE = 0xFFFFFFFF.toInt()
    const val ARTIST = 0xFFE2E8F0.toInt(); const val CARD_BG = 0xFF1E1E2E.toInt()
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("minilyrics", Context.MODE_PRIVATE)
    var effect: String get() = p.getString("karaoke_effect", "star_bounce") ?: "star_bounce"
        set(v) = p.edit().putString("karaoke_effect", v).apply()
    /** Legacy global lyric offset (ms). Positive = lyrics shown earlier.
     *  Still the fallback for players without their own calibration. */
    var offsetMs: Long get() = OffsetCalibration.clamp(p.getLong("offset_ms", 0))
        set(v) = p.edit().putLong("offset_ms", OffsetCalibration.clamp(v)).apply()
    /** Offset saved for one player package, or null if never calibrated. */
    fun playerOffsetMs(packageName: String?): Long? {
        val key = OffsetCalibration.playerKey(packageName) ?: return null
        return if (p.contains(key)) OffsetCalibration.clamp(p.getLong(key, 0)) else null
    }
    /** Save a player's offset; null clears it back to the global fallback. */
    fun setPlayerOffsetMs(packageName: String?, valueMs: Long?) {
        val key = OffsetCalibration.playerKey(packageName) ?: return
        val e = p.edit()
        if (valueMs == null) e.remove(key)
        else e.putLong(key, OffsetCalibration.clamp(valueMs))
        e.apply()
    }
    /** Effective offset for a player: its own value, else the global one. */
    fun effectiveOffsetMs(packageName: String?): Long =
        OffsetCalibration.resolve(playerOffsetMs(packageName), offsetMs)
    /** Write an offset to the player's slot, or the global slot when no
     *  player is known (manual mode / nothing playing). */
    fun setEffectiveOffsetMs(packageName: String?, valueMs: Long) {
        if (OffsetCalibration.playerKey(packageName) == null) offsetMs = valueMs
        else setPlayerOffsetMs(packageName, valueMs)
    }
    /** Rhythm-game audio/output latency calibration (ms, +/-). */
    var rhythmLatencyMs: Long get() = p.getLong("rhythm_latency_ms", 0)
        set(v) = p.edit().putLong("rhythm_latency_ms",
            v.coerceIn(-300, 300)).apply()
    var fontActive: Int get() = p.getInt("font_size_active", Config.FONT_ACTIVE)
        set(v) = p.edit().putInt("font_size_active", v.coerceIn(16, 48)).apply()
    var opacity: Float get() = p.getFloat("opacity", 1.0f)
        set(v) = p.edit().putFloat("opacity", v.coerceIn(0.3f, 1.0f)).apply()
    var showTranslit: Boolean get() = p.getBoolean("show_translit", true)
        set(v) = p.edit().putBoolean("show_translit", v).apply()
    var showTranslation: Boolean get() = p.getBoolean("show_translation", true)
        set(v) = p.edit().putBoolean("show_translation", v).apply()
    var translateLang: String get() = p.getString("translate_lang", "system") ?: "system"
        set(v) = p.edit().putString("translate_lang", v).apply()
    var themeName: String get() = p.getString("theme_name", "Catppuccin Mocha") ?: "Catppuccin Mocha"
        set(v) = p.edit().putString("theme_name", v).apply()
    var showCard: Boolean get() = p.getBoolean("show_card", false)
        set(v) = p.edit().putBoolean("show_card", v).apply()
    var fontFamily: String get() = p.getString("font_family", "Sans") ?: "Sans"
        set(v) = p.edit().putString("font_family", v).apply()
    var customFontPath: String get() = p.getString("custom_font_path", "") ?: ""
        set(v) = p.edit().putString("custom_font_path", v).apply()
    var googleFontPath: String get() = p.getString("google_font_path", "") ?: ""
        set(v) = p.edit().putString("google_font_path", v).apply()
    var googleFontBoldPath: String get() = p.getString("google_font_bold_path", "") ?: ""
        set(v) = p.edit().putString("google_font_bold_path", v).apply()
    var aodShowCover: Boolean get() = p.getBoolean("aod_show_cover", true)
        set(v) = p.edit().putBoolean("aod_show_cover", v).apply()
    var aodShowSongInfo: Boolean get() = p.getBoolean("aod_show_song_info", true)
        set(v) = p.edit().putBoolean("aod_show_song_info", v).apply()
    var aodBlurCover: Boolean get() = p.getBoolean("aod_blur_cover", false)
        set(v) = p.edit().putBoolean("aod_blur_cover", v).apply()
    var aodAuto: Boolean get() = p.getBoolean("aod_auto", true)
        set(v) = p.edit().putBoolean("aod_auto", v).apply()
    var aodShowOnWake: Boolean get() = p.getBoolean("aod_show_on_wake", true)
        set(v) = p.edit().putBoolean("aod_show_on_wake", v).apply()
    /** Diagnostic log on/off (Debug page toggle, default on). */
    var logEnabled: Boolean get() = p.getBoolean("log_enabled", true)
        set(v) = p.edit().putBoolean("log_enabled", v).apply()
    /** Auto-check GitHub Releases for a newer build (About page toggle).
     * Default OFF (opt-in): IzzyOnDroid requires self-updaters to be
     * opt-in and to explain that they bypass the repo's checks. */
    var autoUpdateCheck: Boolean get() = p.getBoolean("auto_update_check", false)
        set(v) = p.edit().putBoolean("auto_update_check", v).apply()
    /** Last auto update check (epoch ms), so it runs at most once a day. */
    var lastUpdateCheckMs: Long get() = p.getLong("last_update_check_ms", 0)
        set(v) = p.edit().putLong("last_update_check_ms", v).apply()
    /** Hide floating overlay while Minilyrics itself is open (default). */
    var hideOverlayInOwnApp: Boolean
        get() = p.getBoolean("hide_overlay_in_own_app", true)
        set(v) = p.edit().putBoolean("hide_overlay_in_own_app", v).apply()
    var carMode: Boolean get() = p.getBoolean("car_mode", false)
        set(v) = p.edit().putBoolean("car_mode", v).apply()
    var aodBrightness: Float get() = p.getFloat("aod_brightness", 0.35f)
        set(v) = p.edit().putFloat("aod_brightness", v.coerceIn(0.05f, 1.0f)).apply()
    // "full" = Apple Music-style full scrolling lyrics on AOD (default, user
    // request); "ringkas" = prev/active/next overlay style. Overlay stays ringkas.
    var aodLyricsMode: String get() = p.getString("aod_lyrics_mode", "full") ?: "full"
        set(v) = p.edit().putString("aod_lyrics_mode",
            if (v == "ringkas") "ringkas" else "full").apply()
    var customActive: Int get() = p.getInt("custom_active", Config.ACTIVE)
        set(v) = p.edit().putInt("custom_active", v).apply()
    var customKaraoke: Int get() = p.getInt("custom_karaoke", Config.KARAOKE)
        set(v) = p.edit().putInt("custom_karaoke", v).apply()
    var customSide: Int get() = p.getInt("custom_side", Config.SIDE)
        set(v) = p.edit().putInt("custom_side", v).apply()
    var customSub: Int get() = p.getInt("custom_sub", Config.SUB)
        set(v) = p.edit().putInt("custom_sub", v).apply()
    var customBacking: Int get() = p.getInt("custom_backing", Config.KARAOKE)
        set(v) = p.edit().putInt("custom_backing", v).apply()
    var customCard: Int get() = p.getInt("custom_card", Config.CARD_BG)
        set(v) = p.edit().putInt("custom_card", v).apply()
    var customVoice1: Int get() = p.getInt("custom_voice1", Config.KARAOKE)
        set(v) = p.edit().putInt("custom_voice1", v).apply()
    var customVoice2: Int get() = p.getInt("custom_voice2", Config.KARAOKE_V2)
        set(v) = p.edit().putInt("custom_voice2", v).apply()
    var customGroup: Int get() = p.getInt("custom_group", 0xFFA6E3A1.toInt())
        set(v) = p.edit().putInt("custom_group", v).apply()
    var instrumentalStyle: String
        get() = p.getString("instrumental_style", "dots") ?: "dots"
        set(v) = p.edit().putString("instrumental_style",
            if (v in listOf("off", "note", "dots")) v else "dots").apply()
    var customEffectsJson: String
        get() = p.getString("custom_effects", "[]") ?: "[]"
        set(v) = p.edit().putString("custom_effects", v).apply()
    var providerOrder: String
        get() = p.getString("provider_order", Providers.DEFAULT_ORDER.joinToString(",")) ?: ""
        set(v) = p.edit().putString("provider_order", v).apply()
    /** Provider chosen by the user for one track ("" = auto). */
    fun providerChoice(trackKey: String): String = try {
        JSONObject(p.getString("provider_choices", "{}") ?: "{}")
            .optString(trackKey, "")
    } catch (e: Exception) { "" }
    fun setProviderChoice(trackKey: String, provider: String) {
        try {
            val o = JSONObject(p.getString("provider_choices", "{}") ?: "{}")
            if (provider.isBlank()) o.remove(trackKey)
            else o.put(trackKey, provider)
            // Keep the map bounded.
            while (o.length() > 200) o.remove(o.keys().next())
            p.edit().putString("provider_choices", o.toString()).apply()
        } catch (e: Exception) { /* best effort */ }
    }
}
