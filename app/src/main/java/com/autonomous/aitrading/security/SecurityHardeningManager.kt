package com.autonomous.aitrading.security

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.view.WindowManager
import com.autonomous.aitrading.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

data class AdminSecurityPolicy(
    val blockScreenshots: Boolean = true,
    val blockRootAndHooks: Boolean = true,
    val blockRepackagedApk: Boolean = true,
    val redactSensitiveLogs: Boolean = true,
    val globalMaintenanceLock: Boolean = false,
    val autoReinstallRestore: Boolean = true,
    val updatedAtMs: Long = 0L,
    val maintenanceMessage: String = "Server maintenance in progress to upgrade trading modules. Trading is paused temporarily and will resume shortly."
)

data class SecurityAuditStatus(
    val isTampered: Boolean,
    val threats: List<String>,
    val signingSha1: String,
    val policy: AdminSecurityPolicy
)

object SecurityHardeningManager {

    private val http = OkHttpClient()
    private const val PREFS_NAME = "autonomous_security_hardening_prefs"

    // Developer signing SHA-1 certificate fingerprint (protects against APK cloning/re-signing)
    private const val EXPECTED_SIGNING_SHA1 = "C4:90:94:82:AC:CE:6B:16:D7:35:7D:77:72:FA:FD:76:7C:38:AD:3F"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getCurrentPolicy(context: Context): AdminSecurityPolicy {
        val p = prefs(context)
        return AdminSecurityPolicy(
            blockScreenshots = p.getBoolean("pol_block_screenshots", true),
            blockRootAndHooks = p.getBoolean("pol_block_root_hooks", true),
            blockRepackagedApk = p.getBoolean("pol_block_repackaged", true),
            redactSensitiveLogs = p.getBoolean("pol_redact_logs", true),
            globalMaintenanceLock = p.getBoolean("pol_global_lock", false),
            autoReinstallRestore = p.getBoolean("pol_auto_reinstall", true),
            updatedAtMs = p.getLong("pol_updated_ms", 0L),
            maintenanceMessage = p.getString("pol_maintenance_msg", "Server maintenance in progress to upgrade trading modules. Trading is paused temporarily and will resume shortly.") ?: "Server maintenance in progress."
        )
    }

    fun savePolicyLocal(context: Context, policy: AdminSecurityPolicy) {
        prefs(context).edit()
            .putBoolean("pol_block_screenshots", policy.blockScreenshots)
            .putBoolean("pol_block_root_hooks", policy.blockRootAndHooks)
            .putBoolean("pol_block_repackaged", policy.blockRepackagedApk)
            .putBoolean("pol_redact_logs", policy.redactSensitiveLogs)
            .putBoolean("pol_global_lock", policy.globalMaintenanceLock)
            .putBoolean("pol_auto_reinstall", policy.autoReinstallRestore)
            .putLong("pol_updated_ms", if (policy.updatedAtMs > 0L) policy.updatedAtMs else System.currentTimeMillis())
            .putString("pol_maintenance_msg", policy.maintenanceMessage)
            .commit()
    }

    fun applyWindowLeakageProtection(activity: Activity) {
        val policy = getCurrentPolicy(activity)
        try {
            if (policy.blockScreenshots) {
                activity.window.setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE
                )
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        } catch (_: Throwable) {}
    }

    fun getAppSigningSha1(context: Context): String {
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            val rawBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                pi.signatures?.firstOrNull()?.toByteArray()
            } ?: return "UNKNOWN"
            val digest = MessageDigest.getInstance("SHA-1").digest(rawBytes)
            digest.joinToString(":") { "%02X".format(it) }
        } catch (_: Throwable) {
            "UNKNOWN"
        }
    }

    fun auditAndEnforce(context: Context): SecurityAuditStatus {
        val appCtx = context.applicationContext
        val policy = getCurrentPolicy(appCtx)
        val threats = mutableListOf<String>()

        // 1. Package name integrity check
        if (appCtx.packageName != "com.autonomous.aitrading") {
            threats.add("CLONED_PACKAGE:${appCtx.packageName}")
        }

        // 2. Signing certificate integrity check
        val currentSha1 = getAppSigningSha1(appCtx)
        if (policy.blockRepackagedApk && currentSha1 != "UNKNOWN" && !currentSha1.equals(EXPECTED_SIGNING_SHA1, ignoreCase = true)) {
            threats.add("REPACKAGED_SIGNATURE_MISMATCH")
        }

        // 3. Active Debugger / JDWP check (non-admin builds)
        if (!BuildConfig.IS_ADMIN_APK && (Debug.isDebuggerConnected() || Debug.waitingForDebugger())) {
            threats.add("DEBUGGER_ATTACHED")
        }

        // 4. Root / Magisk / Frida / Xposed instrumentation check
        if (!BuildConfig.IS_ADMIN_APK && policy.blockRootAndHooks) {
            val suPaths = listOf(
                "/system/bin/su", "/system/xbin/su", "/sbin/su",
                "/system/app/Superuser.apk", "/data/adb/magisk", "/data/local/tmp/frida-server"
            )
            if (suPaths.any { File(it).exists() }) {
                threats.add("ROOT_ENVIRONMENT_DETECTED")
            }
            try {
                val mapsFile = File("/proc/self/maps")
                if (mapsFile.exists()) {
                    val mapsText = mapsFile.readText(Charsets.UTF_8).lowercase()
                    if (mapsText.contains("frida") || mapsText.contains("xposed") || mapsText.contains("substrate") || mapsText.contains("lsposed")) {
                        threats.add("HOOK_FRAMEWORK_DETECTED")
                    }
                }
            } catch (_: Throwable) {}
        }

        // 5. Admin Global Emergency Kill-Switch check
        if (!BuildConfig.IS_ADMIN_APK && policy.globalMaintenanceLock) {
            threats.add("ADMIN_GLOBAL_LOCKDOWN_ACTIVE")
        }

        val isTampered = threats.isNotEmpty()
        if (isTampered && !BuildConfig.IS_ADMIN_APK) {
            // Immediately purge synced Python code & revert to dummy stubs on compromised/locked device
            DeviceAccessManager.lockGithubAndRevertToDummyCode(appCtx)
            recordLocalSecurityEvent(appCtx, "SECURITY_BLOCK", threats.joinToString(", "))
        }

        return SecurityAuditStatus(
            isTampered = isTampered,
            threats = threats,
            signingSha1 = currentSha1,
            policy = policy
        )
    }

    /**
     * Scrubs API keys, GitHub tokens, webhook URLs, emails, and file paths from logs & UI error messages.
     */
    fun redactSensitiveText(context: Context, input: String): String {
        if (input.isBlank()) return input
        if (!getCurrentPolicy(context).redactSensitiveLogs) return input
        var out = input
        // Redact GitHub PATs
        out = out.replace(Regex("""(ghp_[A-Za-z0-9_]{12,}|github_pat_[A-Za-z0-9_]{16,})"""), "[REDACTED_GH_TOKEN]")
        // Redact Google / Gemini API keys
        out = out.replace(Regex("""AIza[0-9A-Za-z\-_]{20,}"""), "[REDACTED_API_KEY]")
        // Redact Bybit keys/secrets (long alphanumeric tokens >= 18 chars)
        out = out.replace(Regex("""(?<![A-Za-z0-9])[A-Za-z0-9]{18,48}(?![A-Za-z0-9])""")) { m ->
            val tok = m.value
            if (tok.startsWith("UNIFIED_") || tok.startsWith("LIVE_") || tok.startsWith("PAPER_")) tok
            else "${tok.take(3)}***${tok.takeLast(2)}"
        }
        // Redact email addresses
        out = out.replace(Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""), "[REDACTED_EMAIL]")
        // Redact Google Apps Script URLs
        out = out.replace(Regex("""https://script\.google\.com/macros/s/[^\s"']+"""), "[REDACTED_ENDPOINT]")
        return out
    }

    fun recordLocalSecurityEvent(context: Context, eventType: String, details: String) {
        try {
            val p = prefs(context)
            val existing = JSONArray(p.getString("security_audit_log", "[]") ?: "[]")
            val item = JSONObject().apply {
                put("ts", System.currentTimeMillis())
                put("device_id", DeviceAccessManager.getDeviceId(context))
                put("user_name", DeviceAccessManager.getSavedUserName(context).ifBlank { "User" })
                put("edition", if (BuildConfig.IS_ADMIN_APK) "ADMIN" else "USER")
                put("type", eventType)
                put("details", redactSensitiveText(context, details))
            }
            val updated = JSONArray()
            updated.put(item)
            for (i in 0 until minOf(existing.length(), 49)) {
                updated.put(existing.get(i))
            }
            p.edit().putString("security_audit_log", updated.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun getLocalSecurityEvents(context: Context): List<JSONObject> {
        return try {
            val arr = JSONArray(prefs(context).getString("security_audit_log", "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Syncs live Admin security policy & reports user activity / threat telemetry to the Admin dashboard.
     */
    suspend fun syncTelemetryAndPolicy(
        context: Context,
        activeAccount: String,
        activeCoinsCount: Int,
        walletBalanceUsdt: Double = 0.0,
        currentEquityUsdt: Double = 0.0,
        monthlyProfitUsdt: Double = 0.0,
        threats: List<String> = emptyList()
    ): AdminSecurityPolicy = withContext(Dispatchers.IO) {
        val current = getCurrentPolicy(context)
        val webhook = DeviceAccessManager.getEmailWebhookUrl(context)
        if (webhook.isBlank()) return@withContext current

        val devId = DeviceAccessManager.getDeviceId(context)
        val userName = DeviceAccessManager.getSavedUserName(context).ifBlank {
            if (BuildConfig.IS_ADMIN_APK) "Admin Owner" else "User"
        }

        try {
            val payload = JSONObject().apply {
                put("action", "telemetry")
                put("key", DeviceAccessManager.ADMIN_LOGOUT_SECRET)
                put("device_id", devId)
                put("user_name", userName)
                put("email", DeviceAccessManager.getSavedUserEmail(context))
                put("edition", if (BuildConfig.IS_ADMIN_APK) "ADMIN" else "USER")
                put("activated", DeviceAccessManager.isGithubActivated(context))
                put("active_account", activeAccount)
                put("wallet_balance_usdt", walletBalanceUsdt)
                put("current_equity_usdt", currentEquityUsdt)
                put("monthly_profit_usdt", monthlyProfitUsdt)
                put("ist_month_key", DeviceAccessManager.getCurrentIstMonthKey())
                put("active_coins", activeCoinsCount)
                put("threats", JSONArray(threats))
                put("ts", System.currentTimeMillis())
            }.also {
                SecurityBridgeCrypto.signOutgoingJson(context, it, devId, isAdminPrivilege = false)
            }.toString()

            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bodyStr = resp.body?.string() ?: "{}"
                    val obj = JSONObject(bodyStr)
                    DeviceAccessManager.applyRemoteConfigPayload(context, obj)
                    val polObj = obj.optJSONObject("policy")
                    if (polObj != null) {
                        val synced = AdminSecurityPolicy(
                            blockScreenshots = polObj.optBoolean("block_screenshots", current.blockScreenshots),
                            blockRootAndHooks = polObj.optBoolean("block_root_hooks", current.blockRootAndHooks),
                            blockRepackagedApk = polObj.optBoolean("block_repackaged", current.blockRepackagedApk),
                            redactSensitiveLogs = polObj.optBoolean("redact_logs", current.redactSensitiveLogs),
                            globalMaintenanceLock = polObj.optBoolean("global_lock", current.globalMaintenanceLock),
                            autoReinstallRestore = polObj.optBoolean("auto_reinstall", current.autoReinstallRestore),
                            updatedAtMs = polObj.optLong("updated_ms", System.currentTimeMillis())
                        )
                        savePolicyLocal(context, synced)
                        return@withContext synced
                    }
                }
            }
        } catch (_: Throwable) {}
        current
    }

    suspend fun pushPolicyFromAdmin(context: Context, policy: AdminSecurityPolicy): Result<String> = withContext(Dispatchers.IO) {
        savePolicyLocal(context, policy)
        val webhook = DeviceAccessManager.getEmailWebhookUrl(context)
        if (webhook.isBlank()) {
            return@withContext Result.success("Saved policy locally on Admin device.")
        }
        try {
            val payload = JSONObject().apply {
                put("action", "set_policy")
                put("key", DeviceAccessManager.ADMIN_LOGOUT_SECRET)
                put("policy", JSONObject().apply {
                    put("block_screenshots", policy.blockScreenshots)
                    put("block_root_hooks", policy.blockRootAndHooks)
                    put("block_repackaged", policy.blockRepackagedApk)
                    put("redact_logs", policy.redactSensitiveLogs)
                    put("global_lock", policy.globalMaintenanceLock)
                    put("auto_reinstall", policy.autoReinstallRestore)
                    put("updated_ms", System.currentTimeMillis())
                })
            }.toString()
            val req = Request.Builder()
                .url(webhook)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    Result.success("Security policy pushed live to all User APKs.")
                } else {
                    Result.success("Saved locally (Cloud sync HTTP ${resp.code}).")
                }
            }
        } catch (e: Exception) {
            Result.success("Saved locally (${e.message ?: "offline"}).")
        }
    }

    suspend fun fetchAdminFleetReport(context: Context): JSONObject = withContext(Dispatchers.IO) {
        val webhook = DeviceAccessManager.getEmailWebhookUrl(context)
        if (webhook.isNotBlank()) {
            try {
                val url = "$webhook?action=fleet&key=${URLEncoder.encode(DeviceAccessManager.ADMIN_LOGOUT_SECRET, "UTF-8")}"
                val req = Request.Builder().url(url).get().build()
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val txt = resp.body?.string() ?: "{}"
                        val obj = JSONObject(txt)
                        if (obj.has("devices") || obj.has("alerts")) return@withContext obj
                    }
                }
            } catch (_: Throwable) {}
        }
        JSONObject().apply {
            put("devices", JSONArray())
            put("alerts", JSONArray(getLocalSecurityEvents(context)))
        }
    }
}
