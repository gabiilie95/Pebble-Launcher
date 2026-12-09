package com.ilieinc.harborlauncher.sync

import android.content.Context
import com.android.launcher3.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

/**
 * Firebase is configured from build-time values (firebase.properties) instead of the google-services
 * plugin. With nothing configured the launcher works normally and cloud sync reports "not set up".
 */
object FirebaseConfig {
    val isConfigured: Boolean
        get() = BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_APP_ID.isNotBlank() &&
            BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()

    val canUseGoogleSignIn: Boolean
        get() = isConfigured && BuildConfig.FIREBASE_WEB_CLIENT_ID.isNotBlank()

    val webClientId: String get() = BuildConfig.FIREBASE_WEB_CLIENT_ID

    /** Initialises the default FirebaseApp once. Returns false (and does nothing) when not configured. */
    @Synchronized
    fun ensureInitialized(context: Context): Boolean {
        if (!isConfigured) return false
        if (FirebaseApp.getApps(context).isEmpty()) {
            val options = FirebaseOptions.Builder()
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                .build()
            FirebaseApp.initializeApp(context.applicationContext, options)
        }
        return true
    }
}
