package com.autonomous.aitrading.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object SecurityBridgeCrypto {

    private const val BRIDGE_DOMAIN_SALT = "AT_ZERO_LEAK_BRIDGE_2026_V2::HMAC_SHA256"
    private const val LEGACY_ADMIN_KEY = "AT_ADMIN_941_REBEL"
    private const val MAX_CLOCK_SKEW_MS = 5L * 60_000L

    private val seenNonces = ConcurrentHashMap<String, Long>()

    private fun deriveBridgeMasterKey(): ByteArray {
        val material = "$BRIDGE_DOMAIN_SALT::$LEGACY_ADMIN_KEY"
        return MessageDigest.getInstance("SHA-256").digest(material.toByteArray(StandardCharsets.UTF_8))
    }

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun generateNonce(): String {
        val buf = ByteArray(16)
        SecureRandom().nextBytes(buf)
        return Base64.encodeToString(buf, Base64.NO_WRAP or Base64.URL_SAFE)
    }

    fun computeHmacHex(canonicalData: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(deriveBridgeMasterKey(), "HmacSHA256"))
        val raw = mac.doFinal(canonicalData.toByteArray(StandardCharsets.UTF_8))
        return raw.joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        val ab = a.toByteArray(StandardCharsets.UTF_8)
        val bb = b.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(ab, bb)
    }

    fun getAppCertSha256(context: Context): String {
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                pi.signatures?.firstOrNull()?.toByteArray()
            } ?: return "UNKNOWN"
            MessageDigest.getInstance("SHA-256").digest(certBytes).joinToString(":") { "%02X".format(it) }
        } catch (_: Throwable) {
            "UNKNOWN"
        }
    }

    /**
     * Signs an outgoing JSON request with timestamp, random nonce, and HMAC-SHA256 digest.
     */
    fun signOutgoingJson(
        context: Context,
        payload: JSONObject,
        deviceId: String,
        isAdminPrivilege: Boolean = false
    ): SignedPacket {
        val ts = System.currentTimeMillis()
        val nonce = generateNonce()
        val action = payload.optString("action", "unknown")
        val cleanDev = deviceId.trim().uppercase().ifBlank { "UNKNOWN" }

        if (!payload.has("device_id") || payload.optString("device_id").isBlank()) {
            payload.put("device_id", cleanDev)
        }
        payload.put("ts_ms", ts)
        payload.put("nonce", nonce)
        payload.put("sender_pkg", context.packageName)
        payload.put("cert_sha256", getAppCertSha256(context))
        if (isAdminPrivilege) {
            payload.put("key", LEGACY_ADMIN_KEY)
        }

        val canonical = "$ts|$nonce|$cleanDev|$action|${if (isAdminPrivilege) "ADMIN" else "USER"}"
        val sig = computeHmacHex(canonical)
        payload.put("hmac_sig", sig)

        return SignedPacket(
            bodyJson = payload.toString(),
            timestampMs = ts,
            nonce = nonce,
            signatureHex = sig,
            deviceId = cleanDev
        )
    }

    /**
     * Verifies incoming packet signature and blocks replay attacks (> 5 min old or reused nonce).
     */
    fun verifyIncomingPacket(
        body: JSONObject,
        headerTs: String?,
        headerNonce: String?,
        headerSig: String?,
        requireAdminPrivilege: Boolean
    ): VerificationResult {
        val now = System.currentTimeMillis()
        // Prune expired nonces
        val it = seenNonces.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > MAX_CLOCK_SKEW_MS * 2) it.remove()
        }

        val ts = headerTs?.toLongOrNull() ?: body.optLong("ts_ms", 0L)
        val nonce = headerNonce?.takeIf { it.isNotBlank() } ?: body.optString("nonce", "")
        val sig = headerSig?.takeIf { it.isNotBlank() } ?: body.optString("hmac_sig", "")
        val action = body.optString("action", "unknown")
        val devId = body.optString("device_id", body.optString("target_device_id", "UNKNOWN"))
            .trim().uppercase().ifBlank { "UNKNOWN" }

        // If HMAC signature is present, strictly enforce anti-replay & constant-time HMAC check
        if (sig.isNotBlank() && ts > 0L && nonce.isNotBlank()) {
            if (kotlin.math.abs(now - ts) > MAX_CLOCK_SKEW_MS) {
                return VerificationResult(false, "EXPIRED_TIMESTAMP_REPLAY_BLOCKED")
            }
            if (seenNonces.putIfAbsent(nonce, now) != null) {
                return VerificationResult(false, "DUPLICATE_NONCE_REPLAY_BLOCKED")
            }
            val role = if (requireAdminPrivilege) "ADMIN" else "USER"
            val expected = computeHmacHex("$ts|$nonce|$devId|$action|$role")
            if (!constantTimeEquals(sig, expected)) {
                return VerificationResult(false, "INVALID_HMAC_SIGNATURE")
            }
            return VerificationResult(true, "HMAC_VERIFIED")
        }

        // Backward-compatible fallback for legacy admin key if not yet upgraded
        if (requireAdminPrivilege) {
            val legacyKey = body.optString("key", "")
            if (constantTimeEquals(legacyKey, LEGACY_ADMIN_KEY)) {
                return VerificationResult(true, "LEGACY_KEY_VERIFIED")
            }
            return VerificationResult(false, "UNAUTHORIZED_ADMIN_REQUEST")
        }

        return VerificationResult(true, "PUBLIC_USER_ACTION")
    }

    /**
     * Strips any exchange API keys/secrets or passwords so sensitive credentials never leak into server state or logs.
     */
    fun sanitizeInboundUserJson(obj: JSONObject) {
        val forbiddenKeys = listOf(
            "api_key", "api_secret", "bybit_key", "bybit_secret",
            "paper_api_key", "paper_api_secret", "live_api_key", "live_api_secret",
            "gemini_api_key", "gemini_ai_studio_api_key",
            "gh_token", "github_token", "paper_gh_token", "live_gh_token",
            "password", "raw_password"
        )
        for (k in forbiddenKeys) {
            if (obj.has(k)) obj.remove(k)
        }
    }

    data class SignedPacket(
        val bodyJson: String,
        val timestampMs: Long,
        val nonce: String,
        val signatureHex: String,
        val deviceId: String
    )

    data class VerificationResult(
        val valid: Boolean,
        val reason: String
    )
}
