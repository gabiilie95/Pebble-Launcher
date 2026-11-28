package app.lawnchair.sync

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Sign-in providers that Firebase runs as a browser-based OAuth flow, with no extra SDK. */
enum class OAuthSignIn(val providerId: String, val label: String) {
    GITHUB("github.com", "GitHub"),
    MICROSOFT("microsoft.com", "Microsoft"),
    APPLE("apple.com", "Apple"),
    ;

    companion object {
        fun fromProviderId(id: String?): OAuthSignIn? = entries.firstOrNull { it.providerId == id }
    }
}

/**
 * An OAuth sign-in that failed because an account with the same email already exists under another
 * sign-in method. After the user signs in that other way, [AuthManager.linkPending] adds this provider
 * to the account. [credential] is Firebase's ready-made credential; when it is missing or has expired,
 * linking runs the provider's flow again.
 */
data class PendingLink(val provider: OAuthSignIn, val email: String?, val credential: AuthCredential?)

sealed interface AuthState {
    data object NotConfigured : AuthState

    data object SignedOut : AuthState

    data class SignedIn(val uid: String, val email: String?, val displayName: String?) : AuthState
}

/**
 * Thin wrapper over Firebase Auth: email/password, Google sign-in via Credential Manager, and GitHub,
 * Microsoft and Apple via Firebase's built-in OAuth providers.
 */
class AuthManager(private val context: Context) {
    private val _state = MutableStateFlow<AuthState>(AuthState.NotConfigured)
    val state: StateFlow<AuthState> = _state

    private val _pendingLink = MutableStateFlow<PendingLink?>(null)
    val pendingLink: StateFlow<PendingLink?> = _pendingLink

    fun start() {
        if (!FirebaseConfig.ensureInitialized(context)) {
            _state.value = AuthState.NotConfigured
            return
        }
        val auth = FirebaseAuth.getInstance()
        _state.value = auth.currentUser.toState()
        auth.addAuthStateListener { _state.value = it.currentUser.toState() }
        // An OAuth flow that was still in the browser when the process died finishes here. A success
        // shows up through the auth state listener; only a collision needs remembering.
        auth.pendingAuthResult?.addOnFailureListener { rememberCollision(it, fallback = null) }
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
        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(FirebaseConfig.webClientId)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        check(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Unexpected credential type returned by Google sign-in."
        }
        val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
        FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        Unit
    }

    suspend fun signInWithProvider(activity: Activity, provider: OAuthSignIn): Result<Unit> = attempt {
        try {
            FirebaseAuth.getInstance().startActivityForSignInWithProvider(activity, oauthProvider(provider)).await()
        } catch (e: FirebaseAuthException) {
            rememberCollision(e, fallback = provider)
            throw e
        }
        Unit
    }

    /** Adds the provider from [pendingLink] to the signed-in account. */
    suspend fun linkPending(activity: Activity): Result<Unit> = attempt {
        val link = _pendingLink.value ?: return@attempt
        val user = checkNotNull(FirebaseAuth.getInstance().currentUser) { "Sign in first." }
        val credential = link.credential
        if (credential == null) {
            user.startActivityForLinkWithProvider(activity, oauthProvider(link.provider, link.email)).await()
        } else {
            try {
                user.linkWithCredential(credential).await()
            } catch (e: FirebaseAuthInvalidCredentialsException) {
                // The credential from the failed sign-in has expired: ask the provider again.
                user.startActivityForLinkWithProvider(activity, oauthProvider(link.provider, link.email)).await()
            }
        }
        _pendingLink.value = null
    }

    fun dismissPendingLink() {
        _pendingLink.value = null
    }

    fun signOut() {
        _pendingLink.value = null
        if (FirebaseConfig.isConfigured) FirebaseAuth.getInstance().signOut()
    }

    private fun rememberCollision(error: Exception, fallback: OAuthSignIn?) {
        if (error !is FirebaseAuthUserCollisionException || error.errorCode != ACCOUNT_EXISTS) return
        val credential = error.updatedCredential
        val provider = OAuthSignIn.fromProviderId(credential?.provider) ?: fallback ?: return
        _pendingLink.value = PendingLink(provider, error.email, credential)
    }

    private fun oauthProvider(provider: OAuthSignIn, emailHint: String? = null): OAuthProvider {
        val builder = OAuthProvider.newBuilder(provider.providerId)
        when (provider) {
            OAuthSignIn.GITHUB -> builder.setScopes(listOf("user:email"))

            // Let the user pick between work and personal Microsoft accounts instead of reusing a session.
            OAuthSignIn.MICROSOFT -> builder.addCustomParameter("prompt", "select_account")

            OAuthSignIn.APPLE -> builder.setScopes(listOf("email", "name"))
        }
        if (emailHint != null && provider != OAuthSignIn.APPLE) builder.addCustomParameter("login_hint", emailHint)
        return builder.build()
    }

    private suspend inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    companion object {
        private const val ACCOUNT_EXISTS = "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL"

        /**
         * A message fit for showing to the user, or null when the failure was the user backing out or
         * the screen explains it itself (an existing account to link, see [pendingLink]).
         */
        fun describe(error: Throwable): String? = when (error) {
            is GetCredentialCancellationException -> null

            is NoCredentialException -> "No Google account is available on this device."

            is FirebaseNetworkException -> "No network connection. Try again when you are online."

            is FirebaseAuthException -> when (error.errorCode) {
                ACCOUNT_EXISTS, "ERROR_WEB_CONTEXT_CANCELED" -> null

                "ERROR_OPERATION_NOT_ALLOWED" ->
                    "This sign-in method is turned off. Enable it in the Firebase console under Authentication > Sign-in method."

                "ERROR_WEB_CONTEXT_ALREADY_PRESENTED" -> "A sign-in is already open. Finish or close it first."

                "ERROR_CREDENTIAL_ALREADY_IN_USE" ->
                    "That account already has its own Harbor sign-in, so it cannot be added to this one."

                "ERROR_PROVIDER_ALREADY_LINKED" -> "This account already has a sign-in from that provider."

                "ERROR_INVALID_EMAIL" -> "That email address does not look right."

                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_NOT_FOUND" -> "Wrong email or password."

                "ERROR_EMAIL_ALREADY_IN_USE" -> "An account with that email already exists. Sign in instead."

                "ERROR_WEAK_PASSWORD" -> "Choose a stronger password (at least 6 characters)."

                "ERROR_USER_DISABLED" -> "This account has been disabled."

                "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Wait a moment and try again."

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
    }
}
