package com.iqbalrifai.minilyrics

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

object Parse {
    private val timeTag = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")
    private val wordTag = Regex("""<(\d+):(\d+)(?:[.:](\d+))?>""")

    private fun tagMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLong(); val sec = m.groupValues[2].toLong()
        val frac = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0
        return (min * 60 + sec) * 1000 + frac
    }

    private data class Marked(val agent: String, val isBg: Boolean, val body: String)

    /** Strip duet/backing markers: [2]/[5] singers, [6]/[7] bg, [8] bg+duet,
     *  {agent:v1}, {bg}, v1:/v2: prefixes; fully-parenthesized line = backing. */
    private fun stripMarkers(rawBody: String): Marked {
        var body = rawBody.trim()
        var agent = ""; var isBg = false
        // Manual parsing, no regex: Android's ICU regex engine rejects
        // the old marker pattern (literal braces / alternation) with
        // PatternSyntaxException on device, which surfaced as a
        // provider error (LRCLIB) even though the fetch succeeded.
        while (true) {
            val b = body.trimStart()
            val consumed: Int = when {
                b.length >= 3 && b[0] == '[' && b[2] == ']' &&
                    b[1] in "25678" -> {
                    when (b[1]) {
                        '2' -> agent = "v1"
                        '5' -> agent = "v2"
                        '6', '7' -> isBg = true
                        '8' -> { isBg = true; agent = "v2" }
                    }
                    3
                }
                b.startsWith("{bg}") -> { isBg = true; 4 }
                b.startsWith("{agent:") -> {
                    val close = b.indexOf('}')
                    if (close < 0) break
                    agent = b.substring(7, close).trim()
                    close + 1
                }
                b.length >= 3 && b[0] == 'v' && b[1].isDigit() -> {
                    var i = 1
                    while (i < b.length && b[i].isDigit()) i++
                    if (i < b.length && b[i] == ':') {
                        agent = b.substring(0, i); i + 1
                    } else break
                }
                else -> break
            }
            body = b.substring(consumed).trim()
        }
        val plain = body.replace(wordTag, "").trim()
        if (!isBg && plain.length > 2 && plain.startsWith("(") && plain.endsWith(")")) isBg = true
        return Marked(agent, isBg, body)
    }

    /**
     * Merge standalone backing lines into the overlapping main line (Morphe
     * background-track model: bg attached per main line) and assign duet
     * alignment: solo/one agent = centered, singer1 left, singer2 right,
     * group/both (e.g. v1000) centered. Consistent mapping per song.
     */
    /**
     * Move parenthetical segments of a main line into its backing vocal,
     * keeping word timing, so "(ooh yeah)" renders as backing above the
     * lyric instead of inline. Segments are split at parenthesis
     * boundaries even inside a word; an unclosed "(" backs the rest.
     */
    private fun extractParenthetical(line: Line): Line {
        if (line.isBg || line.words.none { '(' in it.text }) return line
        val main = mutableListOf<Word>()
        val backing = mutableListOf<Word>()
        var depth = 0
        for (word in line.words) {
            var segStart = 0
            fun emit(end: Int, inParens: Boolean) {
                if (end <= segStart) return
                val text = word.text.substring(segStart, end)
                if (text.isBlank()) return
                val span = maxOf(1L, word.endMs - word.startMs)
                val seg = Word(text,
                    word.startMs + span * segStart / maxOf(1, word.text.length),
                    word.startMs + span * end / maxOf(1, word.text.length))
                (if (inParens) backing else main).add(seg)
            }
            for (i in word.text.indices) {
                when (word.text[i]) {
                    '(' -> if (depth == 0) { emit(i, false); segStart = i; depth = 1 }
                           else depth++
                    ')' -> if (depth == 1) { emit(i + 1, true); segStart = i + 1; depth = 0 }
                           else if (depth > 1) depth--
                }
            }
            emit(word.text.length, depth > 0)
        }
        if (backing.isEmpty()) return line
        if (main.all { it.text.isBlank() }) {
            // Whole line was parenthetical: standalone backing line, merged
            // into an overlapping main line by finalize when one exists.
            return line.copy(words = backing, backing = emptyList(), isBg = true)
        }
        return line.copy(words = main,
            backing = (line.backing + backing).sortedBy { it.startMs })
    }

    fun finalize(lines: List<Line>, groupAgents: Set<String> = emptySet()): List<Line> {
        val sorted = lines.map { extractParenthetical(it) }.sortedBy { it.startMs }
        val mains = sorted.filter { !it.isBg }.toMutableList()
        val out = mains.toMutableList()
        for (bg in sorted.filter { it.isBg }) {
            val hostIdx = mains.indices.minByOrNull { i ->
                val m = mains[i]
                if (bg.startMs in (m.startMs - 600)..(m.endMs + 600)) abs(bg.startMs - m.startMs)
                else Long.MAX_VALUE
            }
            if (hostIdx != null && bg.startMs in (mains[hostIdx].startMs - 600)..(mains[hostIdx].endMs + 600)) {
                val host = mains[hostIdx]
                val merged = host.copy(
                    endMs = maxOf(host.endMs, bg.endMs),
                    backing = (host.backing + bg.words).sortedBy { it.startMs })
                mains[hostIdx] = merged
                out[out.indexOf(host)] = merged
            } else out.add(bg)
        }
        val agents = out.map { it.agent }.filter { it.isNotBlank() && it !in groupAgents && it != "v1000" }
            .distinct()
        val aligned = out.map { l ->
            val isGroup = l.agent in groupAgents || l.agent == "v1000"
            val a = when {
                agents.size < 2 || l.agent.isBlank() || isGroup -> 0
                else -> if (agents.indexOf(l.agent) % 2 == 0) -1 else 1
            }
            val type = when {
                isGroup -> VocalType.GROUP
                agents.size < 2 -> VocalType.SOLO
                // Unattributed line in a multi-singer song: both/group.
                l.agent.isBlank() -> VocalType.GROUP
                agents.indexOf(l.agent) % 2 == 0 -> VocalType.DUET_1
                else -> VocalType.DUET_2
            }
            if (a == l.align && type == l.vocalType) l
            else l.copy(align = a, vocalType = type)
        }
        return aligned.sortedBy { it.startMs }
    }

    /** LRC / enhanced LRC. Dual lines same timestamp: 2nd = sub, {bg} = backing. */
    fun lrc(text: String): List<Line> {
        val raw = mutableListOf<Pair<Long, String>>()
        for (row in text.lines()) {
            if (row.startsWith("#")) continue
            val tags = timeTag.findAll(row).toList()
            if (tags.isEmpty()) continue
            val body = row.substring(tags.last().range.last + 1)
            for (t in tags) raw.add(tagMs(t) to body)
        }
        raw.sortBy { it.first }
        val groups = mutableListOf<Pair<Long, MutableList<Marked>>>()
        for ((t, body) in raw) {
            val marked = stripMarkers(body)
            val last = groups.lastOrNull()
            if (last != null && abs(last.first - t) < 50) last.second.add(marked)
            else groups.add(t to mutableListOf(marked))
        }
        val out = mutableListOf<Line>()
        for (i in groups.indices) {
            val start = groups[i].first
            val end = if (i + 1 < groups.size) groups[i + 1].first else start + 4000
            val entries = groups[i].second
            val main = entries.firstOrNull { !it.isBg }
            val bgEntries = entries.filter { it.isBg }
            if (main == null) {
                for (bg in bgEntries) out.add(Line(start, end,
                    wordsFromBody(bg.body, start, end), "", bg.agent, 0, isBg = true))
                continue
            }
            val sub = entries.filter { !it.isBg }.getOrNull(1)
                ?.body?.replace(wordTag, "")?.trim() ?: ""
            val backing = bgEntries.flatMap { wordsFromBody(it.body, start, end) }
            out.add(Line(start, end, wordsFromBody(main.body, start, end), sub,
                main.agent, 0, isBg = false, backing = backing))
        }
        return finalize(out.filter { it.text.isNotEmpty() || it.backing.isNotEmpty() })
    }

    private fun wordsFromBody(body: String, start: Long, end: Long): List<Word> {
        val tags = wordTag.findAll(body).toList()
        if (tags.isNotEmpty()) {
            val words = mutableListOf<Word>()
            for (i in tags.indices) {
                val ws = tagMs(tags[i])
                val we = if (i + 1 < tags.size) tagMs(tags[i + 1]) else end
                val txt = body.substring(tags[i].range.last + 1,
                    if (i + 1 < tags.size) tags[i + 1].range.first else body.length)
                if (txt.isNotEmpty()) words.add(Word(txt, ws, maxOf(we, ws + 50)))
            }
            if (words.isNotEmpty()) return words
        }
        return estimateWords(body.trim(), start, end)
    }

    /** Proportional word timing when only line sync exists. */
    fun estimateWords(text: String, start: Long, end: Long): List<Word> {
        if (text.isEmpty()) return listOf(Word("", start, end))
        // Manual split keeping trailing space per part (no lookbehind
        // regex: keep every pattern ICU-safe).
        val parts = mutableListOf<String>()
        var partStart = 0
        for (i in text.indices) if (text[i].isWhitespace()) {
            parts.add(text.substring(partStart, i + 1)); partStart = i + 1
        }
        if (partStart < text.length) parts.add(text.substring(partStart))
        parts.removeAll { it.isEmpty() }
        val totalChars = parts.sumOf { it.length }.coerceAtLeast(1)
        val dur = (end - start).coerceAtLeast(300)
        var cur = start
        return parts.mapIndexed { i, part ->
            val wEnd = if (i == parts.lastIndex) end
                else cur + dur * part.length / totalChars
            Word(part, cur, maxOf(wEnd, cur + 50)).also { cur = wEnd }
        }
    }

    private fun ttmlTime(s: String): Long {
        val t = s.trim().removeSuffix("s")
        if (!t.contains(":")) return ((t.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        val parts = t.split(":")
        var ms = 0L
        for (p in parts.dropLast(1)) ms = ms * 60_000 + (p.toLongOrNull() ?: 0) * 1000
        // simpler: hh:mm:ss.mmm or mm:ss.mmm
        val nums = parts.map { it.toDoubleOrNull() ?: 0.0 }
        var sec = 0.0; for (n in nums) sec = sec * 60 + n
        return (sec * 1000).toLong()
    }

    private fun unescape(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")

    /**
     * TTML (Apple/AMLL dialect): word spans, ttm:agent duet singers (registry in
     * head metadata, type="group" = both/centered), ttm:role="x-bg" backing
     * vocals (nested span inside the main <p>, or standalone <p>), x-translation /
     * x-transliteration spans become sub-line. Nested spans handled by a tag scanner.
     */
    fun ttml(xml: String): List<Line> {
        val attr = { attrs: String, name: String ->
            Regex("""$name="([^"]*)"""").find(attrs)?.groupValues?.get(1) ?: ""
        }
        val groupAgents = mutableSetOf<String>()
        for (m in Regex("""<ttm:agent\s+([^>]*)/?>""").findAll(xml)) {
            val a = m.groupValues[1]
            if (attr(a, "type") == "group") {
                val id = attr(a, "xml:id").ifBlank { attr(a, "id") }
                if (id.isNotBlank()) groupAgents.add(id)
            }
        }
        // Apple TTML head metadata: <transliterations><transliteration><text for="L1">...
        // and <translations><translation><text for="L1">... keyed by itunes:key.
        fun headMap(tag: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            val block = Regex("<" + tag + "s?>(.*?)</" + tag + "s?>", RegexOption.DOT_MATCHES_ALL)
                .find(xml)?.groupValues?.get(1) ?: return map
            for (m in Regex("""<text\s+([^>]*)>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL).findAll(block)) {
                val k = attr(m.groupValues[1], "for")
                val v = unescape(m.groupValues[2].replace(Regex("<[^>]+>"), "")).trim()
                if (k.isNotBlank() && v.isNotBlank()) map[k] = v
            }
            return map
        }
        val headTranslit = headMap("transliteration")
        val headTranslation = headMap("translation")
        val out = mutableListOf<Line>()
        val keyToLine = mutableMapOf<String, Line>()
        val pRe = Regex("""<p\s+([^>]*)>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        val tokenRe = Regex("""<span\s+([^>]*)>|</span>|[^<]+""")
        for (m in pRe.findAll(xml)) {
            val attrs = m.groupValues[1]; val inner = m.groupValues[2]
            if (attrs.contains("x-translation") || attrs.contains("x-transliteration")) continue
            val start = ttmlTime(attr(attrs, "begin"))
            var end = ttmlTime(attr(attrs, "end"))
            if (end <= start) end = start + 3000
            val lineKey = attr(attrs, "itunes:key").ifBlank { attr(attrs, "xml:id") }
            val agent = attr(attrs, "ttm:agent").ifBlank { attr(attrs, "itunes:agent") }
                .ifBlank { attr(attrs, "agent") }
            val lineIsBg = attrs.contains("x-bg")
            val words = mutableListOf<Word>()
            val backing = mutableListOf<Word>()
            var sub = ""
            // stack of (role, begin, end); begin=-1 when span has no timing
            val stack = mutableListOf<Triple<String, Long, Long>>()
            fun addWord(list: MutableList<Word>, txt: String, ws: Long, we: Long) {
                if (txt.isBlank()) {
                    if (list.isNotEmpty() && !list.last().text.endsWith(" "))
                        list[list.lastIndex] = list.last().copy(text = list.last().text + " ")
                    return
                }
                list.add(Word(txt, ws, we))
            }
            for (tok in tokenRe.findAll(inner)) {
                val t = tok.value
                when {
                    t.startsWith("<span") -> {
                        val sa = tok.groupValues[1]
                        val role = attr(sa, "ttm:role").ifBlank { attr(sa, "role") }
                        val b = attr(sa, "begin"); val e = attr(sa, "end")
                        stack.add(Triple(role,
                            if (b.isBlank()) -1 else ttmlTime(b),
                            if (e.isBlank()) -1 else ttmlTime(e)))
                    }
                    t == "</span>" -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                    else -> {
                        val txt = unescape(t)
                        val roles = stack.map { it.first }
                        when {
                            roles.any { it.contains("x-translation") } -> {}
                            roles.any { it.contains("x-transliteration") || it.contains("x-roman") } ->
                                sub += txt
                            else -> {
                                val timed = stack.lastOrNull { it.second >= 0 }
                                val ws = timed?.second ?: -1
                                var we = timed?.third ?: -1
                                if (ws >= 0 && we <= ws) we = ws + 200
                                val isBg = lineIsBg || roles.any { it.contains("x-bg") }
                                addWord(if (isBg) backing else words, txt, ws, we)
                            }
                        }
                    }
                }
            }
            fun fixTiming(list: MutableList<Word>): List<Word> {
                if (list.isEmpty()) return list
                if (list.all { it.startMs < 0 })
                    return estimateWords(list.joinToString("") { it.text }.trim(), start, end)
                return list.mapIndexed { i, w ->
                    if (w.startMs >= 0) w else {
                        val prevEnd = list.getOrNull(i - 1)?.endMs ?: start
                        Word(w.text, prevEnd, maxOf(prevEnd + 200, end))
                    }
                }
            }
            val mainWords = fixTiming(words)
            val bgWords = fixTiming(backing)
            when {
                mainWords.isNotEmpty() -> out.add(Line(start,
                    maxOf(end, mainWords.maxOf { it.endMs }), mainWords, sub.trim(),
                    agent, 0, isBg = false, backing = bgWords))
                bgWords.isNotEmpty() -> out.add(Line(start,
                    maxOf(end, bgWords.maxOf { it.endMs }), bgWords, sub.trim(),
                    agent, 0, isBg = true))
                else -> {
                    val txt = unescape(inner.replace(Regex("<[^>]+>"), "")).trim()
                    if (txt.isNotEmpty()) out.add(Line(start, end,
                        estimateWords(txt, start, end), sub.trim(), agent, 0, isBg = lineIsBg))
                }
            }
            if (lineKey.isNotBlank()) out.lastOrNull()?.let { keyToLine[lineKey] = it }
        }
        for ((k, v) in headTranslit) keyToLine[k]?.let { if (it.translit.isBlank()) it.translit = v }
        for ((k, v) in headTranslation) keyToLine[k]?.let { if (it.translation.isBlank()) it.translation = v }
        return finalize(out, groupAgents)
    }

    fun hasWordSync(lines: List<Line>): Boolean =
        lines.any { l -> l.words.size > 1 && l.words.zipWithNext().any { (a, b) -> b.startMs > a.startMs } }
}
