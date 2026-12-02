package com.autonomous.aitrading.sync

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import com.autonomous.aitrading.bridge.BotRuntimeBridge
import com.autonomous.aitrading.model.AccountMode
import com.autonomous.aitrading.model.AccountState
import com.autonomous.aitrading.security.DeviceAccessManager
import com.autonomous.aitrading.security.SecurityHardeningManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Automatically saves encrypted snapshots whenever settings or reports change,
 * and auto-detects + restores everything when the user deletes and reinstalls the app.
 */
object ReinstallVaultManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient()
    @Volatile
    private var debounceJob: Job? = null

    private fun deriveDeviceAesKey(context: Context): SecretKeySpec {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "AUTONOMOUS_FALLBACK_DEVICE_ID"
        val material = "AT_REINSTALL_VAULT_V1::$androidId::${context.packageName}"
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun vaultFileName(context: Context): String {
        val devId = DeviceAccessManager.getDeviceId(context).replace("[^A-Za-z0-9_-]".toRegex(), "_")
        return ".at_vault_${devId}.enc"
    }

    private fun encryptJson(context: Context, plainJson: String): String {
        val key = deriveDeviceAesKey(context)
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return JSONObject().apply {
            put("v", 1)
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        }.toString()
    }

    private fun decryptJson(context: Context, wrapperStr: String): String? {
        return try {
            val wrapper = JSONObject(wrapperStr)
            val iv = Base64.decode(wrapper.getString("iv"), Base64.NO_WRAP)
            val data = Base64.decode(wrapper.getString("data"), Base64.NO_WRAP)
            val key = deriveDeviceAesKey(context)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Triggers an automatic encrypted save 1.5s after any settings, coin list, strategy, or report change.
     */
    fun scheduleAutoSave(context: Context) {
        val appCtx = context.applicationContext
        if (!SecurityHardeningManager.getCurrentPolicy(appCtx).autoReinstallRestore) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(1_500L)
            saveSnapshotNow(appCtx)
        }
    }

    suspend fun saveSnapshotNow(context: Context) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        try {
            val bridge = BotRuntimeBridge.getInstance(appCtx)
            val botPrefs = appCtx.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)
            val repCache = appCtx.getSharedPreferences("autonomous_reports_cache", Context.MODE_PRIVATE)

            val paperCfg = bridge.loadFullAccountConfig(AccountMode.PAPER, AccountState())
            val liveCfg = bridge.loadFullAccountConfig(AccountMode.LIVE, AccountState())

            val histFile = File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json")
            val histRaw = if (histFile.exists()) {
                try { histFile.readText(Charsets.UTF_8) } catch (_: Throwable) { "" }
            } else ""

            val resetsFile = File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/report_resets.json")
            val resetsRaw = if (resetsFile.exists()) {
                try { resetsFile.readText(Charsets.UTF_8) } catch (_: Throwable) { "" }
            } else ""

            val payload = JSONObject().apply {
                put("saved_at_ms", System.currentTimeMillis())
                put("device_id", DeviceAccessManager.getDeviceId(appCtx))
                put("user_name", DeviceAccessManager.getSavedUserName(appCtx))
                put("user_email", DeviceAccessManager.getSavedUserEmail(appCtx))
                put("user_pass_hash", DeviceAccessManager.getSavedUserPasswordHash(appCtx))
                put("github_activated", DeviceAccessManager.isGithubActivated(appCtx))
                val subSt = DeviceAccessManager.getUserSubscriptionState(appCtx)
                put("sub_cycle", subSt.cycle)
                put("sub_next_price_inr", subSt.currentPriceInr)
                put("sub_activated_at_ms", subSt.activatedAtMs)
                put("sub_expires_at_ms", subSt.expiresAtMs)

                // Paper & Live settings & credentials (encrypted inside AES-256-GCM vault)
                put("paper_endpoint", bridge.getEndpoint(AccountMode.PAPER))
                put("paper_api_key", bridge.getApiKey(AccountMode.PAPER))
                put("paper_api_secret", bridge.getApiSecret(AccountMode.PAPER))
                put("paper_max_pos", paperCfg.maxOpenPositions)
                put("paper_risk_pct", paperCfg.riskPerTradePct)
                put("paper_sl_pct", paperCfg.stopLossPct)
                put("paper_tp_pct", paperCfg.takeProfitPct)
                put("paper_leverage", paperCfg.leverage)
                put("paper_crypto_en", paperCfg.cryptoEnabled)
                put("paper_forex_en", paperCfg.forexEnabled)

                put("live_endpoint", bridge.getEndpoint(AccountMode.LIVE))
                put("live_api_key", bridge.getApiKey(AccountMode.LIVE))
                put("live_api_secret", bridge.getApiSecret(AccountMode.LIVE))
                put("live_max_pos", liveCfg.maxOpenPositions)
                put("live_risk_pct", liveCfg.riskPerTradePct)
                put("live_sl_pct", liveCfg.stopLossPct)
                put("live_tp_pct", liveCfg.takeProfitPct)
                put("live_leverage", liveCfg.leverage)
                put("live_crypto_en", liveCfg.cryptoEnabled)
                put("live_forex_en", liveCfg.forexEnabled)

                // Watchlists, Gemini key & GitHub config
                put("paper_coins", JSONArray(bridge.loadPaperCoins(emptyList())))
                put("gemini_api_key", bridge.getGeminiApiKey())
                put("ai_copilot_enabled", bridge.aiAutomationEnabledFlow.value)
                val pGh = bridge.getGitHubConfig(AccountMode.PAPER)
                val lGh = bridge.getGitHubConfig(AccountMode.LIVE)
                put("paper_gh_branch", pGh.branch)
                put("paper_gh_token", pGh.secretKey)
                put("live_gh_branch", lGh.branch)
                put("live_gh_token", lGh.secretKey)

                // Reports & Reset timestamps
                put("live_reports_history_raw", histRaw)
                put("report_resets_raw", resetsRaw)
                put("cached_live_period_summaries", repCache.getString("cached_live_period_summaries", "") ?: "")
                put("cached_live_closed_summary", repCache.getString("cached_live_closed_summary", "") ?: "")
                put("reset_overall_ms", botPrefs.getLong("live_reports_reset_epoch_ms", 0L))
                put("reset_weekly_ms", botPrefs.getLong("live_reports_weekly_reset_ms", 0L))
                put("reset_monthly_ms", botPrefs.getLong("live_reports_monthly_reset_ms", 0L))
                put("reset_yearly_ms", botPrefs.getLong("live_reports_yearly_reset_ms", 0L))
            }.toString()

            // 1. Local on-device encrypted backup (stays 100% on user's phone, never sent to server)
            val localEncryptedBlob = encryptJson(appCtx, payload)
            writeToSurvivableMediaStore(appCtx, vaultFileName(appCtx), localEncryptedBlob)

            // 2. Server Cloud Backup: strictly strip ALL API keys, secrets & tokens so user keys NEVER touch the server
            val serverSafeJson = JSONObject(payload).apply {
                remove("paper_api_key")
                remove("paper_api_secret")
                remove("live_api_key")
                remove("live_api_secret")
                remove("gemini_api_key")
                remove("paper_gh_token")
                remove("live_gh_token")
            }.toString()
            val serverEncryptedBlob = encryptJson(appCtx, serverSafeJson)

            val webhook = DeviceAccessManager.getEmailWebhookUrl(appCtx)
            if (webhook.isNotBlank()) {
                try {
                    val cloudBody = JSONObject().apply {
                        put("action", "save_vault")
                        put("key", DeviceAccessManager.ADMIN_LOGOUT_SECRET)
                        put("device_id", DeviceAccessManager.getDeviceId(appCtx))
                        put("vault_blob", serverEncryptedBlob)
                    }.toString()
                    val req = Request.Builder()
                        .url(webhook)
                        .post(cloudBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    http.newCall(req).execute().close()
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    private fun writeToSurvivableMediaStore(context: Context, fileName: String, content: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
            val args = arrayOf(fileName)

            var existingUri = resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                args,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    ContentUris.withAppendedId(collection, cursor.getLong(0))
                } else null
            }

            if (existingUri == null) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AutonomousAITrading")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                existingUri = resolver.insert(collection, values)
                if (existingUri != null) {
                    resolver.openOutputStream(existingUri, "w")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                    val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    resolver.update(existingUri, done, null, null)
                }
            } else {
                resolver.openOutputStream(existingUri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            }
        } catch (_: Throwable) {}
    }

    private fun readFromSurvivableMediaStore(context: Context, fileName: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
            val args = arrayOf(fileName)
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                    resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Automatically detects a fresh app install and fetches/restores all settings,
     * API credentials, coins, GitHub tokens, and performance reports from the encrypted vault.
     */
    suspend fun autoDetectAndRestoreIfFreshInstall(context: Context): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!SecurityHardeningManager.getCurrentPolicy(appCtx).autoReinstallRestore) return@withContext null

        val botPrefs = appCtx.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)
        if (botPrefs.getBoolean("reinstall_vault_checked", false)) return@withContext null
        botPrefs.edit().putBoolean("reinstall_vault_checked", true).commit()

        val bridge = BotRuntimeBridge.getInstance(appCtx)
        val hasLocalData = bridge.getApiKey(AccountMode.LIVE).isNotBlank() ||
            bridge.getApiKey(AccountMode.PAPER).isNotBlank() ||
            File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json").exists()

        if (hasLocalData) return@withContext null

        // 1. Try local MediaStore survivable vault first, then fallback to Cloud Vault
        var encryptedBlob = readFromSurvivableMediaStore(appCtx, vaultFileName(appCtx))
        if (encryptedBlob.isNullOrBlank()) {
            val webhook = DeviceAccessManager.getEmailWebhookUrl(appCtx)
            if (webhook.isNotBlank()) {
                try {
                    val body = JSONObject().apply {
                        put("action", "load_vault")
                        put("key", DeviceAccessManager.ADMIN_LOGOUT_SECRET)
                        put("device_id", DeviceAccessManager.getDeviceId(appCtx))
                    }.toString()
                    val req = Request.Builder()
                        .url(webhook)
                        .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val obj = JSONObject(resp.body?.string() ?: "{}")
                            encryptedBlob = obj.optString("vault_blob", "")
                        }
                    }
                } catch (_: Throwable) {}
            }
        }

        if (encryptedBlob.isNullOrBlank()) return@withContext null
        val plain = decryptJson(appCtx, encryptedBlob!!) ?: return@withContext null

        return@withContext try {
            val obj = JSONObject(plain)
            val savedUser = obj.optString("user_name", "")
            val savedEmail = obj.optString("user_email", "")
            val savedPassHash = obj.optString("user_pass_hash", "")
            if (savedEmail.isNotBlank() || savedUser.isNotBlank()) {
                DeviceAccessManager.markRequireLoginAfterReinstall(appCtx, savedUser.ifBlank { "Trader" }, savedEmail)
            }
            DeviceAccessManager.restoreSubscriptionStateFromVault(
                context = appCtx,
                cycle = obj.optInt("sub_cycle", 1),
                nextPriceInr = obj.optInt("sub_next_price_inr", 199),
                activatedAtMs = obj.optLong("sub_activated_at_ms", 0L),
                expiresAtMs = obj.optLong("sub_expires_at_ms", 0L)
            )

            // Restore Paper & Live credentials & full settings
            val pEnd = obj.optString("paper_endpoint", "https://api-testnet.bybit.com")
            val pKey = obj.optString("paper_api_key", "").ifBlank { bridge.getApiKey(AccountMode.PAPER) }
            val pSec = obj.optString("paper_api_secret", "").ifBlank { bridge.getApiSecret(AccountMode.PAPER) }
            if (pKey.isNotBlank() || pSec.isNotBlank()) {
                bridge.saveApiCredentials(AccountMode.PAPER, pEnd, pKey, pSec)
            }
            val basePaper = bridge.loadFullAccountConfig(AccountMode.PAPER, AccountState())
            bridge.saveFullAccountConfig(
                AccountMode.PAPER,
                basePaper.copy(
                    bybitEndpoint = pEnd,
                    bybitApiKey = pKey,
                    bybitApiSecret = pSec,
                    maxOpenPositions = obj.optInt("paper_max_pos", basePaper.maxOpenPositions),
                    riskPerTradePct = obj.optDouble("paper_risk_pct", basePaper.riskPerTradePct),
                    stopLossPct = obj.optDouble("paper_sl_pct", basePaper.stopLossPct),
                    takeProfitPct = obj.optDouble("paper_tp_pct", basePaper.takeProfitPct),
                    leverage = obj.optInt("paper_leverage", basePaper.leverage),
                    cryptoEnabled = obj.optBoolean("paper_crypto_en", basePaper.cryptoEnabled),
                    forexEnabled = obj.optBoolean("paper_forex_en", basePaper.forexEnabled)
                )
            )

            val lEnd = obj.optString("live_endpoint", "https://api.bybit.com")
            val lKey = obj.optString("live_api_key", "").ifBlank { bridge.getApiKey(AccountMode.LIVE) }
            val lSec = obj.optString("live_api_secret", "").ifBlank { bridge.getApiSecret(AccountMode.LIVE) }
            if (lKey.isNotBlank() || lSec.isNotBlank()) {
                bridge.saveApiCredentials(AccountMode.LIVE, lEnd, lKey, lSec)
            }
            val baseLive = bridge.loadFullAccountConfig(AccountMode.LIVE, AccountState())
            bridge.saveFullAccountConfig(
                AccountMode.LIVE,
                baseLive.copy(
                    bybitEndpoint = lEnd,
                    bybitApiKey = lKey,
                    bybitApiSecret = lSec,
                    maxOpenPositions = obj.optInt("live_max_pos", baseLive.maxOpenPositions),
                    riskPerTradePct = obj.optDouble("live_risk_pct", baseLive.riskPerTradePct),
                    stopLossPct = obj.optDouble("live_sl_pct", baseLive.stopLossPct),
                    takeProfitPct = obj.optDouble("live_tp_pct", baseLive.takeProfitPct),
                    leverage = obj.optInt("live_leverage", baseLive.leverage),
                    cryptoEnabled = obj.optBoolean("live_crypto_en", baseLive.cryptoEnabled),
                    forexEnabled = obj.optBoolean("live_forex_en", baseLive.forexEnabled)
                )
            )

            // Restore coins, Gemini key & GitHub config
            val coinsArr = obj.optJSONArray("paper_coins")
            if (coinsArr != null && coinsArr.length() > 0) {
                val restoredCoins = (0 until coinsArr.length()).mapNotNull { coinsArr.optString(it).ifBlank { null } }
                if (restoredCoins.isNotEmpty()) bridge.savePaperCoins(restoredCoins)
            }
            val gemKey = obj.optString("gemini_api_key", "")
            if (gemKey.isNotBlank()) bridge.saveGeminiApiKey(gemKey)

            val pTok = obj.optString("paper_gh_token", "")
            val lTok = obj.optString("live_gh_token", "")
            if (pTok.isNotBlank()) {
                bridge.saveGitHubConfig(
                    AccountMode.PAPER,
                    BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                    obj.optString("paper_gh_branch", "main"),
                    pTok,
                    "Restored after reinstall"
                )
            }
            if (lTok.isNotBlank()) {
                bridge.saveGitHubConfig(
                    AccountMode.LIVE,
                    BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                    obj.optString("live_gh_branch", "main"),
                    lTok,
                    "Restored after reinstall"
                )
            }

            // Restore Performance Reports & Reset timestamps
            val histRaw = obj.optString("live_reports_history_raw", "")
            if (histRaw.isNotBlank()) {
                val histFile = File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json")
                histFile.parentFile?.mkdirs()
                histFile.writeText(histRaw, Charsets.UTF_8)
            }
            val resetsRaw = obj.optString("report_resets_raw", "")
            if (resetsRaw.isNotBlank()) {
                val resetsFile = File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/report_resets.json")
                resetsFile.parentFile?.mkdirs()
                resetsFile.writeText(resetsRaw, Charsets.UTF_8)
            }

            val repCache = appCtx.getSharedPreferences("autonomous_reports_cache", Context.MODE_PRIVATE).edit()
            val cPeriod = obj.optString("cached_live_period_summaries", "")
            if (cPeriod.isNotBlank()) repCache.putString("cached_live_period_summaries", cPeriod)
            val cClosed = obj.optString("cached_live_closed_summary", "")
            if (cClosed.isNotBlank()) repCache.putString("cached_live_closed_summary", cClosed)
            repCache.commit()

            botPrefs.edit()
                .putLong("live_reports_reset_epoch_ms", obj.optLong("reset_overall_ms", 0L))
                .putLong("live_reports_weekly_reset_ms", obj.optLong("reset_weekly_ms", 0L))
                .putLong("live_reports_monthly_reset_ms", obj.optLong("reset_monthly_ms", 0L))
                .putLong("live_reports_yearly_reset_ms", obj.optLong("reset_yearly_ms", 0L))
                .commit()

            "Welcome back! Detected previous installation and automatically restored your settings, API credentials, watchlists & performance reports."
        } catch (_: Throwable) {
            null
        }
    }
}
