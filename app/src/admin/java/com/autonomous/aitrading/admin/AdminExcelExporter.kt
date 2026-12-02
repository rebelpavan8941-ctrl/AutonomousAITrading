package com.autonomous.aitrading.admin

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object AdminExcelExporter {

    private const val FILE_NAME = "AutonomousAITrading_Users_Report.xlsx"

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun colLetter(idxZeroBased: Int): String {
        var n = idxZeroBased
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.toString()
    }

    suspend fun autoGenerateUsersExcel(
        context: Context,
        devices: List<JSONObject>,
        istMonthKey: String
    ): Pair<File, Uri?> = withContext(Dispatchers.IO) {
        val headers = listOf(
            "Device ID",
            "User Name",
            "Email (Drive Bound)",
            "Edition",
            "Active Mode",
            "Account Balance (USDT)",
            "Current Month Profit ($istMonthKey USDT)",
            "Last Month Profit (USDT)",
            "Subscription Status",
            "Cycle (Month #)",
            "Price (INR)",
            "Days Left (31d)",
            "Active 48h Password",
            "UPI Ref / UTR",
            "Last Seen (IST)"
        )

        val istFmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }
        val now = System.currentTimeMillis()

        val sheetRowsXml = StringBuilder()
        sheetRowsXml.append("<row r=\"1\">")
        headers.forEachIndexed { cIdx, h ->
            val ref = "${colLetter(cIdx)}1"
            sheetRowsXml.append("<c r=\"$ref\" s=\"1\" t=\"inlineStr\"><is><t>${xmlEscape(h)}</t></is></c>")
        }
        sheetRowsXml.append("</row>\n")

        devices.forEachIndexed { idx, d ->
            val rNum = idx + 2
            val devId = d.optString("device_id", "")
            val uName = d.optString("user_name", "User")
            val email = d.optString("email", "")
            val edition = d.optString("edition", "USER")
            val mode = d.optString("active_account", "PAPER")
            val bal = d.optDouble("wallet_balance_usdt", 0.0)
            val curProfit = d.optDouble("monthly_profit_usdt", 0.0)
            val prevProfit = d.optDouble("last_month_profit_usdt", 0.0)
            val status = d.optString("status", "NEW_USER")
            val cycle = d.optInt("cycle", 1)
            val price = d.optInt("next_price_inr", 199)
            val expMs = d.optLong("expires_at_ms", 0L)
            val daysLeft = if (expMs > now) (((expMs - now) / 86_400_000L).toInt() + 1) else 0
            val otp = d.optString("otp_code", "")
            val utr = d.optString("utr_ref", "")
            val lastSeen = d.optLong("last_seen_ms", 0L).let { if (it > 0L) istFmt.format(Date(it)) else "" }

            val cells: List<Any> = listOf(
                devId, uName, email, edition, mode,
                bal, curProfit, prevProfit,
                status, cycle, price, daysLeft,
                otp, utr, lastSeen
            )

            sheetRowsXml.append("<row r=\"$rNum\">")
            cells.forEachIndexed { cIdx, v ->
                val ref = "${colLetter(cIdx)}$rNum"
                when (v) {
                    is Number -> sheetRowsXml.append("<c r=\"$ref\"><v>$v</v></c>")
                    else -> sheetRowsXml.append("<c r=\"$ref\" t=\"inlineStr\"><is><t>${xmlEscape(v.toString())}</t></is></c>")
                }
            }
            sheetRowsXml.append("</row>\n")
        }

        val xlsxBytes = buildXlsxZipBytes(sheetRowsXml.toString())

        val appBackupDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "admin_reports").apply { mkdirs() }
        val localFile = File(appBackupDir, FILE_NAME)
        localFile.writeBytes(xlsxBytes)

        val mediaUri = writeExcelToDownloads(context, FILE_NAME, xlsxBytes)
        localFile to mediaUri
    }

    private fun buildXlsxZipBytes(rowsXml: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun addEntry(path: String, xml: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            addEntry("[Content_Types].xml", listOf(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">",
                "  <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>",
                "  <Default Extension=\"xml\" ContentType=\"application/xml\"/>",
                "  <Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>",
                "  <Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>",
                "  <Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>",
                "</Types>"
            ).joinToString("\n"))

            addEntry("_rels/.rels", listOf(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">",
                "  <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>",
                "</Relationships>"
            ).joinToString("\n"))

            addEntry("xl/workbook.xml", listOf(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
                "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">",
                "  <sheets>",
                "    <sheet name=\"Users &amp; Subscriptions\" sheetId=\"1\" r:id=\"rId1\"/>",
                "  </sheets>",
                "</workbook>"
            ).joinToString("\n"))

            addEntry("xl/_rels/workbook.xml.rels", listOf(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">",
                "  <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>",
                "  <Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>",
                "</Relationships>"
            ).joinToString("\n"))

            addEntry("xl/styles.xml", listOf(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
                "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">",
                "  <fonts count=\"2\">",
                "    <font><sz val=\"11\"/><name val=\"Calibri\"/></font>",
                "    <font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font>",
                "  </fonts>",
                "  <fills count=\"2\">",
                "    <fill><patternFill patternType=\"none\"/></fill>",
                "    <fill><patternFill patternType=\"gray125\"/></fill>",
                "  </fills>",
                "  <borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>",
                "  <cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>",
                "  <cellXfs count=\"2\">",
                "    <xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>",
                "    <xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>",
                "  </cellXfs>",
                "</styleSheet>"
            ).joinToString("\n"))

            addEntry("xl/worksheets/sheet1.xml", listOf(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
                "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">",
                "  <sheetData>",
                rowsXml,
                "  </sheetData>",
                "</worksheet>"
            ).joinToString("\n"))
        }
        return baos.toByteArray()
    }

    private fun writeExcelToDownloads(context: Context, fileName: String, bytes: ByteArray): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
            val args = arrayOf(fileName)

            var uri = resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)?.use { c ->
                if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null
            }

            if (uri == null) {
                val vals = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AutonomousAITrading")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                uri = resolver.insert(collection, vals)
                if (uri != null) {
                    resolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                }
            } else {
                resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
            }
            uri
        } catch (_: Throwable) {
            null
        }
    }
}
