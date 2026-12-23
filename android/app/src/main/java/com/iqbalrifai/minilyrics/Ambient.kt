package com.iqbalrifai.minilyrics

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.service.dreams.DreamService
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Shared current-lyric state published by OverlayService on line changes.
 * Persisted to SharedPreferences so the DreamService (screensaver/AOD-like
 * ambient) still has content when it starts after the overlay service was
 * killed, avoiding a blank black screen.
 * True AOD drawing is system-controlled; notification + Dream are closest.
 */
object LyricsState {
    @Volatile var currentLine = ""
    @Volatile var prevLine = ""
    @Volatile var nextLine = ""
    @Volatile var backingLine = ""
    @Volatile var translitLine = ""
    @Volatile var translationLine = ""
    @Volatile var songTitle = ""
    @Volatile var songArtist = ""
    @Volatile var songAlbum = ""
    @Volatile var coverPath = ""
    @Volatile var playing = false
    @Volatile var status = L.playSongForLyrics
    @Volatile var updatedAt = 0L

    fun clear(statusText: String) {
        currentLine = ""; prevLine = ""; nextLine = ""; backingLine = ""
        translitLine = ""; translationLine = ""
        playing = false
        status = statusText.ifBlank { L.playSongForLyrics }
    }

    fun persist(ctx: Context) {
        try {
            ctx.getSharedPreferences("ambient_state", Context.MODE_PRIVATE).edit()
                .putString("prev", prevLine).putString("cur", currentLine)
                .putString("next", nextLine).putString("bg", backingLine)
                .putString("translit", translitLine).putString("translation", translationLine)
                .putString("title", songTitle).putString("artist", songArtist)
                .putString("album", songAlbum).putString("cover_path", coverPath)
                .putString("status", status).putLong("updated_at", System.currentTimeMillis()).apply()
        } catch (e: Exception) { /* best effort */ }
    }

    fun restore(ctx: Context) {
        try {
            val p = ctx.getSharedPreferences("ambient_state", Context.MODE_PRIVATE)
            if (currentLine.isBlank()) currentLine = p.getString("cur", "") ?: ""
            if (prevLine.isBlank()) prevLine = p.getString("prev", "") ?: ""
            if (nextLine.isBlank()) nextLine = p.getString("next", "") ?: ""
            if (backingLine.isBlank()) backingLine = p.getString("bg", "") ?: ""
            if (translitLine.isBlank()) translitLine = p.getString("translit", "") ?: ""
            if (translationLine.isBlank()) translationLine = p.getString("translation", "") ?: ""
            if (songTitle.isBlank()) songTitle = p.getString("title", "") ?: ""
            if (songArtist.isBlank()) songArtist = p.getString("artist", "") ?: ""
            if (songAlbum.isBlank()) songAlbum = p.getString("album", "") ?: ""
            if (coverPath.isBlank()) coverPath = p.getString("cover_path", "") ?: ""
            val st = p.getString("status", "") ?: ""
            if (st.isNotBlank()) status = st
            updatedAt = p.getLong("updated_at", 0L)
        } catch (e: Exception) { /* keep defaults */ }
    }
}

/**
 * AOD song header: album cover (rounded, slightly dimmed, placeholder music
 * note when no art) + title/artist/album. AOD only — the floating overlay
 * stays lyrics-only. Toggles: aodShowCover / aodShowSongInfo.
 */
class AodHeaderLayout(ctx: Context) : LinearLayout(ctx) {
    private val coverFrame: FrameLayout
    private val coverIv: ImageView
    private val placeholderTv: TextView
    private val titleTv: TextView
    private val artistTv: TextView
    private val albumTv: TextView
    private var lastKey = ""
    private var loadedCoverKey = ""
    private var compact = false

    /**
     * Fixed header size. Resizing the header while lyrics scroll changed the
     * lyrics viewport height, which moved the scroll anchor and flickered.
     */
    fun setCompact(v: Boolean) { compact = v }

    init {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(16), dp(24), dp(4))
        val corner = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(0xFF2C2C2E.toInt())
        }
        placeholderTv = TextView(ctx).apply {
            text = "♪"; textSize = 36f; gravity = Gravity.CENTER
            setTextColor(0xFFCBA6F7.toInt())
            background = corner
        }
        coverIv = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.88f // dimmed, OLED-friendly
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(0xFF26263A.toInt())
            }
            clipToOutline = true
            visibility = View.GONE
        }
        coverFrame = FrameLayout(ctx).apply {
            layoutParams = LayoutParams(dp(84), dp(84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            addView(placeholderTv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
            addView(coverIv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
        }
        fun infoTv(size: Float, heightDp: Int, bold: Boolean = false) =
            TextView(ctx).apply {
                textSize = size; gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                // Fixed height, one line, no font padding: text, cover
                // load, or font change must never resize the header and
                // shift the lyrics viewport between launches.
                layoutParams = LayoutParams(
                    LayoutParams.MATCH_PARENT, dp(heightDp))
                maxLines = 1; minLines = 1; includeFontPadding = false
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        titleTv = infoTv(20f, 30, bold = true)
        artistTv = infoTv(16f, 26)
        albumTv = infoTv(14f, 24)
        addView(coverFrame); addView(titleTv); addView(artistTv); addView(albumTv)
    }

    private val prefs by lazy { Prefs(context) }
    fun refresh() {
        // No SharedPreferences restore here: it leaked the previous
        // track's persisted state into the header while a new track
        // was loading. Restore happens once when AOD/Dream starts.
        val coverFile = LyricsState.coverPath.takeIf { it.isNotBlank() }
            ?.let { java.io.File(it) }?.takeIf { it.exists() && it.length() > 0 }
        val coverKey = coverFile?.let { it.absolutePath + "@" + it.lastModified() } ?: ""
        val key = listOf(prefs.aodShowCover, prefs.aodShowSongInfo, compact,
            LyricsState.songTitle, LyricsState.songArtist, LyricsState.songAlbum,
            coverKey, prefs.fontFamily, prefs.googleFontPath,
            prefs.googleFontBoldPath, prefs.themeName).joinToString("|")
        if (key == lastKey) return
        lastKey = key
        val theme = Themes.preset(prefs.themeName, prefs)
        visibility = if (!prefs.aodShowCover && !prefs.aodShowSongInfo)
            View.GONE else View.VISIBLE
        coverFrame.visibility = if (prefs.aodShowCover) View.VISIBLE else View.GONE
        val showInfo = prefs.aodShowSongInfo
        titleTv.visibility = if (showInfo) View.VISIBLE else View.GONE
        artistTv.visibility = if (showInfo) View.VISIBLE else View.GONE
        albumTv.visibility = if (showInfo) View.VISIBLE else View.GONE
        titleTv.text = LyricsState.songTitle
        artistTv.text = LyricsState.songArtist
        albumTv.text = LyricsState.songAlbum
        titleTv.setTextColor(theme.active)
        artistTv.setTextColor(theme.side)
        albumTv.setTextColor(theme.sub)
        val base = FontUtil.typeface(prefs)
        titleTv.typeface = FontUtil.bold(prefs)
        artistTv.typeface = base; albumTv.typeface = base
        if (coverKey != loadedCoverKey) {
            loadedCoverKey = coverKey
            val bmp = coverFile?.let {
                try { BitmapFactory.decodeFile(it.absolutePath) }
                catch (e: Exception) { null }
            }
            if (bmp != null) {
                coverIv.setImageBitmap(bmp)
                coverIv.visibility = View.VISIBLE
                placeholderTv.visibility = View.GONE
            } else {
                coverIv.setImageDrawable(null)
                coverIv.visibility = View.GONE
                placeholderTv.visibility = View.VISIBLE
            }
        }
        invalidate()
    }
}

/**
 * Whether an ambient lyric surface (AOD activity or DreamService) is on
 * screen. The floating overlay hides while this is true so lyrics never
 * show twice; it restores when AOD closes/unlocks. OverlayService
 * registers [listener]; if the user turned the overlay off (service not
 * running) nothing is restarted.
 */
object AmbientVisibility {
    @Volatile private var aodShowing = false
    @Volatile private var dreamShowing = false
    // Minilyrics' own UI (MainActivity, FontBrowserActivity, dialogs on
    // them) in the foreground: the floating overlay must not draw over
    // the app itself. Counted because activities hand over to each other
    // (main -> fonts); clearing is delayed so the handover, a file
    // picker, or a permission screen does not flash the overlay.
    @Volatile private var ownAppCount = 0
    @Volatile var ownAppShowing = false
        private set
    private val clearOwnApp = Runnable {
        if (ownAppCount == 0 && ownAppShowing) {
            ownAppShowing = false; notifyChanged()
        }
    }
    fun ownAppResumed() {
        handler.removeCallbacks(clearOwnApp)
        ownAppCount++
        if (!ownAppShowing) { ownAppShowing = true; notifyChanged() }
    }
    fun ownAppPaused() {
        if (ownAppCount > 0) ownAppCount--
        if (ownAppCount == 0) {
            handler.removeCallbacks(clearOwnApp)
            handler.postDelayed(clearOwnApp, 600L)
        }
    }
    // Set optimistically when AOD launch starts, so the overlay does not
    // flash on the lock screen before AodActivity is created. Cleared on
    // activity create, or after a timeout if the launch never lands.
    @Volatile private var aodExpected = false
    @Volatile var listener: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val clearExpected = Runnable { setExpected(false) }

    val showing: Boolean get() = aodShowing || dreamShowing || aodExpected

    private fun notifyChanged() { listener?.invoke() }
    private fun setExpected(v: Boolean) {
        if (aodExpected == v) return
        aodExpected = v; notifyChanged()
    }
    fun expectAod() {
        setExpected(true)
        handler.removeCallbacks(clearExpected)
        handler.postDelayed(clearExpected, 4000L)
    }
    fun setAod(v: Boolean) {
        if (v) { handler.removeCallbacks(clearExpected); aodExpected = false }
        if (aodShowing == v) { if (v) notifyChanged(); return }
        aodShowing = v; notifyChanged()
    }
    fun setDream(v: Boolean) {
        if (dreamShowing == v) return
        dreamShowing = v; notifyChanged()
    }
}


/**
 * Reserve system-bar/cutout space using insets *ignoring visibility*, so
 * immersive bars showing/hiding (swipe, focus change, lockscreen launch)
 * never resizes the content or moves the lyric anchor. Padding only
 * changes when the stable insets themselves change (e.g. rotation).
 */
fun installStableInsets(root: View) {
    root.setOnApplyWindowInsetsListener { v, insets ->
        val stable = if (android.os.Build.VERSION.SDK_INT >= 30) {
            insets.getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout())
        } else {
            @Suppress("DEPRECATION")
            android.graphics.Insets.of(
                insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        }
        if (v.paddingLeft != stable.left || v.paddingTop != stable.top ||
            v.paddingRight != stable.right || v.paddingBottom != stable.bottom) {
            v.setPadding(stable.left, stable.top, stable.right, stable.bottom)
        }
        android.view.WindowInsets.CONSUMED
    }
}

class LyricsDreamService : DreamService() {
    private var lyricsView: LyricsView? = null
    private var root: LinearLayout? = null
    private var header: AodHeaderLayout? = null
    private var framePosted = false
    private var dreaming = false
    private var lastSlowCheck = 0L
    private var lastFontKey = ""

    // Vsync frame loop (was 250 ms static TextViews = 4 fps, user: AOD lag).
    // Position interpolated every frame from OverlayService's MediaSession
    // anchor; slow checks (header/font) throttled to 1 s.
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            if (!dreaming) return
            val lv = lyricsView ?: return
            if (lv.lines !== OverlayService.sharedLines) lv.lines = OverlayService.sharedLines
            lv.offsetMs = OverlayService.sharedOffsetMs
            lv.positionMs = OverlayService.interpolatedSharedPositionMs()
            lv.playing = OverlayService.sharedPlaying
            if (lv.lines.isEmpty()) {
                lv.statusText = if (OverlayService.nowTitle.isNotBlank())
                    L.searchingLyricsFor(OverlayService.nowTitle)
                else L.playSongForLyrics
            }
            lv.invalidate()
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastSlowCheck >= 1000L) {
                lastSlowCheck = now
                header?.refresh()
                val fp = Prefs(this@LyricsDreamService)
                val fontKey = fp.fontFamily + "|" + fp.googleFontPath + "|" +
                    fp.googleFontBoldPath + "|" + fp.themeName + "|" + fp.effect +
                    "|" + fp.aodLyricsMode + "|" + fp.showTranslit +
                    "|" + fp.showTranslation + "|" + fp.customVoice1 + "|" +
                    fp.customVoice2 + "|" + fp.customGroup + "|" +
                    fp.instrumentalStyle + "|" + fp.customEffectsJson
                if (lastFontKey.isNotEmpty() && fontKey != lastFontKey) {
                    lv.setFont(FontUtil.typeface(fp), FontUtil.bold(fp))
                    lv.theme = Themes.preset(fp.themeName, fp); lv.effect = fp.effect
                    lv.instrumentalStyle = fp.instrumentalStyle
                    lv.customTemplate =
                        CustomEffects.find(fp, fp.effect)?.template ?: ""
                    lv.showTranslit = fp.showTranslit
                    lv.showTranslation = fp.showTranslation
                    lv.fullMode = fp.aodLyricsMode == "full"
                }
                lastFontKey = fontKey
            }
            // No pixel-shift translation: it moved the whole window by
            // a few px depending on launch time, which read as the AOD
            // position being imprecise. Layout stays exactly anchored.
            // Always vsync while dreaming: dropping to a 500 ms cadence
            // when paused delayed the first lyric change on resume and
            // made AOD lag the overlay.
            postFrame()
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private fun postFrame() {
        if (!framePosted) {
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }
    private fun stopFrames() {
        if (framePosted) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            framePosted = false
        }
        handler.removeCallbacksAndMessages(null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false; isFullscreen = true
        buildView()
    }
    override fun onDreamingStarted() {
        super.onDreamingStarted()
        isInteractive = false; isFullscreen = true; dreaming = true
        AmbientVisibility.setDream(true)
        if (root == null) buildView()
        LyricsState.restore(this)
        header?.refresh()
        stopFrames(); postFrame()
    }
    private fun buildView() {
        val prefs = Prefs(this)
        header = AodHeaderLayout(this)
        lyricsView = LyricsView(this).apply {
            effect = prefs.effect
            offsetMs = prefs.effectiveOffsetMs(OverlayService.nowPackage)
            instrumentalStyle = prefs.instrumentalStyle
            customTemplate =
                CustomEffects.find(prefs, prefs.effect)?.template ?: ""
            fontActiveSp = Responsive.lyricFontSp(this@LyricsDreamService,
                prefs.fontActive)
            contentMaxWidthDp = Responsive.aodMaxWidthDp(this@LyricsDreamService)
            theme = Themes.preset(prefs.themeName, prefs)
            showCard = false
            showTranslit = prefs.showTranslit
            showTranslation = prefs.showTranslation
            fullMode = prefs.aodLyricsMode == "full"
            onFullHeaderCompact = { header?.setCompact(it) }
            setFont(FontUtil.typeface(prefs), FontUtil.bold(prefs))
            lines = OverlayService.sharedLines
            statusText = L.playSongForLyrics
            setBackgroundColor(Color.BLACK)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.BLACK)
            installStableInsets(this)
            addView(header)
            addView(lyricsView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        header?.refresh()
        setContentView(root)
    }
    override fun onDreamingStopped() {
        dreaming = false; AmbientVisibility.setDream(false); stopFrames()
        super.onDreamingStopped()
    }
    override fun onDetachedFromWindow() {
        dreaming = false; AmbientVisibility.setDream(false); stopFrames()
        super.onDetachedFromWindow()
    }
}

/**
 * Lockscreen / AOD-like lyrics activity. Behavior inspired by LyricGlow's
 * public description (lyricglow.com), implemented from scratch — no code
 * copied: full-screen word-by-word lyrics over the lock screen, tap anywhere
 * to close, dim OLED brightness, pixel-shift anti burn-in. True Pixel AOD
 * only shows system clock + notification icons and cannot be drawn on by
 * third-party apps; this activity (showWhenLocked + turnScreenOn), launched
 * manually or via full-screen-intent notification on the unlocked ->
 * screen-off transition, is the strongest legitimate equivalent.
 */
class AodActivity : android.app.Activity() {
    companion object {
        /** Set by AodTrigger on automatic launches only. */
        const val EXTRA_AUTO_LAUNCH = "auto_launch"
        @Volatile var showing = false
        @Volatile var resumedFlag = false
        @Volatile private var instance: AodActivity? = null
        fun closeFromService() { instance?.runOnUiThread { instance?.closeAod() } }
    }
    // Automatic launch (vs opened manually from inside the app):
    // only these close themselves when the player disappears.
    private var autoLaunched = false
    private var playerGoneSinceElapsed = 0L
    private val handler = Handler(Looper.getMainLooper())
    /** Close and remove the AOD task so unlock returns to the previous
     *  app/lockscreen, never to Minilyrics settings underneath.
     *  Wake flags are cleared first so a closing AOD cannot turn the
     *  screen back on or reappear over keyguard on the next wake. */
    fun closeAod() {
        try {
            window.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                setTurnScreenOn(false); setShowWhenLocked(false)
            }
            getSystemService(android.app.NotificationManager::class.java)
                ?.cancel(2)
        } catch (e: Exception) { /* best effort */ }
        finishAndRemoveTask()
    }
    private var framePosted = false
    private var resumed = false
    private var createdElapsed = 0L
    private var resumedOnce = false
    private var lastSlowCheck = 0L
    private var lyricsView: LyricsView? = null
    private var rootLayout: LinearLayout? = null
    private var header: AodHeaderLayout? = null
    private var blurBgIv: ImageView? = null
    private var blurDimView: View? = null
    private var loadedBlurKey = ""
    private var lastFontKey = ""
    private var backCallback: Any? = null
    // Vsync frame loop (was 50 ms = 20 fps + header/blur/prefs work every
    // 500 ms on the main thread = AOD lag). Position interpolated per frame
    // from the shared MediaSession anchor; header/blur/font checks 1 s.
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            if (!resumed) return
            val lv = lyricsView
            if (lv != null) {
                if (lv.lines !== OverlayService.sharedLines)
                    lv.lines = OverlayService.sharedLines
                // Identical position source as the overlay: shared
                // MediaSession anchor + interpolation clock + offset.
                lv.offsetMs = OverlayService.sharedOffsetMs
                lv.positionMs = OverlayService.interpolatedSharedPositionMs()
                lv.playing = OverlayService.sharedPlaying
                if (lv.lines.isEmpty()) {
                    lv.statusText = if (OverlayService.nowTitle.isNotBlank())
                        L.searchingLyricsFor(OverlayService.nowTitle)
                    else L.playSongForLyrics
                }
                lv.invalidate()
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastSlowCheck >= 1000L) {
                lastSlowCheck = now
                checkPlayerGone(now)
                header?.refresh()
                refreshBlurBg()
                val fp = aodPrefs
                val fontKey = fp.fontFamily + "|" + fp.googleFontPath + "|" +
                    fp.googleFontBoldPath + "|" + fp.themeName + "|" + fp.effect +
                    "|" + fp.aodLyricsMode + "|" + fp.showTranslit +
                    "|" + fp.showTranslation + "|" + fp.customVoice1 + "|" +
                    fp.customVoice2 + "|" + fp.customGroup + "|" +
                    fp.instrumentalStyle + "|" + fp.customEffectsJson
                if (lastFontKey.isNotEmpty() && fontKey != lastFontKey) {
                    lyricsView?.setFont(FontUtil.typeface(fp), FontUtil.bold(fp))
                    lyricsView?.theme = Themes.preset(fp.themeName, fp)
                    lyricsView?.effect = fp.effect
                    lyricsView?.instrumentalStyle = fp.instrumentalStyle
                    lyricsView?.customTemplate =
                        CustomEffects.find(fp, fp.effect)?.template ?: ""
                    lyricsView?.showTranslit = fp.showTranslit
                    lyricsView?.showTranslation = fp.showTranslation
                    lyricsView?.fullMode = fp.aodLyricsMode == "full"
                }
                lastFontKey = fontKey
            }
            // No pixel-shift translation (see DreamService note): the
            // AOD window position must be identical on every launch.
            // Always vsync while resumed (see DreamService note).
            postFrame()
        }
    }
    /**
     * Auto-launched AOD only: close when the player/session has been
     * gone for a sustained 10 s (session churn around track changes
     * is transient). Pausing keeps the AOD up so the user can resume
     * or seek; a manual AOD, manual lyrics mode, and an unavailable
     * session check never auto-close.
     */
    private fun checkPlayerGone(now: Long) {
        if (!autoLaunched || OverlayService.manualPlaying) {
            playerGoneSinceElapsed = 0L; return
        }
        val gone = AodPlaybackGate.shouldCloseForMissingPlayer(
            AodTrigger.liveSessionStates(this))
        if (!gone) { playerGoneSinceElapsed = 0L; return }
        if (playerGoneSinceElapsed == 0L) {
            playerGoneSinceElapsed = now; return
        }
        if (now - playerGoneSinceElapsed >= 10_000L) {
            AodLog.log(this, L.logAodPlayerGone)
            closeAod()
        }
    }
    private fun postFrame() {
        if (!framePosted) {
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }
    private fun stopFrames() {
        if (framePosted) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            framePosted = false
        }
        handler.removeCallbacksAndMessages(null)
    }
    private val unlockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: android.content.Intent?) { closeAod() }
    }
    /** Optional blurred-cover background (downscale trick, dimmed, OLED-safe). */
    private val aodPrefs by lazy { Prefs(this) }
    private fun refreshBlurBg() {
        val prefs = aodPrefs
        val coverFile = LyricsState.coverPath.takeIf { it.isNotBlank() }
            ?.let { java.io.File(it) }?.takeIf { it.exists() && it.length() > 0 }
        val key = (if (prefs.aodBlurCover) "blur|" else "off|") +
            (coverFile?.let { it.absolutePath + "@" + it.lastModified() } ?: "")
        if (key == loadedBlurKey) return
        loadedBlurKey = key
        if (!prefs.aodBlurCover || coverFile == null) {
            blurBgIv?.visibility = View.GONE
            blurDimView?.visibility = View.GONE
            return
        }
        // Decode/scale off the main thread: doing it inline dropped a
        // frame (visible flicker) on every track change.
        val dm = resources.displayMetrics
        val tw = maxOf(48, dm.widthPixels / 4)
        val th = maxOf(48, dm.heightPixels / 4)
        val path = coverFile.absolutePath
        kotlin.concurrent.thread(name = "aod-blur", isDaemon = true) {
            val baked = try {
                val src = BitmapFactory.decodeFile(path)
                if (src == null) null else {
                    // Pre-render once at quarter screen size, dim baked in.
                    val small = android.graphics.Bitmap
                        .createScaledBitmap(src, tw, th, true)
                    small.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                        .also {
                            android.graphics.Canvas(it)
                                .drawColor(Color.argb(140, 0, 0, 0))
                        }
                }
            } catch (e: Exception) { null }
            handler.post {
                if (loadedBlurKey != key) return@post // superseded
                if (baked != null) {
                    blurBgIv?.setImageBitmap(baked)
                    blurBgIv?.visibility = View.VISIBLE
                } else blurBgIv?.visibility = View.GONE
                blurDimView?.visibility = View.GONE
            }
        }
    }
    private fun mediaControl(action: Int) {
        try {
            val msm = getSystemService(android.media.session.MediaSessionManager::class.java)
            val sessions = msm.getActiveSessions(
                android.content.ComponentName(this, MediaListener::class.java))
            val tc = sessions.firstOrNull()?.transportControls ?: return
            when (action) {
                0 -> tc.skipToPrevious()
                1 -> {
                    val state = sessions.firstOrNull()?.playbackState?.state
                    if (state == android.media.session.PlaybackState.STATE_PLAYING) tc.pause()
                    else tc.play()
                }
                2 -> tc.skipToNext()
            }
        } catch (e: Exception) { /* media controls best effort */ }
    }
    /** Tap-a-line seek in full-lyrics mode via the active MediaSession. */
    private fun seekToLine(ms: Long) {
        try {
            val msm = getSystemService(android.media.session.MediaSessionManager::class.java)
            val sessions = msm.getActiveSessions(
                android.content.ComponentName(this, MediaListener::class.java))
            val tc = sessions.firstOrNull()?.transportControls
            if (tc == null) {
                AodLog.log(this, L.logSeekNoSession)
                return
            }
            tc.seekTo(ms)
            // Optimistic anchor shared by AOD and overlay, so both jump
            // immediately; the service re-anchors to the player's real
            // position on the MediaSession callback right after.
            OverlayService.applySeekAnchor(ms)
            AodLog.log(this, L.logSeekLine(ms))
        } catch (e: Exception) {
            AodLog.log(this, L.logSeekError(e.javaClass.simpleName))
        }
    }
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        autoLaunched = intent?.getBooleanExtra(EXTRA_AUTO_LAUNCH, false)
            ?: false
        createdElapsed = android.os.SystemClock.elapsedRealtime()
        instance = this; showing = true; AmbientVisibility.setAod(true)
        LyricsState.restore(this)
        AodLog.log(this, L.logAodCreate)
        registerBackBlock()
        val prefs = Prefs(this)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Same window geometry on every launch: always lay out into the
        // display cutout area and never let decor fitting change after
        // creation (re-applying it on resume/focus resized the window).
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams
                        .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 30)
            window.setDecorFitsSystemWindows(false)
        applyImmersive()
        window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK
        // Dim OLED brightness (adjustable in settings), auto-match friendly.
        window.attributes = window.attributes.apply {
            // Car fullscreen is a normal display, not dim AOD.
            screenBrightness = if (Responsive.isCar(this@AodActivity)) -1f
                else prefs.aodBrightness
        }
        val lv = LyricsView(this).apply {
            effect = prefs.effect
            offsetMs = prefs.effectiveOffsetMs(OverlayService.nowPackage)
            instrumentalStyle = prefs.instrumentalStyle
            customTemplate =
                CustomEffects.find(prefs, prefs.effect)?.template ?: ""
            fontActiveSp = Responsive.lyricFontSp(this@AodActivity,
                prefs.fontActive)
            contentMaxWidthDp = Responsive.aodMaxWidthDp(this@AodActivity)
            theme = Themes.preset(prefs.themeName, prefs)
            showCard = false
            showTranslit = prefs.showTranslit
            showTranslation = prefs.showTranslation
            fullMode = prefs.aodLyricsMode == "full"
            onSeekLine = { seekToLine(it) }
            onFullHeaderCompact = { header?.setCompact(it) }
            setFont(FontUtil.typeface(prefs), FontUtil.bold(prefs))
            lines = OverlayService.sharedLines
            statusText = L.playSongForLyrics
            setBackgroundColor(Color.BLACK)
        }
        lyricsView = lv
        val density = resources.displayMetrics.density
        fun mediaBtn(label: String, action: Int) = android.widget.Button(this).apply {
            text = label; textSize = 20f
            setTextColor(Themes.preset(prefs.themeName, prefs).side)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0,
                (56 * density).toInt(), 1f)
            setOnClickListener { mediaControl(action) }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ((if (Responsive.isCar(this@AodActivity)) 76 else 56) *
                    density).toInt())
            addView(mediaBtn("\u23ee", 0)); addView(mediaBtn("\u23ef", 1))
            addView(mediaBtn("\u23ed", 2))
            addView(android.widget.Button(this@AodActivity).apply {
                text = "\u2715"; textSize = 18f
                setTextColor(Themes.preset(prefs.themeName, prefs).side)
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0,
                    (56 * density).toInt(), 1f)
                setOnClickListener {
                    AodTrigger.markDismissed(this@AodActivity); closeAod()
                }
            })
        }
        val hint = TextView(this).apply {
            text = if (prefs.aodLyricsMode == "full")
                L.aodHintFull
                else L.aodHintCompact
            textSize = 12f; gravity = Gravity.CENTER
            // Fixed height: hint text/language must not resize the
            // lyrics viewport.
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (28 * density).toInt())
            maxLines = 1; includeFontPadding = false
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Themes.preset(prefs.themeName, prefs).side)
        }
        header = AodHeaderLayout(this)
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            addView(header)
            addView(lv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(controls); addView(hint)
            setOnClickListener {
                if (Prefs(this@AodActivity).aodLyricsMode != "full") {
                    AodTrigger.markDismissed(this@AodActivity); closeAod()
                }
            }
        }
        lv.setBackgroundColor(Color.TRANSPARENT)
        lv.setOnClickListener {
            if (Prefs(this@AodActivity).aodLyricsMode != "full") {
                AodTrigger.markDismissed(this@AodActivity); closeAod()
            }
        }
        blurBgIv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.35f; visibility = View.GONE
        }
        blurDimView = View(this).apply {
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            visibility = View.GONE
        }
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            installStableInsets(this)
            addView(blurBgIv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
            addView(blurDimView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
            addView(rootLayout, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
        }
        setContentView(frame)
        header?.refresh(); refreshBlurBg()
        try {
            registerReceiver(unlockReceiver,
                android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT))
        } catch (e: Exception) { /* best effort */ }
    }
    /**
     * System ambient (DreamService/screensaver) has no back stack to
     * pop: back must not reveal the previous app or Minilyrics
     * settings. Consume button, gesture, and predictive-back alike;
     * tap-to-close (compact) and the power sequence stay as the ways
     * out, exactly as before.
     */
    private fun registerBackBlock() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val cb = android.window.OnBackInvokedCallback {
            AodLog.log(this, L.logAodBackIgnored)
        }
        backCallback = cb
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
    }
    @Deprecated("Back is consumed; AOD is system ambient, no back stack")
    override fun onBackPressed() {
        AodLog.log(this, L.logAodBackIgnored)
    }
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                event.repeatCount == 0)
                AodLog.log(this, L.logAodBackIgnored)
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    private fun applyImmersive() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.let { c ->
                    c.hide(android.view.WindowInsets.Type.systemBars())
                    c.systemBarsBehavior =
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility =
                    android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            }
        } catch (e: Exception) { /* immersive best effort */ }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val km = getSystemService(android.app.KeyguardManager::class.java)
        AodLog.log(this, "AodActivity focus=$hasFocus locked=${km?.isKeyguardLocked}")
        if (hasFocus) applyImmersive()
    }
    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        setIntent(intent); showing = true; AmbientVisibility.setAod(true)
        autoLaunched = intent?.getBooleanExtra(EXTRA_AUTO_LAUNCH, false)
            ?: false
        playerGoneSinceElapsed = 0L
        AodLog.log(this, L.logAodNewIntent)
        stopFrames(); postFrame()
    }
    override fun onResume() {
        super.onResume(); showing = true; resumed = true; resumedFlag = true
        resumedOnce = true
        // Player-gone grace runs from when the AOD is actually visible.
        playerGoneSinceElapsed = 0L
        // Keep-screen-on only while actually resumed/showing; it must
        // never hold the display awake across a power press / sleep.
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        AmbientVisibility.setAod(true)
        // AOD is actually showing: remove any fallback notification so
        // no tile/heads-up remains over it or in the shade.
        try {
            getSystemService(android.app.NotificationManager::class.java)
                ?.cancel(2)
        } catch (e: Exception) { /* best effort */ }
        val km = getSystemService(android.app.KeyguardManager::class.java)
        AodLog.log(this, "AodActivity onResume locked=${km?.isKeyguardLocked}")
        applyImmersive()
        stopFrames(); postFrame()
    }
    override fun onPause() {
        resumed = false; resumedFlag = false; stopFrames()
        window.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pm = getSystemService(android.os.PowerManager::class.java)
        val screenOff = pm?.isInteractive == false
        AodLog.log(this, "AodActivity onPause screenOff=$screenOff")
        super.onPause()
        // Power press during AOD: finish now instead of surviving
        // sleep and resuming over keyguard on the next wake (black /
        // AOD loop instead of lockscreen). Grace period covers the
        // launch-from-SCREEN_OFF path, where the activity is created
        // while the screen is still turning on.
        if (screenOff && resumedOnce &&
            android.os.SystemClock.elapsedRealtime() - createdElapsed > 2000L) {
            AodLog.log(this, "AodActivity power-off pause: close, " +
                "next wake = lockscreen")
            // Record before closing: this can beat the SCREEN_OFF
            // receiver, which must not relaunch AOD as if the user
            // had just locked from the unlocked state.
            AodTrigger.markPowerDismissed(this, "activity pause")
            closeAod()
        }
    }
    override fun onDestroy() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            (backCallback as? android.window.OnBackInvokedCallback)?.let {
                try { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
                catch (e: Exception) { /* already gone */ }
            }
            backCallback = null
        }
        showing = false; resumedFlag = false
        // AOD closed/unlocked: floating overlay may show again.
        AmbientVisibility.setAod(false)
        if (instance === this) instance = null
        try { unregisterReceiver(unlockReceiver) } catch (e: Exception) {}
        super.onDestroy()
    }
}
