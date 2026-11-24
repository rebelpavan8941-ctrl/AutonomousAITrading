package com.autonomous.aitrading.sync

import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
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

    private val httpClient = OkHttpClient()
    private val driveFileScope = Scope("https://www.googleapis.com/auth/drive.file")
    private val prefs = context.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)

    fun saveConnectedAccount(email: String, token: String = "") {
        prefs.edit()
            .putString("gdrive_connected_email", email)
            .putBoolean("gdrive_is_connected", email.isNotBlank())
            .putString("gdrive_access_token", token)
            .apply()
    }

    fun getSavedConnectedEmail(): String = prefs.getString("gdrive_connected_email", "") ?: ""
    fun isSavedConnected(): Boolean = prefs.getBoolean("gdrive_is_connected", false)
    fun getSavedAccessToken(): String = prefs.getString("gdrive_access_token", "") ?: ""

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

    fun extractAuthorizationFromIntent(data: Intent?): AuthorizationResult? {
        if (data == null) return null
        return try {
            Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    fun createGoogleAccountPickerIntent(): Intent {
        return AccountManager.newChooseAccountIntent(
            null,
            null,
            arrayOf("com.google"),
            true,
            "Select your Google account for Drive backup",
            null,
            null,
            null
        )
    }

    private fun getOrCreateAppFolderId(accessToken: String): String? {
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
            if (resp.isSuccessful) {
                val files = JSONObject(resp.body?.string() ?: "{}").optJSONArray("files")
                if (files != null && files.length() > 0) {
                    return files.getJSONObject(0).optString("id")
                }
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
            if (resp.isSuccessful) {
                return JSONObject(resp.body?.string() ?: "{}").optString("id")
            }
        }
        return null
    }

    private fun findExistingFileId(accessToken: String, folderId: String?, fileName: String): String? {
        val parentFilter = if (!folderId.isNullOrBlank()) " and '$folderId' in parents" else ""
        val query = URLEncoder.encode("name='$fileName'$parentFilter and trashed=false", "UTF-8")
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

            val effectiveToken = accessToken.ifBlank { getSavedAccessToken() }
            if (effectiveToken.isBlank()) {
                return@withContext Result.failure(Exception("Google Drive authorization token missing. Tap Reconnect Google Account."))
            }

            val folderId = getOrCreateAppFolderId(effectiveToken)
            val existingId = findExistingFileId(effectiveToken, folderId, fileName)

            val metadataJson = JSONObject().apply {
                put("name", fileName)
                put("mimeType", "application/json")
                if (existingId.isNullOrBlank() && !folderId.isNullOrBlank()) {
                    put("parents", JSONArray(listOf(folderId)))
                }
            }.toString()

            val multipartBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("metadata", null, metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addFormDataPart("file", fileName, jsonContent.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val reqBuilder = Request.Builder()
                .addHeader("Authorization", "Bearer $effectiveToken")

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
                if (response.isSuccessful) {
                    Result.success("Saved locally & synced to Drive /AutonomousAITrading/")
                } else {
                    Result.failure(Exception("Drive API HTTP ${response.code}: ${response.message}"))
                }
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
                val paperCfg = File(context.filesDir, "bot_data/PAPER/paper_runtime_config.json")
                if (paperCfg.exists()) {
                    filesToUpload.add("paper_runtime_config.json" to paperCfg.readText())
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
            Result.success("Uploaded $uploadedCount file(s) to Google Drive /AutonomousAITrading/")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}