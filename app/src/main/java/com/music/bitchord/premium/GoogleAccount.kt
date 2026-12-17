package com.music.bitchord.premium

import android.app.Activity
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.music.bitchord.data.DebugLog as Log

/** Google sign-in through Credential Manager: the system account picker, no WebView. */
internal object GoogleAccount {

    sealed interface Result {
        data class Token(val idToken: String) : Result
        data object Cancelled : Result
        data object NoAccount : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun requestIdToken(activity: Activity, serverClientId: String): Result = try {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId).build())
            .build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            Result.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
        } else {
            Result.Failed("unexpected credential ${credential.type}")
        }
    } catch (_: GetCredentialCancellationException) {
        Result.Cancelled
    } catch (_: NoCredentialException) {
        Result.NoAccount
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Log.w("Premium", "Google sign-in failed: ${e.javaClass.simpleName} ${e.message}")
        Result.Failed(e.message ?: e.javaClass.simpleName)
    }

    suspend fun clear(activity: Activity) {
        runCatching { CredentialManager.create(activity).clearCredentialState(ClearCredentialStateRequest()) }
    }
}
