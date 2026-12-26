package com.iqbalrifai.minilyrics

/**
 * Pure-JVM unit tests for core state machines, lyric parsers, transitions, and effect bounds.
 * Compiled and executed with kotlinc + java (no Gradle/JUnit required).
 */
fun main() {
    var passed = 0
    fun run(name: String, block: () -> Unit) {
        block()
        passed++
        println("[PASS] $name")
    }

    run("AodPowerGate prevents power-button loop across wake/lockscreen") {
        val gate = AodPowerGate()
        gate.noteInitialState(locked = false)
        check(gate.wasUnlocked) { "Expected initial unlocked state" }

        // 1. Unlocked -> screen off: may launch AOD
        check(gate.onScreenOff(aodShowing = false) == AodPowerGate.ScreenOffDecision.LAUNCH_CANDIDATE)

        // 2. AOD showing -> power press: dismisses AOD & suppresses relaunch
        check(gate.onScreenOff(aodShowing = true) == AodPowerGate.ScreenOffDecision.DISMISS_AOD)
        check(gate.powerDismissed) { "Expected powerDismissed after dismissing AOD" }

        // 3. Wake to lockscreen while locked: must stay suppressed
        check(!gate.onScreenOn(locked = true)) { "Expected lockscreen wake to stay suppressed" }

        // 4. Screen off again from lockscreen: must stay suppressed (no loop)
        check(gate.onScreenOff(aodShowing = false) == AodPowerGate.ScreenOffDecision.SUPPRESS_POWER_DISMISSED)

        // 5. Unlock clears suppression; next lock may launch AOD again
        gate.onUserPresent()
        check(!gate.powerDismissed) { "Expected unlock to clear powerDismissed" }
        check(gate.onScreenOff(aodShowing = false) == AodPowerGate.ScreenOffDecision.LAUNCH_CANDIDATE)
    }

    run("AodPlaybackGate launches only while actually playing") {
        val playing = AodPlaybackGate.STATE_PLAYING
        val paused = AodPlaybackGate.STATE_PAUSED
        val stopped = AodPlaybackGate.STATE_STOPPED
        val buffering = AodPlaybackGate.STATE_BUFFERING

        // Playing / buffering: auto-AOD may launch.
        check(AodPlaybackGate.shouldAutoLaunch(listOf(playing), false))
        check(AodPlaybackGate.shouldAutoLaunch(listOf(buffering), false))
        check(AodPlaybackGate.shouldAutoLaunch(listOf(paused, playing), false))

        // Paused, stopped, or no player: never launch, even if a
        // stale cached flag still says playing (remembered track).
        check(!AodPlaybackGate.shouldAutoLaunch(listOf(paused), true))
        check(!AodPlaybackGate.shouldAutoLaunch(listOf(stopped), true))
        check(!AodPlaybackGate.shouldAutoLaunch(emptyList(), true))

        // Live check unavailable: cached flag decides.
        check(AodPlaybackGate.shouldAutoLaunch(null, true))
        check(!AodPlaybackGate.shouldAutoLaunch(null, false))
    }

    run("AodPlaybackGate closes AOD only when the player is gone") {
        val playing = AodPlaybackGate.STATE_PLAYING
        val paused = AodPlaybackGate.STATE_PAUSED
        val stopped = AodPlaybackGate.STATE_STOPPED
        val none = AodPlaybackGate.STATE_NONE

        // Pause keeps the AOD up (resume/seek from AOD).
        check(!AodPlaybackGate.shouldCloseForMissingPlayer(listOf(paused)))
        check(!AodPlaybackGate.shouldCloseForMissingPlayer(listOf(playing)))

        // Session gone / stopped / none: close.
        check(AodPlaybackGate.shouldCloseForMissingPlayer(emptyList()))
        check(AodPlaybackGate.shouldCloseForMissingPlayer(listOf(stopped)))
        check(AodPlaybackGate.shouldCloseForMissingPlayer(listOf(none, stopped)))

        // Unavailable check never closes.
        check(!AodPlaybackGate.shouldCloseForMissingPlayer(null))
    }

    run("ShareCard.pickLines picks card lines, gap-safe") {
        val normal = ShareCard.pickLines("prev", "current", "next")
        check(normal == ShareCard.CardLines("prev", "current", "next"))
        // Instrumental gap: next line becomes the main line.
        val gap = ShareCard.pickLines("prev", "  ", "next")
        check(gap == ShareCard.CardLines("prev", "next", ""))
        val tail = ShareCard.pickLines("prev", "", "")
        check(tail == ShareCard.CardLines("", "prev", ""))
        check(ShareCard.pickLines("", "", "") == null)
        check(ShareCard.pickLines(" ", " ", " ") == null)
    }

    run("Parse.lrc parses synced lines, word tags, and duet alignment") {
        val lrc = """
            [00:01.00][2]<00:01.00>Hello <00:01.50>world
            [00:03.00][5]Second singer line
            [00:05.00]End
        """.trimIndent()
        val lines = Parse.lrc(lrc)
        check(lines.size == 3) { "Expected 3 lines, got ${lines.size}" }
        check(lines[0].text == "Hello world") { "Unexpected line 0 text: ${lines[0].text}" }
        check(lines[0].words.size == 2) { "Expected 2 words in line 0" }
        check(Parse.hasWordSync(lines)) { "Expected word sync to be detected" }
        check(lines[0].align == -1) { "Expected duet singer 1 to align left (-1), got ${lines[0].align}" }
        check(lines[1].align == 1) { "Expected duet singer 2 to align right (+1), got ${lines[1].align}" }
    }

    run("Parse.ttml parses duet agents, backing vocals, and word timing") {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head>
                <metadata>
                  <ttm:agent xml:id="v1" type="person"/>
                  <ttm:agent xml:id="v2" type="person"/>
                  <ttm:agent xml:id="v1000" type="group"/>
                </metadata>
              </head>
              <body>
                <div>
                  <p begin="00:01.000" end="00:03.000" ttm:agent="v1">
                    <span begin="00:01.000" end="00:02.000">Lead </span>
                    <span begin="00:02.000" end="00:03.000">line</span>
                    <span ttm:role="x-bg" begin="00:02.200" end="00:03.400">(yeah)</span>
                  </p>
                  <p begin="00:03.500" end="00:05.000" ttm:agent="v2">Reply</p>
                  <p begin="00:05.500" end="00:07.000" ttm:agent="v1000">Together</p>
                </div>
              </body>
            </tt>
        """.trimIndent()
        val lines = Parse.ttml(ttml)
        check(lines.size == 3) { "Expected 3 lines, got ${lines.size}" }
        check(lines[0].align == -1) { "Expected v1 left (-1)" }
        check(lines[0].backingText == "(yeah)") { "Expected backing '(yeah)', got '${lines[0].backingText}'" }
        check(lines[1].align == 1) { "Expected v2 right (+1)" }
        check(lines[2].align == 0) { "Expected group centered (0)" }
    }

    run("ActiveLines handles overlapping lines and backing fade tail") {
        val l1 = Line(1000L, 3000L, listOf(Word("One", 1000L, 3000L)),
            backing = listOf(Word("(bg)", 2500L, 3200L)))
        val l2 = Line(2800L, 5000L, listOf(Word("Two", 2800L, 5000L)))
        val lines = listOf(l1, l2)
        val prefix = ActiveLines.prefixMaxEnd(lines)

        check(ActiveLines.effectiveEnd(l1) == 3200L + ActiveLines.BACKING_FADE_TAIL_MS)
        val range = ActiveLines.displayRange(lines, 2900L, prefix)
        check(range == 0..1) { "Expected overlapping range 0..1, got $range" }
    }

    run("RingkasTransition never drops below MIN_ALPHA and never returns empty") {
        val l1 = Line(1000L, 2000L, listOf(Word("First", 1000L, 2000L)))
        val l2 = Line(2100L, 4000L, listOf(Word("Second", 2100L, 4000L)))
        val lines = listOf(l1, l2)
        val prefix = ActiveLines.prefixMaxEnd(lines)

        for (pos in 0L..6000L step 50L) {
            val idx = RingkasTransition.displayIndices(lines, pos, prefix) { true }
            check(idx.isNotEmpty()) { "displayIndices empty at $pos ms" }
            val anyActive = idx.any { ActiveLines.isActive(lines[it], pos) }
            for (i in idx) {
                val a = RingkasTransition.alphaFactor(lines[i], pos, anyActive)
                check(a >= RingkasTransition.MIN_ALPHA) { "Alpha $a below floor at $pos ms" }
            }
        }
        check(RingkasTransition.indicatorAlpha(0f) >= RingkasTransition.MIN_ALPHA)
    }

    run("EffectRender keeps all built-in effects within safe bounds") {
        val fontSize = 60f
        val density = 3f
        for (effect in Config.EFFECTS) {
            for (active in listOf(false, true)) {
                for (step in 0..10) {
                    val p = step / 10f
                    val t = EffectRender.forEffect(effect, p, 0, density, fontSize, active)
                    check(t.alpha >= EffectRender.MIN_WORD_ALPHA) {
                        "Effect $effect alpha ${t.alpha} < ${EffectRender.MIN_WORD_ALPHA}"
                    }
                    check(t.scaleX in 0.8f..1.4f && t.scaleY in 0.8f..1.4f) {
                        "Effect $effect scale out of bounds: ${t.scaleX}, ${t.scaleY}"
                    }
                    check(kotlin.math.abs(t.dx) <= fontSize * 0.9f + 0.01f) {
                        "Effect $effect dx out of bounds: ${t.dx}"
                    }
                    check(kotlin.math.abs(t.dy) <= fontSize * 0.9f + 0.01f) {
                        "Effect $effect dy out of bounds: ${t.dy}"
                    }
                }
            }
        }
        val (ox, oy) = EffectRender.clampOrigin(-50f, 9999f, 100f, fontSize, 1000f, 500f)
        check(ox >= 0f && oy <= 500f) { "clampOrigin out of viewport: $ox, $oy" }
        val scale = EffectRender.stackScale(1000f, 500f)
        check(scale in 0.3f..1f) { "Unexpected stackScale: $scale" }
    }

    run("BackingLayout aligns backing vocals to main right edge and clamps") {
        val viewW = 1000f
        val margin = 40f
        val soloEdge = BackingLayout.mainRightEdge(0, floatArrayOf(400f), viewW, margin)
        check(soloEdge == 700f) { "Expected solo right edge 700, got $soloEdge" }
        val leftEdge = BackingLayout.mainRightEdge(-1, floatArrayOf(300f), viewW, margin)
        check(leftEdge == 340f) { "Expected left-duet right edge 340, got $leftEdge" }
        val rightEdge = BackingLayout.mainRightEdge(1, floatArrayOf(300f), viewW, margin)
        check(rightEdge == 960f) { "Expected right-duet right edge 960, got $rightEdge" }

        val rx = BackingLayout.rowX(soloEdge, 150f, viewW, margin)
        check(rx == 550f) { "Expected backing rowX 550, got $rx" }
        val clamped = BackingLayout.rowX(100f, 200f, viewW, margin)
        check(clamped == margin) { "Expected backing rowX clamped to margin $margin, got $clamped" }
    }

    run("Updater.compareVersions orders semantic versions") {
        check(Updater.compareVersions("1.24", "1.23") > 0)
        check(Updater.compareVersions("1.23", "1.23") == 0)
        check(Updater.compareVersions("1.23", "1.24") < 0)
        check(Updater.compareVersions("v1.24", "1.23") > 0)
        check(Updater.compareVersions("2.0", "1.99") > 0)
        check(Updater.compareVersions("1.24.1", "1.24") > 0)
        check(Updater.compareVersions("1.9", "1.10") < 0)
    }

    run("CodeSyntax colours are stable and role-based") {
        check(CodeSyntax.colorFor("forever") ==
            CodeSyntax.colorFor("forever "))
        check(CodeSyntax.colorFor("forever") == CodeSyntax.KEYWORD)
        check(CodeSyntax.colorFor("return") == CodeSyntax.KEYWORD)
        check(CodeSyntax.colorFor("2026") == CodeSyntax.NUMBER)
        check(CodeSyntax.colorFor("Tokyo") == CodeSyntax.TYPE)
        check(CodeSyntax.colorFor("") == CodeSyntax.PLAIN)
        val palette = setOf(CodeSyntax.PLAIN, CodeSyntax.KEYWORD,
            CodeSyntax.STRING, CodeSyntax.FUNCTION, CodeSyntax.TYPE)
        check(CodeSyntax.colorFor("melody") in palette)
        check(CodeSyntax.cursorVisible(0))
        check(!CodeSyntax.cursorVisible(530))
        check(CodeSyntax.cursorVisible(1060))
        // Letter-by-letter typing reveal.
        check(CodeSyntax.typedChars(5, 0f) == 0)
        check(CodeSyntax.typedChars(5, 0.01f) == 1)
        check(CodeSyntax.typedChars(5, 0.5f) == 3)
        check(CodeSyntax.typedChars(5, 1f) == 5)
        check(CodeSyntax.typedChars(0, 0.5f) == 0)
    }

    run("ShareCard.toggleSelection caps lines and never empties") {
        check(ShareCard.toggleSelection(setOf(3), 4) == setOf(3, 4))
        check(ShareCard.toggleSelection(setOf(3, 4), 3) == setOf(4))
        check(ShareCard.toggleSelection(setOf(3), 3) == null)
        val full = (0 until ShareCard.MAX_LINES).toSet()
        check(ShareCard.toggleSelection(full, 99) == null)
        check(ShareCard.toggleSelection(full, 0)!!.size ==
            ShareCard.MAX_LINES - 1)
    }

    run("OffsetCalibration resolves per-player over global fallback") {
        check(OffsetCalibration.resolve(300, -100) == 300L)
        check(OffsetCalibration.resolve(null, -100) == -100L)
        check(OffsetCalibration.resolve(0, 500) == 0L) // explicit 0 wins
        check(OffsetCalibration.resolve(null, 0) == 0L)
    }

    run("OffsetCalibration clamps to -2000..+2000 ms") {
        check(OffsetCalibration.clamp(99999) == 2000L)
        check(OffsetCalibration.clamp(-99999) == -2000L)
        check(OffsetCalibration.clamp(123) == 123L)
        check(OffsetCalibration.resolve(5000, 0) == 2000L)
        check(OffsetCalibration.resolve(null, -5000) == -2000L)
        check(OffsetCalibration.nudge(1980, 50) == 2000L)
        check(OffsetCalibration.nudge(-1980, -50) == -2000L)
        check(OffsetCalibration.nudge(100, 50) == 150L)
        check(OffsetCalibration.nudge(100, -50) == 50L)
    }

    run("OffsetCalibration apply shifts lyric timing, positive earlier") {
        // Positive offset: lyric position runs ahead of playback,
        // so the line appears earlier.
        check(OffsetCalibration.apply(10000, 250) == 10250L)
        check(OffsetCalibration.apply(10000, -250) == 9750L)
        check(OffsetCalibration.apply(10000, 0) == 10000L)
        check(OffsetCalibration.apply(10000, 99999) == 12000L)
    }

    run("OffsetCalibration player keys and slider mapping") {
        check(OffsetCalibration.playerKey("com.spotify.music") ==
            "offset_ms_player_com.spotify.music")
        check(OffsetCalibration.playerKey("") == null)
        check(OffsetCalibration.playerKey("  ") == null)
        check(OffsetCalibration.playerKey(null) == null)
        check(OffsetCalibration.sliderProgress(-2000) == 0)
        check(OffsetCalibration.sliderProgress(0) == 2000)
        check(OffsetCalibration.sliderProgress(2000) == 4000)
        check(OffsetCalibration.offsetForSlider(0) == -2000L)
        check(OffsetCalibration.offsetForSlider(2000) == 0L)
        check(OffsetCalibration.offsetForSlider(4000) == 2000L)
        // Snapped to 10 ms steps.
        check(OffsetCalibration.offsetForSlider(2003) == 0L)
        check(OffsetCalibration.offsetForSlider(2007) == 10L)
        for (v in listOf(-2000L, -750L, -50L, 0L, 50L, 1230L, 2000L))
            check(OffsetCalibration.offsetForSlider(
                OffsetCalibration.sliderProgress(v)) == v)
    }

    run("WordTranslit aligns kana romaji per word") {
        val words = listOf(Word("つづき", 0, 100), Word("は", 100, 200),
            Word("しない", 200, 300))
        val ruby = WordTranslit.align(words, "tsudzuki wa shinai")
        check(ruby.map { it.first } == listOf("tsuzuki", "wa", "shinai")) {
            "got $ruby" }
        check(ruby.all { it.second == 1 })
    }

    run("WordTranslit aligns Hangul romaja per word, latin stays blank") {
        val words = listOf(Word("사랑", 0, 100), Word(" ", 100, 110),
            Word("hello", 110, 200))
        val ruby = WordTranslit.align(words, "")
        check(ruby[0].first == "sarang") { "got ${ruby[0]}" }
        check(ruby[1].first.isBlank() && ruby[2].first.isBlank())
    }

    run("WordTranslit maps provider tokens 1:1 for kanji/Han") {
        val words = listOf(Word("東京", 0, 100), Word("の", 100, 200),
            Word("空", 200, 300))
        val ruby = WordTranslit.align(words, "toukyou no sora")
        check(ruby.map { it.first } == listOf("toukyou", "no", "sora")) {
            "got $ruby" }
    }

    run("WordTranslit groups words when readings are fewer") {
        // Per-character timings, one pinyin syllable per two-char word.
        val words = listOf(Word("我", 0, 50), Word("爱", 50, 100),
            Word("你", 100, 150), Word("们", 150, 200))
        val ruby = WordTranslit.align(words, "wo ai ni men")
        check(ruby.map { it.first } == listOf("wo", "ai", "ni", "men"))
        val grouped = WordTranslit.align(words, "woai nimen")
        check(grouped[0] == ("woai" to 2)) { "got $grouped" }
        check(grouped[2] == ("nimen" to 2)) { "got $grouped" }
        check(grouped[1].first.isBlank() && grouped[3].first.isBlank())
    }

    run("WordTranslit joins readings when tokens outnumber words") {
        val words = listOf(Word("明日", 0, 100), Word("天気", 100, 200))
        val ruby = WordTranslit.align(words, "a shi ta ten ki")
        check(ruby.all { it.first.isNotBlank() }) { "got $ruby" }
        check(WordTranslit.align(words, "").all { it.first.isBlank() })
        check(WordTranslit.align(emptyList(), "x").isEmpty())
    }

    println("All $passed core tests passed.")
}
