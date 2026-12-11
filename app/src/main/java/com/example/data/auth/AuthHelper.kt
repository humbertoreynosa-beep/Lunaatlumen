package com.example.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val TAG = "Auth"

fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

sealed interface AuthResultState {
    data class Success(val user: FirebaseUser) : AuthResultState
    data object Cancelled : AuthResultState
    data class Error(val message: String) : AuthResultState
}

object GoogleSignInHelper {

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    private fun resolveFirebaseAuth(context: Context): FirebaseAuth? {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            Firebase.auth
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseAuth initialization unavailable", e)
            null
        }
    }

    internal fun resolveWebClientId(context: Context): String? {
        return try {
            context.getString(R.string.default_web_client_id).trim().takeIf { it.isNotEmpty() }
        } catch (e: Resources.NotFoundException) {
            Log.w(TAG, "default_web_client_id resource not generated; check google-services.json", e)
            null
        }
    }

    suspend fun attemptSilentSignIn(context: Context, auth: FirebaseAuth? = null): FirebaseUser? {
        val firebaseAuth = auth ?: resolveFirebaseAuth(context) ?: return null
        if (firebaseAuth.currentUser != null) return firebaseAuth.currentUser
        val serverClientId = resolveWebClientId(context) ?: return null
        val hostContext: Context = context.findActivity() ?: context
        return try {
            val option = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(serverClientId)
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val credentialManager = CredentialManager.create(hostContext)
            val result = credentialManager.getCredential(hostContext, request)
            handleCredential(result.credential, firebaseAuth)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Silent Google sign-in cancelled", e)
            null
        } catch (e: NoCredentialException) {
            Log.d(TAG, "No previously authorized Google credential for silent sign-in", e)
            null
        } catch (e: GetCredentialException) {
            Log.w(TAG, "Silent Google sign-in unavailable: ${e.type}", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Silent Google sign-in skipped", e)
            null
        }
    }

    suspend fun signInInteractive(
        context: Context,
        auth: FirebaseAuth? = null
    ): AuthResultState {
        val firebaseAuth = auth ?: resolveFirebaseAuth(context)
            ?: return AuthResultState.Error("Firebase Authentication is not initialized.")
        val serverClientId = resolveWebClientId(context)
            ?: return AuthResultState.Error(
                "Google Sign-In is not configured yet (missing default_web_client_id). Check google-services.json."
            )
        val hostContext: Context = context.findActivity() ?: context
        return try {
            val option = GetSignInWithGoogleOption.Builder(serverClientId)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val credentialManager = CredentialManager.create(hostContext)
            val result = credentialManager.getCredential(hostContext, request)
            val user = handleCredential(result.credential, firebaseAuth)
            if (user != null) {
                AuthResultState.Success(user)
            } else {
                AuthResultState.Error("Google ID token could not be verified with Firebase.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In dismissed or cancelled by user", e)
            AuthResultState.Cancelled
        } catch (e: CancellationException) {
            throw e
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google accounts / credentials available on device", e)
            AuthResultState.Error(
                "No Google account is available on this device. Add one in Android Settings or continue in Local Preview."
            )
        } catch (e: GetCredentialUnsupportedException) {
            Log.e(TAG, "Credential Manager is unsupported on this device", e)
            AuthResultState.Error(
                "Google Play Services Credential Manager is unavailable on this device."
            )
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(TAG, "Received an invalid Google ID token response", e)
            AuthResultState.Error("Received an invalid Google ID token. Please try again.")
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Google sign-in credential error (${e.type})", e)
            AuthResultState.Error(
                e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: e.localizedMessage
                    ?: "Google Sign-In failed (${e.type})."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected Google sign-in error", e)
            AuthResultState.Error(e.localizedMessage ?: "Authentication failed.")
        }
    }

    internal suspend fun handleCredential(
        credential: Credential,
        auth: FirebaseAuth
    ): FirebaseUser? {
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            val authResult = auth.signInWithCredential(firebaseCred).await()
            return authResult.user
        }
        Log.w(TAG, "Unexpected credential type: ${credential.type}")
        return null
    }

    suspend fun signOut(context: Context, auth: FirebaseAuth? = null) {
        withContext(NonCancellable) {
            (auth ?: resolveFirebaseAuth(context))?.signOut()
            try {
                CredentialManager.create(context.applicationContext)
                    .clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state", e)
            }
        }
    }
}
