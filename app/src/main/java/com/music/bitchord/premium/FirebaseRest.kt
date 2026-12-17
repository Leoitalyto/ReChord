package com.music.bitchord.premium

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.Http
import java.io.IOException
import java.security.MessageDigest
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** A Cloud Function answered with an error (as opposed to a network failure, which is an [IOException]). */
class CallableException(val status: String, message: String) : Exception(message)

/** The token service refused the saved sign-in: it is gone for good and needs a new one. */
class SessionRevokedException(message: String) : Exception(message)

/** Firebase sign-in result or refresh. */
data class FirebaseTokens(
    val idToken: String,
    val refreshToken: String,
    val uid: String,
    val expiresAtMs: Long,
    val email: String? = null,
    val name: String? = null,
)

/**
 * Firebase over plain HTTPS: Google sign-in exchange, token refresh and
 * Cloud Functions callables. No Firebase SDK, so nothing runs at startup
 * and nothing is added to the DEX besides this file.
 *
 * Every call blocks: run it on [kotlinx.coroutines.Dispatchers.IO].
 */
internal class FirebaseRest(private val context: Context) {

    private val projectId = BuildConfig.FIREBASE_PROJECT_ID
    private val apiKey = BuildConfig.FIREBASE_API_KEY

    val configured: Boolean
        get() = projectId.isNotBlank() && apiKey.isNotBlank() && BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    private val json = "application/json; charset=utf-8".toMediaType()

    /** An API key restricted to Android apps only answers requests that carry these. */
    private val androidHeaders: Map<String, String> by lazy {
        val sha1 = signingSha1()
        buildMap {
            put("X-Android-Package", context.packageName)
            if (sha1 != null) put("X-Android-Cert", sha1)
        }
    }

    fun signInWithGoogle(googleIdToken: String): FirebaseTokens {
        val body = JSONObject()
            .put("postBody", "id_token=$googleIdToken&providerId=google.com")
            .put("requestUri", "http://localhost")
            .put("returnIdpCredential", false)
            .put("returnSecureToken", true)
        val out = postJson("$IDENTITY/accounts:signInWithIdp?key=$apiKey", body, null)
        return FirebaseTokens(
            idToken = out.getString("idToken"),
            refreshToken = out.getString("refreshToken"),
            uid = out.getString("localId"),
            expiresAtMs = expiry(out.optString("expiresIn")),
            email = out.optString("email").takeIf { it.isNotBlank() },
            name = out.optString("displayName").takeIf { it.isNotBlank() },
        )
    }

    fun refresh(refreshToken: String): FirebaseTokens {
        val request = Request.Builder()
            .url("$SECURE_TOKEN/token?key=$apiKey")
            .post(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refreshToken).build())
            .apply { androidHeaders.forEach { (k, v) -> header(k, v) } }
            .build()
        Http.client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (response.code == 400) {
                // TOKEN_EXPIRED, USER_DISABLED, USER_NOT_FOUND, INVALID_REFRESH_TOKEN: none comes back.
                throw SessionRevokedException(errorMessage(text))
            }
            if (!response.isSuccessful) throw IOException("refresh ${response.code}")
            val out = JSONObject(text)
            return FirebaseTokens(
                idToken = out.getString("id_token"),
                refreshToken = out.getString("refresh_token"),
                uid = out.getString("user_id"),
                expiresAtMs = expiry(out.optString("expires_in")),
            )
        }
    }

    /** Calls the Cloud Function [name] and returns its `result`. */
    fun call(name: String, data: JSONObject, idToken: String?): JSONObject {
        val url = "https://$REGION-$projectId.cloudfunctions.net/$name"
        val request = Request.Builder()
            .url(url)
            .post(JSONObject().put("data", data).toString().toRequestBody(json))
            .apply { if (idToken != null) header("Authorization", "Bearer $idToken") }
            .build()
        Http.client.newCall(request).execute().use { response ->
            val text = response.body.string()
            val parsed = runCatching { JSONObject(text) }.getOrNull()
            val error = parsed?.optJSONObject("error")
            if (error != null) throw CallableException(error.optString("status"), error.optString("message"))
            if (!response.isSuccessful || parsed == null) throw IOException("$name ${response.code}")
            return parsed.optJSONObject("result") ?: JSONObject()
        }
    }

    private fun postJson(url: String, body: JSONObject, idToken: String?): JSONObject {
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(json))
            .apply {
                androidHeaders.forEach { (k, v) -> header(k, v) }
                if (idToken != null) header("Authorization", "Bearer $idToken")
            }
            .build()
        Http.client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                if (response.code in 400..499) throw CallableException("REJECTED", errorMessage(text))
                throw IOException("identity ${response.code}")
            }
            return JSONObject(text)
        }
    }

    private fun errorMessage(text: String): String =
        runCatching { JSONObject(text).getJSONObject("error").optString("message") }.getOrNull() ?: "error"

    private fun expiry(seconds: String): Long =
        System.currentTimeMillis() + ((seconds.toLongOrNull() ?: 3600L) - 60L).coerceAtLeast(60L) * 1000L

    @Suppress("DEPRECATION")
    private fun signingSha1(): String? = runCatching {
        val pm = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val cert = signatures?.firstOrNull()?.toByteArray() ?: return@runCatching null
        MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    companion object {
        /** Must match REGION in firebase/functions/src/index.ts. */
        const val REGION = "europe-west1"
        private const val IDENTITY = "https://identitytoolkit.googleapis.com/v1"
        private const val SECURE_TOKEN = "https://securetoken.googleapis.com/v1"
    }
}
