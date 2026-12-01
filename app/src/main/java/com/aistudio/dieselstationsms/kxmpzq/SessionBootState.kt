package com.aistudio.dieselstationsms.kxmpzq

/**
 * Shared boot/session markers used by the activity and boot receiver.
 * Boot-count changes are authoritative; elapsedRealtime regression is a fallback for
 * devices that do not expose Settings.Global.BOOT_COUNT.
 */
internal object SessionBootState {
    const val AUTH_PREFS_NAME = "auth_prefs"
    const val KEY_LAST_BOOT_COUNT = "last_boot_count"
    const val KEY_REBOOT_CLEANUP_PENDING = "reboot_session_cleanup_pending"
    const val KEY_LAST_OBSERVED_ELAPSED_REALTIME = "last_observed_elapsed_realtime"

    fun shouldClearSession(
        previousBootCount: Int,
        currentBootCount: Int,
        rebootCleanupPending: Boolean,
        previousElapsedRealtime: Long,
        currentElapsedRealtime: Long
    ): Boolean {
        if (rebootCleanupPending) return true
        if (previousBootCount >= 0 && currentBootCount >= 0 && previousBootCount != currentBootCount) {
            return true
        }
        return previousElapsedRealtime >= 0L &&
            currentElapsedRealtime >= 0L &&
            currentElapsedRealtime < previousElapsedRealtime
    }
}
