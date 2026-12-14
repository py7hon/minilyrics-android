package com.iqbalrifai.minilyrics

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.app.ActivityOptions
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persisted diagnostic events, tagged by category for the Debug log. */
object AodLog {
    val CATEGORIES = listOf("All", "Overlay", "AOD", "Provider", "Font", "System")

    /** Category of a stored line (explicit tag or keyword heuristic
     *  for lines written before tagging existed). */
    fun categoryOf(line: String): String {
        val tag = Regex("""^\d{2}:\d{2}:\d{2} \[(\w+)]""")
            .find(line)?.groupValues?.get(1)
        if (tag in CATEGORIES) return tag!!
        val m = line.lowercase()
        return when {
            "provider" in m || "fetch" in m -> "Provider"
            "font" in m || "css2" in m || "katalog" in m ||
                "catalog" in m -> "Font"
            "overlay" in m -> "Overlay"
            "aod" in m || "screen_" in m || "user_present" in m ||
                "fsi" in m || "dream" in m || "screensaver" in m ||
                "seek" in m -> "AOD"
            else -> "System"
        }
    }
    /** Enable-log toggle from the Debug page (persisted, default on). */
    fun isEnabled(ctx: Context): Boolean = try {
        ctx.getSharedPreferences("minilyrics", Context.MODE_PRIVATE)
            .getBoolean("log_enabled", true)
    } catch (e: Exception) { true }
    fun log(ctx: Context, msg: String) {
        if (!isEnabled(ctx)) return // toggle off: no log writes at all
        try {
            val p = ctx.getSharedPreferences("aod_diag", Context.MODE_PRIVATE)
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val tagged = if (msg.startsWith("[")) msg
                else "[${categoryOf(msg)}] $msg"
            val old = p.getString("log", "") ?: ""
            val lines = (old.split("\n").filter { it.isNotBlank() } +
                "$time $tagged").takeLast(120)
            p.edit().putString("log", lines.joinToString("\n")).apply()
        } catch (e: Exception) { /* diagnostics best effort */ }
    }
    fun clear(ctx: Context) {
        try {
            ctx.getSharedPreferences("aod_diag", Context.MODE_PRIVATE)
                .edit().remove("log").apply()
        } catch (e: Exception) { /* diagnostics best effort */ }
    }
    fun read(ctx: Context, category: String = "All"): String = try {
        val all = ctx.getSharedPreferences("aod_diag", Context.MODE_PRIVATE)
            .getString("log", "") ?: ""
        if (category == "All") all
        else all.split("\n").filter { it.isNotBlank() &&
            categoryOf(it) == category }.joinToString("\n")
    } catch (e: Exception) { "" }
}

/**
 * AOD launch trigger (behavior-based, implemented from scratch).
 *
 * v1.5 failure modes fixed here:
 *  - aod_auto defaulted OFF, so locking did nothing for most users.
 *  - Launch relied solely on a full-screen-intent notification, which
 *    Android 14+ silently downgrades unless the user granted it manually.
 *    Now: direct startActivity first (SYSTEM_ALERT_WINDOW holders have a
 *    background-activity-launch exemption), FSI notification as fallback.
 *  - Playback gate (user rule, 2026-12-14): auto-AOD launches only
 *    while a media player is actually playing (live MediaSession
 *    check, buffering/connecting counts). A paused/stopped/absent
 *    player never launches it; a remembered track title is not
 *    enough. Lyrics may still be loading — AOD shows
 *    placeholder/searching then. An auto-launched AOD closes itself
 *    only when the player/session disappears entirely; pausing
 *    keeps it up (see AodPlaybackGate + AodActivity).
 *  - Receiver lived only in OverlayService. Now registered in BOTH
 *    OverlayService and MediaListener (NotificationListenerService), with
 *    event deduplication so the double registration cannot double-launch
 *    or immediately close the AOD it just opened.
 */
object AodTrigger {
    // Power/lock state machine (see AodPowerGate): AOD + power press
    // dismisses AOD and suppresses auto-relaunch across the next wake
    // (lockscreen only) and across screen-off from that lockscreen.
    // Suppression clears only on unlock or screen-off from unlocked.
    // Persisted so a process restart cannot resurrect the loop.
    private val gate = AodPowerGate()
    private var gateLoaded = false
    @Volatile var lastTrackElapsed = 0L
    @Volatile var lastTrackTitle = ""
    private var lastEventAction = ""
    private var lastEventElapsed = 0L
    private var lastLaunchElapsed = 0L
    @Volatile private var screenOn = true
    private val handler = Handler(Looper.getMainLooper())
    private var launchGeneration = 0

    @Synchronized
    private fun ensureGateLoaded(ctx: Context) {
        if (gateLoaded) return
        gateLoaded = true
        try {
            val p = ctx.getSharedPreferences("aod_diag", Context.MODE_PRIVATE)
            if (p.contains("power_gate_dismissed")) gate.restore(
                p.getBoolean("power_gate_unlocked", true),
                p.getBoolean("power_gate_dismissed", false),
                p.getBoolean("power_gate_tap_dismissed", false))
        } catch (e: Exception) { /* in-memory gate still applies */ }
    }

    @Synchronized
    private fun saveGate(ctx: Context) {
        try {
            ctx.getSharedPreferences("aod_diag", Context.MODE_PRIVATE).edit()
                .putBoolean("power_gate_unlocked", gate.wasUnlocked)
                .putBoolean("power_gate_dismissed", gate.powerDismissed)
                .putBoolean("power_gate_tap_dismissed", gate.dismissedThisLock)
                .apply()
        } catch (e: Exception) { /* best effort */ }
    }

    @Synchronized
    fun noteInitialLockState(ctx: Context, locked: Boolean) {
        ensureGateLoaded(ctx)
        gate.noteInitialState(locked)
        saveGate(ctx)
    }

    private fun cancelFsi(ctx: Context) {
        try {
            ctx.getSystemService(NotificationManager::class.java)?.cancel(2)
        } catch (e: Exception) { /* best effort */ }
    }

    fun noteTrack(playing: Boolean, title: String) {
        if (title.isNotBlank()) lastTrackTitle = title
        if (playing) lastTrackElapsed = SystemClock.elapsedRealtime()
    }

    /**
     * Live MediaSession playback states, or null when the check is
     * unavailable (notification-listener access not granted). An
     * empty list is a verified "no player at all", not an error —
     * callers must not fall back to cached state for it.
     */
    fun liveSessionStates(ctx: Context): List<Int>? = try {
        val msm = ctx.getSystemService(
            android.media.session.MediaSessionManager::class.java)
        msm.getActiveSessions(
            android.content.ComponentName(ctx, MediaListener::class.java))
            .map { it.playbackState?.state ?: AodPlaybackGate.STATE_NONE }
    } catch (e: Exception) { null }

    /** Strict auto-AOD gate: something is playing right now. */
    fun activelyPlaying(ctx: Context): Boolean =
        OverlayService.manualPlaying ||
            AodPlaybackGate.shouldAutoLaunch(liveSessionStates(ctx),
                OverlayService.sharedPlaying || LyricsState.playing)

    @Synchronized
    fun markDismissed(ctx: Context) {
        launchGeneration++ // cancel any pending notification fallback
        ensureGateLoaded(ctx)
        gate.markDismissed(); saveGate(ctx)
        cancelFsi(ctx)
        AodLog.log(ctx, L.logAodDismissed)
    }

    /**
     * AodActivity's power-off pause can run before the SCREEN_OFF
     * receiver. Record the dismissal immediately so that receiver
     * cannot mistake it for locking from the unlocked state and
     * relaunch AOD in a loop.
     */
    @Synchronized
    fun markPowerDismissed(ctx: Context, source: String) {
        launchGeneration++ // cancel any pending notification fallback
        ensureGateLoaded(ctx)
        gate.markPowerDismissed(); saveGate(ctx)
        cancelFsi(ctx)
        AodLog.log(ctx, "AOD power-dismissed ($source): auto-relaunch " +
            "suppressed until unlock or lock from unlocked")
    }

    @Synchronized
    fun onEvent(ctx: Context, action: String) {
        val now = SystemClock.elapsedRealtime()
        // Dedupe: same broadcast delivered to both services.
        if (action == lastEventAction && now - lastEventElapsed < 1000L) return
        lastEventAction = action; lastEventElapsed = now
        // Cars have no AOD/lock screen: never auto-launch fullscreen
        // lyrics from screen events in car mode. Manual fullscreen and
        // the floating overlay are the car surfaces.
        if (Responsive.isCar(ctx)) return
        ensureGateLoaded(ctx)
        val prefs = Prefs(ctx)
        val km = ctx.getSystemService(KeyguardManager::class.java)
        val locked = km?.isKeyguardLocked ?: true
        when (action) {
            Intent.ACTION_USER_PRESENT -> {
                gate.onUserPresent(); saveGate(ctx); screenOn = true
                cancelFsi(ctx)
                AodLog.log(ctx, "USER_PRESENT (unlock): power suppression cleared")
            }
            Intent.ACTION_SCREEN_ON -> {
                screenOn = true
                val wakeRelaunchAllowed = gate.onScreenOn(locked)
                saveGate(ctx)
                AodLog.log(ctx, "SCREEN_ON locked=$locked showing=${AodActivity.showing} " +
                    "resumed=${AodActivity.resumedFlag} showOnWake=${prefs.aodShowOnWake} " +
                    "powerDismissed=${gate.powerDismissed} dismissed=${gate.dismissedThisLock}")
                if (!wakeRelaunchAllowed && locked) {
                    // Power press during AOD dismissed it; this wake is
                    // the lockscreen only. Keep the suppression: it is
                    // NOT re-armed here, so screen-off from this
                    // lockscreen cannot relaunch AOD either. Only
                    // unlock / locking from unlocked clears it.
                    cancelFsi(ctx)
                    if (AodActivity.showing) AodActivity.closeFromService()
                    AodLog.log(ctx, "-> SCREEN_ON after power-dismiss: " +
                        "lockscreen only, suppression kept until unlock")
                    return
                }
                if (locked && AodActivity.showing && !AodActivity.resumedFlag &&
                    (!prefs.aodAuto || !prefs.aodShowOnWake || gate.dismissedThisLock)) {
                    // Stale AOD created behind keyguard must not trap the
                    // wake in a black/AOD loop: reveal the lockscreen.
                    cancelFsi(ctx)
                    AodActivity.closeFromService()
                    AodLog.log(ctx, "-> SCREEN_ON: stale AOD closed, lockscreen")
                    return
                }
                // User wants AOD visible when waking to lockscreen/notifications:
                // relaunch only if locked, music actually playing right
                // now, not dismissed, and AOD not actually resumed
                // (created-but-behind-keyguard counts). Paused/stopped/
                // absent player: stay on the lockscreen, no AOD.
                if (locked && prefs.aodAuto && prefs.aodShowOnWake &&
                    !gate.dismissedThisLock && !AodActivity.resumedFlag) {
                    val playing = activelyPlaying(ctx)
                    if (playing && now - lastLaunchElapsed >= 1000L) {
                        lastLaunchElapsed = now
                        AodLog.log(ctx, "-> SCREEN_ON locked: relaunch AOD " +
                            "playing=true")
                        val nm = ctx.getSystemService(NotificationManager::class.java)
                        val canFsi = Build.VERSION.SDK_INT < 34 ||
                            (nm?.canUseFullScreenIntent() ?: false)
                        launch(ctx, Settings.canDrawOverlays(ctx), canFsi)
                    } else if (!playing) {
                        AodLog.log(ctx, "SCREEN_ON locked " +
                            L.logCancelNotPlaying)
                    }
                }
            }
            Intent.ACTION_SCREEN_OFF -> {
                screenOn = false
                val wasUnlockedBeforeOff = gate.wasUnlocked
                when (gate.onScreenOff(AodActivity.showing)) {
                    AodPowerGate.ScreenOffDecision.DISMISS_AOD -> {
                        // Power press while AOD up: dismiss completely
                        // and suppress auto-relaunch until unlock or
                        // locking again from the unlocked state.
                        saveGate(ctx)
                        AodLog.log(ctx, L.logScreenOffCloseAod +
                            " (power-dismiss, next wake = lockscreen only)")
                        cancelFsi(ctx)
                        AodActivity.closeFromService()
                        return
                    }
                    AodPowerGate.ScreenOffDecision.SUPPRESS_POWER_DISMISSED -> {
                        saveGate(ctx)
                        cancelFsi(ctx)
                        AodLog.log(ctx, "SCREEN_OFF from lockscreen after " +
                            "power-dismiss: AOD suppressed (no loop)")
                        return
                    }
                    AodPowerGate.ScreenOffDecision.LAUNCH_CANDIDATE ->
                        saveGate(ctx)
                }
                val playing = activelyPlaying(ctx)
                val overlayOk = Settings.canDrawOverlays(ctx)
                val nm = ctx.getSystemService(NotificationManager::class.java)
                val canFsi = Build.VERSION.SDK_INT < 34 ||
                    (nm?.canUseFullScreenIntent() ?: false)
                AodLog.log(ctx, "SCREEN_OFF auto=${prefs.aodAuto} " +
                    "wasUnlocked=$wasUnlockedBeforeOff dismissed=${gate.dismissedThisLock} " +
                    "playing=$playing overlay=$overlayOk fsi=$canFsi")
                if (!prefs.aodAuto) {
                    AodLog.log(ctx, L.logCancelAutoOff); return
                }
                if (gate.dismissedThisLock) {
                    // Tap-dismissed this lock session; unlock or locking
                    // from the unlocked state clears it in the gate.
                    AodLog.log(ctx, L.logCancelDismissed); return
                }
                if (!playing) {
                    // Paused, stopped, or no player at all: locking the
                    // phone must not bring up AOD lyrics.
                    AodLog.log(ctx, L.logCancelNotPlaying); return
                }
                if (now - lastLaunchElapsed < 1000L) {
                    AodLog.log(ctx, L.logDebounce); return
                }
                lastLaunchElapsed = now
                launch(ctx, overlayOk, canFsi)
            }
        }
    }

    private fun launch(ctx: Context, overlayOk: Boolean, canFsi: Boolean) {
        // Hide floating overlay before AOD appears (no double lyrics,
        // no lock-screen flash); auto-clears if launch never lands.
        AmbientVisibility.expectAod()
        val generation = synchronized(this) { ++launchGeneration }
        // Own task (singleInstance + distinct taskAffinity): NEW_TASK
        // only. CLEAR_TOP previously pulled the Minilyrics task forward,
        // so closing AOD revealed settings/home instead of the last app.
        val intent = Intent(ctx, AodActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            // Marks this as an automatic launch: only these close
            // themselves when the player disappears. A manual AOD
            // opened from inside the app stays until the user closes it.
            .putExtra(AodActivity.EXTRA_AUTO_LAUNCH, true)
        AodLog.log(ctx, "AOD launch attempt overlay=$overlayOk fsi=$canFsi " +
            "screenOn=$screenOn showing=${AodActivity.showing} " +
            "resumed=${AodActivity.resumedFlag}")
        var directThrew = false
        try {
            // Primary: direct launch. Holding SYSTEM_ALERT_WINDOW grants a
            // background-activity-launch exemption on Android 10+.
            ctx.startActivity(intent)
            AodLog.log(ctx, L.logDirectLaunch(overlayOk) +
                " (awaiting resume confirmation)")
        } catch (e: Exception) {
            directThrew = true
            AodLog.log(ctx, L.logDirectLaunchFailed(
                "${e.javaClass.simpleName} ${e.message}"))
        }
        if (directThrew) {
            postFullScreenFallback(ctx, intent, canFsi, generation)
            return
        }
        // BAL blocks can be silent (no exception), but posting the FSI
        // notification unconditionally was worse: on wake Android often
        // demotes it to a heads-up/shade entry even though the direct
        // launch worked, so the user saw notifications instead of AOD.
        // Verify the activity actually resumed first; only a launch
        // that never lands gets the notification fallback.
        handler.postDelayed({
            synchronized(this) {
                if (generation != launchGeneration) return@postDelayed
            }
            ensureGateLoaded(ctx)
            when {
                AodActivity.resumedFlag -> {
                    cancelFsi(ctx)
                    AodLog.log(ctx, "AOD direct launch confirmed resumed; " +
                        "no notification posted")
                }
                gate.powerDismissed || gate.dismissedThisLock ->
                    AodLog.log(ctx, "AOD fallback skipped: dismissed/power-" +
                        "dismissed before resume")
                else -> {
                    AodLog.log(ctx, "AOD direct launch not resumed after " +
                        "900ms showing=${AodActivity.showing} " +
                        "screenOn=$screenOn; trying fallback")
                    postFullScreenFallback(ctx, intent, canFsi, generation)
                }
            }
        }, 900L)
    }

    private fun postFullScreenFallback(ctx: Context, intent: Intent,
                                       canFsi: Boolean, generation: Int) {
        synchronized(this) {
            if (generation != launchGeneration) return
        }
        if (!canFsi) {
            // Without the Android 14+ full-screen-intent grant this
            // would be an ordinary high-importance notification: it
            // opens the shade/heads-up instead of AOD. Never post it;
            // the user can grant it in AOD settings.
            AodLog.log(ctx, "AOD fallback skipped: full-screen intent " +
                "not granted (canUseFullScreenIntent=false); ordinary " +
                "notification not posted")
            return
        }
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            // Fresh channel id: importance of an existing channel cannot
            // be raised by the app if it was ever lowered.
            val channel = NotificationChannel(
                "lyrics_fsi_v2", L.aodChannelName,
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = L.aodChannelDesc
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(false); setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
            // Android 14 BAL hardening: creator opts in so the system
            // sending this PendingIntent may start the activity.
            val options = if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions
                            .MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
            } else null
            val full = PendingIntent.getActivity(ctx, 40, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE, options)
            val builder = Notification.Builder(ctx, "lyrics_fsi_v2")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(LyricsState.currentLine.ifBlank {
                    L.aodNotifTitle })
                .setContentText(L.aodNotifText)
                .setContentIntent(full)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOnlyAlertOnce(true).setAutoCancel(true)
                .setFullScreenIntent(full, true)
            nm.notify(2, builder.build())
            AodLog.log(ctx, L.logFsiPosted(true) +
                " (fallback only, direct launch did not resume)")
        } catch (e: Exception) {
            AodLog.log(ctx, L.logFsiFailed(e.javaClass.simpleName))
        }
    }

}

class AodScreenReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context?, i: Intent?) {
        if (c != null && i?.action != null) AodTrigger.onEvent(c, i.action!!)
    }
    companion object {
        fun filter() = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
    }
}
