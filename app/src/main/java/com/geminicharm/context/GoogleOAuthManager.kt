package com.geminicharm.context

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class GoogleTokenVerification(
    val ok: Boolean,
    val httpCode: Int = 0,
    val detail: String = "",
    val isMissingScopeOrExpired: Boolean = false,
    val isApiDisabled: Boolean = false
)

data class GoogleOAuthTokens(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val accountEmail: String = ""
) {
    val isConnected: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()

    val isAccessTokenFresh: Boolean
        get() = accessToken.isNotBlank() &&
            expiresAtMs > 0L &&
            System.currentTimeMillis() < expiresAtMs - 120_000L
}

/**
 * Frictionless Google OAuth 2.0 manager for Gmail, Google Drive & Google Photos:
 * 1. Native Android Play Services Identity AuthorizationClient (1-tap account chooser, zero client ID copy-paste)
 * 2. Standards-compliant OAuth 2.0 + PKCE (S256) via Chrome Custom Tabs with silent refresh_token auto-renewal
 */
class GoogleOAuthManager(private val context: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var pendingCodeVerifier: String? = null

    @Volatile
    private var pendingState: String? = null

    @Volatile
    private var pendingClientId: String? = null

    fun buildNativeAuthorizationRequest(accountEmail: String = ""): AuthorizationRequest {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(SCOPES.map { Scope(it) })
        if (accountEmail.isNotBlank()) {
            builder.setAccount(Account(accountEmail.trim(), "com.google"))
        }
        return builder.build()
    }

    /**
     * Starts native Play Services Google Account authorization (1-tap picker using accounts on device).
     */
    fun launchNativeGoogleAuth(
        activity: Activity,
        accountEmail: String = "",
        onAuthorizedImmediately: (accessToken: String) -> Unit,
        onNeedsUserConsent: (android.app.PendingIntent) -> Unit,
        onError: (String) -> Unit
    ) {
        Identity.getAuthorizationClient(activity)
            .authorize(buildNativeAuthorizationRequest(accountEmail))
            .addOnSuccessListener { result ->
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) {
                    onNeedsUserConsent(pending)
                } else {
                    val tok = result.accessToken.orEmpty()
                    if (tok.isNotBlank()) {
                        onAuthorizedImmediately(tok)
                    } else {
                        onError("Google returned no access token; check SHA-1 registration in Google Cloud.")
                    }
                }
            }
            .addOnFailureListener { err ->
                onError(err.message ?: "Native Google Sign-In unavailable; try adding an OAuth Client ID below.")
            }
    }

    /**
     * Silently re-mints a fresh short-lived access token via Play Services AuthorizationClient
     * for an already-consented Google account without showing any UI.
     */
    suspend fun refreshNativeAccessTokenSilently(
        accountEmail: String = ""
    ): Result<GoogleOAuthTokens> = withContext(Dispatchers.IO) {
        runCatching {
            val token = withTimeoutOrNull(8_000L) {
                suspendCancellableCoroutine<String?> { cont ->
                    Identity.getAuthorizationClient(context)
                        .authorize(buildNativeAuthorizationRequest(accountEmail))
                        .addOnSuccessListener { result ->
                            if (!cont.isActive) return@addOnSuccessListener
                            if (result.hasResolution()) {
                                cont.resume(null)
                            } else {
                                cont.resume(result.accessToken?.takeIf { it.isNotBlank() })
                            }
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(null)
                        }
                }
            } ?: error("Google requires interactive re-sign-in.")
            val resolvedEmail = accountEmail.ifBlank { fetchUserEmail(token) }
            GoogleOAuthTokens(
                accessToken = token,
                refreshToken = "",
                expiresAtMs = System.currentTimeMillis() + 3_300_000L,
                accountEmail = resolvedEmail
            )
        }
    }

    /**
     * Directly verifies that an access token is currently accepted by Google's Gmail API
     * and returns exact HTTP/error diagnostics (distinguishing expired/stale Play Services tokens,
     * unchecked granular scope boxes, and disabled GCP APIs).
     */
    suspend fun verifyGmailAccessTokenDetailed(accessToken: String): GoogleTokenVerification =
        withContext(Dispatchers.IO) {
            val tok = accessToken.trim()
            if (tok.isBlank()) {
                return@withContext GoogleTokenVerification(
                    ok = false,
                    httpCode = 0,
                    detail = "Empty access token",
                    isMissingScopeOrExpired = true
                )
            }
            runCatching {
                val req = Request.Builder()
                    .url("https://gmail.googleapis.com/gmail/v1/users/me/profile")
                    .header("Authorization", "Bearer $tok")
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        return@runCatching GoogleTokenVerification(ok = true, httpCode = resp.code)
                    }
                    val errObj = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
                    val status = errObj?.optString("status").orEmpty()
                    val msg = errObj?.optString("message").orEmpty()
                    val detail = listOf(status, msg).filter { it.isNotBlank() }.joinToString(": ")
                        .ifBlank { "HTTP ${resp.code}" }
                        .take(220)
                    val lower = "$status $msg $raw".lowercase()
                    val apiDisabled = lower.contains("service_disabled") ||
                        lower.contains("accessnotconfigured") ||
                        lower.contains("has not been used in project") ||
                        lower.contains("is disabled")
                    val scopeOrExpired = !apiDisabled && (
                        resp.code == 401 ||
                            lower.contains("insufficient") ||
                            lower.contains("scope") ||
                            lower.contains("invalid_credentials") ||
                            lower.contains("unauthenticated")
                        )
                    GoogleTokenVerification(
                        ok = false,
                        httpCode = resp.code,
                        detail = "HTTP ${resp.code} — $detail",
                        isMissingScopeOrExpired = scopeOrExpired,
                        isApiDisabled = apiDisabled
                    )
                }
            }.getOrElse { err ->
                GoogleTokenVerification(
                    ok = false,
                    httpCode = 0,
                    detail = err.message?.take(160) ?: "Network error verifying Gmail token"
                )
            }
        }

    suspend fun verifyGmailAccessToken(accessToken: String): Boolean =
        verifyGmailAccessTokenDetailed(accessToken).ok

    /**
     * Launches OAuth 2.0 + PKCE (S256) in a Chrome Custom Tab (no client secret needed!).
     */
    fun launchPkceBrowserAuth(activity: Activity, clientId: String): Result<Unit> = runCatching {
        val cleanId = clientId.trim()
        require(cleanId.isNotBlank()) { "Enter your Google Cloud Android OAuth Client ID first." }

        val verifier = generateRandomUrlSafe(64)
        val challenge = sha256UrlSafe(verifier)
        val state = generateRandomUrlSafe(24)

        pendingCodeVerifier = verifier
        pendingState = state
        pendingClientId = cleanId

        val authUri = Uri.parse(AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("client_id", cleanId)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("include_granted_scopes", "true")
            .appendQueryParameter("prompt", "consent")
            .build()

        val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        customTabs.launchUrl(activity, authUri)
    }

    /**
     * Handles redirect `com.geminicharm://oauth2redirect?code=...&state=...`
     * Verifies CSRF state, exchanges PKCE code for access_token + refresh_token, and fetches email.
     */
    suspend fun handlePkceRedirect(uri: Uri): Result<GoogleOAuthTokens> = withContext(Dispatchers.IO) {
        runCatching {
            val err = uri.getQueryParameter("error")
            if (!err.isNullOrBlank()) error("Google sign-in cancelled: $err")

            val returnedState = uri.getQueryParameter("state")
            val expectedState = pendingState
            if (expectedState.isNullOrBlank() || returnedState != expectedState) {
                error("OAuth state mismatch — please try signing in again.")
            }

            val code = uri.getQueryParameter("code")
                ?: error("Missing authorization code from Google.")
            val verifier = pendingCodeVerifier
                ?: error("Missing PKCE verifier.")
            val clientId = pendingClientId
                ?: error("Missing OAuth client ID.")

            pendingState = null
            pendingCodeVerifier = null

            val form = FormBody.Builder()
                .add("client_id", clientId)
                .add("code", code)
                .add("code_verifier", verifier)
                .add("redirect_uri", REDIRECT_URI)
                .add("grant_type", "authorization_code")
                .build()

            val req = Request.Builder().url(TOKEN_ENDPOINT).post(form).build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errDetail = runCatching {
                        val j = JSONObject(raw)
                        listOf(j.optString("error"), j.optString("error_description"))
                            .filter { it.isNotBlank() }
                            .joinToString(": ")
                    }.getOrDefault("")
                    error("Token exchange failed (HTTP ${resp.code}${if (errDetail.isNotBlank()) " — $errDetail" else ""})")
                }
                val json = JSONObject(raw)
                val access = json.optString("access_token")
                val refresh = json.optString("refresh_token")
                val expiresIn = json.optLong("expires_in", 3600L)
                if (access.isBlank()) error("Google did not return an access token.")
                val email = fetchUserEmail(access)
                GoogleOAuthTokens(
                    accessToken = access,
                    refreshToken = refresh,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
                    accountEmail = email
                )
            }
        }
    }

    /**
     * Silently refreshes an expired access token using the Keystore-encrypted refresh_token.
     */
    suspend fun refreshAccessToken(
        clientId: String,
        current: GoogleOAuthTokens
    ): Result<GoogleOAuthTokens> = withContext(Dispatchers.IO) {
        runCatching {
            if (clientId.isBlank() || current.refreshToken.isBlank()) {
                error("Refresh token unavailable — please sign in with Google again.")
            }
            val form = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("refresh_token", current.refreshToken)
                .add("grant_type", "refresh_token")
                .build()
            val req = Request.Builder().url(TOKEN_ENDPOINT).post(form).build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Token refresh failed (HTTP ${resp.code})")
                val json = JSONObject(raw)
                val access = json.optString("access_token")
                val expiresIn = json.optLong("expires_in", 3600L)
                if (access.isBlank()) error("Empty refreshed access token.")
                current.copy(
                    accessToken = access,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                )
            }
        }
    }

    suspend fun fetchUserEmail(accessToken: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v2/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching ""
                JSONObject(resp.body?.string().orEmpty()).optString("email")
            }
        }.getOrDefault("")
    }

    suspend fun revokeToken(token: String) = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext
        runCatching {
            val form = FormBody.Builder().add("token", token).build()
            val req = Request.Builder()
                .url("https://oauth2.googleapis.com/revoke")
                .post(form)
                .build()
            http.newCall(req).execute().close()
        }
    }

    /**
     * Reads this APK's signing SHA-1 fingerprint at runtime so developers can register
     * an Android OAuth Client in Google Cloud Console in seconds.
     */
    fun getSigningSha1Fingerprint(): String {
        return runCatching {
            val pm = context.packageManager
            val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            } ?: return "Unavailable"
            val digest = MessageDigest.getInstance("SHA-1").digest(sigBytes)
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrDefault("Unavailable")
    }

    private fun generateRandomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256UrlSafe(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val REDIRECT_URI = "com.geminicharm:/oauth2redirect"
        private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"

        val SCOPES = listOf(
            "https://www.googleapis.com/auth/userinfo.email",
            "https://www.googleapis.com/auth/gmail.readonly",
            "https://www.googleapis.com/auth/drive.metadata.readonly"
        )
    }
}
