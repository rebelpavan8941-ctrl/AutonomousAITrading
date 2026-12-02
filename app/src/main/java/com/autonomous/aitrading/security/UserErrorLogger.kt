package com.autonomous.aitrading.security

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class UserErrorLogEntry(
    val id: String,
    val tsMs: Long,
    val timeIst: String,
    val severity: String, // CRITICAL, WARNING
    val category: String, // SERVER, GITHUB_SYNC, AUTH, PAYMENT
    val title: String,
    val detail: String
)

object UserErrorLogger {
    private const val FILE_NAME = "trading_app_error_logs.json"
    private const val MAX_LOGS = 100
    private val lock = Any()

    private fun logFile(ctx: Context): File =
        File(ctx.applicationContext.filesDir, FILE_NAME)

    private fun formatIst(ms: Long): String {
        val sdf = SimpleDateFormat("dd MMM, hh:mm:ss a 'IST'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        return sdf.format(Date(ms))
    }

    fun logError(
        ctx: Context,
        severity: String,
        category: String,
        title: String,
        detail: String
    ) {
        synchronized(lock) {
            try {
                val f = logFile(ctx)
                val arr = if (f.exists()) {
                    try { JSONArray(f.readText(Charsets.UTF_8)) } catch (_: Throwable) { JSONArray() }
                } else JSONArray()

                val now = System.currentTimeMillis()
                if (arr.length() > 0) {
                    val last = arr.optJSONObject(0)
                    if (last != null &&
                        last.optString("category") == category &&
                        last.optString("title") == title &&
                        (now - last.optLong("ts_ms", 0L)) < 45_000L
                    ) {
                        return
                    }
                }

                val entry = JSONObject().apply {
                    put("id", UUID.randomUUID().toString().take(8))
                    put("ts_ms", now)
                    put("severity", severity.uppercase())
                    put("category", category.uppercase())
                    put("title", title)
                    put("detail", detail)
                }

                val next = JSONArray()
                next.put(entry)
                val cap = minOf(arr.length(), MAX_LOGS - 1)
                for (i in 0 until cap) {
                    next.put(arr.get(i))
                }
                f.writeText(next.toString(), Charsets.UTF_8)
            } catch (_: Throwable) {}
        }
    }

    fun getLogs(ctx: Context): List<UserErrorLogEntry> = synchronized(lock) {
        try {
            val f = logFile(ctx)
            if (!f.exists()) return emptyList()
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                val ts = o.optLong("ts_ms", 0L)
                UserErrorLogEntry(
                    id = o.optString("id", "$idx"),
                    tsMs = ts,
                    timeIst = if (ts > 0L) formatIst(ts) else "",
                    severity = o.optString("severity", "WARNING"),
                    category = o.optString("category", "SERVER"),
                    title = o.optString("title", "Connection Error"),
                    detail = o.optString("detail", "")
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun clearLogs(ctx: Context) = synchronized(lock) {
        try {
            val f = logFile(ctx)
            if (f.exists()) f.delete()
        } catch (_: Throwable) {}
    }
}
