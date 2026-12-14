package com.iqbalrifai.minilyrics

/**
 * Pure power/lock state machine for the AOD activity.
 *
 * Required sequence:
 *  unlocked --screen off--> AOD may launch
 *  AOD showing --power/screen off--> dismiss AOD and suppress relaunch
 *  wake --> lockscreen only (wake-to-lockscreen must not relaunch AOD)
 *  unlock (USER_PRESENT / screen-on unlocked), or a later screen-off
 *  that starts from the unlocked state, clears the suppression.
 *
 * In particular, screen-off from the lockscreen after a power-dismiss
 * does not re-arm AOD. That was the loop: AOD -> power -> lockscreen
 * -> power -> AOD -> power ...
 */
class AodPowerGate {
    enum class ScreenOffDecision {
        /** AOD was showing: this power press dismisses it. */
        DISMISS_AOD,
        /** Suppressed by an earlier power-dismiss; stay dark/locked. */
        SUPPRESS_POWER_DISMISSED,
        /** Caller may run its normal AOD launch gates. */
        LAUNCH_CANDIDATE
    }

    /** True only while the device is known to be unlocked. */
    var wasUnlocked = true
        private set

    /** AOD was dismissed by power and must not auto-relaunch yet. */
    var powerDismissed = false
        private set

    /** Tap/close-button dismissal for the current lock session. */
    var dismissedThisLock = false

    fun restore(wasUnlocked: Boolean, powerDismissed: Boolean,
                dismissedThisLock: Boolean) {
        this.wasUnlocked = wasUnlocked
        this.powerDismissed = powerDismissed
        this.dismissedThisLock = dismissedThisLock
    }

    /** Service (re)start observation; locked preserves suppression. */
    fun noteInitialState(locked: Boolean) {
        if (!locked) onUserPresent() else wasUnlocked = false
    }

    fun onUserPresent() {
        wasUnlocked = true
        powerDismissed = false
        dismissedThisLock = false
    }

    /**
     * Returns true when wake-to-lockscreen relaunch is allowed by the
     * power gate. A power-dismissed AOD stays suppressed across wake;
     * only unlock clears it here.
     */
    fun onScreenOn(locked: Boolean): Boolean {
        if (!locked) {
            onUserPresent()
            return false
        }
        wasUnlocked = false
        return !powerDismissed
    }

    fun onScreenOff(aodShowing: Boolean): ScreenOffDecision {
        if (aodShowing) {
            markPowerDismissed()
            return ScreenOffDecision.DISMISS_AOD
        }
        val fromUnlocked = wasUnlocked
        wasUnlocked = false
        if (fromUnlocked) {
            // Explicitly locking again from the unlocked state is a
            // clear condition, even if an old suppression survived.
            powerDismissed = false
            dismissedThisLock = false
            return ScreenOffDecision.LAUNCH_CANDIDATE
        }
        if (powerDismissed)
            return ScreenOffDecision.SUPPRESS_POWER_DISMISSED
        return ScreenOffDecision.LAUNCH_CANDIDATE
    }

    /**
     * The activity can pause/close before the SCREEN_OFF receiver is
     * delivered. Recording the dismissal there too prevents that
     * receiver from seeing "AOD not showing + was unlocked" and
     * immediately relaunching AOD (the other half of the loop).
     */
    fun markPowerDismissed() {
        powerDismissed = true
        dismissedThisLock = true
        wasUnlocked = false
    }

    fun markDismissed() {
        dismissedThisLock = true
    }
}

/**
 * Pure playback gate for auto-AOD (user rule, 2026-12-14): automatic
 * AOD may only launch while a media player is actually playing, and
 * an auto-launched AOD closes itself only when the player/session is
 * gone entirely. Pausing keeps the AOD up so the user can resume or
 * seek from it. A remembered track title alone never launches AOD.
 *
 * State values mirror android.media.session.PlaybackState so this
 * stays unit-testable on the plain JVM.
 */
object AodPlaybackGate {
    const val STATE_NONE = 0
    const val STATE_STOPPED = 1
    const val STATE_PAUSED = 2
    const val STATE_PLAYING = 3
    const val STATE_BUFFERING = 6
    const val STATE_ERROR = 7
    const val STATE_CONNECTING = 8

    /** Playing, or on its way to playing (buffering/connecting after
     *  a track change must not miss the lock-screen launch). */
    fun isActivelyPlaying(states: List<Int>): Boolean = states.any {
        it == STATE_PLAYING || it == STATE_BUFFERING ||
            it == STATE_CONNECTING
    }

    /** A player still exists: playing/buffering, or paused (the user
     *  may resume from the AOD). Stopped/none/error-only sessions and
     *  an empty session list mean the player is gone. */
    fun playerPresent(states: List<Int>): Boolean = states.any {
        it == STATE_PLAYING || it == STATE_BUFFERING ||
            it == STATE_CONNECTING || it == STATE_PAUSED
    }

    /**
     * Auto-launch decision. [states] is the live MediaSession state
     * list, or null when the live check was unavailable (no
     * notification-listener access); only then may the caller's
     * cached playing flag decide. A successful check that finds no
     * playing session always blocks launch, however fresh the cache
     * or remembered track title is.
     */
    fun shouldAutoLaunch(states: List<Int>?,
                         fallbackPlaying: Boolean): Boolean =
        if (states == null) fallbackPlaying
        else isActivelyPlaying(states)

    /** Close an auto-launched AOD only on a verified missing player;
     *  an unavailable check (null) never closes it. */
    fun shouldCloseForMissingPlayer(states: List<Int>?): Boolean =
        states != null && !playerPresent(states)
}
