package com.ilieinc.harborlauncher.sync.core

/** What the status header at the top of the Cloud sync screen says. */
enum class SyncStatus {
    /** Firebase is not set up in this build. */
    NOT_CONFIGURED,
    SIGNED_OUT,

    /** Signed in, account not loaded yet. */
    LOADING,

    /** Signed in but this device is in no group. */
    NO_GROUP,

    /** The user switched sync off on this device. */
    PAUSED,
    SYNCING,

    /** The first sync is waiting for "use the group's layout or keep this one". */
    NEEDS_CHOICE,

    /** A newer layout is waiting to be applied. */
    UPDATE_READY,
    ERROR,
    UP_TO_DATE,

    /** In a group, nothing has been synced yet. */
    NOT_SYNCED_YET,
    ;

    companion object {
        /** Highest priority first: an answer the user owes beats an error, an error beats "up to date". */
        fun of(
            configured: Boolean,
            signedIn: Boolean,
            accountLoaded: Boolean,
            inGroup: Boolean,
            enabled: Boolean,
            busy: Boolean,
            needsChoice: Boolean,
            updateReady: Boolean,
            hasError: Boolean,
            lastSyncedAtMs: Long,
        ): SyncStatus = when {
            !configured -> NOT_CONFIGURED
            !signedIn -> SIGNED_OUT
            !accountLoaded -> if (hasError) ERROR else LOADING
            !inGroup -> NO_GROUP
            !enabled -> PAUSED
            needsChoice -> NEEDS_CHOICE
            busy -> SYNCING
            hasError -> ERROR
            updateReady -> UPDATE_READY
            lastSyncedAtMs > 0 -> UP_TO_DATE
            else -> NOT_SYNCED_YET
        }
    }
}
