package com.autonomous.aitrading.admin

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.model.AppUiState
import com.autonomous.aitrading.security.DeviceAccessManager
import com.autonomous.aitrading.security.SecurityHardeningManager
import com.autonomous.aitrading.ui.components.StatusBadge
import com.autonomous.aitrading.ui.components.TradingCard
import com.autonomous.aitrading.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object AdminPanelProvider {

    const val isAdminEdition: Boolean = true

    @Composable
    fun AdminPanelMenuCard(onOpenAdminPanel: () -> Unit) {
        val ctx = LocalContext.current
        val policy = remember { SecurityHardeningManager.getCurrentPolicy(ctx) }
        TradingCard(
            borderColor = WarningAmber.copy(alpha = 0.7f),
            modifier = Modifier.clickable { onOpenAdminPanel() }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.AdminPanelSettings,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Admin Security & Active Users Panel",
                            color = WarningAmber,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = if (policy.globalMaintenanceLock) {
                                "EMERGENCY LOCKDOWN ACTIVE • Tap to manage"
                            } else {
                                "Active Users, Balances, Profits, Per-User UPI/QR, Chat & Shield"
                            },
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open Admin Panel",
                    tint = WarningAmber
                )
            }
        }
    }

    @Composable
    fun AdminPanelScreenContent(uiState: AppUiState) {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()

        var policy by remember { mutableStateOf(SecurityHardeningManager.getCurrentPolicy(ctx)) }
        var statusMsg by remember { mutableStateOf("Admin Panel Synced • Auto-updating Google Sheet & Excel.") }
        var isSyncing by remember { mutableStateOf(false) }

        val myDevId = remember { DeviceAccessManager.getDeviceId(ctx) }
        var totpSecret by remember { mutableStateOf(DeviceAccessManager.getOrCreateTotpSecretBase32(ctx)) }
        var adminEmail by remember { mutableStateOf(DeviceAccessManager.getAdminNotificationEmail(ctx)) }
        var emailHook by remember { mutableStateOf(DeviceAccessManager.getEmailWebhookUrl(ctx)) }
        var targetLogoutDevId by remember { mutableStateOf("") }

        var istMonthKey by remember { mutableStateOf(DeviceAccessManager.getCurrentIstMonthKey()) }
        var googleSheetUrl by remember { mutableStateOf("") }
        var fleetDevices by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
        val chatsByDevice = remember { mutableStateMapOf<String, List<JSONObject>>() }
        var fleetAlerts by remember { mutableStateOf<List<JSONObject>>(SecurityHardeningManager.getLocalSecurityEvents(ctx)) }
        var excelUri by remember { mutableStateOf<Uri?>(null) }
        var excelPathText by remember { mutableStateOf("Downloads/AutonomousAITrading/AutonomousAITrading_Users_Report.xlsx") }

        val customPriceEdits = remember { mutableStateMapOf<String, String>() }
        val customUpiEdits = remember { mutableStateMapOf<String, String>() }
        val customQrEdits = remember { mutableStateMapOf<String, String>() }
        val chatReplyDrafts = remember { mutableStateMapOf<String, String>() }
        var pendingQrTargetDevice by remember { mutableStateOf("") }

        val istFmt = remember {
            SimpleDateFormat("dd MMM yyyy, hh:mm a 'IST'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("Asia/Kolkata")
            }
        }

        suspend fun reloadFleetAndExportExcel() {
            isSyncing = true
            try {
                val report = SecurityHardeningManager.fetchAdminFleetReport(ctx)
                istMonthKey = report.optString("ist_month", DeviceAccessManager.getCurrentIstMonthKey())
                googleSheetUrl = report.optString("sheet_url", "")
                val dArr = report.optJSONArray("devices") ?: JSONArray()
                val aArr = report.optJSONArray("alerts") ?: JSONArray()
                val loadedDevs = (0 until dArr.length()).mapNotNull { dArr.optJSONObject(it) }
                fleetDevices = loadedDevs

                loadedDevs.forEach { d ->
                    val id = d.optString("device_id", "")
                    if (id.isNotBlank()) {
                        if (!customPriceEdits.containsKey(id)) {
                            customPriceEdits[id] = d.optInt("next_price_inr", 199).toString()
                        }
                        if (!customUpiEdits.containsKey(id)) {
                            customUpiEdits[id] = d.optString("upi_id", "")
                        }
                        if (!customQrEdits.containsKey(id) && d.optString("upi_qr_base64", "").isNotBlank()) {
                            customQrEdits[id] = d.optString("upi_qr_base64", "")
                        }
                    }
                }

                val chatsObj = report.optJSONObject("chats")
                if (chatsObj != null) {
                    chatsByDevice.clear()
                    val keys = chatsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = chatsObj.optJSONArray(k) ?: JSONArray()
                        chatsByDevice[k] = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    }
                }

                val remoteAlerts = (0 until aArr.length()).mapNotNull { aArr.optJSONObject(it) }
                fleetAlerts = (remoteAlerts + SecurityHardeningManager.getLocalSecurityEvents(ctx)).take(25)

                val (f, uri) = AdminExcelExporter.autoGenerateUsersExcel(ctx, loadedDevs, istMonthKey)
                excelUri = uri
                excelPathText = "Downloads/AutonomousAITrading/${f.name}"
            } catch (_: Throwable) {}
            isSyncing = false
        }

        LaunchedEffect(Unit) {
            reloadFleetAndExportExcel()
        }

        val pickUserQrLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent()
        ) { uri ->
            val targetDev = pendingQrTargetDevice
            if (uri != null && targetDev.isNotBlank()) {
                scope.launch(Dispatchers.IO) {
                    try {
                        val rawBytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@launch
                        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@launch
                        val scaled = Bitmap.createScaledBitmap(decoded, 260, 260, true)
                        val out = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        withContext(Dispatchers.Main) {
                            customQrEdits[targetDev] = b64
                            statusMsg = "QR loaded for $targetDev! Tap 'ASSIGN UPI / QR & PRICE TO THIS USER' to send."
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            statusMsg = "QR error: ${e.message}"
                        }
                    }
                }
            }
        }

        // =====================================================================
        // SECTION 1: ACTIVE USERS, BALANCES, PROFITS, PER-USER UPI/QR & CHAT
        // =====================================================================
        TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.65f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("ACTIVE USERS & SUBSCRIPTIONS (${fleetDevices.size})", color = EmeraldAccent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Profit Cycle: $istMonthKey (Auto-resets 1st of month IST)", color = TextSecondary, fontSize = 10.sp)
                }
                TextButton(onClick = { scope.launch { reloadFleetAndExportExcel() } }) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Sync", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Google Sheet & Local Excel Auto-Sync Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ElevatedSubSurface)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("GOOGLE SPREADSHEET & EXCEL AUTO-SYNC", color = WarningAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = "Edit any user's price in Google Sheets (Column K) or type APPROVE (Column L) ? the user's app auto-detects it.",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (googleSheetUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(googleSheetUrl)))
                                } catch (_: Throwable) {}
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("OPEN GOOGLE SHEET", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                val targetUri = excelUri
                                if (targetUri != null) {
                                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(targetUri, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    ctx.startActivity(Intent.createChooser(viewIntent, "Open User Excel Report"))
                                } else {
                                    statusMsg = "Saved Excel at $excelPathText"
                                }
                            } catch (_: Throwable) {
                                statusMsg = "Saved Excel at $excelPathText"
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("OPEN EXCEL (.XLSX)", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (fleetDevices.isEmpty()) {
                Text("No users registered yet. Once a user logs in, their profile, balances, profit & support chat appear here.", color = TextSecondary, fontSize = 11.sp)
            } else {
                fleetDevices.forEach { dev ->
                    val dId = dev.optString("device_id", "UNKNOWN")
                    val uName = dev.optString("user_name", "User")
                    val uEmail = dev.optString("email", "No email")
                    val walletBal = dev.optDouble("wallet_balance_usdt", 0.0)
                    val curEquity = dev.optDouble("current_equity_usdt", walletBal)
                    val curProfit = dev.optDouble("monthly_profit_usdt", 0.0)
                    val prevProfit = dev.optDouble("last_month_profit_usdt", 0.0)
                    val subStatus = dev.optString("status", "NEW_USER")
                    val cycle = dev.optInt("cycle", 1)
                    val actMs = dev.optLong("activated_at_ms", 0L)
                    val expMs = dev.optLong("expires_at_ms", 0L)
                    val actDateStr = if (actMs > 0L) istFmt.format(Date(actMs)) else "Not activated yet"
                    val expDateStr = if (expMs > 0L) istFmt.format(Date(expMs)) else "-"
                    val daysLeft = if (expMs > System.currentTimeMillis()) (((expMs - System.currentTimeMillis()) / 86_400_000L).toInt() + 1) else 0
                    val activeOtp = dev.optString("otp_code", "")
                    val utr = dev.optString("utr_ref", "")

                    val userQrB64 = customQrEdits[dId] ?: ""
                    val userQrBmp = remember(userQrB64) {
                        try {
                            if (userQrB64.isNotBlank()) {
                                val b = Base64.decode(userQrB64, Base64.DEFAULT)
                                BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
                            } else null
                        } catch (_: Throwable) { null }
                    }

                    val userChatList = chatsByDevice[dId] ?: emptyList()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSubSurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Header: User Name, Email & Subscription Status
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("$uName • $dId", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                                Text(uEmail, color = TextSecondary, fontSize = 11.sp)
                            }
                            StatusBadge(
                                text = if (subStatus == "ACTIVE") "ACTIVE (${daysLeft}d)" else subStatus,
                                color = when (subStatus) {
                                    "ACTIVE" -> EmeraldAccent
                                    "PENDING_APPROVAL", "OTP_RESEND_REQUESTED" -> WarningAmber
                                    else -> AlertRed
                                }
                            )
                        }

                        // Balances, Monthly Profit & Activation Date/Time
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(PrimaryCanvas.copy(alpha = 0.6f))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(String.format(Locale.US, "Wallet Balance: %.2f USDT", walletBal), color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(String.format(Locale.US, "Current Balance: %.2f USDT", curEquity), color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = String.format(Locale.US, "Profit Earned ($istMonthKey): %+.2f USDT", curProfit),
                                    color = if (curProfit >= 0.0) EmeraldAccent else AlertRed,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(String.format(Locale.US, "Last Mo: %+.2f", prevProfit), color = TextSecondary, fontSize = 10.sp)
                            }
                            Text("Subscribed & Activated: $actDateStr", color = TextSecondary, fontSize = 10.sp)
                            if (expMs > 0L) {
                                Text("Valid Until (31d): $expDateStr ? Cycle #$cycle", color = WarningAmber, fontSize = 10.sp)
                            }
                            if (utr.isNotBlank()) {
                                Text("Submitted UPI Ref / UTR: $utr", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            if (activeOtp.length == 6) {
                                Text("Active 48h Password in User App: $activeOtp", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }

                        // Targeted UPI, QR & Subscription Price ONLY for THIS Specific User
                        Text("TARGETED SUBSCRIPTION & UPI/QR FOR $uName", color = WarningAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = customPriceEdits[dId] ?: "199",
                                onValueChange = { customPriceEdits[dId] = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Price (?) [1st=199]", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(0.45f)
                            )
                            OutlinedTextField(
                                value = customUpiEdits[dId] ?: "",
                                onValueChange = { customUpiEdits[dId] = it },
                                label = { Text("UPI ID for this user", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(0.55f)
                            )
                        }

                        if (userQrBmp != null) {
                            Image(
                                bitmap = userQrBmp,
                                contentDescription = "User UPI QR",
                                modifier = Modifier
                                    .size(110.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pendingQrTargetDevice = dId
                                    pickUserQrLauncher.launch("image/*")
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("PICK QR", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        isSyncing = true
                                        val pVal = (customPriceEdits[dId] ?: "199").toIntOrNull() ?: 199
                                        val res = DeviceAccessManager.adminSetUserPaymentAndPrice(
                                            context = ctx,
                                            targetDeviceId = dId,
                                            priceInr = pVal,
                                            upiId = customUpiEdits[dId] ?: "",
                                            payeeName = "Autonomous AI Trading",
                                            upiQrBase64 = customQrEdits[dId] ?: ""
                                        )
                                        statusMsg = res.fold(onSuccess = { it }, onFailure = { "Error: ${it.message}" })
                                        reloadFleetAndExportExcel()
                                        isSyncing = false
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = WarningAmber, contentColor = PrimaryCanvas)
                            ) {
                                Text("SEND UPI/QR & PRICE", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }

                        // Approve / Send or Resend 48-Hour Password
                        Button(
                            onClick = {
                                scope.launch {
                                    isSyncing = true
                                    val res = DeviceAccessManager.adminIssue48HourOtp(ctx, dId)
                                    statusMsg = res.fold(onSuccess = { it }, onFailure = { "Error: ${it.message}" })
                                    reloadFleetAndExportExcel()
                                    isSyncing = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                        ) {
                            Text(
                                text = if (subStatus.contains("RESEND") || subStatus == "OTP_EXPIRED") {
                                    "VERIFY & RESEND 48H PASSWORD TO THIS USER"
                                } else {
                                    "APPROVE PAYMENT & SEND 48H PASSWORD"
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        // 1-on-1 Support Chat right inside this specific User's layout
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(PrimaryCanvas.copy(alpha = 0.75f))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("SUPPORT CHAT WITH $uName (${userChatList.size})", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            if (userChatList.isEmpty()) {
                                Text("No support messages from $uName yet.", color = TextMuted, fontSize = 10.sp)
                            } else {
                                userChatList.takeLast(6).forEach { msg ->
                                    val isAdminMsg = msg.optString("sender", "USER") == "ADMIN"
                                    val txt = msg.optString("text", "")
                                    Text(
                                        text = "${if (isAdminMsg) "You (Admin)" else uName}: $txt",
                                        color = if (isAdminMsg) EmeraldAccent else TextPrimary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = chatReplyDrafts[dId] ?: "",
                                    onValueChange = { chatReplyDrafts[dId] = it },
                                    label = { Text("Reply to $uName...", fontSize = 10.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        val draft = chatReplyDrafts[dId] ?: ""
                                        if (draft.isNotBlank()) {
                                            scope.launch {
                                                chatReplyDrafts[dId] = ""
                                                DeviceAccessManager.sendSupportChatMessage(ctx, dId, isFromAdmin = true, messageText = draft)
                                                reloadFleetAndExportExcel()
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Reply", tint = EmeraldAccent)
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // =====================================================================
        // SECTION 2: ANTI-HACK & DATA-LEAKAGE SHIELD CONTROLS
        // =====================================================================
        TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.6f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(20.dp))
                    Text("ANTI-HACK & DATA-LEAKAGE SHIELD", color = EmeraldAccent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
                StatusBadge(
                    text = if (policy.globalMaintenanceLock) "LOCKDOWN" else "ARMED",
                    color = if (policy.globalMaintenanceLock) AlertRed else EmeraldAccent
                )
            }

            AdminSwitchRow(
                title = "Block Screenshots & Screen Recording (FLAG_SECURE)",
                subtitle = "Prevents screen capture & recent-apps thumbnail leaks on all User APKs",
                checked = policy.blockScreenshots,
                onCheckedChange = { policy = policy.copy(blockScreenshots = it) }
            )
            AdminSwitchRow(
                title = "Block Rooted, Frida & Xposed Hooked Devices",
                subtitle = "Immediately purges synced Python code if runtime tampering is detected",
                checked = policy.blockRootAndHooks,
                onCheckedChange = { policy = policy.copy(blockRootAndHooks = it) }
            )
            AdminSwitchRow(
                title = "Enforce APK Signature Integrity Check",
                subtitle = "Blocks re-signed or cloned APKs from running or syncing strategies",
                checked = policy.blockRepackagedApk,
                onCheckedChange = { policy = policy.copy(blockRepackagedApk = it) }
            )
            AdminSwitchRow(
                title = "Auto-Redact API Keys, Tokens & Emails in Logs",
                subtitle = "Scrubs personal info & credentials from logs and error messages",
                checked = policy.redactSensitiveLogs,
                onCheckedChange = { policy = policy.copy(redactSensitiveLogs = it) }
            )
            AdminSwitchRow(
                title = "Auto-Save & Reinstall Encrypted Vault",
                subtitle = "Restores login, settings, 31-day subscription & reports on reinstall",
                checked = policy.autoReinstallRestore,
                onCheckedChange = { policy = policy.copy(autoReinstallRestore = it) }
            )
            AdminSwitchRow(
                title = "Emergency Global Kill-Switch (Lock All User APKs)",
                subtitle = "Instantly reverts all non-admin user devices back to dummy code stubs",
                checked = policy.globalMaintenanceLock,
                accentColor = AlertRed,
                onCheckedChange = { policy = policy.copy(globalMaintenanceLock = it) }
            )

            Button(
                onClick = {
                    scope.launch {
                        isSyncing = true
                        val res = SecurityHardeningManager.pushPolicyFromAdmin(ctx, policy)
                        statusMsg = res.getOrDefault("Security policy updated.")
                        isSyncing = false
                    }
                },
                enabled = !isSyncing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
            ) {
                Text("APPLY & PUSH SECURITY SETTINGS TO ALL USERS", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text(text = statusMsg, color = TextSecondary, fontSize = 11.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        // =====================================================================
        // SECTION 3: SECURITY ALERTS, SINGLE-USER LOGOUT & BACKEND CONFIG
        // =====================================================================
        TradingCard(borderColor = AlertRed.copy(alpha = 0.5f)) {
            Text("SECURITY ALERTS & SINGLE-USER REMOTE LOGOUT", color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("Admin Device ID: $myDevId • Google Authenticator Key: $totpSecret", color = EmeraldAccent, fontSize = 10.sp)

            if (fleetAlerts.isEmpty()) {
                Text("No tamper attempts or data-leakage alerts.", color = EmeraldAccent, fontSize = 11.sp)
            } else {
                fleetAlerts.take(8).forEach { ev ->
                    val ts = ev.optLong("ts", 0L)
                    val timeStr = if (ts > 0L) SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(ts)) else ""
                    Text(
                        text = "${ev.optString("type", "EVENT")} • ${ev.optString("device_id", "")} ($timeStr): ${ev.optString("details", "")}",
                        color = WarningAmber,
                        fontSize = 10.sp
                    )
                }
            }

            OutlinedTextField(
                value = targetLogoutDevId,
                onValueChange = { targetLogoutDevId = it.uppercase() },
                label = { Text("Target User Device ID to Logout & Wipe") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    scope.launch {
                        val res = DeviceAccessManager.remoteLogoutSingleDevice(
                            context = ctx,
                            repoUrl = uiState.liveGithubConfig.repoUrl,
                            branch = uiState.liveGithubConfig.branch,
                            githubToken = uiState.liveGithubConfig.secretKey,
                            targetDeviceId = targetLogoutDevId
                        )
                        statusMsg = res.fold(onSuccess = { it }, onFailure = { "Error: ${it.message}" })
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = TextPrimary)
            ) {
                Text("1-CLICK LOGOUT & WIPE THIS SPECIFIC USER", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }

            OutlinedTextField(
                value = adminEmail,
                onValueChange = { adminEmail = it },
                label = { Text("Admin Email") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = emailHook,
                onValueChange = { emailHook = it },
                label = { Text("Google Apps Script Backend URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    DeviceAccessManager.saveAdminAccessConfig(ctx, adminEmail, emailHook, totpSecret)
                    statusMsg = "Saved Admin backend & email settings."
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("SAVE ADMIN BACKEND CONFIG", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }

    @Composable
    private fun AdminSwitchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        accentColor: androidx.compose.ui.graphics.Color = EmeraldAccent,
        onCheckedChange: (Boolean) -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedSubSurface)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = TextSecondary, fontSize = 10.sp, lineHeight = 14.sp)
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = accentColor)
            )
        }
    }
}
