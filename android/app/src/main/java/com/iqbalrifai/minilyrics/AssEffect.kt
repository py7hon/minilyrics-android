package com.iqbalrifai.minilyrics

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/** A user-made KaraFX/ASS-style effect: name plus override-tag template. */
data class CustomEffect(val id: String, val name: String, val template: String) {
    val effectId: String get() = "custom:$id"
}

object CustomEffects {
    /**
     * Built-in example templates. Names are resolved on every access so
     * they always follow the current system language; the id + template
     * are the stable identity used to recognise a seeded copy that the
     * user saved earlier (possibly under the other language's name).
     */
    private class ExampleSeed(val id: String, val idName: String,
                              val enName: String, val template: String) {
        val name: String get() = if (L.isIndonesian) idName else enName
    }

    private val SEEDS = listOf(
        ExampleSeed("example_pop", "Contoh Pop Emas", "Example Gold Pop",
            "{\\fad(150,150)\\fscx80\\fscy80\\t(0,300,\\fscx120\\fscy120)" +
            "\\1c&H00D7FF&\\3c&H000000&\\bord3\\shad2}"),
        ExampleSeed("example_wipe", "Contoh Sapuan Neon", "Example Neon Wipe",
            "{\\kf50\\1c&HFFFF00&\\2c&HFFFFFF&\\3c&HFF00FF&\\bord2\\blur2}"),
        ExampleSeed("example_float", "Contoh Melayang", "Example Float",
            "{\\fad(200,200)\\move(0,18,0,-12)\\frz-4\\t(0,600,\\frz4)" +
            "\\1c&HFFC0CB&\\alpha&H20&\\i1}")
    )

    val EXAMPLES: List<CustomEffect>
        get() = SEEDS.map { CustomEffect(it.id, it.name, it.template) }

    /** Template identity ignores whitespace/case differences from editing. */
    fun templateKey(template: String): String =
        template.filter { !it.isWhitespace() }.lowercase()

    /**
     * The seed [effect] was copied from, or null for a user-created
     * effect. A copy counts as seeded only when the template is still
     * the example's and the name is one of the example names (either
     * language) or it kept the example id — a renamed or edited copy
     * is the user's own effect and is never touched.
     */
    private fun seedFor(effect: CustomEffect): ExampleSeed? =
        SEEDS.firstOrNull { seed ->
            templateKey(effect.template) == templateKey(seed.template) &&
                (effect.id == seed.id || effect.name == seed.idName ||
                    effect.name == seed.enName)
        }

    fun load(prefs: Prefs): List<CustomEffect> {
        val raw = try {
            val arr = JSONArray(prefs.customEffectsJson.ifBlank { "[]" })
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                CustomEffect(o.optString("id"), o.optString("name"),
                    o.optString("template"))
            }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
        } catch (e: Exception) { return emptyList() }
        // Migration for existing installs: examples saved under the
        // other language's name are renamed to the system language,
        // and duplicate seeded copies of the same example (saved more
        // than once, e.g. once per language) collapse to one. The
        // currently selected copy wins so the active effect survives;
        // if a removed duplicate was selected, selection moves to the
        // kept copy. User-created effects pass through untouched.
        val keptSeedIds = HashSet<String>()
        val selectedId = prefs.effect.removePrefix("custom:")
        val migrated = ArrayList<CustomEffect>(raw.size)
        var changed = false
        // First pass decides which copy of each seed is kept.
        val keepIdBySeed = HashMap<String, String>()
        for (effect in raw) {
            val seed = seedFor(effect) ?: continue
            val current = keepIdBySeed[seed.id]
            if (current == null || effect.id == selectedId)
                keepIdBySeed[seed.id] = effect.id
        }
        for (effect in raw) {
            val seed = seedFor(effect)
            if (seed == null) { migrated.add(effect); continue }
            if (effect.id != keepIdBySeed[seed.id] ||
                !keptSeedIds.add(seed.id)) { changed = true; continue }
            val renamed = if (effect.name == seed.name) effect
                else effect.copy(name = seed.name)
            if (renamed !== effect) changed = true
            migrated.add(renamed)
        }
        if (changed) {
            save(prefs, migrated)
            if (prefs.effect.startsWith("custom:") &&
                migrated.none { it.effectId == prefs.effect }) {
                val seed = raw.firstOrNull { it.id == selectedId }
                    ?.let { seedFor(it) }
                val kept = seed?.let { s ->
                    migrated.firstOrNull { seedFor(it)?.id == s.id } }
                if (kept != null) prefs.effect = kept.effectId
            }
        }
        return migrated
    }

    fun save(prefs: Prefs, effects: List<CustomEffect>) {
        val arr = JSONArray()
        for (e in effects) arr.put(JSONObject()
            .put("id", e.id).put("name", e.name).put("template", e.template))
        prefs.customEffectsJson = arr.toString()
    }

    fun find(prefs: Prefs, effectId: String): CustomEffect? =
        if (effectId.startsWith("custom:"))
            load(prefs).firstOrNull { it.effectId == effectId } else null

    fun label(prefs: Prefs, effectId: String): String =
        find(prefs, effectId)?.name ?: L.effectLabel(effectId)
}

/** Parsed ASS override style. Null fields mean "not set by template". */
class AssStyle {
    var fadeInMs = 0L; var fadeOutMs = 0L
    var scaleX = 100f; var scaleY = 100f; var rotation = 0f
    var moveDx = 0f; var moveDy = 0f; var posDx = 0f; var posDy = 0f
    var primaryColor: Int? = null; var secondaryColor: Int? = null
    var outlineColor: Int? = null
    var alpha = 255; var outlineWidth = 0f; var shadowDepth = 0f
    var blur = 0f; var bold: Boolean? = null; var italic: Boolean? = null
    var fontName: String? = null; var fontScale = 1f
    var karaokeFill = false; var karaokeMs: Long? = null
    var karaokeTag: String? = null
    val transforms = mutableListOf<AssTransform>()
    /** Tags explicitly set, so transforms only animate those fields. */
    val changedTags = mutableSetOf<String>()
}

class AssTransform(val startMs: Long, val endMs: Long, val target: AssStyle,
                   val accel: Float = 1f)

data class AssParseResult(val style: AssStyle, val errors: List<String>,
                          val warnings: List<String>)

/**
 * Subset ASS/KaraFX override-tag parser. The template is applied to each
 * active word; plain text in the template is ignored (the lyric word is
 * drawn). Supported: \k \kf \ko, \fad \fade, \t, \fscx \fscy, \frz,
 * \move, \pos (offset, clamped), \1c \2c \3c \c, \alpha \1a-\4a,
 * \bord, \shad, \blur, \b, \i, \fn (system families), \fs.
 * Unknown tags are ignored and reported as warnings; malformed values
 * are reported as errors and skipped, never crash.
 */
object AssParser {
    private val KNOWN_TAGS = listOf("alpha", "fade", "fscx", "fscy", "move",
        "bord", "shad", "blur", "fad", "frz", "pos", "kf", "ko", "fn", "fs",
        "be", "fr", "1c", "2c", "3c", "4c", "1a", "2a", "3a", "4a",
        "k", "b", "i", "c", "t")
    fun parse(template: String): AssParseResult {
        val style = AssStyle()
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var i = 0
        while (i < template.length) {
            val open = template.indexOf('{', i)
            if (open < 0) break
            val close = template.indexOf('}', open)
            if (close < 0) {
                errors.add(L.assUnclosedBrace)
                break
            }
            parseBlock(template.substring(open + 1, close), style, errors, warnings)
            i = close + 1
        }
        if (template.isNotBlank() && !template.contains('{'))
            warnings.add(L.assNoTags)
        return AssParseResult(style, errors, warnings)
    }

    private fun parseBlock(block: String, style: AssStyle,
                           errors: MutableList<String>,
                           warnings: MutableList<String>) {
        var i = 0
        while (i < block.length) {
            if (block[i] != '\\') { i++; continue }
            // Longest known-tag prefix, so \fscx120 parses as tag fscx
            // with value 120 (digits are not part of most tag names).
            val rest = block.substring(i + 1).lowercase()
            val known = KNOWN_TAGS.firstOrNull { rest.startsWith(it) &&
                (rest.length == it.length || !rest[it.length].isLetter()) }
            var j = i + 1
            if (known != null) j += known.length
            else while (j < block.length && block[j].isLetter()) j++
            val tag = block.substring(i + 1, j).lowercase()
            if (tag.isEmpty()) { i = j; continue }
            if (tag == "t" && j < block.length && block[j] == '(') {
                val end = matchingParen(block, j)
                if (end < 0) {
                    errors.add(L.assUnclosed("t"))
                    return
                }
                parseTransform(block.substring(j + 1, end), style, errors, warnings)
                i = end + 1
                continue
            }
            var k = j
            if (k < block.length && block[k] == '(') {
                val end = matchingParen(block, k)
                if (end < 0) {
                    errors.add(L.assUnclosed(tag))
                    return
                }
                applyTag(tag, block.substring(k + 1, end), style, errors, warnings)
                i = end + 1
            } else {
                while (k < block.length && block[k] != '\\') k++
                applyTag(tag, block.substring(j, k).trim(), style, errors, warnings)
                i = k
            }
        }
    }

    private fun matchingParen(s: String, open: Int): Int {
        var depth = 0
        for (i in open until s.length) {
            if (s[i] == '(') depth++
            else if (s[i] == ')' && --depth == 0) return i
        }
        return -1
    }

    private fun parseTransform(inner: String, style: AssStyle,
                               errors: MutableList<String>,
                               warnings: MutableList<String>) {
        // \t(tags), \t(accel,tags), or \t(t1,t2[,accel],tags); times in ms
        // relative to the word start. Tags start at the first backslash.
        val bs = inner.indexOf('\\')
        if (bs < 0) { errors.add(L.assTransformNoTags); return }
        val nums = inner.substring(0, bs).split(',')
            .mapNotNull { it.trim().toFloatOrNull() }
        val (start, end) = when {
            nums.size >= 2 -> nums[0].toLong() to nums[1].toLong()
            else -> 0L to 300L
        }
        // \t(accel,tags) or \t(t1,t2,accel,tags)
        val accel = when {
            nums.size >= 3 -> nums[2]
            nums.size == 1 -> nums[0]
            else -> 1f
        }.let { if (it < 0f) -1f else it.coerceIn(0.1f, 4f) } // -1 = ease in-out
        val target = AssStyle()
        // Inherit current values so unspecified fields stay put.
        target.scaleX = style.scaleX; target.scaleY = style.scaleY
        target.rotation = style.rotation; target.alpha = style.alpha
        target.primaryColor = style.primaryColor
        target.outlineWidth = style.outlineWidth
        target.shadowDepth = style.shadowDepth; target.blur = style.blur
        parseBlock(inner.substring(bs), target, errors, warnings)
        style.transforms.add(AssTransform(start, maxOf(end, start + 1), target, accel))
    }

    private fun nums(params: String): List<Float> =
        params.split(',').mapNotNull { it.trim().toFloatOrNull() }

    private fun assColor(params: String): Int? {
        // &HBBGGRR& or &HAABBGGRR& (ASS alpha: 00 opaque, FF transparent)
        val hex = params.trim().removePrefix("&H").removePrefix("&h")
            .removeSuffix("&")
        val v = hex.toLongOrNull(16) ?: return null
        val b = (v and 0xFF).toInt()
        val g = ((v shr 8) and 0xFF).toInt()
        val r = ((v shr 16) and 0xFF).toInt()
        val a = if (hex.length > 6) 255 - ((v shr 24) and 0xFF).toInt() else 255
        return Color.argb(a, r, g, b)
    }

    private fun applyTag(tag: String, params: String, style: AssStyle,
                         errors: MutableList<String>,
                         warnings: MutableList<String>) {
        style.changedTags.add(tag)
        fun num(): Float? = params.toFloatOrNull()
            ?: run { errors.add(L.assInvalidValue(tag, params)); null }
        when (tag) {
            "k", "kf", "ko" -> {
                style.karaokeFill = true; style.karaokeTag = tag
                num()?.let { style.karaokeMs = (it * 10).toLong() }
            }
            "fad" -> nums(params).let {
                if (it.size >= 2) {
                    style.fadeInMs = it[0].toLong(); style.fadeOutMs = it[1].toLong()
                } else errors.add(L.assNeedsValues("fad", 2))
            }
            "fade" -> nums(params).let {
                if (it.size >= 7) {
                    style.fadeInMs = (it[4] - it[3]).toLong().coerceAtLeast(0)
                    style.fadeOutMs = (it[6] - it[5]).toLong().coerceAtLeast(0)
                } else errors.add(L.assNeedsValues("fade", 7))
            }
            "fscx" -> num()?.let { style.scaleX = it }
            "fscy" -> num()?.let { style.scaleY = it }
            "frz", "fr" -> num()?.let { style.rotation = it }
            "move" -> nums(params).let {
                if (it.size >= 4) {
                    style.moveDx = (it[2] - it[0]).coerceIn(-120f, 120f)
                    style.moveDy = (it[3] - it[1]).coerceIn(-120f, 120f)
                } else errors.add(L.assNeedsValues("move", 4))
            }
            "pos" -> nums(params).let {
                if (it.size >= 2) {
                    style.posDx = it[0].coerceIn(-80f, 80f)
                    style.posDy = it[1].coerceIn(-80f, 80f)
                } else errors.add(L.assNeedsValues("pos", 2))
            }
            "1c", "c" -> assColor(params)?.let { style.primaryColor = it }
                ?: errors.add(L.assInvalidColor(tag, params))
            "2c" -> assColor(params)?.let { style.secondaryColor = it }
                ?: errors.add(L.assInvalidColor("2c", params))
            "3c" -> assColor(params)?.let { style.outlineColor = it }
                ?: errors.add(L.assInvalidColor("3c", params))
            "alpha", "1a", "2a", "3a", "4a" -> {
                val hex = params.trim().removePrefix("&H").removePrefix("&h")
                    .removeSuffix("&")
                val v = hex.toIntOrNull(16)
                if (v != null) style.alpha = (255 - v).coerceIn(0, 255)
                else errors.add(L.assInvalidAlpha(tag, params))
            }
            "bord" -> num()?.let { style.outlineWidth = it.coerceIn(0f, 12f) }
            "shad" -> num()?.let { style.shadowDepth = it.coerceIn(0f, 12f) }
            "blur", "be" -> num()?.let { style.blur = it.coerceIn(0f, 12f) }
            "b" -> style.bold = (num() ?: 1f) != 0f
            "i" -> style.italic = (num() ?: 1f) != 0f
            "fn" -> style.fontName = params.trim().ifBlank { null }
            "fs" -> num()?.let { style.fontScale = (it / 54f).coerceIn(0.5f, 2f) }
            else -> warnings.add(L.assIgnored(tag))
        }
    }
}


/** One keyframe diamond on a property track. Easing applies to the
 *  segment starting at this keyframe. Color tracks use [color]. */
class EffectKeyframe(var timeMs: Int, var value: Float,
                     var color: Int = 0xFFFFD700.toInt(),
                     var easing: String = "linear")

/**
 * After Effects-style keyframe state for the GUI custom-effect editor.
 * Property tracks with keyframes generate ASS \t transforms; switching
 * back from ASS code parses supported values into keyframes again.
 * Timeline is 0..2000 ms of word time. Ease in-out is encoded as
 * \t accel -1, understood by this app's renderer (not standard ASS).
 */
class KeyframeEffectState {
    val tracks: LinkedHashMap<String, MutableList<EffectKeyframe>> =
        linkedMapOf(
            "opacity" to mutableListOf(), "scale" to mutableListOf(),
            "rotation" to mutableListOf(), "posX" to mutableListOf(),
            "posY" to mutableListOf(), "color" to mutableListOf(),
            "outline" to mutableListOf(), "blurShadow" to mutableListOf())
    var fadeInMs = 200; var fadeOutMs = 200
    var bold = true; var italic = false
    var useUnsungColor = false; var unsungColor = 0xFFFFFFFF.toInt()
    var useOutlineColor = false; var outlineColor = 0xFF000000.toInt()
    var karaokeTag = "kf"
    var karaokeFillMs = 500

    fun toTemplate(): String {
        val sb = StringBuilder("{")
        if (fadeInMs > 0 || fadeOutMs > 0)
            sb.append("\\fad($fadeInMs,$fadeOutMs)")
        if (karaokeTag.isNotBlank())
            sb.append("\\$karaokeTag${karaokeFillMs / 10}")
        // Base values: first keyframe of each track (or track default
        // when its first keyframe is later, via a transform from 0).
        for ((track, keys) in tracks) {
            val first = keys.minByOrNull { it.timeMs } ?: continue
            if (first.timeMs <= 0) sb.append(baseTag(track, first))
        }
        if (useUnsungColor) sb.append("\\2c${assColor(unsungColor)}")
        if (useOutlineColor) sb.append("\\3c${assColor(outlineColor)}")
        sb.append(if (bold) "\\b1" else "\\b0")
        if (italic) sb.append("\\i1")
        for ((track, keys) in tracks) {
            val sorted = keys.sortedBy { it.timeMs }
            var prevTime = 0
            var prev: EffectKeyframe? = null
            for (key in sorted) {
                if (prev == null && key.timeMs <= 0) {
                    prev = key; prevTime = 0; continue
                }
                val from = prev
                val easing = from?.easing ?: key.easing
                val accel = when (easing) {
                    "easeIn" -> "2"; "easeOut" -> "0.5"
                    "easeInOut" -> "-1"; else -> null
                }
                sb.append("\\t($prevTime,${maxOf(key.timeMs, prevTime + 1)},")
                if (accel != null) sb.append("$accel,")
                sb.append(baseTag(track, key))
                sb.append(")")
                prev = key; prevTime = key.timeMs
            }
        }
        sb.append("}")
        return sb.toString()
    }

    private fun baseTag(track: String, key: EffectKeyframe): String =
        when (track) {
            "opacity" -> {
                val a = (255 - key.value.toInt().coerceIn(0, 100) * 255 / 100)
                    .coerceIn(0, 255)
                "\\alpha&H${a.toString(16).uppercase().padStart(2, '0')}&"
            }
            "scale" -> "\\fscx${key.value.toInt()}\\fscy${key.value.toInt()}"
            "rotation" -> "\\frz${key.value.toInt()}"
            "posX" -> "\\move(0,0,${key.value.toInt()},0)"
            "posY" -> "\\pos(0,${key.value.toInt()})"
            "color" -> "\\1c${assColor(key.color)}"
            "outline" -> "\\bord${key.value.toInt()}"
            "blurShadow" -> "\\blur${key.value.toInt()}\\shad${key.value.toInt()}"
            else -> ""
        }

    companion object {
        const val DURATION_MS = 2000
        val TRACKS = listOf("opacity", "scale", "rotation", "posX", "posY",
            "color", "outline", "blurShadow")
        fun range(track: String): Pair<Float, Float> = when (track) {
            "opacity" -> 0f to 100f
            "scale" -> 50f to 180f
            "rotation" -> -45f to 45f
            "posX", "posY" -> -60f to 60f
            "outline", "blurShadow" -> 0f to 8f
            else -> 0f to 100f
        }
        fun defaultValue(track: String): Float = when (track) {
            "opacity" -> 100f; "scale" -> 100f; else -> 0f
        }
        private fun assColor(argb: Int): String {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return "&H%02X%02X%02X&".format(b, g, r)
        }
        private fun easingOf(accel: Float): String = when {
            accel < 0f -> "easeInOut"
            accel < 0.9f -> "easeOut"
            accel > 1.1f -> "easeIn"
            else -> "linear"
        }

        fun defaults(): KeyframeEffectState {
            val s = KeyframeEffectState()
            s.tracks["opacity"]!!.addAll(listOf(
                EffectKeyframe(0, 0f, easing = "easeOut"),
                EffectKeyframe(300, 100f)))
            s.tracks["scale"]!!.addAll(listOf(
                EffectKeyframe(0, 80f, easing = "easeOut"),
                EffectKeyframe(300, 120f, easing = "easeInOut"),
                EffectKeyframe(600, 100f)))
            s.tracks["color"]!!.add(EffectKeyframe(0, 0f))
            return s
        }

        fun fromTemplate(template: String): KeyframeEffectState {
            val style = AssParser.parse(template).style
            val s = KeyframeEffectState()
            s.fadeInMs = style.fadeInMs.toInt().coerceIn(0, 1000)
            s.fadeOutMs = style.fadeOutMs.toInt().coerceIn(0, 1000)
            s.bold = style.bold ?: true
            s.italic = style.italic ?: false
            s.useUnsungColor = style.secondaryColor != null
            style.secondaryColor?.let { s.unsungColor = it }
            s.useOutlineColor = style.outlineColor != null
            style.outlineColor?.let { s.outlineColor = it }
            s.karaokeTag = style.karaokeTag ?: ""
            s.karaokeFillMs = (style.karaokeMs ?: 500L).toInt()
                .coerceIn(0, 1000)
            fun add(track: String, time: Int, value: Float,
                    color: Int = 0xFFFFD700.toInt(), easing: String = "linear") {
                val list = s.tracks[track] ?: return
                val t = time.coerceIn(0, DURATION_MS)
                val existing = list.firstOrNull { it.timeMs == t }
                if (existing != null) {
                    existing.value = value; existing.color = color
                } else list.add(EffectKeyframe(t, value, color, easing))
            }
            // Base values at t=0 for explicitly set properties.
            val base = style.changedTags
            if ("alpha" in base || "1a" in base)
                add("opacity", 0, style.alpha * 100f / 255f)
            if ("fscx" in base || "fscy" in base) add("scale", 0, style.scaleX)
            if ("frz" in base || "fr" in base) add("rotation", 0, style.rotation)
            if ("move" in base || "pos" in base) {
                add("posX", 0, style.moveDx + style.posDx)
                add("posY", 0, style.moveDy + style.posDy)
            }
            style.primaryColor?.let { add("color", 0, 0f, it) }
            if ("bord" in base) add("outline", 0, style.outlineWidth)
            if ("blur" in base || "be" in base || "shad" in base)
                add("blurShadow", 0, maxOf(style.blur, style.shadowDepth))
            // Transform targets become keyframes at their end time; the
            // segment easing is stored on the previous keyframe.
            for (tr in style.transforms) {
                val tags = tr.target.changedTags
                val easing = easingOf(tr.accel)
                fun segment(track: String, value: Float,
                            color: Int = 0xFFFFD700.toInt()) {
                    val list = s.tracks[track] ?: return
                    if (list.none { it.timeMs <= tr.startMs })
                        add(track, tr.startMs.toInt(), defaultValue(track),
                            color)
                    list.filter { it.timeMs <= tr.startMs }
                        .maxByOrNull { it.timeMs }?.easing = easing
                    add(track, tr.endMs.toInt(), value, color)
                }
                if ("alpha" in tags || "1a" in tags)
                    segment("opacity", tr.target.alpha * 100f / 255f)
                if ("fscx" in tags || "fscy" in tags)
                    segment("scale", tr.target.scaleX)
                if ("frz" in tags || "fr" in tags)
                    segment("rotation", tr.target.rotation)
                if ("move" in tags) {
                    segment("posX", tr.target.moveDx)
                    if (tr.target.moveDy != 0f) segment("posY", tr.target.moveDy)
                }
                if ("pos" in tags) {
                    segment("posY", tr.target.posDy)
                    if (tr.target.posDx != 0f) segment("posX", tr.target.posDx)
                }
                tr.target.primaryColor?.let {
                    if ("1c" in tags || "c" in tags) segment("color", 0f, it)
                }
                if ("bord" in tags) segment("outline", tr.target.outlineWidth)
                if ("blur" in tags || "be" in tags || "shad" in tags)
                    segment("blurShadow",
                        maxOf(tr.target.blur, tr.target.shadowDepth))
            }
            for (list in s.tracks.values) list.sortBy { it.timeMs }
            return s
        }
    }
}
