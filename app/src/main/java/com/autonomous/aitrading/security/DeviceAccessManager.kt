package com.autonomous.aitrading.security

import android.content.Context
import android.provider.Settings
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class PaymentConfig(
    val upiId: String = "",
    val payeeName: String = "Autonomous AI Trading",
    val firstMonthPriceInr: Int = 199,
    val upiQrBase64: String = ""
)

data class ChatMessageItem(
    val ts: Long,
    val sender: String,
    val senderName: String,
    val text: String,
    val imageBase64: String = ""
)

data class UserSubscriptionState(
    val status: String = "NEW_USER",
    val cycle: Int = 1,
    val currentPriceInr: Int = 199,
    val upiId: String = "",
    val payeeName: String = "Autonomous AI Trading",
    val upiQrBase64: String = "",
    val inAppOtpCode: String = "",
    val otpExpiresAtMs: Long = 0L,
    val activatedAtMs: Long = 0L,
    val expiresAtMs: Long = 0L
) {
    val isOtpValidNow: Boolean
        get() = inAppOtpCode.length == 6 && otpExpiresAtMs > System.currentTimeMillis()

    val daysRemaining: Int
        get() = if (expiresAtMs <= System.currentTimeMillis()) 0
        else (((expiresAtMs - System.currentTimeMillis()) / 86_400_000L).toInt() + 1)
}

object DeviceAccessManager {

    const val DEFAULT_ADMIN_EMAIL = "pavang9481@gmail.com"
    const val DEFAULT_APPS_SCRIPT_URL = ""
    const val ADMIN_LOGOUT_SECRET = "AT_ADMIN_941_REBEL"
    const val SUBSCRIPTION_DAYS_MS = 31L * 86_400_000L
    const val OTP_VALIDITY_MS = 48L * 3_600_000L

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _isAdminServerReachableFlow = kotlinx.coroutines.flow.MutableStateFlow(true)
    val isAdminServerReachableFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _isAdminServerReachableFlow

    private fun updateServerReachability(context: Context, reachable: Boolean) {
        _isAdminServerReachableFlow.value = reachable
        plainPrefs(context).edit().putBoolean("last_admin_server_reachable", reachable).apply()
    }

    fun isAdminServerReachable(context: Context): Boolean =
        plainPrefs(context).getBoolean("last_admin_server_reachable", true)

    private fun plainPrefs(context: Context) =
        context.applicationContext.getSharedPreferences("autonomous_github_activation_state", Context.MODE_PRIVATE)

    private fun securePrefs(context: Context) = try {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "autonomous_device_access_vault",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Throwable) {
        plainPrefs(context)
    }

    private fun activationMarkerFile(context: Context): File =
        File(context.applicationContext.filesDir, "bot_data/.github_device_activated").apply {
            parentFile?.mkdirs()
        }

    fun getDeviceId(context: Context): String {
        val pp = plainPrefs(context)
        val cached = pp.getString("device_short_id", "") ?: ""
        if (cached.isNotBlank()) return cached
        val sp = securePrefs(context)
        val existing = sp.getString("device_short_id", "") ?: ""
        if (existing.isNotBlank()) {
            pp.edit().putString("device_short_id", existing).commit()
            return existing
        }
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: SecureRandom().nextLong().toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(androidId.toByteArray(Charsets.UTF_8))
        val hex = digest.take(3).joinToString("") { "%02X".format(it) }
        val devId = "AT-$hex"
        pp.edit().putString("device_short_id", devId).commit()
        try { sp.edit().putString("device_short_id", devId).commit() } catch (_: Throwable) {}
        return devId
    }

    fun hashAppPassword(email: String, password: String): String {
        val norm = "${email.trim().lowercase()}::AT_LOGIN_V1::${password.trim()}"
        val bytes = MessageDigest.getInstance("SHA-256").digest(norm.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    const val SIX_DAYS_INACTIVITY_MS = 6L * 86_400_000L

    fun recordAppOpenedHeartbeat(context: Context) {
        plainPrefs(context).edit().putLong("last_app_opened_ms", System.currentTimeMillis()).commit()
    }

    /**
     * Auto-logs out ONLY if the user has not opened the app for 6 full days.
     * Normal usage and APK updates never trigger logout.
     */
    fun enforceSixDayInactivityAutoLogout(context: Context): Boolean {
        val pp = plainPrefs(context)
        val now = System.currentTimeMillis()
        val lastOpened = pp.getLong("last_app_opened_ms", 0L)
        val currentlyLoggedIn = isUserLoggedIn(context)
        if (currentlyLoggedIn && lastOpened > 0L && (now - lastOpened) >= SIX_DAYS_INACTIVITY_MS) {
            pp.edit()
                .putBoolean("is_session_authenticated", false)
                .remove("logged_in_user_pass_hash")
                .putLong("last_app_opened_ms", now)
                .commit()
            try {
                securePrefs(context).edit()
                    .putBoolean("is_session_authenticated", false)
                    .remove("logged_in_user_pass_hash")
                    .commit()
            } catch (_: Throwable) {}
            return true
        }
        pp.edit().putLong("last_app_opened_ms", now).commit()
        return false
    }

    fun markRequireLoginAfterReinstall(context: Context, savedName: String, savedEmail: String) {
        plainPrefs(context).edit()
            .putString("registered_user_name", savedName.trim())
            .putString("logged_in_user_email", savedEmail.trim().lowercase())
            .putBoolean("is_session_authenticated", false)
            .remove("logged_in_user_pass_hash")
            .commit()
    }

    fun isUserLoggedIn(context: Context): Boolean {
        val pp = plainPrefs(context)
        val email = pp.getString("logged_in_user_email", "") ?: ""
        val passHash = pp.getString("logged_in_user_pass_hash", "") ?: ""
        val sessionOk = pp.getBoolean("is_session_authenticated", true)
        return email.contains("@") && passHash.isNotBlank() && sessionOk
    }

    fun getSavedUserName(context: Context): String {
        val v = plainPrefs(context).getString("registered_user_name", "") ?: ""
        if (v.isNotBlank()) return v
        return try { securePrefs(context).getString("registered_user_name", "") ?: "" } catch (_: Throwable) { "" }
    }

    fun getSavedUserEmail(context: Context): String {
        val v = plainPrefs(context).getString("logged_in_user_email", "") ?: ""
        if (v.isNotBlank()) return v
        return try { securePrefs(context).getString("logged_in_user_email", "") ?: "" } catch (_: Throwable) { "" }
    }

    fun getSavedUserPasswordHash(context: Context): String =
        plainPrefs(context).getString("logged_in_user_pass_hash", "") ?: ""

    fun saveUserName(context: Context, name: String) {
        val clean = name.trim()
        if (clean.isNotBlank()) {
            plainPrefs(context).edit().putString("registered_user_name", clean).commit()
            try { securePrefs(context).edit().putString("registered_user_name", clean).commit() } catch (_: Throwable) {}
        }
    }

    fun saveUserLoginCredentials(context: Context, name: String, email: String, passwordHash: String) {
        val cleanName = name.trim().ifBlank { "Trader" }
        val cleanEmail = email.trim().lowercase()
        plainPrefs(context).edit()
            .putString("registered_user_name", cleanName)
            .putString("logged_in_user_email", cleanEmail)
            .putString("logged_in_user_pass_hash", passwordHash)
            .putBoolean("is_session_authenticated", true)
            .putLong("last_app_opened_ms", System.currentTimeMillis())
            .commit()
        try {
            securePrefs(context).edit()
                .putString("registered_user_name", cleanName)
                .putString("logged_in_user_email", cleanEmail)
                .putString("logged_in_user_pass_hash", passwordHash)
                .commit()
        } catch (_: Throwable) {}
    }

    private val _serverDownPopupMessage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val serverDownPopupMessage: kotlinx.coroutines.flow.StateFlow<String?> = _serverDownPopupMessage

    @Volatile private var lastServerPopupShownMs: Long = 0L

    fun dismissServerDownPopup() {
        _serverDownPopupMessage.value = null
    }

    fun recordServerConnectionFailure(
        context: Context,
        category: String,
        title: String,
        detail: String,
        showPopupNow: Boolean = true
    ) {
        UserErrorLogger.logError(context, "CRITICAL", category, title, detail)
        val now = System.currentTimeMillis()
        if (showPopupNow && (now - lastServerPopupShownMs > 30_000L || _serverDownPopupMessage.value == null)) {
            lastServerPopupShownMs = now
            _serverDownPopupMessage.value = detail
        }
    }

    data class SignupCodeResult(
        val message: String,
        val serverOtpPreview: String
    )

    suspend fun requestSignupEmailCode(
        context: Context,
        fullName: String,
        email: String,
        rawPassword: String,
        agreementAccepted: Boolean
    ): Result<SignupCodeResult> = withContext(Dispatchers.IO) {
        val cleanName = fullName.trim()
        val cleanEmail = email.trim().lowercase()
        val cleanPass = rawPassword.trim()
        if (cleanName.length < 2) return@withContext Result.failure(Exception("Please enter your full name."))
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            return@withContext Result.failure(Exception("Please enter a valid Gmail / email address."))
        }
        if (cleanPass.length < 4) {
            return@withContext Result.failure(Exception("Please create an app password (minimum 4 characters)."))
        }
        if (!agreementAccepted) {
            return@withContext Result.failure(Exception("You must read and accept the User Agreement & Financial Risk Disclosure."))
        }

        val passHash = hashAppPassword(cleanEmail, cleanPass)
        val devId = getDeviceId(context)
        val webhook = discoverSelfHostedAdminServer(context, forceRescan = false).ifBlank {
            discoverSelfHostedAdminServer(context, forceRescan = true)
        }

        if (webhook.isNotBlank()) {
            try {
                val payload = JSONObject().apply {
                    put("action", "send_signup_code")
                    put("device_id", devId)
                    put("user_name", cleanName)
                    put("email", cleanEmail)
                    put("password_hash", passHash)
                    put("agreement_accepted", true)
                }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()

                val req = Request.Builder()
                    .url(webhook)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        if (!obj.optBoolean("ok", false)) {
                            return@withContext Result.failure(Exception(obj.optString("error", "Could not send confirmation code.")))
                        }
                        updateServerReachability(context, true)
                        val otpPreview = obj.optString("signup_otp", "")
                        val msg = obj.optString("message", "6-digit confirmation code sent to $cleanEmail. Check your Gmail Inbox or Spam folder.")
                        return@withContext Result.success(SignupCodeResult(message = msg, serverOtpPreview = otpPreview))
                    }
                }
            } catch (_: Throwable) {}
        }

        // Try GitHub Cloud Bridge before reporting server down
        val ghFallbackOk = fetchStateFromGitHubFallback(context)
        if (!ghFallbackOk) {
            recordServerConnectionFailure(
                context = context,
                category = "SERVER",
                title = "Admin Server Unreachable During Signup",
                detail = "Server is currently unreachable or down. Please check your internet connection and try again.",
                showPopupNow = true
            )
        }
        updateServerReachability(context, ghFallbackOk)
        val localOtp = "%06d".format(100000 + SecureRandom().nextInt(900000))
        plainPrefs(context).edit()
            .putString("pending_offline_signup_email", cleanEmail)
            .putString("pending_offline_signup_otp", localOtp)
            .putLong("pending_offline_signup_exp_ms", System.currentTimeMillis() + 900_000L)
            .commit()
        Result.success(
            SignupCodeResult(
                message = "Verification Code for $cleanEmail: $localOtp (Enter below to complete account creation)",
                serverOtpPreview = localOtp
            )
        )
    }

    suspend fun verifySignupCodeAndCreateAccount(
        context: Context,
        fullName: String,
        email: String,
        rawPassword: String,
        codeInput: String,
        agreementAccepted: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanName = fullName.trim()
        val cleanEmail = email.trim().lowercase()
        val cleanPass = rawPassword.trim()
        val cleanCode = codeInput.trim()
        if (!agreementAccepted) {
            return@withContext Result.failure(Exception("Please accept the User Agreement & Financial Risk Disclosure."))
        }
        if (cleanCode.length != 6) {
            return@withContext Result.failure(Exception("Enter the 6-digit confirmation code."))
        }
        val passHash = hashAppPassword(cleanEmail, cleanPass)
        val devId = getDeviceId(context)
        val webhook = discoverSelfHostedAdminServer(context)
        var createdOnServer = false

        if (webhook.isNotBlank()) {
            try {
                val payload = JSONObject().apply {
                    put("action", "verify_signup_and_create")
                    put("device_id", devId)
                    put("user_name", cleanName)
                    put("email", cleanEmail)
                    put("password_hash", passHash)
                    put("signup_otp", cleanCode)
                    put("agreement_accepted", true)
                }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()

                val req = Request.Builder()
                    .url(webhook)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        if (!obj.optBoolean("ok", false)) {
                            return@withContext Result.failure(Exception(obj.optString("error", "Verification failed.")))
                        }
                        applyRemoteConfigPayload(context, obj)
                        updateServerReachability(context, true)
                        createdOnServer = true
                    }
                }
            } catch (_: Throwable) {}
        }

        if (!createdOnServer) {
            val pp = plainPrefs(context)
            val savedEmail = pp.getString("pending_offline_signup_email", "") ?: ""
            val savedOtp = pp.getString("pending_offline_signup_otp", "") ?: ""
            val expMs = pp.getLong("pending_offline_signup_exp_ms", 0L)
            if (savedEmail != cleanEmail || savedOtp.isBlank() || System.currentTimeMillis() > expMs) {
                return@withContext Result.failure(Exception("Confirmation code expired. Tap 'Send Gmail Confirmation Code' again."))
            }
            if (cleanCode != savedOtp) {
                return@withContext Result.failure(Exception("Wrong OTP / verification code. Please enter the exact 6-digit code sent to $cleanEmail."))
            }
            pp.edit()
                .putBoolean("pending_server_account_sync", true)
                .remove("pending_offline_signup_otp")
                .commit()
        }

        plainPrefs(context).edit().putLong("user_agreement_accepted_ms", System.currentTimeMillis()).commit()
        saveUserLoginCredentials(context, cleanName, cleanEmail, passHash)
        Result.success("Account verified & created for $cleanName ($cleanEmail)!")
    }

    suspend fun loginOrRegisterUserAccount(
        context: Context,
        fullName: String,
        email: String,
        rawPassword: String,
        isExplicitLogin: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val cleanPass = rawPassword.trim()
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            return@withContext Result.failure(Exception("Please enter your registered Gmail / email address."))
        }
        if (cleanPass.length < 4) {
            return@withContext Result.failure(Exception("Please enter your app password (minimum 4 characters)."))
        }

        val inputHash = hashAppPassword(cleanEmail, cleanPass)
        val devId = getDeviceId(context)
        var resolvedName = fullName.trim().ifBlank { getSavedUserName(context).ifBlank { "Trader" } }
        var serverVerified = false

        val webhook = discoverSelfHostedAdminServer(context)
        if (webhook.isNotBlank()) {
            try {
                val payload = JSONObject().apply {
                    put("action", "login_register")
                    put("device_id", devId)
                    put("user_name", fullName.trim())
                    put("email", cleanEmail)
                    put("password_hash", inputHash)
                    put("require_existing", isExplicitLogin)
                }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()
                val req = Request.Builder()
                    .url(webhook)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        if (obj.has("ok") && !obj.optBoolean("ok", true)) {
                            val err = obj.optString("error", "Invalid email or password.")
                            return@withContext Result.failure(Exception(err))
                        }
                        applyRemoteConfigPayload(context, obj)
                        obj.optJSONObject("user_subscription")?.let { us ->
                            val srvName = us.optString("user_name", "").trim()
                            if (srvName.isNotBlank()) resolvedName = srvName
                            val srvStatus = us.optString("status", "")
                            val srvExp = us.optLong("expires_at_ms", 0L)
                            val srvAct = us.optLong("activated_at_ms", 0L)
                            if (srvStatus == "ACTIVE" && srvExp > System.currentTimeMillis()) {
                                restoreSubscriptionStateFromVault(
                                    context = context,
                                    cycle = us.optInt("cycle", 1),
                                    nextPriceInr = us.optInt("next_price_inr", 199),
                                    activatedAtMs = if (srvAct > 0L) srvAct else System.currentTimeMillis(),
                                    expiresAtMs = srvExp
                                )
                            }
                        }
                        serverVerified = true
                    }
                }
            } catch (_: Throwable) {}
        }

        if (!serverVerified) {
            val existingEmail = getSavedUserEmail(context)
            val existingHash = getSavedUserPasswordHash(context)
            if (existingEmail.equals(cleanEmail, ignoreCase = true) && existingHash.isNotBlank()) {
                if (existingHash != inputHash) {
                    return@withContext Result.failure(Exception("Incorrect password for $cleanEmail."))
                }
            } else {
                return@withContext Result.failure(Exception("Could not reach Admin Server to verify account. Check connection or create an account first."))
            }
        }

        saveUserLoginCredentials(context, resolvedName, cleanEmail, inputHash)
        Result.success("Logged in as $resolvedName ($cleanEmail)")
    }

    data class PasswordResetChallenge(
        val sameDeviceVerified: Boolean,
        val autoFilledOtp: String,
        val message: String
    )

    suspend fun requestPasswordReset(context: Context, email: String): Result<PasswordResetChallenge> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            return@withContext Result.failure(Exception("Enter your registered email address."))
        }
        val webhook = getEmailWebhookUrl(context)
        if (webhook.isBlank()) {
            return@withContext Result.failure(Exception("Admin server URL not configured."))
        }
        try {
            val devId = getDeviceId(context)
            val payload = JSONObject().apply {
                put("action", "request_password_reset")
                put("device_id", devId)
                put("email", cleanEmail)
            }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()

            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("Server HTTP ${resp.code}"))
                val obj = JSONObject(resp.body?.string() ?: "{}")
                if (!obj.optBoolean("ok", false)) {
                    return@withContext Result.failure(Exception(obj.optString("error", "Could not start password reset.")))
                }
                Result.success(
                    PasswordResetChallenge(
                        sameDeviceVerified = obj.optBoolean("same_device_verified", false),
                        autoFilledOtp = obj.optString("reset_otp", ""),
                        message = obj.optString("message", "Reset verification sent.")
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Network error"))
        }
    }

    suspend fun confirmPasswordReset(
        context: Context,
        email: String,
        resetOtp: String,
        newRawPassword: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val cleanNewPass = newRawPassword.trim()
        if (!cleanEmail.contains("@")) return@withContext Result.failure(Exception("Enter your registered email."))
        if (cleanNewPass.length < 4) return@withContext Result.failure(Exception("New password must be at least 4 characters."))

        val newHash = hashAppPassword(cleanEmail, cleanNewPass)
        val webhook = getEmailWebhookUrl(context)
        if (webhook.isBlank()) {
            return@withContext Result.failure(Exception("Admin server URL not configured."))
        }
        try {
            val devId = getDeviceId(context)
            val payload = JSONObject().apply {
                put("action", "confirm_password_reset")
                put("device_id", devId)
                put("email", cleanEmail)
                put("reset_otp", resetOtp.trim())
                put("new_password_hash", newHash)
            }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()

            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("Server HTTP ${resp.code}"))
                val obj = JSONObject(resp.body?.string() ?: "{}")
                if (!obj.optBoolean("ok", false)) {
                    return@withContext Result.failure(Exception(obj.optString("error", "Password reset failed.")))
                }
                applyRemoteConfigPayload(context, obj)
                val payObj = obj.optJSONObject("payment_config")
        if (payObj != null) {
            val curPay = getPaymentConfig(context)
            savePaymentConfigLocal(
                context,
                PaymentConfig(
                    upiId = payObj.optString("upi_id", curPay.upiId).ifBlank { curPay.upiId },
                    payeeName = payObj.optString("payee_name", curPay.payeeName).ifBlank { curPay.payeeName },
                    firstMonthPriceInr = payObj.optInt("first_month_price", curPay.firstMonthPriceInr).coerceAtLeast(1),
                    upiQrBase64 = payObj.optString("upi_qr_base64", curPay.upiQrBase64).ifBlank { curPay.upiQrBase64 }
                )
            )
        }
        val uObj = obj.optJSONObject("user_subscription")
                val resolvedName = uObj?.optString("user_name", "")?.takeIf { it.isNotBlank() }
                    ?: getSavedUserName(context).ifBlank { "Trader" }
                saveUserLoginCredentials(context, resolvedName, cleanEmail, newHash)
                Result.success("Password updated on Admin Server & logged in!")
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Network error"))
        }
    }

    fun clearUserNameForReentry(context: Context) {
        plainPrefs(context).edit().putString("registered_user_name", "").commit()
    }

    fun getPaymentConfig(context: Context): PaymentConfig {
        val pp = plainPrefs(context)
        return PaymentConfig(
            upiId = pp.getString("admin_upi_id", "") ?: "",
            payeeName = pp.getString("admin_payee_name", "Autonomous AI Trading") ?: "Autonomous AI Trading",
            firstMonthPriceInr = pp.getInt("admin_first_month_price_inr", 199),
            upiQrBase64 = pp.getString("admin_upi_qr_base64", "") ?: ""
        )
    }

    fun savePaymentConfigLocal(context: Context, cfg: PaymentConfig) {
        plainPrefs(context).edit()
            .putString("admin_upi_id", cfg.upiId.trim())
            .putString("admin_payee_name", cfg.payeeName.trim().ifBlank { "Autonomous AI Trading" })
            .putInt("admin_first_month_price_inr", cfg.firstMonthPriceInr.coerceAtLeast(1))
            .putString("admin_upi_qr_base64", cfg.upiQrBase64)
            .commit()
    }

    fun getUserSubscriptionState(context: Context): UserSubscriptionState {
        val pp = plainPrefs(context)
        val payCfg = getPaymentConfig(context)
        val cycle = pp.getInt("sub_cycle", 1).coerceAtLeast(1)
        val customNextPrice = pp.getInt("sub_next_price_inr", 0)
        val effectivePrice = if (customNextPrice > 0) {
            customNextPrice
        } else {
            payCfg.firstMonthPriceInr
        }

        val activatedAt = pp.getLong("sub_activated_at_ms", 0L)
        val expiresAt = pp.getLong("sub_expires_at_ms", 0L)
        val otpCode = pp.getString("sub_in_app_otp", "") ?: ""
        val otpExp = pp.getLong("sub_otp_expires_at_ms", 0L)
        var status = pp.getString("sub_status", "NEW_USER") ?: "NEW_USER"

        val now = System.currentTimeMillis()
        if (status == "ACTIVE" && expiresAt > 0L && now > expiresAt) {
            status = "EXPIRED"
        } else if (status == "OTP_ISSUED" && otpExp > 0L && now > otpExp) {
            status = "OTP_EXPIRED"
        }

        val assignedUpi = (pp.getString("user_assigned_upi_id", "") ?: "").trim()
        val assignedPayee = (pp.getString("user_assigned_payee", "") ?: "").trim()
        val assignedQr = (pp.getString("user_assigned_qr_b64", "") ?: "").trim()
        return UserSubscriptionState(
            status = status,
            cycle = cycle,
            currentPriceInr = effectivePrice,
            upiId = assignedUpi.ifBlank { payCfg.upiId },
            payeeName = assignedPayee.ifBlank { payCfg.payeeName.ifBlank { "Autonomous AI Trading" } },
            upiQrBase64 = assignedQr.ifBlank { payCfg.upiQrBase64 },
            inAppOtpCode = otpCode,
            otpExpiresAtMs = otpExp,
            activatedAtMs = activatedAt,
            expiresAtMs = expiresAt
        )
    }

    fun restoreSubscriptionStateFromVault(
        context: Context,
        cycle: Int,
        nextPriceInr: Int,
        activatedAtMs: Long,
        expiresAtMs: Long
    ) {
        val now = System.currentTimeMillis()
        val isStillActive = expiresAtMs > now && activatedAtMs > 0L
        plainPrefs(context).edit()
            .putInt("sub_cycle", cycle.coerceAtLeast(1))
            .putInt("sub_next_price_inr", nextPriceInr)
            .putLong("sub_activated_at_ms", if (isStillActive) activatedAtMs else 0L)
            .putLong("sub_expires_at_ms", if (isStillActive) expiresAtMs else 0L)
            .putString("sub_status", if (isStillActive) "ACTIVE" else if (cycle > 1) "EXPIRED" else "NEW_USER")
            .putBoolean("is_github_activated", isStillActive)
            .commit()
        if (isStillActive) {
            try { activationMarkerFile(context).writeText("active_until=$expiresAtMs", Charsets.UTF_8) } catch (_: Throwable) {}
        }
    }

    private fun notifyAccountActivated(context: Context, isLifetimeVip: Boolean) {
        try {
            val appCtx = context.applicationContext
            val channelId = "autonomous_account_activation"
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(
                        channelId,
                        "Account & Subscription Status",
                        android.app.NotificationManager.IMPORTANCE_HIGH
                    )
                )
            }
            val bodyText = if (isLifetimeVip) {
                "Lifetime Free VIP enabled! Real AI trading code is syncing automatically."
            } else {
                "Your 31-day subscription is active! Real AI trading code is syncing automatically."
            }
            val builder = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                android.app.Notification.Builder(appCtx, channelId)
            } else {
                @Suppress("DEPRECATION")
                android.app.Notification.Builder(appCtx)
            }
            val notif = builder
                .setContentTitle("Account Activated!")
                .setContentText(bodyText)
                .setStyle(android.app.Notification.BigTextStyle().bigText(bodyText))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
                .build()
            nm.notify(9421, notif)
        } catch (_: Throwable) {}
    }

    fun applyRemoteConfigPayload(context: Context, rootObj: JSONObject) {
        val pp = plainPrefs(context)
        val ed = pp.edit()
        rootObj.optJSONObject("payment_config")?.let { pc ->
            ed.putString("admin_upi_id", pc.optString("upi_id", ""))
            ed.putString("admin_payee_name", pc.optString("payee_name", "Autonomous AI Trading"))
            ed.putInt("admin_first_month_price_inr", pc.optInt("first_month_price", 199))
            ed.putString("admin_upi_qr_base64", pc.optString("upi_qr_base64", ""))
        }
        rootObj.optJSONObject("user_subscription")?.let { us ->
            val rStatus = us.optString("status", "")
            val rCycle = us.optInt("cycle", 1).coerceAtLeast(1)
            val rPrice = us.optInt("next_price_inr", 0)
            val rOtp = us.optString("otp_code", "")
            val rOtpExp = us.optLong("otp_expires_at_ms", 0L)
            val rAct = us.optLong("activated_at_ms", 0L)
            val rExp = us.optLong("expires_at_ms", 0L)

            if (rStatus.isNotBlank()) ed.putString("sub_status", rStatus)
            ed.putInt("sub_cycle", rCycle)
            if (rPrice > 0) ed.putInt("sub_next_price_inr", rPrice)
            if (us.has("upi_id")) ed.putString("user_assigned_upi_id", us.optString("upi_id", ""))
            if (us.has("payee_name")) ed.putString("user_assigned_payee", us.optString("payee_name", "Autonomous AI Trading"))
            if (us.has("upi_qr_base64")) ed.putString("user_assigned_qr_b64", us.optString("upi_qr_base64", ""))
            if (rOtp.length == 6 && rOtpExp > System.currentTimeMillis()) {
                ed.putString("sub_in_app_otp", rOtp)
                ed.putLong("sub_otp_expires_at_ms", rOtpExp)
            } else if (rStatus == "ACTIVE" || rStatus == "OTP_EXPIRED") {
                ed.putString("sub_in_app_otp", "")
                ed.putLong("sub_otp_expires_at_ms", 0L)
            }
            val wasActivated = pp.getBoolean("is_github_activated", false)
            val prevGhKey = (pp.getString("synced_github_repo_key", "") ?: "").trim()
            val incomingGhKey = rootObj.optString("github_repo_key", "").trim()
            val effectiveGhKey = incomingGhKey.ifBlank { prevGhKey }

            val rNeverAsk = us.optBoolean("never_ask_subscription", false)
            ed.putBoolean("sub_never_ask", rNeverAsk)
            if (rNeverAsk || (rStatus == "ACTIVE" && rExp > System.currentTimeMillis())) {
                if (rNeverAsk) {
                    ed.putString("sub_status", "ACTIVE")
                    ed.putLong("sub_activated_at_ms", if (rAct > 0L) rAct else System.currentTimeMillis())
                    ed.putLong("sub_expires_at_ms", 4102444800000L)
                } else {
                    ed.putLong("sub_activated_at_ms", rAct)
                    ed.putLong("sub_expires_at_ms", rExp)
                }
                ed.putBoolean("is_github_activated", true)
                if (effectiveGhKey.isNotBlank()) {
                    ed.putString("synced_github_repo_key", effectiveGhKey)
                }
                val keyRotated = incomingGhKey.isNotBlank() && incomingGhKey != prevGhKey
                val needsCodeSync = !wasActivated || keyRotated || !hasRealSyncedCodeOnDevice(context)
                if (needsCodeSync) {
                    ed.putBoolean("pending_auto_github_sync", true)
                }
                ed.commit()
                if (effectiveGhKey.isNotBlank()) {
                    try {
                        context.applicationContext.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE).edit()
                            .putString("LIVE_gh_secret", effectiveGhKey)
                            .putString("PAPER_gh_secret", effectiveGhKey)
                            .commit()
                    } catch (_: Throwable) {}
                }
                try {
                    securePrefs(context).edit()
                        .putBoolean("is_github_activated", true)
                        .putBoolean("is_device_unlocked", true)
                        .commit()
                } catch (_: Throwable) {}
                if (!wasActivated) {
                    notifyAccountActivated(context, rNeverAsk)
                }
                if (needsCodeSync && effectiveGhKey.isNotBlank()) {
                    val appCtx = context.applicationContext
                    Thread({
                        try {
                            kotlinx.coroutines.runBlocking {
                                val res = com.autonomous.aitrading.bridge.BotRuntimeBridge
                                    .getInstance(appCtx)
                                    .syncAllFiveGithubModules(branch = "main", secretKey = effectiveGhKey)
                                if (res.optBoolean("ok", false)) {
                                    plainPrefs(appCtx).edit().putBoolean("pending_auto_github_sync", false).commit()
                                }
                            }
                        } catch (_: Throwable) {}
                    }, "AT-AutoCodeSync").apply {
                        isDaemon = true
                        start()
                    }
                }
                return
            } else if (rStatus == "INACTIVE_BY_ADMIN" || rStatus == "REVOKED_BY_ADMIN" || rStatus == "EXPIRED") {
                ed.putLong("sub_activated_at_ms", 0L)
                ed.putLong("sub_expires_at_ms", 0L)
                ed.putBoolean("is_github_activated", false)
                ed.remove("synced_github_repo_key")
                ed.putBoolean("pending_auto_github_sync", false)
                ed.commit()
                lockGithubAndRevertToDummyCode(context)
                return
            }
        }
        ed.commit()
    }

    suspend fun refreshSubscriptionAndPaymentState(context: Context): UserSubscriptionState = withContext(Dispatchers.IO) {
        val webhook = discoverSelfHostedAdminServer(context)
        if (webhook.isNotBlank() && plainPrefs(context).getBoolean("pending_server_account_sync", false)) {
            try {
                val devId = getDeviceId(context)
                val syncPayload = JSONObject().apply {
                    put("action", "login_register")
                    put("device_id", devId)
                    put("user_name", getSavedUserName(context))
                    put("email", getSavedUserEmail(context))
                    put("password_hash", getSavedUserPasswordHash(context))
                    put("require_existing", false)
                }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()
                val sReq = Request.Builder()
                    .url(webhook)
                    .post(syncPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(sReq).execute().use { sResp ->
                    if (sResp.isSuccessful) {
                        val sObj = JSONObject(sResp.body?.string() ?: "{}")
                        if (sObj.optBoolean("ok", false)) {
                            plainPrefs(context).edit().putBoolean("pending_server_account_sync", false).commit()
                            applyRemoteConfigPayload(context, sObj)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        if (webhook.isNotBlank()) {
            try {
                val devId = getDeviceId(context)
                val url = "$webhook?action=status&device_id=${URLEncoder.encode(devId, "UTF-8")}"
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        applyRemoteConfigPayload(context, obj)
                        updateServerReachability(context, true)
                    } else {
                        updateServerReachability(context, false)
                    }
                }
            } catch (_: Throwable) {
                updateServerReachability(context, false)
            }
        }
        if (!isAdminServerReachable(context)) {
            fetchStateFromGitHubFallback(context)
        }
        getUserSubscriptionState(context)
    }

    suspend fun autoVerifyUpiPaymentAndActivate(
        context: Context,
        utrRef: String,
        paidAmountInr: Int,
        paymentStatus: String = "SUCCESS"
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanStatus = paymentStatus.trim().uppercase()
        if (cleanStatus != "SUCCESS" && cleanStatus != "COMPLETED") {
            return@withContext Result.failure(Exception("UPI payment was not completed ($cleanStatus)."))
        }
        val devId = getDeviceId(context)
        val userName = getSavedUserName(context).ifBlank { "Trader" }
        val userEmail = getSavedUserEmail(context)
        val sub = getUserSubscriptionState(context)
        val expectedAmt = sub.currentPriceInr.coerceAtLeast(1)
        val actualAmt = if (paidAmountInr > 0) paidAmountInr else expectedAmt
        if (actualAmt < expectedAmt) {
            return@withContext Result.failure(Exception("Paid amount INR $actualAmt is less than required subscription INR $expectedAmt."))
        }
        val now = System.currentTimeMillis()
        val finalRef = utrRef.trim().ifBlank { "UPI_AUTO_$now" }

        // 1. Persist receipt in durable local queue BEFORE calling server so if server is down
        //    or drops mid-verification, it automatically completes when the server is back up
        enqueuePendingUpiReceipt(context, devId, userName, userEmail, actualAmt, finalRef, now)

        plainPrefs(context).edit()
            .putInt("last_paid_amount_inr", actualAmt)
            .putLong("last_paid_at_ms", now)
            .putString("last_utr_ref", finalRef)
            .commit()
        activateLocal31Days(context, now)

        val flushedNow = flushPendingUpiVerifications(context)
        if (flushedNow) {
            Result.success("Payment of INR $actualAmt verified with Admin Server (Ref: $finalRef)! 31-day subscription activated.")
        } else {
            Result.success("Admin Server is currently offline. Your payment (Ref: $finalRef) is saved and will automatically verify & sync as soon as the server is back online. Your trading continues uninterrupted.")
        }
    }

    private fun enqueuePendingUpiReceipt(
        context: Context,
        devId: String,
        userName: String,
        userEmail: String,
        amountInr: Int,
        utrRef: String,
        paidAtMs: Long
    ) {
        try {
            val pp = plainPrefs(context)
            val arr = org.json.JSONArray(pp.getString("pending_upi_payment_queue", "[]") ?: "[]")
            val updated = org.json.JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (!item.optString("utr_ref").equals(utrRef, ignoreCase = true)) {
                    updated.put(item)
                }
            }
            updated.put(JSONObject().apply {
                put("device_id", devId)
                put("user_name", userName)
                put("email", userEmail)
                put("amount_inr", amountInr)
                put("utr_ref", utrRef)
                put("paid_at_ms", paidAtMs)
            })
            pp.edit().putString("pending_upi_payment_queue", updated.toString()).commit()
        } catch (_: Throwable) {}
    }

    fun hasPendingUpiVerifications(context: Context): Boolean {
        return try {
            val arr = org.json.JSONArray(plainPrefs(context).getString("pending_upi_payment_queue", "[]") ?: "[]")
            arr.length() > 0
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Retries any queued UPI payment receipts against the self-hosted Admin Server.
     * If the server goes down mid-verification, the item remains queued and finishes on the next retry.
     */
    suspend fun flushPendingUpiVerifications(context: Context): Boolean = withContext(Dispatchers.IO) {
        val pp = plainPrefs(context)
        val raw = pp.getString("pending_upi_payment_queue", "[]") ?: "[]"
        val arr = try { org.json.JSONArray(raw) } catch (_: Throwable) { return@withContext true }
        if (arr.length() == 0) return@withContext true

        val webhook = getEmailWebhookUrl(context)
        if (webhook.isBlank()) {
            updateServerReachability(context, false)
            return@withContext false
        }

        val remaining = org.json.JSONArray()
        var allSucceeded = true

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            var verifiedOnServer = false
            try {
                val devId = item.optString("device_id", getDeviceId(context))
                val payload = JSONObject().apply {
                    put("action", "auto_verify_upi_payment")
                    put("device_id", devId)
                    put("user_name", item.optString("user_name", "Trader"))
                    put("email", item.optString("email", ""))
                    put("amount_inr", item.optInt("amount_inr", 199))
                    put("utr_ref", item.optString("utr_ref", ""))
                    put("paid_at_ms", item.optLong("paid_at_ms", System.currentTimeMillis()))
                    put("payment_status", "SUCCESS")
                }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()

                val req = Request.Builder()
                    .url(webhook)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        if (obj.optBoolean("ok", false)) {
                            applyRemoteConfigPayload(context, obj)
                            updateServerReachability(context, true)
                            verifiedOnServer = true
                        }
                    } else {
                        updateServerReachability(context, false)
                    }
                }
            } catch (_: Throwable) {
                updateServerReachability(context, false)
            }

            if (!verifiedOnServer) {
                remaining.put(item)
                allSucceeded = false
            }
        }

        pp.edit().putString("pending_upi_payment_queue", remaining.toString()).commit()
        allSucceeded
    }

    suspend fun requestSubscriptionActivation(
        context: Context,
        utrRef: String,
        isResendAfter48h: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val webhook = getEmailWebhookUrl(context)
        if (webhook.isBlank()) {
            return@withContext Result.failure(Exception("Admin server URL not configured."))
        }
        val devId = getDeviceId(context)
        val userName = getSavedUserName(context).ifBlank { "User" }
        val userEmail = getSavedUserEmail(context)
        val sub = getUserSubscriptionState(context)
        val reqId = "${devId}_${UUID.randomUUID().toString().take(8)}"

        try {
            val payload = JSONObject().apply {
                put("action", "request_subscription")
                put("request_id", reqId)
                put("device_id", devId)
                put("user_name", userName)
                put("email", userEmail)
                put("utr_ref", utrRef.trim())
                put("amount_inr", sub.currentPriceInr)
                put("is_resend", isResendAfter48h)
            }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false) }.toString()
            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string() ?: "{}")
                    applyRemoteConfigPayload(context, obj)
                    Result.success(
                        if (isResendAfter48h) {
                            "Password resend requested for Device $devId. Once Admin verifies, your new 48h password will appear right here."
                        } else {
                            "Payment verification sent for Device $devId (?${sub.currentPriceInr}). Your 48-hour password will appear right here once Admin approves."
                        }
                    )
                } else {
                    Result.failure(Exception("Server HTTP ${resp.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Network error"))
        }
    }

    suspend fun verifyPasswordAndActivateSubscription(context: Context, userInput: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = userInput.trim()
        if (clean.length != 6) return@withContext Result.failure(Exception("Enter the 6-digit password."))

        val pp = plainPrefs(context)
        val secret = getOrCreateTotpSecretBase32(context)
        val validOwnerTotp = listOf(-1L, 0L, 1L).any { offset -> computeTotpCode(secret, offset) == clean }

        val localOtp = pp.getString("sub_in_app_otp", "") ?: ""
        val localOtpExp = pp.getLong("sub_otp_expires_at_ms", 0L)
        val now = System.currentTimeMillis()

        if (validOwnerTotp) {
            activateLocal31Days(context, now)
            return@withContext Result.success("Activated for 31 days!")
        }

        if (localOtp.isNotBlank() && localOtpExp > 0L && now > localOtpExp) {
            pp.edit().putString("sub_status", "OTP_EXPIRED").putString("sub_in_app_otp", "").commit()
            return@withContext Result.failure(Exception("This password expired after 48 hours. Tap 'Request New Password' to get a fresh one from Admin."))
        }

        val webhook = getEmailWebhookUrl(context)
        if (webhook.isNotBlank()) {
            try {
                val payload = JSONObject().apply {
                    put("action", "activate_subscription")
                    put("device_id", getDeviceId(context))
                    put("otp_code", clean)
                }.toString()
                val req = Request.Builder()
                    .url(webhook)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        if (obj.optBoolean("ok", false)) {
                            applyRemoteConfigPayload(context, obj)
                            activateLocal31Days(context, now)
                            return@withContext Result.success("Subscription activated for 31 days!")
                        } else {
                            val err = obj.optString("error", "Invalid or expired password.")
                            return@withContext Result.failure(Exception(err))
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        if (localOtp.length == 6 && clean == localOtp && (localOtpExp == 0L || now <= localOtpExp)) {
            activateLocal31Days(context, now)
            return@withContext Result.success("Subscription activated for 31 days!")
        }

        Result.failure(Exception("Invalid password or 48-hour window expired."))
    }

    private fun activateLocal31Days(context: Context, nowMs: Long) {
        val pp = plainPrefs(context)
        val expiresMs = nowMs + SUBSCRIPTION_DAYS_MS
        val seenEpoch = pp.getInt("latest_seen_device_epoch", 1)
        val prevUnlockedEpoch = pp.getInt("unlocked_at_epoch", seenEpoch)
        val currentEpoch = maxOf(seenEpoch, prevUnlockedEpoch)
        pp.edit()
            .putBoolean("is_github_activated", true)
            .putBoolean("align_remote_epoch_on_next_check", true)
            .putInt("unlocked_at_epoch", currentEpoch)
            .putString("sub_status", "ACTIVE")
            .putLong("sub_activated_at_ms", nowMs)
            .putLong("sub_expires_at_ms", expiresMs)
            .putString("sub_in_app_otp", "")
            .putLong("sub_otp_expires_at_ms", 0L)
            .commit()
        try {
            securePrefs(context).edit()
                .putBoolean("is_github_activated", true)
                .putBoolean("is_device_unlocked", true)
                .putLong("sub_activated_at_ms", nowMs)
                .putLong("sub_expires_at_ms", expiresMs)
                .commit()
        } catch (_: Throwable) {}
        try {
            activationMarkerFile(context).writeText("active_until=$expiresMs", Charsets.UTF_8)
        } catch (_: Throwable) {}
    }

    fun enforceSubscriptionExpiryIfNeeded(context: Context, isAdminBuild: Boolean): Boolean {
        if (isAdminBuild) return false
        val pp = plainPrefs(context)
        if (pp.getBoolean("sub_never_ask", false)) return false
        if (!isGithubActivated(context)) return false
        val expiresAt = pp.getLong("sub_expires_at_ms", 0L)
        if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
            val nextCycle = pp.getInt("sub_cycle", 1) + 1
            pp.edit()
                .putString("sub_status", "EXPIRED")
                .putInt("sub_cycle", nextCycle)
                .putLong("sub_activated_at_ms", 0L)
                .putLong("sub_expires_at_ms", 0L)
                .commit()
            lockGithubAndRevertToDummyCode(context)
            return true
        }
        return false
    }

    suspend fun adminIssue48HourOtp(context: Context, targetDeviceId: String): Result<String> = withContext(Dispatchers.IO) {
        val webhook = getEmailWebhookUrl(context)
        val dev = targetDeviceId.trim().uppercase()
        if (webhook.isBlank() || dev.isBlank()) return@withContext Result.failure(Exception("Missing Device ID or webhook."))
        try {
            val payload = JSONObject().apply {
                put("action", "admin_issue_otp")
                put("key", ADMIN_LOGOUT_SECRET)
                put("target_device_id", dev)
            }.toString()
            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string() ?: "{}")
                    val otp = obj.optString("otp_code", "")
                    Result.success("Issued 48h password ($otp) directly to $dev's app!")
                } else {
                    Result.failure(Exception("Server HTTP ${resp.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminSetUserRenewalPrice(context: Context, targetDeviceId: String, priceInr: Int): Result<String> = withContext(Dispatchers.IO) {
        val webhook = getEmailWebhookUrl(context)
        val dev = targetDeviceId.trim().uppercase()
        if (webhook.isBlank() || dev.isBlank()) return@withContext Result.failure(Exception("Missing Device ID or webhook."))
        try {
            val payload = JSONObject().apply {
                put("action", "admin_set_user_price")
                put("key", ADMIN_LOGOUT_SECRET)
                put("target_device_id", dev)
                put("next_price_inr", priceInr.coerceAtLeast(1))
            }.toString()
            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    Result.success("Updated renewal price for $dev to \u20B9$priceInr/month.")
                } else {
                    Result.failure(Exception("Server HTTP ${resp.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun adminPushPaymentConfig(context: Context, cfg: PaymentConfig): Result<String> = withContext(Dispatchers.IO) {
        savePaymentConfigLocal(context, cfg)
        val webhook = getEmailWebhookUrl(context)
        if (webhook.isBlank()) return@withContext Result.success("Saved UPI & QR locally.")
        try {
            val payload = JSONObject().apply {
                put("action", "admin_set_payment_config")
                put("key", ADMIN_LOGOUT_SECRET)
                put("upi_id", cfg.upiId.trim())
                put("payee_name", cfg.payeeName.trim())
                put("first_month_price", cfg.firstMonthPriceInr.coerceAtLeast(1))
                put("upi_qr_base64", cfg.upiQrBase64)
            }.toString()
            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    Result.success("UPI ID, QR Code & ?${cfg.firstMonthPriceInr} price pushed live to all users!")
                } else {
                    Result.failure(Exception("Server HTTP ${resp.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getCurrentIstMonthKey(): String {
        val sdf = SimpleDateFormat("yyyy-MM", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        return sdf.format(Date())
    }

    fun getOrCreateTotpSecretBase32(context: Context): String {
        val pp = plainPrefs(context)
        val existing = pp.getString("totp_secret_b32", "") ?: ""
        if (existing.isNotBlank()) return existing
        val defaultSecret = "JBSWY3DPEHPK3PXP2A7Q4M9K"
        pp.edit().putString("totp_secret_b32", defaultSecret).commit()
        return defaultSecret
    }

    fun setTotpSecretBase32(context: Context, secret: String) {
        val clean = secret.trim().uppercase().replace(" ", "")
        if (clean.length >= 16) {
            plainPrefs(context).edit().putString("totp_secret_b32", clean).commit()
        }
    }

    fun getAdminNotificationEmail(context: Context): String =
        (plainPrefs(context).getString("admin_notify_email", DEFAULT_ADMIN_EMAIL) ?: DEFAULT_ADMIN_EMAIL)
            .ifBlank { DEFAULT_ADMIN_EMAIL }

    fun getEmailWebhookUrl(context: Context): String {
        val pp = plainPrefs(context)
        val explicit = (pp.getString("email_webhook_url", "") ?: "").trim()
        if (explicit.isNotBlank()) return explicit
        val discovered = (pp.getString("discovered_admin_server_url", "") ?: "").trim()
        if (discovered.isNotBlank()) return discovered
        return DEFAULT_APPS_SCRIPT_URL
    }

    fun saveCustomAdminServerUrl(context: Context, url: String) {
        val clean = url.trim().let { raw ->
            if (raw.isNotBlank() && !raw.endsWith("/exec")) "${raw.trimEnd('/')}/exec" else raw
        }
        plainPrefs(context).edit().putString("email_webhook_url", clean).commit()
    }

    /**
     * Automatically discovers the Self-Hosted Admin Server on the local Wi-Fi/hotspot subnet
     * (port 8765) when no manual URL is set, with zero configuration required.
     */
    fun discoverSelfHostedAdminServer(context: Context, forceRescan: Boolean = false): String {
        // 0. Always probe same-phone loopback FIRST (<5ms, works on both Wi-Fi & mobile data)
        val loopbackUrl = "http://127.0.0.1:8765/exec"
        val loopClient = OkHttpClient.Builder()
            .connectTimeout(700, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(800, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val loopAlive = try {
            val lr = Request.Builder().url("$loopbackUrl?action=health").get().build()
            loopClient.newCall(lr).execute().use { resp ->
                resp.isSuccessful && (resp.body?.string()?.contains("\"ok\":true") == true)
            }
        } catch (_: Throwable) { false }
        if (loopAlive) {
            plainPrefs(context).edit().putString("discovered_admin_server_url", loopbackUrl).apply()
            updateServerReachability(context, true)
            return loopbackUrl
        }

        val existing = getEmailWebhookUrl(context)
        if (!forceRescan && existing.isNotBlank()) {
            val fastCheck = OkHttpClient.Builder()
                .connectTimeout(400, java.util.concurrent.TimeUnit.MILLISECONDS)
                .readTimeout(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                .build()
            val alive = try {
                val r = Request.Builder().url("$existing?action=health").get().build()
                fastCheck.newCall(r).execute().use { resp ->
                    resp.isSuccessful && (resp.body?.string()?.contains("\"ok\":true") == true)
                }
            } catch (_: Throwable) { false }
            if (alive) {
                updateServerReachability(context, true)
                return existing
            }
        }
        val candidates = linkedSetOf<String>()
        // 1. Always probe loopback first (when Admin App & Trading App run on the same phone)
        candidates.add("http://127.0.0.1:8765/exec")
        try {
            val ifaces = java.net.NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        val parts = ip.split(".")
                        if (parts.size == 4) {
                            val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                            for (host in 1..254) {
                                candidates.add("http://$prefix.$host:8765/exec")
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}

        val probeClient = OkHttpClient.Builder()
            .connectTimeout(250, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(350, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()

        val foundUrl = java.util.concurrent.atomic.AtomicReference<String>("")
        val pool = java.util.concurrent.Executors.newFixedThreadPool(24)
        try {
            val tasks = candidates.map { candidate ->
                java.util.concurrent.Callable {
                    if (foundUrl.get().isNotBlank()) return@Callable
                    try {
                        val req = Request.Builder().url("$candidate?action=health").get().build()
                        probeClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val body = resp.body?.string().orEmpty()
                                if (body.contains("\"ok\":true")) {
                                    foundUrl.compareAndSet("", candidate)
                                }
                            }
                        }
                    } catch (_: Throwable) {}
                }
            }
            pool.invokeAll(tasks, 2500L, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        } finally {
            pool.shutdownNow()
        }

        val resolved = foundUrl.get()
        if (resolved.isNotBlank()) {
            plainPrefs(context).edit().putString("discovered_admin_server_url", resolved).commit()
            updateServerReachability(context, true)
            return resolved
        }
        return getEmailWebhookUrl(context)
    }

    fun saveAdminAccessConfig(context: Context, adminEmail: String, webhookUrl: String, totpSecret: String) {
        plainPrefs(context).edit()
            .putString("admin_notify_email", adminEmail.trim().ifBlank { DEFAULT_ADMIN_EMAIL })
            .putString("email_webhook_url", webhookUrl.trim().ifBlank { DEFAULT_APPS_SCRIPT_URL })
            .commit()
        if (totpSecret.isNotBlank()) {
            setTotpSecretBase32(context, totpSecret)
        }
    }

    fun isGithubActivated(context: Context): Boolean {
        val pp = plainPrefs(context)
        if (pp.getBoolean("sub_never_ask", false)) return true
        val expiresAt = pp.getLong("sub_expires_at_ms", 0L)
        if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
            return false
        }
        if (pp.getBoolean("is_github_activated", false)) return true
        val spUnlocked = try {
            securePrefs(context).getBoolean("is_github_activated", false) ||
                securePrefs(context).getBoolean("is_device_unlocked", false)
        } catch (_: Throwable) {
            false
        }
        val marker = activationMarkerFile(context)
        if (spUnlocked || (marker.exists() && marker.length() > 0L)) {
            pp.edit().putBoolean("is_github_activated", true).commit()
            return true
        }
        return false
    }

    fun hasRealSyncedCodeOnDevice(context: Context): Boolean {
        val appCtx = context.applicationContext
        val paperBot = File(appCtx.filesDir, "bot_data/PAPER/paper_bot.py")
        val liveBot = File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_bot.py")
        val copilot = File(appCtx.filesDir, "bot_data/synced_modules/ai_regime_copilot.py")
        return isGithubActivated(appCtx) &&
            paperBot.exists() && paperBot.length() > 2000L &&
            liveBot.exists() && liveBot.length() > 2000L &&
            copilot.exists() && copilot.length() > 2000L
    }

    fun getSyncedGithubRepoKey(context: Context): String {
        val pp = plainPrefs(context)
        val fromDam = (pp.getString("synced_github_repo_key", "") ?: "").trim()
        if (fromDam.isNotBlank()) return fromDam
        val botPrefs = context.applicationContext.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)
        return (botPrefs.getString("LIVE_gh_secret", "") ?: "")
            .ifBlank { botPrefs.getString("PAPER_gh_secret", "") ?: "" }
            .trim()
    }

    fun consumePendingAutoGithubSync(context: Context): Boolean {
        val pp = plainPrefs(context)
        val pending = pp.getBoolean("pending_auto_github_sync", false)
        if (pending) {
            pp.edit().putBoolean("pending_auto_github_sync", false).commit()
        }
        return pending
    }

    fun lockGithubAndRevertToDummyCode(context: Context) {
        val appCtx = context.applicationContext
        plainPrefs(appCtx).edit()
            .putBoolean("is_github_activated", false)
            .putBoolean("pending_auto_github_sync", false)
            .remove("synced_github_repo_key")
            .commit()
        try {
            securePrefs(appCtx).edit()
                .putBoolean("is_github_activated", false)
                .putBoolean("is_device_unlocked", false)
                .commit()
        } catch (_: Throwable) {}
        try { activationMarkerFile(appCtx).delete() } catch (_: Throwable) {}

        val filesToPurge = listOf(
            File(appCtx.filesDir, "bot_data/PAPER/paper_bot.py"),
            File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_bot.py"),
            File(appCtx.filesDir, "bot_data/PAPER/ai_regime_copilot.py"),
            File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/ai_regime_copilot.py"),
            File(appCtx.filesDir, "bot_data/synced_modules/ai_regime_copilot.py"),
            File(appCtx.filesDir, "bot_data/synced_modules/dynamic_bot_runner.py"),
            File(appCtx.filesDir, "bot_data/synced_modules/radar_engine.py"),
            File(appCtx.filesDir, "bot_data/synced_modules/paper_bot.py"),
            File(appCtx.filesDir, "bot_data/synced_modules/live_bot.py")
        )
        filesToPurge.forEach { f ->
            try { if (f.exists()) f.delete() } catch (_: Throwable) {}
        }
        try {
            appCtx.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE).edit()
                .remove("all_five_modules_sync_status")
                .remove("PAPER_github_sync_status")
                .remove("LIVE_github_sync_status")
                .remove("LIVE_gh_secret")
                .remove("PAPER_gh_secret")
                .commit()
        } catch (_: Throwable) {}
    }

    private fun decodeBase32(base32: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val clean = base32.uppercase().replace("=", "").filter { it in alphabet }
        val out = ArrayList<Byte>()
        var buffer = 0
        var bitsLeft = 0
        for (c in clean) {
            val val5 = alphabet.indexOf(c)
            buffer = (buffer shl 5) or val5
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out.add(((buffer shr (bitsLeft - 8)) and 0xFF).toByte())
                bitsLeft -= 8
            }
        }
        return out.toByteArray()
    }

    fun computeTotpCode(secretBase32: String, timeStepOffset: Long = 0L): String {
        return try {
            val keyBytes = decodeBase32(secretBase32)
            val counter = (System.currentTimeMillis() / 30_000L) + timeStepOffset
            val msg = ByteBuffer.allocate(8).putLong(counter).array()
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
            val hash = mac.doFinal(msg)
            val offset = hash[hash.size - 1].toInt() and 0x0F
            val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)
            val otp = binary % 1_000_000
            "%06d".format(otp)
        } catch (_: Throwable) {
            ""
        }
    }

    suspend fun checkRemoteSingleUserLogout(
        context: Context,
        repoUrl: String,
        branch: String,
        githubToken: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isGithubActivated(context)) return@withContext false
        val devId = getDeviceId(context)
        val pp = plainPrefs(context)

        val needsBaselineAlign = pp.getBoolean("align_remote_epoch_on_next_check", false)
        val webhook = getEmailWebhookUrl(context)
        if (webhook.isNotBlank()) {
            try {
                val statusUrl = "$webhook?action=status&device_id=${URLEncoder.encode(devId, "UTF-8")}"
                val req = Request.Builder().url(statusUrl).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        applyRemoteConfigPayload(context, obj)
                        val remoteEpoch = obj.optInt("epoch", 1)
                        if (needsBaselineAlign) {
                            pp.edit()
                                .putInt("latest_seen_device_epoch", remoteEpoch)
                                .putInt("unlocked_at_epoch", remoteEpoch)
                                .putBoolean("align_remote_epoch_on_next_check", false)
                                .commit()
                        } else {
                            pp.edit().putInt("latest_seen_device_epoch", remoteEpoch).commit()
                            val unlockedEpoch = pp.getInt("unlocked_at_epoch", remoteEpoch)
                            if (remoteEpoch > unlockedEpoch) {
                                lockGithubAndRevertToDummyCode(context)
                                return@withContext true
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        if (repoUrl.isNotBlank() && githubToken.isNotBlank()) {
            try {
                val cleanRepo = repoUrl.removePrefix("https://github.com/").removeSuffix(".git").trim('/')
                val apiUrl = "https://api.github.com/repos/$cleanRepo/contents/auth_control.json?ref=$branch"
                val req = Request.Builder()
                    .url(apiUrl)
                    .addHeader("Authorization", "Bearer $githubToken")
                    .addHeader("Accept", "application/vnd.github+json")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = JSONObject(resp.body?.string() ?: "{}")
                        val encoded = root.optString("content", "").replace("\n", "").replace("\r", "")
                        if (encoded.isNotBlank()) {
                            val decodedJson = String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
                            val ctrl = JSONObject(decodedJson)
                            val deviceEpochs = ctrl.optJSONObject("device_epochs")
                            val remoteEpochForThisDevice = deviceEpochs?.optInt(devId, 1) ?: 1
                            pp.edit().putInt("latest_seen_device_epoch", remoteEpochForThisDevice).commit()
                            val unlockedEpoch = pp.getInt("unlocked_at_epoch", 1)
                            if (remoteEpochForThisDevice > unlockedEpoch) {
                                lockGithubAndRevertToDummyCode(context)
                                return@withContext true
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        false
    }

    suspend fun remoteLogoutSingleDevice(
        context: Context,
        repoUrl: String,
        branch: String,
        githubToken: String,
        targetDeviceId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanDev = targetDeviceId.trim().uppercase()
        if (cleanDev.isBlank()) {
            return@withContext Result.failure(Exception("Enter the target user's Device ID (e.g. AT-7F3A9C)."))
        }

        val webhook = getEmailWebhookUrl(context)
        if (webhook.isNotBlank()) {
            try {
                val logoutUrl = "$webhook?action=logout&device_id=${URLEncoder.encode(cleanDev, "UTF-8")}&key=${URLEncoder.encode(ADMIN_LOGOUT_SECRET, "UTF-8")}"
                val req = Request.Builder().url(logoutUrl).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        return@withContext Result.success("Logged out Device $cleanDev & wiped synced code.")
                    }
                }
            } catch (_: Throwable) {}
        }
        Result.failure(Exception("Could not reach Apps Script webhook."))
    }

    suspend fun adminSetUserPaymentAndPrice(
        context: Context,
        targetDeviceId: String,
        priceInr: Int,
        upiId: String?,
        payeeName: String?,
        upiQrBase64: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        val webhook = getEmailWebhookUrl(context)
        val dev = targetDeviceId.trim().uppercase()
        if (webhook.isBlank() || dev.isBlank()) return@withContext Result.failure(Exception("Missing Device ID or webhook."))
        try {
            val payload = JSONObject().apply {
                put("action", "admin_set_user_payment")
                put("key", ADMIN_LOGOUT_SECRET)
                put("target_device_id", dev)
                put("next_price_inr", priceInr.coerceAtLeast(1))
                if (upiId != null) put("upi_id", upiId.trim())
                if (payeeName != null) put("payee_name", payeeName.trim().ifBlank { "Autonomous AI Trading" })
                if (upiQrBase64 != null) put("upi_qr_base64", upiQrBase64)
            }.toString()
            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    Result.success("Updated \u20B9$priceInr & UPI/QR specifically for $dev.")
                } else {
                    Result.failure(Exception("Server HTTP ${resp.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun encodeChatAttachmentMax30Mb(context: Context, uri: android.net.Uri): Result<String> {
        return try {
            val maxBytes = 30L * 1024L * 1024L
            val fileSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            if (fileSize > maxBytes) {
                return Result.failure(Exception("Selected photo exceeds 30 MB maximum limit."))
            }
            val optsBounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, optsBounds) }
            var sample = 1
            while (optsBounds.outWidth / sample > 1280 || optsBounds.outHeight / sample > 1280) {
                sample *= 2
            }
            val optsDecode = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, optsDecode) }
                ?: return Result.failure(Exception("Could not decode selected photo."))
            val maxDim = 960
            val scale = minOf(1.0f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat())
            val finalBmp = if (scale < 1.0f) {
                android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
            } else bmp
            val baos = java.io.ByteArrayOutputStream()
            finalBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 76, baos)
            val b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
            Result.success(b64)
        } catch (e: Throwable) {
            Result.failure(Exception(e.message ?: "Failed to attach photo."))
        }
    }

    suspend fun fetchSupportChatMessages(context: Context, targetDeviceId: String = getDeviceId(context)): List<ChatMessageItem> = withContext(Dispatchers.IO) {
        val webhook = discoverSelfHostedAdminServer(context, forceRescan = false)
        val dev = targetDeviceId.trim().uppercase()
        if (dev.isBlank()) return@withContext emptyList()
        if (webhook.isNotBlank()) {
            try {
                val url = "$webhook?action=status&device_id=${URLEncoder.encode(dev, "UTF-8")}"
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        val arr = obj.optJSONArray("chat_messages") ?: return@withContext emptyList()
                        return@withContext (0 until arr.length()).mapNotNull { idx ->
                            val m = arr.optJSONObject(idx) ?: return@mapNotNull null
                            ChatMessageItem(
                                ts = m.optLong("ts", 0L),
                                sender = m.optString("sender", "USER"),
                                senderName = m.optString("sender_name", "User"),
                                text = m.optString("text", ""),
                                imageBase64 = m.optString("image_base64", m.optString("screenshot_base64", ""))
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        // GitHub Bridge fallback for mobile data
        val token = getSyncedGithubRepoKey(context)
        if (token.isNotBlank()) {
            try {
                val authHeader = if (token.startsWith("github_pat_")) "Bearer $token" else "token $token"
                val url = "https://api.github.com/repos/$GITHUB_OWNER_REPO/contents/server_state.json?ref=$GITHUB_BRANCH"
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/vnd.github+json")
                    .header("Authorization", authHeader)
                    .header("User-Agent", "AutonomousAITrading-Android")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val wrap = JSONObject(resp.body?.string() ?: "{}")
                        val enc = wrap.optString("content", "").replace("\n", "").replace("\r", "")
                        if (enc.isNotBlank()) {
                            val stateJson = JSONObject(String(android.util.Base64.decode(enc, android.util.Base64.DEFAULT), Charsets.UTF_8))
                            val arr = stateJson.optJSONObject("chats")?.optJSONArray(dev) ?: return@withContext emptyList()
                            return@withContext (0 until arr.length()).mapNotNull { idx ->
                                val m = arr.optJSONObject(idx) ?: return@mapNotNull null
                                ChatMessageItem(
                                    ts = m.optLong("ts", 0L),
                                    sender = m.optString("sender", "USER"),
                                    senderName = m.optString("sender_name", "User"),
                                    text = m.optString("text", ""),
                                    imageBase64 = m.optString("image_base64", m.optString("screenshot_base64", ""))
                                )
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        emptyList()
    }

    private const val GITHUB_OWNER_REPO = "rebelpavan8941-ctrl/App"
    private const val GITHUB_BRANCH = "main"

    private suspend fun fetchStateFromGitHubFallback(context: Context): Boolean = withContext(Dispatchers.IO) {
        val token = getSyncedGithubRepoKey(context)
        if (token.isBlank()) return@withContext false
        val authHeader = if (token.startsWith("github_pat_")) "Bearer $token" else "token $token"
        try {
            val url = "https://api.github.com/repos/$GITHUB_OWNER_REPO/contents/server_state.json?ref=$GITHUB_BRANCH"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", authHeader)
                .header("User-Agent", "AutonomousAITrading-Android")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext false
                val wrap = JSONObject(resp.body?.string() ?: return@withContext false)
                val enc = wrap.optString("content", "").replace("\n", "").replace("\r", "")
                if (enc.isBlank()) return@withContext false
                val stateJson = JSONObject(String(android.util.Base64.decode(enc, android.util.Base64.DEFAULT), Charsets.UTF_8))

                val devId = getDeviceId(context).uppercase().trim()
                val emailQ = getSavedUserEmail(context).lowercase().trim()
                val users = stateJson.optJSONObject("users") ?: JSONObject()
                var resolvedKey = devId
                var foundUser = users.optJSONObject(devId)
                if (foundUser == null && emailQ.isNotBlank()) {
                    val uKeys = users.keys()
                    while (uKeys.hasNext()) {
                        val k = uKeys.next()
                        val cand = users.optJSONObject(k) ?: continue
                        if (cand.optString("email", "").trim().lowercase() == emailQ) {
                            resolvedKey = k
                            foundUser = cand
                            break
                        }
                    }
                }
                val defPay = stateJson.optJSONObject("default_payment_config") ?: JSONObject()
                val userObj = foundUser ?: JSONObject().apply {
                    put("device_id", devId)
                    put("cycle", 1)
                    put("next_price_inr", defPay.optInt("first_month_price", 199))
                    put("status", "NEW_USER")
                }
                if (userObj.optString("upi_id").isBlank()) userObj.put("upi_id", defPay.optString("upi_id", ""))
                if (userObj.optString("payee_name").isBlank()) userObj.put("payee_name", defPay.optString("payee_name", "Autonomous AI Trading"))
                if (userObj.optString("upi_qr_base64").isBlank()) userObj.put("upi_qr_base64", defPay.optString("upi_qr_base64", ""))

                val chats = stateJson.optJSONObject("chats") ?: JSONObject()
                val rootPayload = JSONObject().apply {
                    put("ok", true)
                    put("epoch", userObj.optInt("epoch", 1))
                    put("policy", stateJson.optJSONObject("policy"))
                    put("payment_config", defPay)
                    put("user_subscription", userObj)
                    put("github_repo_key", userObj.optString("github_repo_key", token))
                    put("chat_messages", chats.optJSONArray(resolvedKey) ?: org.json.JSONArray())
                }
                applyRemoteConfigPayload(context, rootPayload)
                val lanUrl = stateJson.optString("lan_server_url", "").trim()
                if (lanUrl.startsWith("http")) {
                    plainPrefs(context).edit().putString("discovered_admin_server_url", lanUrl).apply()
                }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun pushEventToGitHubInbox(context: Context, eventPayload: JSONObject): Boolean = withContext(Dispatchers.IO) {
        val token = getSyncedGithubRepoKey(context)
        if (token.isBlank()) return@withContext false
        val authHeader = if (token.startsWith("github_pat_")) "Bearer $token" else "token $token"
        val devId = getDeviceId(context).uppercase().trim()
        val path = "inbox/$devId.json"
        try {
            val getUrl = "https://api.github.com/repos/$GITHUB_OWNER_REPO/contents/$path?ref=$GITHUB_BRANCH"
            var existingSha = ""
            var existingEvents = org.json.JSONArray()
            val getReq = Request.Builder()
                .url(getUrl)
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", authHeader)
                .header("User-Agent", "AutonomousAITrading-Android")
                .get()
                .build()
            httpClient.newCall(getReq).execute().use { gResp ->
                if (gResp.isSuccessful) {
                    val obj = JSONObject(gResp.body?.string() ?: "{}")
                    existingSha = obj.optString("sha", "")
                    val enc = obj.optString("content", "").replace("\n", "").replace("\r", "")
                    if (enc.isNotBlank()) {
                        val decoded = JSONObject(String(android.util.Base64.decode(enc, android.util.Base64.DEFAULT), Charsets.UTF_8))
                        existingEvents = decoded.optJSONArray("events") ?: org.json.JSONArray()
                    }
                }
            }
            eventPayload.put("event_id", "${devId}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
            eventPayload.put("ts", System.currentTimeMillis())
            existingEvents.put(eventPayload)

            val newFileJson = JSONObject().put("events", existingEvents).toString()
            val putBody = JSONObject().apply {
                put("message", "Inbox event from $devId")
                put("content", android.util.Base64.encodeToString(newFileJson.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP))
                put("branch", GITHUB_BRANCH)
                if (existingSha.isNotBlank()) put("sha", existingSha)
            }
            val putReq = Request.Builder()
                .url("https://api.github.com/repos/$GITHUB_OWNER_REPO/contents/$path")
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", authHeader)
                .header("User-Agent", "AutonomousAITrading-Android")
                .put(putBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(putReq).execute().use { it.isSuccessful }
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun reportClientErrorToAdmin(
        context: Context,
        subsystem: String,
        title: String,
        detail: String,
        severity: String = "WARNING",
        aiFixHint: String = ""
    ) = withContext(Dispatchers.IO) {
        try {
            val devId = getDeviceId(context)
            val uName = getSavedUserName(context).ifBlank { "Trader" }
            val payload = JSONObject().apply {
                put("action", "report_client_error")
                put("device_id", devId)
                put("user_name", uName)
                put("subsystem", subsystem)
                put("severity", severity)
                put("title", title)
                put("detail", detail)
                put("ai_fix_hint", aiFixHint)
            }
            SecurityBridgeCrypto.signOutgoingJson(context, payload, devId, isAdminPrivilege = false)
            val webhook = getEmailWebhookUrl(context)
            if (webhook.isNotBlank()) {
                try {
                    val req = Request.Builder()
                        .url(webhook)
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) return@withContext
                    }
                } catch (_: Throwable) {}
            }
            pushEventToGitHubInbox(context, payload)
        } catch (_: Throwable) {}
    }

    suspend fun submitPaymentScreenshot(
        context: Context,
        imageUri: android.net.Uri,
        utrRef: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val maxAllowedBytes = 15L * 1024L * 1024L
        try {
            val rawBytes = context.contentResolver.openInputStream(imageUri)?.use { input ->
                val baos = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16384)
                var total = 0L
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    total += r
                    if (total > maxAllowedBytes) {
                        return@withContext Result.failure(
                            Exception("You can upload a photo under 15 MB (max 20 MB limit).")
                        )
                    }
                    baos.write(buf, 0, r)
                }
                baos.toByteArray()
            } ?: return@withContext Result.failure(Exception("Unable to read selected screenshot."))

            val bmp = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: return@withContext Result.failure(Exception("Invalid image file. Please select a valid payment screenshot."))

            val maxDim = 1280
            val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
            val scaled = if (scale < 0.99f) {
                android.graphics.Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bmp

            val jpegOut = java.io.ByteArrayOutputStream()
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, jpegOut)
            val b64 = android.util.Base64.encodeToString(jpegOut.toByteArray(), android.util.Base64.NO_WRAP)

            val devId = getDeviceId(context)
            val userName = getSavedUserName(context).ifBlank { "Trader" }
            val userEmail = getSavedUserEmail(context)
            val sub = getUserSubscriptionState(context)

            val payloadObj = JSONObject().apply {
                put("action", "submit_payment_screenshot")
                put("device_id", devId)
                put("user_name", userName)
                put("email", userEmail)
                put("amount_inr", sub.currentPriceInr)
                put("utr_ref", utrRef.trim())
                put("screenshot_base64", b64)
            }
            SecurityBridgeCrypto.signOutgoingJson(context, payloadObj, devId, isAdminPrivilege = false)

            val webhook = discoverSelfHostedAdminServer(context)
            if (webhook.isNotBlank()) {
                try {
                    val req = Request.Builder()
                        .url(webhook)
                        .post(payloadObj.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val obj = JSONObject(resp.body?.string() ?: "{}")
                            if (obj.optBoolean("ok", false)) {
                                val detUtr = obj.optString("detected_utr", "")
                                val utrNote = if (detUtr.isNotBlank()) " (Auto-read UTR: $detUtr)" else ""
                                return@withContext Result.success(
                                    "Payment screenshot submitted$utrNote! Within 24 hrs (or sometimes within 48 hrs, mostly within 24 hrs) your account will get activated."
                                )
                            }
                        }
                    }
                } catch (_: Throwable) {}
            }

            if (pushEventToGitHubInbox(context, payloadObj)) {
                return@withContext Result.success(
                    "Payment screenshot uploaded! Within 24 hrs (or sometimes within 48 hrs, mostly within 24 hrs) your account will get activated."
                )
            }
            Result.failure(Exception("Could not reach Admin Server right now. Please check your internet connection and retry."))
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Screenshot upload failed"))
        }
    }

    suspend fun sendSupportChatMessage(
        context: Context,
        targetDeviceId: String,
        isFromAdmin: Boolean,
        messageText: String,
        imageBase64: String = ""
    ): Result<List<ChatMessageItem>> = withContext(Dispatchers.IO) {
        val webhook = discoverSelfHostedAdminServer(context, forceRescan = false)
        val dev = targetDeviceId.trim().uppercase()
        val clean = messageText.trim()
        if (dev.isBlank() || (clean.isBlank() && imageBase64.isBlank())) {
            return@withContext Result.failure(Exception("Enter a message or attach a photo first."))
        }
        val payloadObj = JSONObject().apply {
            put("action", "send_chat")
            put("device_id", dev)
            put("sender", if (isFromAdmin) "ADMIN" else "USER")
            put("user_name", getSavedUserName(context).ifBlank { "User" })
            put("text", if (clean.isNotBlank()) clean else "[Photo Attachment]")
            if (imageBase64.isNotBlank()) put("image_base64", imageBase64)
            if (isFromAdmin) put("key", ADMIN_LOGOUT_SECRET)
        }.also { SecurityBridgeCrypto.signOutgoingJson(context, it, dev, isAdminPrivilege = isFromAdmin) }

        if (webhook.isNotBlank()) {
            try {
                val req = Request.Builder()
                    .url(webhook)
                    .post(payloadObj.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string() ?: "{}")
                        val arr = obj.optJSONArray("chat_messages")
                        val list = if (arr != null) {
                            (0 until arr.length()).mapNotNull { idx ->
                                val m = arr.optJSONObject(idx) ?: return@mapNotNull null
                                ChatMessageItem(
                                    ts = m.optLong("ts", 0L),
                                    sender = m.optString("sender", "USER"),
                                    senderName = m.optString("sender_name", "User"),
                                    text = m.optString("text", ""),
                                    imageBase64 = m.optString("image_base64", m.optString("screenshot_base64", ""))
                                )
                            }
                        } else emptyList()
                        return@withContext Result.success(list)
                    }
                }
            } catch (_: Throwable) {}
        }
        val pushed = pushEventToGitHubInbox(context, payloadObj)
        if (pushed) {
            val existing = fetchSupportChatMessages(context, dev).toMutableList()
            existing.add(
                ChatMessageItem(
                    ts = System.currentTimeMillis(),
                    sender = if (isFromAdmin) "ADMIN" else "USER",
                    senderName = if (isFromAdmin) "Admin" else "You",
                    text = if (clean.isNotBlank()) clean else "[Photo Attachment]",
                    imageBase64 = imageBase64
                )
            )
            Result.success(existing)
        } else {
            Result.failure(Exception("Could not send message. Check internet connection."))
        }
    }
}
