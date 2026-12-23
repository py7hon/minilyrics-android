package com.iqbalrifai.minilyrics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.concurrent.thread

class OverlayService : Service() {
    companion object {
        const val ACTION_START = "start"; const val ACTION_STOP = "stop"
        const val ACTION_UNLOCK = "unlock"; const val ACTION_MANUAL = "manual"
        const val ACTION_LOCK = "lock"
        const val ACTION_OFFSET_MINUS = "offset_minus"
        const val ACTION_OFFSET_PLUS = "offset_plus"
        const val ACTION_FONT_MINUS = "font_minus"
        const val ACTION_FONT_PLUS = "font_plus"
        const val ACTION_EFFECT = "effect"
        const val ACTION_FONT_CHANGED = "font_changed"
        const val ACTION_PROVIDER = "provider"
        const val ACTION_VISIBILITY_CHANGED = "visibility_changed"
        const val ACTION_SHARE = "share_card"
        @Volatile var running = false
        @Volatile var locked = false
        @Volatile var nowTitle = ""; @Volatile var nowArtist = ""
        /** Package of the player behind the current media session. */
        @Volatile var nowPackage = ""
        @Volatile var nowAlbum = ""
        @Volatile var nowDurationMs = 0L
        @Volatile var providerName = ""
        // Shared with AodActivity for word-by-word lockscreen rendering.
        @Volatile var sharedLines: List<Line> = emptyList()
        @Volatile var sharedAnchorPosMs = 0L
        @Volatile var sharedAnchorElapsed = 0L
        @Volatile var sharedAnchorSpeed = 0f
        @Volatile var sharedPlaying = false
        /** Manual (in-app) lyrics mode is "playing" without any real
         *  MediaSession; AOD gates treat it as active playback and
         *  never as a missing player. */
        @Volatile var manualPlaying = false
        /** Same lyric offset the overlay uses; AOD/Dream read it per frame
         *  so both surfaces compute the identical active line. */
        @Volatile var sharedOffsetMs = 0L
        @Volatile private var instance: OverlayService? = null
        /** AOD tap-to-seek: update the one shared anchor (and the
         *  overlay's copy) immediately, not at the next 500 ms poll. */
        fun applySeekAnchor(ms: Long) {
            sharedAnchorPosMs = ms
            sharedAnchorElapsed = android.os.SystemClock.elapsedRealtime()
            instance?.handler?.post {
                instance?.anchorPosMs = ms
                instance?.anchorElapsed = sharedAnchorElapsed
                if (instance?.let { it::lyricsView.isInitialized } == true) {
                    instance?.lyricsView?.positionMs = ms
                    instance?.lyricsView?.invalidate()
                }
                instance?.publishLyricsState()
            }
        }
        /** Per-frame interpolated position for AOD/Dream (vsync loops). */
        fun interpolatedSharedPositionMs(): Long {
            if (!sharedPlaying || sharedAnchorElapsed == 0L) return sharedAnchorPosMs
            val dt = android.os.SystemClock.elapsedRealtime() - sharedAnchorElapsed
            return sharedAnchorPosMs + (dt * sharedAnchorSpeed).toLong()
        }
    }
    private val screenReceiver = AodScreenReceiver()

    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private lateinit var lyricsView: LyricsView
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var manualTitle = ""; private var manualArtist = ""
    private var manualStartElapsed = 0L; private var manualMode = false
    private var currentKey = ""
    private var fetching = false
    private var fetchGeneration = 0
    // Overlay shows only while a track is present: lyrics, or a brief
    // searching/not-found indicator. No placeholder over other apps
    // when nothing is playing.
    private var overlayShouldShow = false
    // Transient null MediaSession polls (metadata/session churn in
    // YouTube Music etc.) must not clear lyrics or hide the overlay:
    // only a sustained absence of media does.
    private var noMediaSinceElapsed = 0L
    // Interpolated playback anchor: position at anchorElapsed (elapsedRealtime),
    // advanced by playbackSpeed every vsync frame between MediaSession polls.
    private var anchorPosMs = 0L
    private var anchorElapsed = 0L
    private var anchorSpeed = 1f
    private var anchorPlaying = false
    private var anchorKey = ""
    private var framePosted = false
    private var lastEffect = ""; private var lastOffset = Long.MIN_VALUE
    private var lastNotifKey = ""
    private var lastFont = -1; private var lastOpacity = -1f
    private var lastPrefsKey = ""
    private var coverSavedForKey = ""
    private var lastCoverTrackKey = ""
    private var coverSavingForKey = ""
    private var coverBitmapCache: android.graphics.Bitmap? = null
    private var coverBitmapCacheKey = ""
    @Volatile private var enhancing = false
    // IME avoidance: userBaseY is the position the user dragged to;
    // params.y is displayed position (base shifted up above keyboard).
    private var userBaseY = 0
    private var imeHeightPx = 0 // committed (stable) keyboard height
    private var imeShiftPx = 0
    private var imeAnimator: android.animation.ValueAnimator? = null
    private var imeAnimTarget = -1
    // Debounce/latch state: raw IME insets animate through many values
    // while the keyboard opens, and moving this overlay changes the
    // visible frame/insets it observes -- feeding that straight back
    // into the shift made the overlay bounce up-down-up-down. Only a
    // height that stays stable is committed, once; while the keyboard
    // is open the committed height is latched (small changes ignored).
    private var imeCandidatePx = -1
    private var imeCandidateSince = 0L
    private var imeLastLoggedPx = -1
    private val imeCommit = Runnable { commitImeCandidate() }
    private val imePoll = object : Runnable {
        override fun run() {
            pollImeHeight()
            if (running) handler.postDelayed(this, 150L)
        }
    }
    // Smoothed playback clock for the overlay: anchor re-polls can jump
    // tens of ms, which moved word-effect progress (and the whole
    // stack) back and forth. Advance by vsync dt and slew toward the
    // anchor instead of snapping to it.
    private var smoothPosMs = 0.0
    private var smoothInit = false
    private var lastFrameNanos = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        sharedOffsetMs = prefs.effectiveOffsetMs(nowPackage)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundWithNotification()
        buildOverlay()
        try {
            AodTrigger.noteInitialLockState(this, getSystemService(
                android.app.KeyguardManager::class.java)?.isKeyguardLocked ?: false)
            registerReceiver(screenReceiver, AodScreenReceiver.filter())
            AodLog.log(this, L.logOverlayStarted(prefs.aodAuto))
        } catch (e: Exception) { /* best effort */ }
        running = true
        handler.post(imePoll)
        AmbientVisibility.listener = { handler.post { applyOverlayVisibility() } }
        applyOverlayVisibility()
        handler.post(sessionCheck)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_SHARE -> ShareCard.openPreview(this)
            ACTION_UNLOCK -> setLocked(false)
            ACTION_LOCK -> setLocked(true)
            ACTION_OFFSET_MINUS -> { nudgeOffset(-OffsetCalibration.NUDGE_MS) }
            ACTION_OFFSET_PLUS -> { nudgeOffset(OffsetCalibration.NUDGE_MS) }
            ACTION_FONT_MINUS -> { prefs.fontActive -= 2; syncViewPrefs(); refreshNotification(true) }
            ACTION_FONT_PLUS -> { prefs.fontActive += 2; syncViewPrefs(); refreshNotification(true) }
            ACTION_EFFECT -> {
                val all = Config.EFFECTS +
                    CustomEffects.load(prefs).map { it.effectId }
                val i = all.indexOf(prefs.effect)
                prefs.effect = all[(i + 1) % all.size]
                syncViewPrefs(); refreshNotification(true)
                Toast.makeText(this,
                    "${L.effect}: ${CustomEffects.label(prefs, prefs.effect)}",
                    Toast.LENGTH_SHORT).show()
            }
            ACTION_MANUAL -> {
                manualMode = true; manualPlaying = true
                manualTitle = intent.getStringExtra("title") ?: ""
                manualArtist = intent.getStringExtra("artist") ?: ""
                manualStartElapsed = SystemClock.elapsedRealtime()
                currentKey = ""; anchorKey = ""; anchorElapsed = 0L
                handler.removeCallbacks(sessionCheck); handler.post(sessionCheck)
            }
            ACTION_FONT_CHANGED -> {
                // Force re-sync even if cached prefs key looks unchanged.
                lastPrefsKey = ""; lastFont = -1; syncViewPrefs()
                if (::lyricsView.isInitialized) lyricsView.invalidate()
            }
            ACTION_PROVIDER -> {
                val provider = intent.getStringExtra("provider") ?: ""
                if (currentKey.isNotBlank()) {
                    prefs.setProviderChoice(currentKey, provider)
                    fetchLyrics(currentKey, nowTitle, nowArtist, nowAlbum,
                        nowDurationMs, explicit = true)
                }
            }
            ACTION_VISIBILITY_CHANGED -> applyOverlayVisibility()
            ACTION_START -> {
                manualMode = false; manualPlaying = false
                anchorKey = ""; anchorElapsed = 0L
                handler.removeCallbacks(sessionCheck); handler.post(sessionCheck)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        unregisterMediaCallback()
        try { unregisterReceiver(screenReceiver) } catch (e: Exception) {}
        AmbientVisibility.listener = null
        running = false; locked = false; anchorPlaying = false
        // Never leave a stale "playing" behind for the AOD gates.
        sharedPlaying = false; sharedAnchorSpeed = 0f
        manualMode = false; manualPlaying = false
        LyricsState.clear(L.overlayStopped)
        stopFrameLoop()
        imeAnimator?.cancel(); imeAnimator = null
        handler.removeCallbacksAndMessages(null)
        root?.let { try { wm.removeView(it) } catch (e: Exception) {} }
        super.onDestroy()
    }

    /**
     * Foreground notification doubles as the lockscreen/AOD lyric display:
     * public visibility, current line as title, next line as text, and
     * prev/current/next in the expanded BigText view. Updated only when the
     * lyric line (or lock/effect state) changes — never per frame.
     * True AOD drawing is system-controlled; Android does not let
     * third-party overlays draw there, so this notification plus the
     * DreamService screensaver are the closest legitimate equivalents.
     */
    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            "lyrics_aod_v3", L.lyricChannelName,
            NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = L.lyricChannelDesc
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
        fun pi(action: String, code: Int): PendingIntent {
            val i = Intent(this, OverlayService::class.java).setAction(action)
            return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val openApp = PendingIntent.getActivity(this, 30,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cur = LyricsState.currentLine
        val title = cur.ifBlank { L.playSongForLyrics }
        val text = LyricsState.nextLine.ifBlank {
            if (cur.isBlank()) LyricsState.status else LyricsState.songTitle
        }
        val expanded = listOf(LyricsState.prevLine, cur, LyricsState.backingLine,
            LyricsState.translitLine, LyricsState.translationLine, LyricsState.nextLine).filter { it.isNotBlank() }.joinToString("\n")
            .ifBlank { LyricsState.status }
        val sub = listOf(LyricsState.songTitle, LyricsState.songArtist)
            .filter { it.isNotBlank() }.joinToString(" — ")
        val coverBmp = try {
            val path = LyricsState.coverPath
            if (path.isNotBlank() && path == coverBitmapCacheKey) coverBitmapCache
            else if (path.isNotBlank()) {
                android.graphics.BitmapFactory.decodeFile(path)?.also {
                    coverBitmapCache = it; coverBitmapCacheKey = path
                }
            } else null
        } catch (e: Exception) { null }
        val builder = Notification.Builder(this, "lyrics_aod_v3")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(sub.ifBlank { null })
            .setStyle(Notification.BigTextStyle().bigText(expanded))
            .setContentIntent(openApp)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, L.notifShareAction, pi(ACTION_SHARE, 18)).build())
            .addAction(Notification.Action.Builder(null, "Offset −", pi(ACTION_OFFSET_MINUS, 11)).build())
            .addAction(Notification.Action.Builder(null, "Offset +", pi(ACTION_OFFSET_PLUS, 12)).build())
            .addAction(Notification.Action.Builder(null, "A−", pi(ACTION_FONT_MINUS, 13)).build())
            .addAction(Notification.Action.Builder(null, "A+", pi(ACTION_FONT_PLUS, 14)).build())
            .addAction(Notification.Action.Builder(null, L.notifEffectAction, pi(ACTION_EFFECT, 15)).build())
            .addAction(Notification.Action.Builder(null,
                if (locked) L.notifUnlockAction else L.notifLockAction,
                pi(if (locked) ACTION_UNLOCK else ACTION_LOCK, 16)).build())
            .addAction(Notification.Action.Builder(null, L.notifCloseAction, pi(ACTION_STOP, 17)).build())
            .setOngoing(true)
        if (coverBmp != null && prefs.aodShowCover) builder.setLargeIcon(coverBmp)
        return builder.build()
    }

    private fun refreshNotification(force: Boolean = false) {
        val key = LyricsState.currentLine + "|" + LyricsState.nextLine + "|" +
            LyricsState.songTitle + "|" + LyricsState.songAlbum + "|" +
            LyricsState.coverPath + "|" + prefs.aodShowCover + "|" + locked +
            "|" + prefs.effect
        if (!force && key == lastNotifKey) return
        lastNotifKey = key
        try {
            getSystemService(NotificationManager::class.java).notify(1, buildNotification())
        } catch (e: Exception) { /* notifications disabled by user */ }
    }

    private var lastPublishedKey = ""
    /** Publish prev/current/next (+backing) for notification + DreamService.
     *  Throttled: persist+notify only on line/track/status change, not every
     *  500 ms poll (main-thread work that contributed to AOD lag). */
    private fun publishLyricsState() {
        if (!::lyricsView.isInitialized) return
        val lines = lyricsView.lines
        LyricsState.songTitle = nowTitle
        LyricsState.songArtist = nowArtist
        LyricsState.songAlbum = nowAlbum
        LyricsState.playing = anchorPlaying
        if (lines.isEmpty()) {
            val k = "empty|$nowTitle|$nowArtist|${lyricsView.statusText}"
            if (k == lastPublishedKey) return
            lastPublishedKey = k
            LyricsState.clear(lyricsView.statusText.ifBlank { L.waitingSong })
            LyricsState.songTitle = nowTitle; LyricsState.songArtist = nowArtist
            LyricsState.songAlbum = nowAlbum
            LyricsState.persist(this)
            refreshNotification()
            return
        }
        val pos = OffsetCalibration.apply(interpolatedPositionMs(),
            prefs.effectiveOffsetMs(nowPackage))
        // All still-singing lines publish together; a previous line is
        // not dropped from notification/Dream state when a new one starts.
        val range = ActiveLines.displayRange(lines, pos)
        val active = range.filter { ActiveLines.isActive(lines[it], pos) }
            .ifEmpty { listOf(range.last) }
        val k = "$nowTitle|$nowArtist|${active.joinToString(",")}|" +
            "${prefs.showTranslit}|${prefs.showTranslation}"
        if (k == lastPublishedKey) return
        lastPublishedKey = k
        fun joined(pick: (Line) -> String) = active.map { pick(lines[it]) }
            .filter { it.isNotBlank() }.distinct().joinToString(" / ")
        LyricsState.prevLine = lines.getOrNull(range.first - 1)?.text ?: ""
        LyricsState.currentLine = joined { it.text }
        LyricsState.backingLine = joined { it.backingText }
        LyricsState.translitLine = if (prefs.showTranslit) joined { it.translit } else ""
        LyricsState.translationLine =
            if (prefs.showTranslation) joined { it.translation } else ""
        LyricsState.nextLine = lines.getOrNull(range.last + 1)?.text ?: ""
        LyricsState.status = ""
        LyricsState.persist(this)
        refreshNotification()
    }

    private fun startForegroundWithNotification() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(1, notif)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun hideForOwnApp(): Boolean =
        AmbientVisibility.ownAppShowing && prefs.hideOverlayInOwnApp

    private fun imeBottom(insets: android.view.WindowInsets?): Int {
        if (insets == null) return 0
        return if (Build.VERSION.SDK_INT >= 30)
            insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
        else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
    }

    private fun pollImeHeight() {
        // Overlay windows are not the IME target, so no single source
        // is reliable: combine root insets, window-metrics insets, and
        // the visible display frame (screen height minus its bottom).
        val rootIme = imeBottom(root?.rootWindowInsets)
        var metricsIme = 0
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                metricsIme = imeBottom(wm.currentWindowMetrics.windowInsets)
            } catch (e: Exception) { /* overlay insets may be unavailable */ }
        }
        var frameIme = 0
        try {
            val rect = android.graphics.Rect()
            root?.getWindowVisibleDisplayFrame(rect)
            val screenH = resources.displayMetrics.heightPixels
            if (rect.bottom in 1 until screenH)
                frameIme = screenH - rect.bottom
        } catch (e: Exception) { /* best effort */ }
        // Insets are authoritative when present; the visible frame is
        // only a fallback because moving the overlay changes it
        // (feedback loop -> oscillation).
        val h = if (rootIme > 0 || metricsIme > 0)
            maxOf(rootIme, metricsIme) else frameIme
        if (kotlin.math.abs(h - imeLastLoggedPx) > dp(8)) {
            imeLastLoggedPx = h
            AodLog.log(this, "overlay IME detect root=$rootIme " +
                "metrics=$metricsIme frame=$frameIme used=$h " +
                "committed=$imeHeightPx baseY=$userBaseY")
        }
        updateImeHeight(h)
    }

    private fun targetImeShift(): Int {
        val p = params ?: return 0
        if (imeHeightPx <= 0) return 0
        val screenH = resources.displayMetrics.heightPixels
        val keyboardTop = screenH - imeHeightPx
        val overlap = userBaseY + p.height - keyboardTop + dp(8)
        // Never shift above the top of the screen.
        return overlap.coerceIn(0, maxOf(0, userBaseY))
    }

    private fun updateImeHeight(heightPx: Int) {
        // Ignore sub-keyboard heights (nav-bar-sized insets).
        val h = if (heightPx in 1 until dp(80)) 0 else heightPx
        if (h == imeHeightPx) {
            imeCandidatePx = -1
            handler.removeCallbacks(imeCommit)
            return
        }
        // Latched while open: small fluctuations (suggestion bar,
        // insets feedback from our own move) never re-trigger a shift.
        if (imeHeightPx > 0 && h > 0 &&
            kotlin.math.abs(h - imeHeightPx) <= dp(48)) return
        val now = SystemClock.elapsedRealtime()
        if (imeCandidatePx < 0 ||
            kotlin.math.abs(h - imeCandidatePx) > dp(4)) {
            imeCandidatePx = h
            imeCandidateSince = now
            handler.removeCallbacks(imeCommit)
            // Commit once the height has been stable: longer for
            // close/resize so a transient 0 mid-animation cannot
            // bounce the overlay back down and up again.
            val delay = if (h == 0 || imeHeightPx > 0) 300L else 160L
            handler.postDelayed(imeCommit, delay)
        }
    }

    private fun commitImeCandidate() {
        val h = imeCandidatePx
        imeCandidatePx = -1
        if (h < 0 || h == imeHeightPx) return
        imeHeightPx = h
        AodLog.log(this, "overlay IME commit height=${h}px " +
            "baseY=$userBaseY shiftTarget=${targetImeShift()}px")
        animateImeShift(targetImeShift())
    }

    private fun animateImeShift(target: Int) {
        val p = params ?: return
        val r = root ?: return
        // Single animate to the target: never restart for a near-equal
        // target while an animation is already heading there.
        if (imeAnimator?.isRunning == true &&
            kotlin.math.abs(target - imeAnimTarget) <= dp(8)) return
        imeAnimator?.cancel()
        imeAnimTarget = target
        if (target == imeShiftPx) {
            p.y = (userBaseY - imeShiftPx).coerceAtLeast(0)
            try { wm.updateViewLayout(r, p) } catch (e: Exception) {}
            return
        }
        imeAnimator = android.animation.ValueAnimator
            .ofInt(imeShiftPx, target).apply {
                duration = 220L
                addUpdateListener { anim ->
                    imeShiftPx = anim.animatedValue as Int
                    p.y = (userBaseY - imeShiftPx).coerceAtLeast(0)
                    try { wm.updateViewLayout(r, p) } catch (e: Exception) {}
                }
                start()
            }
    }

    private fun buildOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, L.overlayPermMissing, Toast.LENGTH_LONG).show()
            stopSelf(); return
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            alpha = prefs.opacity
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        // Lyrics-only overlay: no title/artist header, numeric readouts, or
        // control buttons. Drag by the lyrics area; controls live in the
        // main app and foreground notification.
        lyricsView = LyricsView(this).apply {
            // Software canvas for the floating overlay: hardware-canvas
            // presentation blanked every effect during transitions on
            // device while state/alpha were correct in the debug log.
            useSoftwareLayer = true
        }
        // Taller lyric area on tablet/TV for the larger type scale.
        val overlayHeightDp = when {
            Responsive.isTv(this) -> 340
            Responsive.isTablet(this) -> 300
            else -> 240
        }
        col.addView(lyricsView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(overlayHeightDp)))
        syncViewPrefs()

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val screenH = resources.displayMetrics.heightPixels
        // Centered max-width window on tablet/TV instead of stretching
        // lyrics across the whole display; phone stays full width.
        val maxW = Responsive.contentMaxWidthDp(this)
        // Fixed window size for the whole playback: WRAP_CONTENT resizing
        // / re-layout on content change is a blanking path on device.
        val windowWidth = if (maxW == Int.MAX_VALUE)
            resources.displayMetrics.widthPixels
        else dp(minOf(maxW, Responsive.widthDp(this)))
        params = WindowManager.LayoutParams(
            windowWidth, dp(overlayHeightDp + 8),
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0; y = (screenH * 0.85f).toInt() - dp(220) // base_center_y = 85%
            // Manual IME avoidance: system must not also fit/move this
            // window for the keyboard (double movement = oscillation),
            // but insets must still be delivered to our listener.
            softInputMode = WindowManager.LayoutParams
                .SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        }
        userBaseY = params!!.y
        col.setOnApplyWindowInsetsListener { _, insets ->
            updateImeHeight(imeBottom(insets))
            insets
        }
        // Drag by the lyrics area itself. Dragging sets the user's
        // base position; the IME shift is reapplied on top of it, so
        // closing the keyboard returns to exactly where they left it.
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        col.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    imeAnimator?.cancel()
                    downX = e.rawX; downY = e.rawY
                    startX = params!!.x; startY = params!!.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val screenH = resources.displayMetrics.heightPixels
                    val maxBaseY = maxOf(0, screenH - params!!.height)
                    params!!.x = startX + (e.rawX - downX).toInt()
                    userBaseY = (startY + (e.rawY - downY).toInt() +
                        imeShiftPx).coerceIn(0, maxBaseY)
                    params!!.y = (userBaseY - imeShiftPx).coerceAtLeast(0)
                    try { wm.updateViewLayout(col, params) } catch (ex: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animateImeShift(targetImeShift()); true
                }
                else -> false
            }
        }
        root = col
        col.requestApplyInsets()
        // Never double with AOD/Dream, never over Minilyrics itself.
        col.visibility = if (AmbientVisibility.showing ||
            hideForOwnApp() || !overlayShouldShow)
            android.view.View.GONE else android.view.View.VISIBLE
        wm.addView(col, params)
    }

    /** Notification offset buttons calibrate the current player
     *  (or the global fallback when no player is known). */
    private fun nudgeOffset(deltaMs: Long) {
        prefs.setEffectiveOffsetMs(nowPackage, OffsetCalibration.nudge(
            prefs.effectiveOffsetMs(nowPackage), deltaMs))
        syncViewPrefs(); refreshNotification(true)
    }

    private fun syncViewPrefs() {
        val e = prefs.effect; val o = prefs.effectiveOffsetMs(nowPackage)
        sharedOffsetMs = o
        val f = prefs.fontActive; val op = prefs.opacity
        val key = listOf(prefs.themeName, prefs.showCard, prefs.showTranslit,
            prefs.instrumentalStyle, prefs.customEffectsJson,
            prefs.showTranslation, prefs.translateLang, prefs.fontFamily,
            prefs.customFontPath, prefs.googleFontPath, prefs.googleFontBoldPath, prefs.customActive, prefs.customKaraoke,
            prefs.customSide, prefs.customSub, prefs.customBacking, prefs.customCard,
            prefs.customVoice1, prefs.customVoice2, prefs.customGroup)
            .joinToString("|")
        if (e == lastEffect && o == lastOffset && f == lastFont && op == lastOpacity &&
            key == lastPrefsKey) return
        val enhanceChanged = lastPrefsKey.isNotEmpty() && key != lastPrefsKey
        lastEffect = e; lastOffset = o; lastFont = f; lastOpacity = op; lastPrefsKey = key
        if (::lyricsView.isInitialized) {
            lyricsView.effect = e
            lyricsView.instrumentalStyle = prefs.instrumentalStyle
            lyricsView.customTemplate =
                CustomEffects.find(prefs, e)?.template ?: ""
            lyricsView.offsetMs = o
            lyricsView.fontActiveSp = Responsive.lyricFontSp(this, f)
            lyricsView.theme = Themes.preset(prefs.themeName, prefs)
            lyricsView.showCard = prefs.showCard
            lyricsView.showTranslit = prefs.showTranslit
            lyricsView.showTranslation = prefs.showTranslation
            lyricsView.setFont(FontUtil.typeface(prefs), FontUtil.bold(prefs))
            lyricsView.refreshLines()
        }
        root?.alpha = op
        if (enhanceChanged) maybeEnhance()
    }

    /** (Re)run transliteration/translation enrichment off the main thread. */
    private fun maybeEnhance() {
        if (enhancing || !::lyricsView.isInitialized) return
        val lines = lyricsView.lines
        if (lines.isEmpty() || currentKey.isBlank()) return
        if (!prefs.showTranslit && !prefs.showTranslation) return
        enhancing = true
        val key = currentKey
        thread(name = "lyrics-enhance", isDaemon = true) {
            try { Enhance.enhance(applicationContext, key, lines, prefs) }
            catch (e: Exception) { /* enrichment best-effort */ }
            handler.post {
                enhancing = false
                if (::lyricsView.isInitialized) {
                    lyricsView.refreshLines(); publishLyricsState()
                }
            }
        }
    }

    // --- vsync frame loop: interpolate position, redraw lyrics only ---
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            if (!running || root == null || !::lyricsView.isInitialized ||
                AmbientVisibility.showing ||
                hideForOwnApp() || !overlayShouldShow) return
            lyricsView.positionMs = smoothedPositionMs(frameTimeNanos)
            lyricsView.invalidate()
            // Continuous while visible: stopping the loop on a transient
            // not-playing/buffering state froze then blanked transitions.
            postFrame()
        }
    }
    private fun postFrame() {
        if (!framePosted) {
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }
    private fun stopFrameLoop() {
        if (framePosted) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            framePosted = false
        }
    }
    private fun interpolatedPositionMs(): Long {
        if (!anchorPlaying || anchorElapsed == 0L) return anchorPosMs
        val dt = SystemClock.elapsedRealtime() - anchorElapsed
        return anchorPosMs + (dt * anchorSpeed).toLong()
    }

    /** Vsync-clock playback position, slewed toward the MediaSession
     *  anchor (max +/-20% rate correction) so anchor re-poll jumps do
     *  not jerk word progress / stack Y up and down. Snaps on seek. */
    private fun smoothedPositionMs(frameTimeNanos: Long): Long {
        val target = interpolatedPositionMs().toDouble()
        val dtMs = if (lastFrameNanos == 0L) 16.0
            else ((frameTimeNanos - lastFrameNanos) / 1e6)
                .coerceIn(0.0, 50.0)
        lastFrameNanos = frameTimeNanos
        if (!smoothInit || kotlin.math.abs(target - smoothPosMs) > 600) {
            smoothPosMs = target; smoothInit = true
            return target.toLong()
        }
        val predicted = smoothPosMs +
            if (anchorPlaying) dtMs * anchorSpeed else 0.0
        val error = target - predicted
        val correction = error.coerceIn(-dtMs * 0.2, dtMs * 0.2)
        smoothPosMs = predicted + correction
        return smoothPosMs.toLong()
    }
    /**
     * Hide the floating window while AOD/Dream shows lyrics (no double)
     * or while Minilyrics' own UI is in the foreground (main page,
     * lyrics options, Google Fonts, custom-effect editor), and restore
     * it afterwards. The service keeps running so shared
     * lyrics/position stay live; if the user turned the overlay off,
     * this service is not running at all.
     */
    private fun applyOverlayVisibility() {
        val r = root ?: return
        val hide = AmbientVisibility.showing ||
            hideForOwnApp() || !overlayShouldShow
        r.visibility = if (hide) android.view.View.GONE
            else android.view.View.VISIBLE
        if (hide) stopFrameLoop() else updateFrameLoop()
    }

    private fun updateFrameLoop() {
        if (root != null && overlayShouldShow &&
            !AmbientVisibility.showing &&
            !hideForOwnApp()) postFrame()
        else { stopFrameLoop(); if (::lyricsView.isInitialized) lyricsView.invalidate() }
    }

    private fun setLocked(lock: Boolean) {
        locked = lock
        val p = params ?: return
        p.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            if (lock) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0
        root?.let { try { wm.updateViewLayout(it, p) } catch (e: Exception) {} }
        if (lock && !anchorPlaying) stopFrameLoop() else if (!lock) updateFrameLoop()
        Toast.makeText(this,
            if (lock) L.lockedToast else L.unlockedToast, Toast.LENGTH_SHORT).show()
        refreshNotification(true)
    }

    private data class NowPlaying(val title: String, val artist: String, val album: String,
                                  val durationMs: Long, val positionMs: Long, val playing: Boolean,
                                  val speed: Float = 1f, val reportElapsed: Long = 0L,
                                  val coverBitmap: android.graphics.Bitmap? = null,
                                  val coverUri: String = "",
                                  val packageName: String = "")

    private var callbackController: MediaController? = null
    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            // Track/position/seek change: re-anchor now instead of
            // waiting for the 500 ms poll, so overlay and AOD move
            // together with no polling delay.
            handler.removeCallbacks(sessionCheck)
            handler.post(sessionCheck)
        }
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            handler.removeCallbacks(sessionCheck)
            handler.post(sessionCheck)
        }
        override fun onSessionDestroyed() {
            handler.removeCallbacks(sessionCheck)
            handler.post(sessionCheck)
        }
    }
    private fun registerMediaCallback(controller: MediaController) {
        if (callbackController?.sessionToken == controller.sessionToken) return
        unregisterMediaCallback()
        callbackController = controller
        try { controller.registerCallback(mediaCallback, handler) }
        catch (e: Exception) { /* poll still covers it */ }
    }
    private fun unregisterMediaCallback() {
        try { callbackController?.unregisterCallback(mediaCallback) }
        catch (e: Exception) { /* best effort */ }
        callbackController = null
    }

    private fun pollMediaSession(): NowPlaying? {
        return try {
            val msm = getSystemService(MediaSessionManager::class.java)
            val sessions: List<MediaController> =
                msm.getActiveSessions(ComponentName(this, MediaListener::class.java))
            val controller = sessions.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: sessions.firstOrNull() ?: return null
            registerMediaCallback(controller)
            val md = controller.metadata ?: return null
            val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
            val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
            val album = md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
            val duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
            val state = controller.playbackState
            val pos = state?.position ?: 0
            val playing = state?.state == PlaybackState.STATE_PLAYING
            // Raw reported position + its timestamp; interpolation happens per frame.
            val coverBitmap = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val coverUri = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: md.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI) ?: ""
            NowPlaying(title, artist, album, duration, pos, playing,
                speed = if (playing) (state?.playbackSpeed ?: 1f) else 0f,
                reportElapsed = state?.lastPositionUpdateTime ?: 0L,
                coverBitmap = coverBitmap, coverUri = coverUri,
                packageName = controller.packageName ?: "")
        } catch (e: SecurityException) { null } catch (e: Exception) { null }
    }

    /**
     * Save album cover for AOD (scaled JPEG in app storage) once per track.
     * Bitmap from MediaSession metadata, else art URI (content/file/http).
     * Clears the previous cover on track change so AOD never shows wrong art;
     * retries on later polls if art arrives after the title.
     */
    private fun maybeSaveCover(key: String, now: NowPlaying) {
        if (key != lastCoverTrackKey) {
            // New track: drop previous cover immediately, allow re-save.
            lastCoverTrackKey = key
            coverSavedForKey = ""
            LyricsState.coverPath = ""
            coverBitmapCache = null; coverBitmapCacheKey = ""
        }
        if (key == coverSavedForKey || key == coverSavingForKey) return
        if (now.coverBitmap == null && now.coverUri.isBlank()) return
        coverSavingForKey = key
        val bmp = now.coverBitmap
        val uri = now.coverUri
        thread(name = "cover-save", isDaemon = true) {
            var saved: java.io.File? = null
            try {
                var bitmap = bmp
                if (bitmap == null && uri.isNotBlank()) {
                    bitmap = try {
                        if (uri.startsWith("http://") || uri.startsWith("https://")) {
                            val conn = java.net.URL(uri).openConnection()
                                as java.net.HttpURLConnection
                            conn.connectTimeout = 8000; conn.readTimeout = 8000
                            if (conn.responseCode in 200..299)
                                android.graphics.BitmapFactory.decodeStream(conn.inputStream)
                            else null
                        } else {
                            contentResolver.openInputStream(android.net.Uri.parse(uri))
                                ?.use { android.graphics.BitmapFactory.decodeStream(it) }
                        }
                    } catch (e: Exception) { null }
                }
                if (bitmap != null) {
                    val maxDim = 512
                    val scale = minOf(1f, maxDim.toFloat() /
                        maxOf(bitmap.width, bitmap.height).coerceAtLeast(1))
                    val scaled = if (scale < 1f) android.graphics.Bitmap
                        .createScaledBitmap(bitmap,
                            (bitmap.width * scale).toInt().coerceAtLeast(1),
                            (bitmap.height * scale).toInt().coerceAtLeast(1), true)
                        else bitmap
                    val dest = java.io.File(filesDir, "aod_cover.jpg")
                    val tmp = java.io.File(filesDir, "aod_cover.jpg.tmp")
                    tmp.outputStream().use {
                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)
                    }
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
                    saved = dest
                }
            } catch (e: Exception) { /* placeholder cover will show */ }
            handler.post {
                coverSavingForKey = ""
                if (saved != null) {
                    coverSavedForKey = key
                    LyricsState.coverPath = saved.absolutePath
                    LyricsState.songAlbum = nowAlbum
                    LyricsState.persist(this@OverlayService)
                    coverBitmapCache = null; coverBitmapCacheKey = ""
                    refreshNotification(true)
                }
            }
        }
    }

    /**
     * Fetch lyrics for a track. A per-track provider choice (user picked
     * a provider because lyrics did not match) fetches from that
     * provider only; explicit refetches bypass the cache. Generation
     * guard: a superseded fetch never overwrites a newer one.
     */
    private fun fetchLyrics(key: String, title: String, artist: String,
                            album: String, durationMs: Long,
                            explicit: Boolean = false) {
        currentKey = key; fetching = true
        val generation = ++fetchGeneration
        lyricsView.statusText = L.searchingLyrics
        // Keep the last track's lines on screen until the new lyrics are
        // ready; clearing here blanked the overlay for the whole fetch.
        providerName = ""
        updateOverlayShouldShow()
        val choice = prefs.providerChoice(key)
        val order = if (choice.isNotBlank()) listOf(choice)
            else prefs.providerOrder.split(",").map { it.trim() }
                .filter { it in Providers.DEFAULT_ORDER }
                .ifEmpty { Providers.DEFAULT_ORDER }
        thread(name = "lyrics-fetch", isDaemon = true) {
            val r = Providers.fetch(applicationContext, title, artist,
                album, durationMs / 1000, order,
                useCache = !explicit && choice.isBlank())
            if (r != null) try {
                Enhance.enhance(applicationContext, key, r.lines, prefs)
            } catch (e: Exception) { /* best effort */ }
            handler.post {
                if (generation != fetchGeneration) return@post
                fetching = false
                if (r != null) {
                    lyricsView.lines = r.lines
                    providerName = r.provider
                    lyricsView.statusText = ""
                } else {
                    lyricsView.lines = emptyList(); sharedLines = emptyList()
                    lyricsView.statusText = L.lyricsNotFound
                    providerName = ""
                }
                sharedLines = lyricsView.lines
                lyricsView.positionMs = interpolatedPositionMs()
                lyricsView.invalidate()
                publishLyricsState()
                updateOverlayShouldShow()
                updateFrameLoop()
            }
        }
    }

    /**
     * Overlay content visibility: lyrics while a track is present, a
     * brief searching/not-found indicator (system language), and
     * hidden/empty when no media is playing. AOD may keep its status.
     */
    private fun updateOverlayShouldShow() {
        val show = when {
            nowTitle.isBlank() -> false
            // A track is present: always show (lyrics, searching, or the
            // previous lines while fetching). Hiding after a 6 s search
            // timeout blanked slow provider fetches.
            else -> true
        }
        if (show != overlayShouldShow) {
            overlayShouldShow = show
            AodLog.log(this, "overlay shouldShow=$show title=$nowTitle " +
                "lines=${if (::lyricsView.isInitialized) lyricsView.lines.size else -1}")
            applyOverlayVisibility()
        }
    }

    /**
     * Slow poll (~500 ms) ONLY for track/session changes and re-anchoring.
     * Rendering/position run on the Choreographer vsync loop above, so karaoke
     * animation is smooth instead of stepping 4x per second.
     */
    private val sessionCheck = object : Runnable {
        override fun run() {
            syncViewPrefs()
            val nowElapsed = SystemClock.elapsedRealtime()
            val now: NowPlaying? = if (manualMode) {
                NowPlaying(manualTitle, manualArtist, "", 0, 0, true,
                    speed = 1f, reportElapsed = manualStartElapsed)
            } else pollMediaSession()
            if (now != null && now.title.isNotBlank()) {
                noMediaSinceElapsed = 0L
                nowTitle = now.title; nowArtist = now.artist; nowAlbum = now.album
                if (nowPackage != now.packageName) {
                    nowPackage = now.packageName; syncViewPrefs()
                }
                AodTrigger.noteTrack(now.playing, now.title)
                val key = now.artist.lowercase() + "|" + now.title.lowercase()
                maybeSaveCover(key, now)
                // Re-anchor on track/state/speed change or real drift (seek);
                // otherwise keep the existing anchor so rounded player reports
                // do not make the position jump backwards every poll.
                val reportElapsed = when {
                    now.reportElapsed <= 0L -> nowElapsed
                    now.reportElapsed > nowElapsed -> nowElapsed
                    else -> now.reportElapsed
                }
                val predictedAtReport = if (anchorPlaying && anchorElapsed != 0L)
                    anchorPosMs + ((reportElapsed - anchorElapsed) * anchorSpeed).toLong()
                else anchorPosMs
                val drift = kotlin.math.abs(now.positionMs - predictedAtReport)
                if (key != anchorKey || now.playing != anchorPlaying ||
                    kotlin.math.abs(now.speed - anchorSpeed) > 0.01f ||
                    !now.playing || anchorElapsed == 0L || drift > 350L) {
                    anchorPosMs = now.positionMs
                    anchorElapsed = reportElapsed
                    anchorSpeed = if (now.playing) now.speed else 0f
                    anchorPlaying = now.playing
                    anchorKey = key
                }
                lyricsView.positionMs = interpolatedPositionMs()
                lyricsView.playing = anchorPlaying
                sharedLines = lyricsView.lines
                sharedAnchorPosMs = anchorPosMs; sharedAnchorElapsed = anchorElapsed
                sharedAnchorSpeed = anchorSpeed; sharedPlaying = anchorPlaying
                nowDurationMs = now.durationMs
                publishLyricsState()
                if (key != currentKey) {
                    fetchLyrics(key, now.title, now.artist, now.album,
                        now.durationMs)
                }
                updateOverlayShouldShow()
            } else if (nowTitle.isNotBlank() &&
                (noMediaSinceElapsed == 0L ||
                    nowElapsed - noMediaSinceElapsed < 5000L)) {
                // Transient null poll: keep last title/lines/overlay.
                // YouTube Music metadata/session churn returns null or a
                // blank title for a poll or two around track/line changes;
                // clearing here was a real-device blanking path.
                if (noMediaSinceElapsed == 0L) {
                    noMediaSinceElapsed = nowElapsed
                    AodLog.log(this@OverlayService, "overlay transient no-media poll, keeping lyrics")
                }
            } else {
                // Sustained no media: overlay inactive/empty, no
                // placeholder text over other apps.
                noMediaSinceElapsed = 0L
                anchorPlaying = false
                sharedPlaying = false; sharedAnchorSpeed = 0f
                nowTitle = ""; nowArtist = ""; nowAlbum = ""; nowPackage = ""
                nowDurationMs = 0L; currentKey = ""; providerName = ""
                lyricsView.statusText = ""
                lyricsView.lines = emptyList()
                sharedLines = emptyList()
                lyricsView.playing = false
                updateOverlayShouldShow()
                publishLyricsState()
            }
            updateFrameLoop()
            handler.postDelayed(this, 500)
        }
    }

}
