package com.autonomous.aitrading.sync

import android.content.Context
import android.content.Intent
import com.autonomous.aitrading.model.GoogleDriveConfigUi
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

class GoogleDriveSyncManager(private val context: Context) {

    companion object {
        const val APP_PACKAGE_NAME = "com.autonomous.aitrading"
        const val SIGNING_SHA1 = "C4:90:94:82:AC:CE:6B:16:D7:35:7D:77:72:FA:FD:76:7C:38:AD:3F"
    }

    private val httpClient = OkHttpClient()
    private val driveFileScope = Scope("https://www.googleapis.com/auth/drive.file")
    private val prefs = context.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)

    fun saveConnectedAccount(email: String, token: String = "") {
        val validConnection = email.isNotBlank() && token.isNotBlank()
        prefs.edit()
            .putString("gdrive_connected_email", if (validConnection) email else "")
            .putBoolean("gdrive_is_connected", validConnection)
            .putString("gdrive_access_token", if (validConnection) token else "")
            .apply()
    }

    fun saveConfig(cfg: GoogleDriveConfigUi) {
        prefs.edit()
            .putString("gdrive_connected_email", cfg.connectedEmail)
            .putBoolean("gdrive_is_connected", cfg.isConnected)
            .putBoolean("gdrive_auto_sync", cfg.autoSyncEnabled)
            .putBoolean("gdrive_sync_reports", cfg.syncReports)
            .putBoolean("gdrive_sync_ml_models", cfg.syncMlModels)
            .putBoolean("gdrive_sync_app_data", cfg.syncAppData)
            .putString("gdrive_last_status", cfg.lastSyncStatus)
            .apply()
    }

    fun loadConfig(): GoogleDriveConfigUi {
        val savedTok = getSavedAccessToken()
        val connected = prefs.getBoolean("gdrive_is_connected", false) && savedTok.isNotBlank()
        val email = if (connected) (prefs.getString("gdrive_connected_email", "Google Drive Authorized") ?: "Google Drive Authorized") else ""
        val defaultStatus = if (connected) {
            "Connected ($email) \u2022 Dual Local + Drive Sync Active"
        } else {
            "Not connected \u2022 Sign in with Google to auto-sync"
        }
        return GoogleDriveConfigUi(
            connectedEmail = email,
            isConnected = connected,
            autoSyncEnabled = prefs.getBoolean("gdrive_auto_sync", true),
            syncReports = prefs.getBoolean("gdrive_sync_reports", true),
            syncMlModels = prefs.getBoolean("gdrive_sync_ml_models", true),
            syncAppData = prefs.getBoolean("gdrive_sync_app_data", true),
            lastSyncStatus = prefs.getString("gdrive_last_status", defaultStatus) ?: defaultStatus
        )
    }

    fun getSavedConnectedEmail(): String = prefs.getString("gdrive_connected_email", "") ?: ""
    fun isSavedConnected(): Boolean = prefs.getBoolean("gdrive_is_connected", false) && getSavedAccessToken().isNotBlank()
    fun getSavedAccessToken(): String = prefs.getString("gdrive_access_token", "") ?: ""
    fun getSavedFolderId(): String = prefs.getString("gdrive_folder_id", "") ?: ""

    suspend fun requestDriveAuthorization(): AuthorizationResult {
        val authRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(driveFileScope))
            .build()
        return suspendCancellableCoroutine { continuation ->
            Identity.getAuthorizationClient(context)
                .authorize(authRequest)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.success(result))
                    }
                }
                .addOnFailureListener { exception ->
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.failure(exception))
                    }
                }
        }
    }

    suspend fun refreshAccessTokenSilently(): String {
        return try {
            val res = requestDriveAuthorization()
            if (!res.hasResolution() && !res.accessToken.isNullOrBlank()) {
                val fresh = res.accessToken!!
                prefs.edit()
                    .putString("gdrive_access_token", fresh)
                    .putBoolean("gdrive_is_connected", true)
                    .apply()
                fresh
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    fun formatAuthError(e: Throwable): String {
        val apiCode = (e as? ApiException)?.statusCode
        return if (apiCode == 10 || apiCode == 16 || e.message?.contains("10:") == true) {
            "OAuth Client ID needed in Google Cloud Console for package $APP_PACKAGE_NAME & SHA-1 $SIGNING_SHA1"
        } else {
            e.localizedMessage ?: "Google Sign-In failed"
        }
    }

    fun extractAuthorizationFromIntent(data: Intent?): AuthorizationResult? {
        if (data == null) return null
        return try {
            Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
        } catch (e: Exception) {
            lastIntentAuthError = formatAuthError(e)
            null
        }
    }

    var lastIntentAuthError: String = ""

    fun diagnoseCanceledAuthIntent(data: Intent?): String {
        if (lastIntentAuthError.isNotBlank()) {
            val err = lastIntentAuthError
            lastIntentAuthError = ""
            return err
        }
        if (data != null) {
            try {
                Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            } catch (e: Exception) {
                return formatAuthError(e)
            }
        }
        return "Google OAuth rejected after account selection (Code 10/16). In Google Cloud Console -> Credentials, add an Android OAuth Client ID for package $APP_PACKAGE_NAME & SHA-1 $SIGNING_SHA1, enable Google Drive API, and add your Gmail under OAuth Consent Screen -> Test Users."
    }

    private fun extractDriveApiError(rawBody: String?, code: Int, fallbackMsg: String): String {
        if (!rawBody.isNullOrBlank()) {
            try {
                val msg = JSONObject(rawBody).optJSONObject("error")?.optString("message", "") ?: ""
                if (msg.isNotBlank()) return "Drive HTTP $code: $msg"
            } catch (_: Throwable) {}
        }
        return "Drive HTTP $code: $fallbackMsg"
    }

    private fun getOrCreateAppFolderId(accessToken: String): Pair<String?, String?> {
        val query = URLEncoder.encode(
            "name='AutonomousAITrading' and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)")
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.newCall(searchReq).execute().use { resp ->
            val bodyStr = resp.body?.string()
            if (resp.isSuccessful) {
                val files = JSONObject(bodyStr ?: "{}").optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val fid = files.getJSONObject(0).optString("id")
                    if (fid.isNotBlank()) {
                        prefs.edit().putString("gdrive_folder_id", fid).apply()
                        return Pair(fid, null)
                    }
                }
            } else {
                return Pair(null, extractDriveApiError(bodyStr, resp.code, resp.message))
            }
        }

        val folderMeta = JSONObject().apply {
            put("name", "AutonomousAITrading")
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString()

        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(folderMeta.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(createReq).execute().use { resp ->
            val bodyStr = resp.body?.string()
            if (resp.isSuccessful) {
                val fid = JSONObject(bodyStr ?: "{}").optString("id")
                if (fid.isNotBlank()) {
                    prefs.edit().putString("gdrive_folder_id", fid).apply()
                    return Pair(fid, null)
                }
            } else {
                return Pair(null, extractDriveApiError(bodyStr, resp.code, resp.message))
            }
        }
        return Pair(null, "Unable to create /AutonomousAITrading/ folder on Drive.")
    }

    private fun findExistingFileId(accessToken: String, folderId: String, fileName: String): String? {
        val query = URLEncoder.encode("name='$fileName' and '$folderId' in parents and trashed=false", "UTF-8")
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id)")
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) {
                val files = JSONObject(resp.body?.string() ?: "{}").optJSONArray("files")
                if (files != null && files.length() > 0) {
                    return files.getJSONObject(0).optString("id")
                }
            }
        }
        return null
    }

    private fun uploadSingleFileWithToken(
        token: String,
        folderId: String,
        fileName: String,
        jsonContent: String
    ): Pair<Int, String> {
        val existingId = findExistingFileId(token, folderId, fileName)
        val metadataJson = JSONObject().apply {
            put("name", fileName)
            put("mimeType", "application/json")
            if (existingId.isNullOrBlank()) {
                put("parents", JSONArray(listOf(folderId)))
            }
        }.toString()

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("metadata", null, metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addFormDataPart("file", fileName, jsonContent.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val reqBuilder = Request.Builder()
            .addHeader("Authorization", "Bearer $token")

        val request = if (!existingId.isNullOrBlank()) {
            reqBuilder
                .url("https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=multipart")
                .patch(multipartBody)
                .build()
        } else {
            reqBuilder
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
                .post(multipartBody)
                .build()
        }

        httpClient.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string()
            return if (response.isSuccessful) {
                Pair(response.code, "OK")
            } else {
                Pair(response.code, extractDriveApiError(bodyStr, response.code, response.message))
            }
        }
    }

    suspend fun saveLocallyAndUploadToDrive(
        accessToken: String,
        subFolder: String,
        fileName: String,
        jsonContent: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val localDir = File(context.filesDir, subFolder).apply { mkdirs() }
            val localFile = File(localDir, fileName)
            localFile.writeText(jsonContent, Charsets.UTF_8)

            var effectiveToken = accessToken.ifBlank { getSavedAccessToken() }.ifBlank { refreshAccessTokenSilently() }
            if (effectiveToken.isBlank()) {
                return@withContext Result.failure(Exception("Google Drive not authorized yet. Tap 'Sign in with Google' to grant Drive access."))
            }

            var (folderId, folderErr) = getOrCreateAppFolderId(effectiveToken)
            if (folderId.isNullOrBlank() && folderErr?.contains("401") == true) {
                val refreshed = refreshAccessTokenSilently()
                if (refreshed.isNotBlank()) {
                    effectiveToken = refreshed
                    val retryFolder = getOrCreateAppFolderId(effectiveToken)
                    folderId = retryFolder.first
                    folderErr = retryFolder.second
                }
            }
            if (folderId.isNullOrBlank()) {
                return@withContext Result.failure(Exception(folderErr ?: "Could not access /AutonomousAITrading/ folder on Drive."))
            }

            var (code, msg) = uploadSingleFileWithToken(effectiveToken, folderId, fileName, jsonContent)
            if (code == 401) {
                val refreshed = refreshAccessTokenSilently()
                if (refreshed.isNotBlank()) {
                    effectiveToken = refreshed
                    val retry = uploadSingleFileWithToken(effectiveToken, folderId, fileName, jsonContent)
                    code = retry.first
                    msg = retry.second
                }
            }

            if (code in 200..299) {
                Result.success("Saved locally & synced to Drive /AutonomousAITrading/")
            } else {
                Result.failure(Exception(msg))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncAllAppBackupsToDrive(
        accessToken: String,
        syncReports: Boolean,
        syncMlModels: Boolean,
        syncAppData: Boolean,
        reportsSnapshotJson: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val filesToUpload = mutableListOf<Pair<String, String>>()
            if (syncReports) {
                filesToUpload.add("trade_reports_backup.json" to reportsSnapshotJson)
            }
            if (syncMlModels) {
                val paperMaster = File(context.filesDir, "ml_models/PAPER/UNIFIED_PORTFOLIO_MASTER.json")
                if (paperMaster.exists()) {
                    filesToUpload.add("PAPER_UNIFIED_PORTFOLIO_MASTER.json" to paperMaster.readText())
                }
                val liveMaster = File(context.filesDir, "ml_models/LIVE/UNIFIED_PORTFOLIO_MASTER.json")
                if (liveMaster.exists()) {
                    filesToUpload.add("LIVE_UNIFIED_PORTFOLIO_MASTER.json" to liveMaster.readText())
                }
            }
            if (syncAppData) {
                val extraFiles = listOf(
                    "LIVE_ai_copilot_memory.json" to File(context.filesDir, "bot_data/LIVE_ACCOUNT/ai_copilot_memory.json"),
                    "PAPER_ai_adopted_strategies.json" to File(context.filesDir, "bot_data/PAPER/ai_adopted_strategies.json"),
                    "LIVE_reports_history.json" to File(context.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json"),
                    "paper_runtime_config.json" to File(context.filesDir, "bot_data/PAPER/paper_runtime_config.json"),
                    "paper_trained_results.json" to File(context.filesDir, "bot_data/PAPER/paper_trained_results.json"),
                    "live_engine_state.json" to File(context.filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
                )
                for ((driveName, f) in extraFiles) {
                    if (f.exists() && f.length() in 1L..8_000_000L) {
                        filesToUpload.add(driveName to f.readText())
                    }
                }
            }
            if (filesToUpload.isEmpty()) {
                filesToUpload.add("autonomous_ai_status.json" to reportsSnapshotJson)
            }

            var uploadedCount = 0
            for ((name, content) in filesToUpload) {
                val r = saveLocallyAndUploadToDrive(accessToken, "drive_backups", name, content)
                if (r.isFailure) return@withContext r
                uploadedCount++
            }
            prefs.edit().putLong("gdrive_last_sync_ms", System.currentTimeMillis()).apply()
            Result.success("Uploaded $uploadedCount file(s) to Drive /AutonomousAITrading/")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun restoreAllAppBackupsFromDrive(
        accessToken: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val effectiveToken = accessToken.ifBlank { getSavedAccessToken() }.ifBlank { refreshAccessTokenSilently() }
        if (effectiveToken.isBlank()) {
            return@withContext Result.failure(Exception("Google Drive authorization token missing. Tap 'Sign in with Google'."))
        }

        try {
            val (folderId, folderErr) = getOrCreateAppFolderId(effectiveToken)
            if (folderId.isNullOrBlank()) {
                return@withContext Result.failure(Exception(folderErr ?: "Could not locate /AutonomousAITrading/ folder on Google Drive."))
            }

            val fileTargets = listOf(
                "PAPER_UNIFIED_PORTFOLIO_MASTER.json" to File(context.filesDir, "ml_models/PAPER/UNIFIED_PORTFOLIO_MASTER.json"),
                "LIVE_UNIFIED_PORTFOLIO_MASTER.json" to File(context.filesDir, "ml_models/LIVE/UNIFIED_PORTFOLIO_MASTER.json"),
                "LIVE_ai_copilot_memory.json" to File(context.filesDir, "bot_data/LIVE_ACCOUNT/ai_copilot_memory.json"),
                "PAPER_ai_adopted_strategies.json" to File(context.filesDir, "bot_data/PAPER/ai_adopted_strategies.json"),
                "LIVE_reports_history.json" to File(context.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json"),
                "paper_runtime_config.json" to File(context.filesDir, "bot_data/PAPER/paper_runtime_config.json")
            )

            var restoredCount = 0
            for ((driveName, localFile) in fileTargets) {
                val fileId = findExistingFileId(effectiveToken, folderId, driveName) ?: continue
                val dlReq = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                    .addHeader("Authorization", "Bearer $effectiveToken")
                    .get()
                    .build()
                httpClient.newCall(dlReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val content = resp.body?.string().orEmpty()
                        if (content.isNotBlank() && content.trimStart().startsWith("{")) {
                            localFile.parentFile?.mkdirs()
                            localFile.writeText(content, Charsets.UTF_8)
                            restoredCount++
                        }
                    }
                }
            }
            if (restoredCount == 0) {
                Result.failure(Exception("No backup files found in Google Drive /AutonomousAITrading/."))
            } else {
                Result.success("Restored $restoredCount backup file(s) from Google Drive.")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
