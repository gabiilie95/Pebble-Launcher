@file:Suppress("DEPRECATION") // Google Sign-In fallback for TVs without Credential Manager support.

package com.ilieinc.harborlauncher.tv.sync

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface TvAuthState {
    data object NotConfigured : TvAuthState

    data object SignedOut : TvAuthState

    data class SignedIn(val uid: String, val email: String?) : TvAuthState
}

/** The same account as the phone app: Google first, email and password as the fallback. */
class TvAuth(private val context: Context) {
    private val _state = MutableStateFlow<TvAuthState>(TvAuthState.NotConfigured)
    val state: StateFlow<TvAuthState> = _state

    fun start() {
        if (!TvFirebase.ensureInitialized(context)) return
        val auth = FirebaseAuth.getInstance()
        _state.value = auth.currentUser.toState()
        auth.addAuthStateListener { _state.value = it.currentUser.toState() }
    }

    private fun FirebaseUser?.toState(): TvAuthState = if (this == null) TvAuthState.SignedOut else TvAuthState.SignedIn(uid, email)

    // TV Credential Manager support starts with Android 14 and Play services 2026W30.
    private fun supportsTvCredentials() = Build.VERSION.SDK_INT >= 34 &&
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context, 263000000) == ConnectionResult.SUCCESS

    private fun googleClient() = GoogleSignIn.getClient(
        context,
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(TvFirebase.webClientId)
            .requestEmail()
            .build(),
    )

    suspend fun signInWithGoogle(activity: Activity, launchChooser: (Intent) -> Unit): Result<Unit> = attempt {
        check(TvFirebase.canUseGoogleSignIn) { "Google sign-in is not set up in this build." }
        if (!supportsTvCredentials()) return@attempt launchChooser(googleClient().signInIntent)
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(TvFirebase.webClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (e: GetCredentialCancellationException) {
            throw e
        } catch (_: GetCredentialException) {
            return@attempt launchChooser(googleClient().signInIntent)
        }
        check(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Unexpected credential type returned by Google sign-in."
        }
        completeGoogle(GoogleIdTokenCredential.createFrom(credential.data).idToken)
    }

    suspend fun finishChooser(data: Intent): Result<Unit> = attempt {
        val account = GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
        completeGoogle(checkNotNull(account.idToken) { "Google did not return an ID token. Check the OAuth configuration." })
    }

    private suspend fun completeGoogle(idToken: String) {
        FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
    }

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> = attempt {
        FirebaseAuth.getInstance().signInWithEmailAndPassword(email.trim(), password).await()
        Unit
    }

    suspend fun createAccount(email: String, password: String): Result<Unit> = attempt {
        FirebaseAuth.getInstance().createUserWithEmailAndPassword(email.trim(), password).await()
        Unit
    }

    suspend fun signOut() {
        if (TvFirebase.isConfigured) FirebaseAuth.getInstance().signOut()
        if (TvFirebase.canUseGoogleSignIn) {
            googleClient().signOut()
            if (supportsTvCredentials()) runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
        }
    }

    private suspend inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    companion object {
        /** A message for the user, or null when they backed out. */
        fun describe(error: Throwable): String? = when (error) {
            is GetCredentialCancellationException -> null

            is ApiException -> when (error.statusCode) {
                GoogleSignInStatusCodes.SIGN_IN_CANCELLED, 16 -> null
                10 -> "Google sign-in is not configured for this app’s package and signing key (10)."
                7 -> "Google could not connect. Check the TV’s internet connection."
                else -> "Google sign-in failed (${error.statusCode}). Check Google Play services or use email."
            }

            is NoCredentialException -> "No Google account on this TV can sign in. Add one in the TV's settings, or use email."

            is GetCredentialException -> error.errorMessage?.toString() ?: "Google sign-in failed. Try email instead."

            is FirebaseNetworkException -> "No network connection. Try again when you are online."

            is FirebaseAuthException -> when (error.errorCode) {
                "ERROR_INVALID_EMAIL" -> "That email address does not look right."
                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_NOT_FOUND" -> "Wrong email or password."
                "ERROR_EMAIL_ALREADY_IN_USE" -> "An account with that email already exists. Sign in instead."
                "ERROR_WEAK_PASSWORD" -> "Choose a stronger password (at least 6 characters)."
                else -> error.message ?: "Sign-in failed."
            }

            else -> error.message ?: error.javaClass.simpleName
        }
    }
}
