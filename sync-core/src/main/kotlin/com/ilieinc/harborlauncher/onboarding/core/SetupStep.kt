package com.ilieinc.harborlauncher.onboarding.core

/** [Harbor] The optional sync and import paths share one stage in the phone setup progress bar. */
enum class SetupStep(val stage: Int) {
    WELCOME(0),
    DEFAULT_HOME(1),
    CHOOSE(2),
    SIGN_IN(2),
    GROUP(2),
    LAYOUT(2),
    IMPORT(2),
    DONE(3),
    ;

    // Back must not return to a completed prompt, or repeat a sync just to navigate away.
    fun canRevisit(defaultHome: Boolean, signedIn: Boolean, hasGroup: Boolean): Boolean = when (this) {
        DEFAULT_HOME -> !defaultHome
        SIGN_IN -> !signedIn
        GROUP -> signedIn && !hasGroup
        LAYOUT -> false
        else -> true
    }

    companion object {
        fun syncEntry(signedIn: Boolean, hasGroup: Boolean): SetupStep = when {
            !signedIn -> SIGN_IN
            !hasGroup -> GROUP
            else -> LAYOUT
        }

        // A new group can still be populated from screenshots. Avoid offering this over a restored layout.
        fun afterSync(synced: Boolean, hasOtherDevices: Boolean): SetupStep = if (synced && !hasOtherDevices) IMPORT else DONE
    }
}
