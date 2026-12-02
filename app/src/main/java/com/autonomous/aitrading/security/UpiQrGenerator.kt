package com.autonomous.aitrading.security

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.Locale

object UpiQrGenerator {

    fun buildAmountLockedUpiUri(
        upiId: String,
        payeeName: String,
        amountInr: Int,
        deviceId: String,
        cycle: Int = 1
    ): String {
        val cleanUpi = upiId.trim()
        if (cleanUpi.isBlank()) return ""
        val cleanPayee = payeeName.trim().ifBlank { "Autonomous AI Trading" }
        val amtFormatted = String.format(Locale.US, "%.2f", amountInr.coerceAtLeast(1).toDouble())
        val note = "AT-${deviceId.trim().uppercase()}-M${cycle.coerceAtLeast(1)}"
        return Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pa", cleanUpi)
            .appendQueryParameter("pn", cleanPayee)
            .appendQueryParameter("am", amtFormatted)
            .appendQueryParameter("cu", "INR")
            .appendQueryParameter("tn", note)
            .build()
            .toString()
    }

    fun generateQrBitmap(payload: String, sizePx: Int = 512): Bitmap? {
        if (payload.isBlank()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}
