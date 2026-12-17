package com.music.bitchord.premium

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.music.bitchord.BuildConfig
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.data.DebugLog as Log
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What the unlock sheet shows. */
data class PremiumUiState(
    val configured: Boolean = false,
    val email: String? = null,
    val status: PremiumStatus? = null,
    val admin: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

/**
 * Google sign-in, the 5 € PayPal unlock and the install register for the
 * Giradischi layout. Feeds [PremiumGate]; the decision itself is the
 * server's (firebase/functions), cached for [PremiumPolicy.OFFLINE_GRACE_MS].
 */
object PremiumAccess {

    private const val TAG = "Premium"
    private const val PREFS = "rechord_premium"
    private const val SECURE_PREFS = "rechord_premium_session"

    private const val KEY_INSTALL_ID = "install_id"
    private const val KEY_INSTALL_PING = "install_ping"
    private const val KEY_STATUS = "status"
    private const val KEY_CHECKED_AT = "checked_at"
    private const val KEY_UID = "uid"
    private const val KEY_EMAIL = "email"
    private const val KEY_ADMIN = "admin"
    private const val KEY_PENDING_ORDER = "pending_order"
    private const val KEY_PENDING_AT = "pending_at"
    private const val KEY_REFRESH = "refresh_token"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var rest: FirebaseRest

    @Volatile private var tokens: FirebaseTokens? = null
    @Volatile private var lastRefreshMs = 0L

    private val _state = MutableStateFlow(PremiumUiState())
    val state: StateFlow<PremiumUiState> = _state.asStateFlow()

    /** Main thread, cheap: plain prefs only. The network work runs after. */
    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        rest = FirebaseRest(appContext)
        val configured = rest.configured
        val status = PremiumPolicy.parse(prefs.getString(KEY_STATUS, null))
        val email = prefs.getString(KEY_EMAIL, null)
        val signedIn = prefs.getString(KEY_UID, null) != null
        _state.value = PremiumUiState(
            configured = configured,
            email = email,
            status = if (signedIn) status else null,
            admin = signedIn && prefs.getBoolean(KEY_ADMIN, false),
        )
        PremiumGate.setUnlocked(
            PremiumPolicy.cachedUnlock(configured, signedIn, status, prefs.getLong(KEY_CHECKED_AT, 0L), System.currentTimeMillis()),
        )
        if (!configured) return
        scope.launch {
            pingInstall()
            refresh(force = true)
        }
    }

    private val ready get() = ::prefs.isInitialized && rest.configured

    /** On app resume. Spaced by [PremiumPolicy.REFRESH_INTERVAL_MS] unless a payment is waiting. */
    fun onResume() {
        if (!ready) return
        val pending = prefs.getString(KEY_PENDING_ORDER, null) != null
        if (!pending && !PremiumPolicy.due(lastRefreshMs, System.currentTimeMillis(), PremiumPolicy.REFRESH_INTERVAL_MS)) return
        scope.launch { refresh(force = true) }
    }

    private fun installId(): String =
        prefs.getString(KEY_INSTALL_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_INSTALL_ID, it).apply()
        }

    private fun pingInstall() {
        val now = System.currentTimeMillis()
        if (!PremiumPolicy.due(prefs.getLong(KEY_INSTALL_PING, 0L), now, PremiumPolicy.INSTALL_PING_INTERVAL_MS)) return
        runCatching {
            rest.call(
                "registerInstall",
                JSONObject()
                    .put("installId", installId())
                    .put("appVersion", BuildConfig.VERSION_NAME + BuildConfig.BUILD_NUMBER.let { if (it.isBlank()) "" else " #$it" })
                    .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    .put("android", Build.VERSION.RELEASE),
                null,
            )
            prefs.edit().putLong(KEY_INSTALL_PING, now).apply()
        }.onFailure { Log.w(TAG, "install ping failed: ${it.message}") }
    }

    // ------------------------------------------------------------ session

    private fun secure(): SharedPreferences? = EncryptedPrefs.openSecure(appContext, SECURE_PREFS)

    /** A valid Firebase ID token, refreshed when needed; null when signed out. */
    private fun idToken(): String? {
        tokens?.let { if (it.expiresAtMs > System.currentTimeMillis()) return it.idToken }
        val refresh = tokens?.refreshToken ?: secure()?.getString(KEY_REFRESH, null) ?: return null
        val fresh = rest.refresh(refresh)
        tokens = fresh
        if (fresh.refreshToken != refresh) secure()?.edit()?.putString(KEY_REFRESH, fresh.refreshToken)?.apply()
        return fresh.idToken
    }

    private fun applyServerAnswer(result: JSONObject) {
        val status = PremiumPolicy.parse(result.optString("access")) ?: return
        val admin = result.optBoolean("admin", false)
        prefs.edit()
            .putString(KEY_STATUS, status.name.lowercase())
            .putLong(KEY_CHECKED_AT, System.currentTimeMillis())
            .putBoolean(KEY_ADMIN, admin)
            .apply()
        _state.update { it.copy(status = status, admin = admin) }
        PremiumGate.setUnlocked(PremiumPolicy.unlocks(status))
    }

    private fun clearSession() {
        tokens = null
        secure()?.edit()?.clear()?.apply()
        prefs.edit()
            .remove(KEY_STATUS).remove(KEY_CHECKED_AT).remove(KEY_UID).remove(KEY_EMAIL)
            .remove(KEY_ADMIN).remove(KEY_PENDING_ORDER).remove(KEY_PENDING_AT)
            .apply()
        _state.update { it.copy(email = null, status = null, admin = false) }
        PremiumGate.setUnlocked(false)
    }

    /**
     * Asks the server again. Network trouble keeps the saved answer (and its
     * grace period); only a definite answer or a revoked sign-in changes it.
     */
    private suspend fun refresh(force: Boolean) = mutex.withLock {
        if (!force && !PremiumPolicy.due(lastRefreshMs, System.currentTimeMillis(), PremiumPolicy.REFRESH_INTERVAL_MS)) return@withLock
        try {
            val token = idToken() ?: return@withLock
            lastRefreshMs = System.currentTimeMillis()
            capturePendingLocked(token)
            applyServerAnswer(rest.call("getEntitlement", JSONObject().put("installId", installId()), token))
        } catch (e: SessionRevokedException) {
            Log.w(TAG, "sign-in revoked: ${e.message}")
            clearSession()
        } catch (e: CallableException) {
            Log.w(TAG, "entitlement refused: ${e.status}")
            if (e.status == "UNAUTHENTICATED" || e.status == "PERMISSION_DENIED") clearSession()
        } catch (e: Exception) {
            Log.w(TAG, "entitlement check failed: ${e.message}")
            // Keep the cached answer until the grace period runs out.
            val status = PremiumPolicy.parse(prefs.getString(KEY_STATUS, null))
            PremiumGate.setUnlocked(
                PremiumPolicy.cachedUnlock(true, prefs.getString(KEY_UID, null) != null, status,
                    prefs.getLong(KEY_CHECKED_AT, 0L), System.currentTimeMillis()),
            )
        }
    }

    // ------------------------------------------------------------ sign-in

    fun signIn(activity: Activity) {
        if (!ready) return
        scope.launch {
            setBusy(true, null)
            val outcome = GoogleAccount.requestIdToken(activity, BuildConfig.GOOGLE_WEB_CLIENT_ID)
            val googleToken = when (outcome) {
                is GoogleAccount.Result.Token -> outcome.idToken
                GoogleAccount.Result.Cancelled -> return@launch setBusy(false, null)
                GoogleAccount.Result.NoAccount -> return@launch setBusy(false, "Aggiungi un account Google al telefono e riprova.")
                is GoogleAccount.Result.Failed -> return@launch setBusy(false, "Accesso non riuscito. Riprova tra poco.")
            }
            mutex.withLock {
                try {
                    val signed = rest.signInWithGoogle(googleToken)
                    tokens = signed
                    val store = secure()
                    if (store == null) Log.w(TAG, "secure prefs unavailable; sign-in kept for this session only")
                    store?.edit()?.putString(KEY_REFRESH, signed.refreshToken)?.apply()
                    prefs.edit().putString(KEY_UID, signed.uid).putString(KEY_EMAIL, signed.email).apply()
                    _state.update { it.copy(email = signed.email) }
                    val result = rest.call("registerUser", JSONObject().put("installId", installId()), signed.idToken)
                    lastRefreshMs = System.currentTimeMillis()
                    applyServerAnswer(result)
                    setBusy(false, null)
                } catch (e: Exception) {
                    Log.w(TAG, "sign-in failed: ${e.message}")
                    setBusy(false, if (e is IOException) "Serve una connessione a internet." else "Accesso non riuscito. Riprova tra poco.")
                }
            }
        }
    }

    fun signOut(activity: Activity) {
        if (!::prefs.isInitialized) return
        scope.launch {
            mutex.withLock { clearSession() }
            GoogleAccount.clear(activity)
        }
    }

    // ------------------------------------------------------------ PayPal

    fun startPayment(activity: Activity) {
        if (!ready) return
        scope.launch {
            setBusy(true, null)
            mutex.withLock {
                try {
                    val token = idToken() ?: return@withLock setBusy(false, "Accedi prima con Google.")
                    val order = rest.call("createPaypalOrder", JSONObject().put("package", appContext.packageName), token)
                    val orderId = order.getString("orderId")
                    prefs.edit().putString(KEY_PENDING_ORDER, orderId).putLong(KEY_PENDING_AT, System.currentTimeMillis()).apply()
                    val url = order.getString("approveUrl")
                    withContext(Dispatchers.Main) {
                        try {
                            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: ActivityNotFoundException) {
                            setBusy(false, "Installa un browser per pagare con PayPal.")
                        }
                    }
                    setBusy(false, null)
                } catch (e: CallableException) {
                    if (e.status == "ALREADY_EXISTS") {
                        runCatching { idToken()?.let { applyServerAnswer(rest.call("getEntitlement", JSONObject().put("installId", installId()), it)) } }
                        setBusy(false, null)
                    } else {
                        setBusy(false, "PayPal non risponde. Riprova tra poco.")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "order failed: ${e.message}")
                    setBusy(false, if (e is IOException) "Serve una connessione a internet." else "PayPal non risponde. Riprova tra poco.")
                }
            }
        }
    }

    /** PayPal sent the buyer back to the app. */
    fun onPaypalReturn(orderId: String, approved: Boolean) {
        if (!ready) return
        val pending = prefs.getString(KEY_PENDING_ORDER, null)
        if (!approved) {
            if (pending == orderId) prefs.edit().remove(KEY_PENDING_ORDER).remove(KEY_PENDING_AT).apply()
            return
        }
        if (pending != orderId) prefs.edit().putString(KEY_PENDING_ORDER, orderId).putLong(KEY_PENDING_AT, System.currentTimeMillis()).apply()
        PremiumGate.requestUnlock()
        scope.launch {
            setBusy(true, null)
            refresh(force = true)
            val status = _state.value.status
            setBusy(false, if (PremiumPolicy.unlocks(status)) null else _state.value.message)
        }
    }

    /** Finishes a payment left open; the caller holds [mutex]. */
    private fun capturePendingLocked(token: String) {
        val orderId = prefs.getString(KEY_PENDING_ORDER, null) ?: return
        if (PremiumPolicy.due(prefs.getLong(KEY_PENDING_AT, 0L), System.currentTimeMillis(), PremiumPolicy.PENDING_ORDER_TTL_MS)) {
            prefs.edit().remove(KEY_PENDING_ORDER).remove(KEY_PENDING_AT).apply()
            return
        }
        val result = try {
            rest.call("capturePaypalOrder", JSONObject().put("orderId", orderId).put("installId", installId()), token)
        } catch (e: CallableException) {
            if (e.status == "NOT_FOUND" || e.status == "PERMISSION_DENIED" || e.status == "INVALID_ARGUMENT") {
                prefs.edit().remove(KEY_PENDING_ORDER).remove(KEY_PENDING_AT).apply()
            }
            return
        }
        when (result.optString("result")) {
            "paid" -> {
                prefs.edit().remove(KEY_PENDING_ORDER).remove(KEY_PENDING_AT).apply()
                _state.update { it.copy(message = null) }
            }
            "pending" -> _state.update { it.copy(message = "PayPal sta ancora verificando il pagamento. Lo sblocco arriva da solo appena è confermato.") }
            "declined" -> _state.update { it.copy(message = "PayPal ha rifiutato il pagamento. Prova con un altro metodo.") }
            "failed" -> {
                prefs.edit().remove(KEY_PENDING_ORDER).remove(KEY_PENDING_AT).apply()
                _state.update { it.copy(message = "Pagamento non completato.") }
            }
            // "waiting": not approved yet; kept until it is or the order expires.
        }
        applyServerAnswer(result)
    }

    // ------------------------------------------------------------ owner tools

    fun setExempt(email: String, exempt: Boolean) = adminCall("adminSetExempt",
        JSONObject().put("email", email.trim()).put("exempt", exempt),
        if (exempt) "Aggiunto agli esenti: ${email.trim()}" else "Tolto dagli esenti: ${email.trim()}")

    fun resetDevices(email: String) = adminCall("adminResetDevices",
        JSONObject().put("email", email.trim()), "Telefoni liberati per ${email.trim()}")

    private fun adminCall(name: String, data: JSONObject, done: String) {
        if (!ready) return
        scope.launch {
            setBusy(true, null)
            mutex.withLock {
                val message = try {
                    val token = idToken() ?: throw IOException("signed out")
                    rest.call(name, data, token)
                    done
                } catch (e: CallableException) {
                    if (e.status == "INVALID_ARGUMENT") "Email non valida." else "Operazione non riuscita."
                } catch (e: Exception) {
                    "Serve una connessione a internet."
                }
                setBusy(false, message)
            }
        }
    }

    /** Downloads the register as CSV and opens the share sheet. */
    fun exportRegistry(activity: Activity) {
        if (!ready) return
        scope.launch {
            setBusy(true, null)
            mutex.withLock {
                try {
                    val token = idToken() ?: throw IOException("signed out")
                    val result = rest.call("exportRegistry", JSONObject(), token)
                    val dir = File(appContext.cacheDir, "shared").apply { mkdirs() }
                    val file = File(dir, "registro-giradischi.csv")
                    file.writeText("\uFEFF" + result.optString("csv"), Charsets.UTF_8)
                    val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
                    val share = Intent(Intent.ACTION_SEND)
                        .setType("text/csv")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    withContext(Dispatchers.Main) { activity.startActivity(Intent.createChooser(share, "Registro Giradischi")) }
                    setBusy(false, "Installazioni: ${result.optInt("installs")} · Account: ${result.optInt("accounts")} · Pagati: ${result.optInt("paid")}")
                } catch (e: Exception) {
                    Log.w(TAG, "export failed: ${e.message}")
                    setBusy(false, "Registro non disponibile. Riprova tra poco.")
                }
            }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun setBusy(busy: Boolean, message: String?) = _state.update { it.copy(busy = busy, message = message) }
}
