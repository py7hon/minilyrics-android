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
