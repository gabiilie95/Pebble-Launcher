package com.ilieinc.harborlauncher.sync

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface AuthState {
    data object NotConfigured : AuthState

    data object SignedOut : AuthState

    data class SignedIn(val uid: String, val email: String?, val displayName: String?) : AuthState
}

/** Thin wrapper over Firebase Auth: email/password and Google sign-in via Credential Manager. */
class AuthManager(private val context: Context) {
    private val _state = MutableStateFlow<AuthState>(AuthState.NotConfigured)
    val state: StateFlow<AuthState> = _state

    fun start() {
        signingSha1 = readSigningSha1(context)
        if (!FirebaseConfig.ensureInitialized(context)) {
            _state.value = AuthState.NotConfigured
            return
        }
        val auth = FirebaseAuth.getInstance()
        _state.value = auth.currentUser.toState()
        auth.addAuthStateListener { _state.value = it.currentUser.toState() }
    }

    private fun FirebaseUser?.toState(): AuthState = if (this == null) AuthState.SignedOut else AuthState.SignedIn(uid, email, displayName)

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> = attempt {
        FirebaseAuth.getInstance().signInWithEmailAndPassword(email.trim(), password).await()
        Unit
    }

    suspend fun createAccount(email: String, password: String): Result<Unit> = attempt {
        FirebaseAuth.getInstance().createUserWithEmailAndPassword(email.trim(), password).await()
        Unit
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> = attempt {
        FirebaseAuth.getInstance().sendPasswordResetEmail(email.trim()).await()
        Unit
    }

    suspend fun signInWithGoogle(activity: Activity): Result<Unit> = attempt {
        check(FirebaseConfig.canUseGoogleSignIn) { "Google sign-in is not configured (webClientId is missing)." }
        // The "Sign in with Google" button flow: it lists every account on the device, lets the user add one, and
        // reports a Firebase/Cloud setup problem as such. GetGoogleIdOption (the one-tap sheet) answers both "no
        // accounts" and "this app's signing certificate is not registered" with the same NoCredentialException.
        val option = GetSignInWithGoogleOption.Builder(FirebaseConfig.webClientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        check(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Unexpected credential type returned by Google sign-in."
        }
        val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
        FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        Unit
    }

    fun signOut() {
        if (FirebaseConfig.isConfigured) FirebaseAuth.getInstance().signOut()
    }

    /**
     * Deletes the signed-in Firebase account itself. Firebase asks for a recent sign-in first; that failure
     * (ERROR_REQUIRES_RECENT_LOGIN) is explained by [describe].
     */
    suspend fun deleteAccount() {
        FirebaseAuth.getInstance().currentUser?.delete()?.await()
    }

    private suspend inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    companion object {
        /**
         * SHA-1 of the certificates this install is signed with, shown under Google sign-in errors: Google refuses a
         * token ("[16] Account reauth failed", "[10]", 28444) when none of them is registered for the app.
         */
        @Volatile
        private var signingSha1: List<String> = emptyList()

        private fun readSigningSha1(context: Context): List<String> = try {
            val pm = context.packageManager
            val certs = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                when {
                    info == null -> emptyArray()
                    info.hasMultipleSigners() -> info.apkContentsSigners
                    else -> info.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNATURES).signatures
            }
            certs.orEmpty().map { cert ->
                java.security.MessageDigest.getInstance("SHA-1").digest(cert.toByteArray())
                    .joinToString(":") { "%02X".format(it) }
            }.distinct()
        } catch (_: Exception) {
            emptyList()
        }

        /** A message fit for showing to the user, or null when the failure was the user backing out. */
        fun describe(error: Throwable): String? = when (error) {
            // A real back-out carries no code. Google also reports some failures after the account was picked as a
            // cancellation, such as "[16] Account reauth failed", which must not vanish silently.
            is GetCredentialCancellationException -> if (error.isUserBackOut()) {
                null
            } else {
                "Google sign-in did not finish. Try again, or sign in with email." + error.googleDetail()
            }

            is NoCredentialException ->
                "Google sign-in found no account it can use. Add a Google account in system Settings, or sign in with email." +
                    error.googleDetail()

            // Google Play services error 28444 / 10: the app's signing certificate (SHA-1) is not registered for
            // its package in the Firebase project, so Google refuses to hand out a token.
            is GetCredentialException -> if (error.isDeveloperConsoleError()) {
                "Google sign-in is not set up for this build of Harbor yet. Sign in with email for now." + error.googleDetail()
            } else {
                error.errorMessage?.toString() ?: "Google sign-in failed."
            }

            is FirebaseNetworkException -> "No network connection. Try again when you are online."

            is FirebaseAuthException -> when (error.errorCode) {
                "ERROR_INVALID_EMAIL" -> "That email address does not look right."

                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_NOT_FOUND" -> "Wrong email or password."

                "ERROR_EMAIL_ALREADY_IN_USE" -> "An account with that email already exists. Sign in instead."

                "ERROR_WEAK_PASSWORD" -> "Choose a stronger password (at least 6 characters)."

                "ERROR_USER_DISABLED" -> "This account has been disabled."

                "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Wait a moment and try again."

                "ERROR_REQUIRES_RECENT_LOGIN" ->
                    "For your security, sign out, sign in again, then delete your account. Your cloud data was already deleted."

                else -> error.message ?: "Sign-in failed."
            }

            is FirebaseFirestoreException -> when (error.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "The cloud rejected the request. Deploy firestore.rules from the project to your Firebase project."

                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                -> "Could not reach the cloud. Check your connection."

                else -> error.message ?: "Cloud error."
            }

            else -> error.message ?: error.javaClass.simpleName
        }

        /** Google's own reason, shown under Harbor's message so a sign-in problem can be told apart from the others. */
        private fun GetCredentialException.googleDetail(): String = errorMessage?.toString()?.takeIf { it.isNotBlank() }?.let { "\n\n(Google: $it)" }.orEmpty()

        private fun GetCredentialException.isUserBackOut(): Boolean {
            val text = errorMessage?.toString().orEmpty()
            return !Regex("""\[\d+]""").containsMatchIn(text)
        }

        private fun GetCredentialException.isDeveloperConsoleError(): Boolean {
            val text = errorMessage?.toString().orEmpty()
            return "28444" in text || "Developer console" in text || "[10]" in text
        }
    }
}
