package com.ilieinc.harborlauncher.tv.sync

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.ilieinc.harborlauncher.tv.BuildConfig
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Firebase from build-time values, like the phone app (`FirebaseConfig` there): no google-services plugin, and
 * with nothing configured Harbor for TV works as a plain launcher.
 */
object TvFirebase {
    val isConfigured: Boolean
        get() = BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_APP_ID.isNotBlank() &&
            BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()

    val canUseGoogleSignIn: Boolean get() = isConfigured && BuildConfig.FIREBASE_WEB_CLIENT_ID.isNotBlank()

    val webClientId: String get() = BuildConfig.FIREBASE_WEB_CLIENT_ID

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

/** Suspends until a Google Play services [Task] completes. */
internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        val error = task.exception
        when {
            error != null -> continuation.resumeWithException(error)
            task.isCanceled -> continuation.cancel()
            else -> continuation.resume(task.result)
        }
    }
}
