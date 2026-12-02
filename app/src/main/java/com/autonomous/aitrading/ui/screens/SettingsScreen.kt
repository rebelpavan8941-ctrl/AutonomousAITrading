package com.autonomous.aitrading.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.autonomous.aitrading.sync.GoogleDriveSyncManager
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.model.*
import com.autonomous.aitrading.ui.components.EdgeToEdgePillRow
import com.autonomous.aitrading.ui.components.StatusBadge
import com.autonomous.aitrading.ui.components.TradingCard
import com.autonomous.aitrading.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private enum class SettingsSection(val title: String, val subtitle: String) {
    MENU("Settings", "Account-Isolated Configuration & Integrations"),
    SUBSCRIPTION("Subscription & UPI QR", "31-Day Pro Plan, Admin UPI QR Code & Auto-Activation"),
    API("API Settings", "Bybit V5 Endpoint & Encrypted Credentials"),
    ML_MODEL("ML Model Settings", "XGBoost Versioning, Comparison & Model Transfer"),
    AI_COPILOT("Automation & Agentic AI", "Autonomous Supervisor, Layer 1 Brain & Gemini Strategy Research"),
    LAYER1_COMPARE("Layer 1 vs Gemini AI", "Human Price-Action Brain vs Gemini Shadow Comparison & Diffs"),
    GITHUB("GitHub Settings", "Private Repository Code Import & Branch Sync"),
    GOOGLE_DRIVE("Google Drive Sync", "Dual Local + Google Drive Cloud Backup & Auto-Sync"),
    PORTFOLIO_CAPS("Portfolio & Position Caps", "Position Limits, Risk Sizing & Liquidity Filter"),
    MTF_GUARDS("Multi-Timeframe & Trend Guards", "4H Trend Alignment & BTC Macro Protection"),
    BOT_LOGS("Bot Logs", "Live Bot Execution, Scan Activity & Filter Diagnostics"),
    ERROR_LOGS("Error Logs", "Server Connection, Sync & Runtime Error Diagnostics"),
    SUPPORT_CHAT("Support & Admin Chat", "Direct 1-on-1 Chat with Admin & Subscription Help"),
    ABOUT("About & Architecture", "How the App Works, Dual-Gear Engine, AIs, Self-Learning & All Options")
}

@Composable
fun SettingsScreen(
    uiState: AppUiState,
    onSelectAccount: (AccountMode) -> Unit,
    onUpdateAccountSettings: (AccountMode, (AccountState) -> AccountState) -> Unit,
    onSyncGithubRepo: (AccountMode, GitHubRepoConfigUi) -> Unit,
    onUpdateGoogleDriveConfig: (GoogleDriveConfigUi) -> Unit,
    onPromoteSingleCoinToLive: (String) -> Unit,
    onRemoveCoinFromLive: (String) -> Unit = {},
    onMoveFullModel: (fromAccount: AccountMode, toAccount: AccountMode) -> Unit,
    onPaperModelTrained: (List<CoinModelComparisonUi>, String) -> Unit = { _, _ -> }
) {
    val isLive = uiState.activeAccount == AccountMode.LIVE
    val acct = uiState.currentAccountState
    val githubConfig = if (isLive) uiState.liveGithubConfig else uiState.paperGithubConfig
    val driveConfig = uiState.googleDriveConfig

    var activeSection by remember { mutableStateOf(SettingsSection.MENU) }

    LaunchedEffect(isLive, activeSection) {
        if (!isLive && activeSection == SettingsSection.ML_MODEL) {
            activeSection = SettingsSection.MENU
        }
    }

    BackHandler(enabled = activeSection != SettingsSection.MENU) {
        activeSection = SettingsSection.MENU
    }

    val allCtx = LocalContext.current
    val allBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(allCtx) }
    val allScope = rememberCoroutineScope()
    var isGithubUnlocked by remember {
        mutableStateOf(com.autonomous.aitrading.security.DeviceAccessManager.isGithubActivated(allCtx))
    }
    var hasRealCode by remember {
        mutableStateOf(com.autonomous.aitrading.security.DeviceAccessManager.hasRealSyncedCodeOnDevice(allCtx))
    }
    var showActivationDialog by remember { mutableStateOf(false) }
    var autoSyncCompletedPopup by remember { mutableStateOf<String?>(null) }
    var allFiveStatus by remember(uiState.paperGithubConfig.lastSyncedStatus, uiState.liveGithubConfig.lastSyncedStatus, hasRealCode) {
        mutableStateOf(
            if (!hasRealCode) "Using dummy code - sync real codes connecting with GitHub with password"
            else allBridge.getAllFiveModulesSyncStatus()
        )
    }
    var isSyncingAllFive by remember { mutableStateOf(false) }

    fun performRealGithubSyncNow() {
        if (isSyncingAllFive) return
        isSyncingAllFive = true
        allFiveStatus = "Auto-syncing all 5 real AI & Bot codes (preserving your settings)..."
        allScope.launch {
            try {
                val activeSecret = githubConfig.secretKey.ifBlank {
                    if (isLive) uiState.paperGithubConfig.secretKey else uiState.liveGithubConfig.secretKey
                }
                val res = allBridge.syncAllFiveGithubModules(
                    branch = githubConfig.branch.ifBlank { "main" },
                    secretKey = activeSecret
                )
                if (res.optBoolean("ok", false)) {
                    val stamp = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                    val paperStatus = "paper_bot.py \u2022 $stamp"
                    val liveStatus = "live_bot.py \u2022 $stamp"
                    onSyncGithubRepo(
                        AccountMode.PAPER,
                        uiState.paperGithubConfig.copy(
                            repoUrl = com.autonomous.aitrading.bridge.BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                            branch = githubConfig.branch.ifBlank { "main" },
                            lastSyncedStatus = "STATE_ONLY:$paperStatus"
                        )
                    )
                    onSyncGithubRepo(
                        AccountMode.LIVE,
                        uiState.liveGithubConfig.copy(
                            repoUrl = com.autonomous.aitrading.bridge.BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                            branch = githubConfig.branch.ifBlank { "main" },
                            lastSyncedStatus = "STATE_ONLY:$liveStatus"
                        )
                    )
                    hasRealCode = com.autonomous.aitrading.security.DeviceAccessManager.hasRealSyncedCodeOnDevice(allCtx)
                    allFiveStatus = allBridge.getAllFiveModulesSyncStatus()
                    autoSyncCompletedPopup = "GitHub connected! All 5 real AI & Bot codes (paper_bot.py, live_bot.py, ai_regime_copilot.py, dynamic_bot_runner.py, radar_engine.py) replaced the dummy code cleanly without overwriting any of your API keys, coins, or settings."
                } else {
                    allFiveStatus = "Error: ${res.optString("error", "Sync failed")}"
                }
            } catch (t: Throwable) {
                allFiveStatus = "Sync error: ${t.message ?: "Unexpected error"}"
            } finally {
                isSyncingAllFive = false
            }
        }
    }

    if (showActivationDialog) {
        GitHubActivationDialog(
            onDismiss = { showActivationDialog = false },
            onActivatedAndSyncNow = {
                showActivationDialog = false
                isGithubUnlocked = true
                performRealGithubSyncNow()
            }
        )
    }

    if (autoSyncCompletedPopup != null) {
        AlertDialog(
            onDismissRequest = { autoSyncCompletedPopup = null },
            containerColor = CardSurface,
            title = {
                Text("Real AI & Bot Codes Synced", color = EmeraldAccent, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(autoSyncCompletedPopup!!, color = TextPrimary, fontSize = 13.sp)
            },
            confirmButton = {
                Button(
                    onClick = { autoSyncCompletedPopup = null },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                ) {
                    Text("Done")
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(PrimaryCanvas)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (activeSection != SettingsSection.MENU) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { activeSection = SettingsSection.MENU }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = EmeraldAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Back to Settings",
                            color = EmeraldAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeSection.title,
                            color = TextPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = activeSection.subtitle,
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (true) {
                        StatusBadge(
                            text = if (isLive) "LIVE SCOPE" else "PAPER SCOPE",
                            color = if (isLive) AlertRed else EmeraldAccent
                        )
                    }
                }

                if (true) {
                    EdgeToEdgePillRow(
                        options = listOf(AccountMode.PAPER.label, AccountMode.LIVE.label),
                        selectedIndex = if (isLive) 1 else 0,
                        onSelect = { idx ->
                            onSelectAccount(if (idx == 0) AccountMode.PAPER else AccountMode.LIVE)
                        },
                        activeColor = if (isLive) AlertRed else EmeraldAccent
                    )
                }
            }
        }

        when (activeSection) {
            SettingsSection.MENU -> {

                item {
                    val subCtx = androidx.compose.ui.platform.LocalContext.current
                    var subSnap by remember {
                        mutableStateOf(com.autonomous.aitrading.security.DeviceAccessManager.getUserSubscriptionState(subCtx))
                    }
                    LaunchedEffect(activeSection) {
                        subSnap = com.autonomous.aitrading.security.DeviceAccessManager.refreshSubscriptionAndPaymentState(subCtx)
                    }
                    val subSummary = if (subSnap.status == "ACTIVE" && subSnap.daysRemaining > 0) {
                        "ACTIVE • ${subSnap.daysRemaining} days left • UPI: ${subSnap.upiId.ifBlank { "Synced" }}"
                    } else {
                        "INR ${subSnap.currentPriceInr}/31d • Scan Admin UPI QR or Pay Now"
                    }
                    SettingsOptionCard(
                        icon = Icons.Default.QrCode2,
                        title = "Subscription & Admin UPI QR",
                        summary = subSummary,
                        accentColor = if (subSnap.status == "ACTIVE") EmeraldAccent else WarningAmber,
                        onClick = { activeSection = SettingsSection.SUBSCRIPTION }
                    )
                }

                item {
                    SettingsOptionCard(
                        icon = Icons.Default.Key,
                        title = "API Settings",
                        summary = "${acct.bybitEndpoint} • ContractTrade ON • Withdraw OFF",
                        accentColor = if (isLive) AlertRed else EmeraldAccent,
                        onClick = { activeSection = SettingsSection.API }
                    )
                }
                if (isLive) {
                    item {
                        val activeModelTag = com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(androidx.compose.ui.platform.LocalContext.current).getImportedModelTag(uiState.activeAccount) ?: uiState.liveModelVersion
                        SettingsOptionCard(
                            icon = Icons.Default.Psychology,
                            title = "ML Model Settings",
                            summary = "$activeModelTag • Compare & Transfer Models",
                            accentColor = EmeraldAccent,
                            onClick = { activeSection = SettingsSection.ML_MODEL }
                        )
                    }
                }
                item {
                    val aiCtx = androidx.compose.ui.platform.LocalContext.current
                    val aiBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(aiCtx) }
                    val isAiMode by aiBridge.aiAutomationEnabledFlow.collectAsState()
                    val hasGeminiKey = aiBridge.getGeminiApiKey().isNotBlank()
                    SettingsOptionCard(
                        icon = Icons.Default.AutoAwesome,
                        title = "Automation & Agentic AI",
                        summary = "${if (isAiMode) "AI Copilot ON" else "Manual Mode"} • ${if (hasGeminiKey) "Gemini Web Discovery Active" else "31 Built-in Strategies"}",
                        accentColor = if (isAiMode) EmeraldAccent else WarningAmber,
                        onClick = { activeSection = SettingsSection.AI_COPILOT }
                    )
                }
                item {
                    val l1Ctx = androidx.compose.ui.platform.LocalContext.current
                    val l1Bridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(l1Ctx) }
                    val shadowOn = l1Bridge.isGeminiShadowCompareEnabled()
                    SettingsOptionCard(
                        icon = Icons.Default.AutoAwesome,
                        title = "Layer 1 vs Gemini AI",
                        summary = "Layer 1 Local Brain ON ($0) • Gemini Shadow Test ${if (shadowOn) "ON" else "OFF"}",
                        accentColor = if (shadowOn) EmeraldAccent else WarningAmber,
                        onClick = { activeSection = SettingsSection.LAYER1_COMPARE }
                    )
                }
                item {
                    val repoShortName = githubConfig.repoUrl.substringAfterLast("/")
                    SettingsOptionCard(
                        icon = Icons.Default.CloudDownload,
                        title = "GitHub Settings",
                        summary = "$repoShortName (${githubConfig.branch})",
                        accentColor = if (isLive) AlertRed else EmeraldAccent,
                        onClick = { activeSection = SettingsSection.GITHUB }
                    )
                }
                item {
                    SettingsOptionCard(
                        icon = Icons.Default.AddToDrive,
                        title = "Google Drive Backup & Auto-Sync",
                        summary = if (driveConfig.autoSyncEnabled) {
                            "Local + Drive Auto-Sync ON • Reports, ML & Data"
                        } else {
                            "Local Only • Drive Auto-Sync OFF"
                        },
                        accentColor = EmeraldAccent,
                        onClick = { activeSection = SettingsSection.GOOGLE_DRIVE }
                    )
                }
                if (isLive) {
                    item {
                        SettingsOptionCard(
                            icon = Icons.Default.AccountBalanceWallet,
                            title = "Portfolio & Position Caps Settings",
                            summary = "Max ${acct.maxOpenPositions} pos • Risk ${acct.riskPerTradePct}% • SL ${acct.stopLossPct}%",
                            accentColor = EmeraldAccent,
                            onClick = { activeSection = SettingsSection.PORTFOLIO_CAPS }
                        )
                    }
                }
                item {
                    SettingsOptionCard(
                        icon = Icons.Default.Shield,
                        title = "Multi-Timeframe & Trend Guards Settings",
                        summary = "4H MTF: ${acct.mtfMode.label} • BTC Guard: ${if (acct.btcMacroGuard) "ON" else "OFF"}",
                        accentColor = EmeraldAccent,
                        onClick = { activeSection = SettingsSection.MTF_GUARDS }
                    )
                }
                item {
                    val logPrefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("autonomous_bot_prefs", android.content.Context.MODE_PRIVATE)
                    val botLogsOn = logPrefs.getBoolean("bot_logs_enabled", true)
                    SettingsOptionCard(
                        icon = Icons.Default.Terminal,
                        title = "Bot Logs",
                        summary = "${if (botLogsOn) "Logging ON" else "Logging OFF"} • View Live Scan & Order Activity",
                        accentColor = if (botLogsOn) EmeraldAccent else TextSecondary,
                        onClick = { activeSection = SettingsSection.BOT_LOGS }
                    )
                }
                item {
                    val userErrCount = remember(activeSection) {
                        com.autonomous.aitrading.security.UserErrorLogger.getLogs(allCtx).size
                    }
                    SettingsOptionCard(
                        icon = Icons.Default.Warning,
                        title = "Error Logs",
                        summary = if (userErrCount > 0) "$userErrCount ERR ? Server/sync error(s) recorded ? Tap to inspect" else "OK ? No server or sync errors recorded",
                        accentColor = if (userErrCount > 0) AlertRed else EmeraldAccent,
                        onClick = { activeSection = SettingsSection.ERROR_LOGS }
                    )
                }
                item {
                    SettingsOptionCard(
                        icon = Icons.Default.SupportAgent,
                        title = "Support & Admin Chat",
                        summary = "Chat directly with Admin for subscription, payment & setup help",
                        accentColor = EmeraldAccent,
                        onClick = { activeSection = SettingsSection.SUPPORT_CHAT }
                    )
                }
                item {
                    SettingsOptionCard(
                        icon = Icons.Default.Info,
                        title = "About",
                        summary = "Full Guide: Modes, Dual-Gear (G1/G2), AIs, Self-Learning & Every Option",
                        accentColor = EmeraldAccent,
                        onClick = { activeSection = SettingsSection.ABOUT }
                    )
                }
            }


            SettingsSection.BOT_LOGS -> {
                item {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val prefs = remember { ctx.getSharedPreferences("autonomous_bot_prefs", android.content.Context.MODE_PRIVATE) }
                    var logsEnabled by remember { mutableStateOf(prefs.getBoolean("bot_logs_enabled", true)) }
                    var blockedTradeNotifsEnabled by remember { mutableStateOf(prefs.getBoolean("blocked_trade_notifs_enabled", true)) }
                    var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
                    var lastRefreshClock by remember { mutableStateOf("--:--:--") }

                    LaunchedEffect(logsEnabled, uiState.activeAccount) {
                        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
                        while (true) {
                            try {
                                val entries = mutableListOf<String>()
                                if (uiState.activeAccount == AccountMode.LIVE) {
                                    val stFile = java.io.File(ctx.filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
                                    if (stFile.exists()) {
                                        val st = org.json.JSONObject(stFile.readText(Charsets.UTF_8))
                                        val scanned = st.optInt("coins_scanned", 0)
                                        val dailyTrades = st.optInt("daily_total_trades", 0)
                                        entries.add("[SUMMARY] Coins Scanned: $scanned • Daily Live Trades: $dailyTrades")

                                        val botLogsArr = st.optJSONArray("last_bot_logs")
                                        if (botLogsArr != null) {
                                            for (i in (botLogsArr.length() - 1) downTo 0) {
                                                val line = botLogsArr.optString(i).trim()
                                                if (line.isNotEmpty()) entries.add(line)
                                            }
                                        }
                                        val diagArr = st.optJSONArray("last_diagnostics")
                                        if (diagArr != null && entries.size <= 1) {
                                            for (i in (diagArr.length() - 1) downTo 0) {
                                                val line = diagArr.optString(i).trim()
                                                if (line.isNotEmpty()) entries.add(line)
                                            }
                                        }
                                    }
                                } else {
                                    val pResFile = java.io.File(ctx.filesDir, "bot_data/PAPER/paper_trained_results.json")
                                    if (pResFile.exists()) {
                                        val pObj = org.json.JSONObject(pResFile.readText(Charsets.UTF_8))
                                        val coinsObj = pObj.optJSONObject("coins")
                                        entries.add("[PAPER] Trained Coins: ${coinsObj?.length() ?: 0} • Leverage: ${pObj.optInt("leverage", 10)}x")
                                    }
                                }
                                logLines = entries
                                lastRefreshClock = fmt.format(Date())
                            } catch (_: Throwable) {}
                            kotlinx.coroutines.delay(3000L)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradingCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Enable Bot Activity Logs",
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Records live scan cycles, probability checks, and order status separately from Error Log",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                Switch(
                                    checked = logsEnabled,
                                    onCheckedChange = { checked ->
                                        logsEnabled = checked
                                        prefs.edit().putBoolean("bot_logs_enabled", checked).apply()
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = PrimaryCanvas,
                                        checkedTrackColor = EmeraldAccent
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Blocked Trade Notifications",
                                        color = TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Show push notifications when a trade signal is blocked by a guardrail",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                Switch(
                                    checked = blockedTradeNotifsEnabled,
                                    onCheckedChange = { checked ->
                                        blockedTradeNotifsEnabled = checked
                                        prefs.edit().putBoolean("blocked_trade_notifs_enabled", checked).apply()
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = PrimaryCanvas,
                                        checkedTrackColor = EmeraldAccent
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Updated: $lastRefreshClock (${logLines.size} entries)",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            val stFile = java.io.File(ctx.filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
                                            if (stFile.exists()) {
                                                val st = org.json.JSONObject(stFile.readText(Charsets.UTF_8))
                                                st.put("last_bot_logs", org.json.JSONArray())
                                                st.put("last_diagnostics", org.json.JSONArray())
                                                st.put("last_trade_blocks", org.json.JSONArray())
                                                stFile.writeText(st.toString(2), Charsets.UTF_8)
                                            }
                                        } catch (_: Throwable) {}
                                        logLines = emptyList()
                                    },
                                    border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.6f)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    Text("Clear Logs", color = AlertRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        TradingCard {
                            if (!logsEnabled) {
                                Text(
                                    text = "Bot Logs are turned OFF. Toggle the switch above to resume recording bot activity.",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            } else if (logLines.isEmpty()) {
                                Text(
                                    text = "No bot logs recorded yet. Start the bot on Home and wait one scan cycle.",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    logLines.forEach { line ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(PrimaryCanvas)
                                                .border(1.dp, TextMuted.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                                                .padding(10.dp)
                                        ) {
                                            Text(
                                                text = line,
                                                color = if (line.contains("EXECUTED") || line.contains("SUCCESS")) EmeraldAccent else TextPrimary,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SettingsSection.SUBSCRIPTION -> {
                item {
                    val subCtx = androidx.compose.ui.platform.LocalContext.current
                    val subScope = rememberCoroutineScope()
                    var subState by remember {
                        mutableStateOf(com.autonomous.aitrading.security.DeviceAccessManager.getUserSubscriptionState(subCtx))
                    }
                    var utrInput by remember { mutableStateOf("") }
                    var subFeedback by remember { mutableStateOf<String?>(null) }
                    var subIsError by remember { mutableStateOf(false) }
                    var isSyncingSub by remember { mutableStateOf(false) }

                    LaunchedEffect(Unit) {
                        while (true) {
                            subState = com.autonomous.aitrading.security.DeviceAccessManager.refreshSubscriptionAndPaymentState(subCtx)
                            kotlinx.coroutines.delay(4_000L)
                        }
                    }

                    val upiLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartActivityForResult()
                    ) { res ->
                        val raw = res.data?.getStringExtra("response").orEmpty()
                        val stExtra = res.data?.getStringExtra("Status").orEmpty()
                        var parsedStatus = stExtra
                        var parsedRef = res.data?.getStringExtra("txnRef")
                            ?: res.data?.getStringExtra("txnId")
                            ?: res.data?.getStringExtra("ApprovalRefNo")
                            ?: ""
                        if (raw.isNotBlank()) {
                            raw.split("&").forEach { pair ->
                                val eq = pair.indexOf('=')
                                if (eq > 0) {
                                    val k = pair.substring(0, eq).trim().lowercase()
                                    val v = pair.substring(eq + 1).trim()
                                    if (k == "status" && v.isNotBlank()) parsedStatus = v
                                    if ((k == "txnref" || k == "txnid" || k == "approvalrefno") && v.isNotBlank()) parsedRef = v
                                }
                            }
                        }
                        if (parsedRef.isNotBlank() && utrInput.isBlank()) {
                            utrInput = parsedRef
                        }
                        if (parsedStatus.equals("FAILURE", ignoreCase = true) || parsedStatus.equals("FAILED", ignoreCase = true)) {
                            subIsError = true
                            subFeedback = "UPI payment was cancelled or failed. Please try again."
                        } else {
                            subIsError = false
                            subFeedback = "Returned from UPI app. Please upload your payment screenshot below ? within 24 hrs (or sometimes within 48 hrs, mostly within 24 hrs) your account will get activated."
                        }
                    }

                    val setDevId = remember { com.autonomous.aitrading.security.DeviceAccessManager.getDeviceId(subCtx) }
                    val amountLockedSetUri = remember(subState.upiId, subState.payeeName, subState.currentPriceInr, setDevId, subState.cycle) {
                        com.autonomous.aitrading.security.UpiQrGenerator.buildAmountLockedUpiUri(
                            upiId = subState.upiId,
                            payeeName = subState.payeeName,
                            amountInr = subState.currentPriceInr,
                            deviceId = setDevId,
                            cycle = subState.cycle
                        )
                    }
                    val decodedQrBitmap = remember(amountLockedSetUri, subState.upiQrBase64) {
                        val dynamicBmp = com.autonomous.aitrading.security.UpiQrGenerator.generateQrBitmap(amountLockedSetUri, 420)
                        if (dynamicBmp != null) {
                            dynamicBmp.asImageBitmap()
                        } else {
                            try {
                                val b64 = subState.upiQrBase64.substringAfter("base64,", subState.upiQrBase64).trim()
                                if (b64.isNotBlank()) {
                                    val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                } else null
                            } catch (_: Throwable) { null }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TradingCard {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("SUBSCRIPTION & PLAN STATUS", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                    StatusBadge(
                                        text = if (subState.status == "ACTIVE") "ACTIVE (${subState.daysRemaining}D LEFT)" else subState.status,
                                        color = if (subState.status == "ACTIVE") EmeraldAccent else WarningAmber
                                    )
                                }
                                Text(
                                    text = "Device ID: ${com.autonomous.aitrading.security.DeviceAccessManager.getDeviceId(subCtx)} • Cycle #${subState.cycle} • Plan Price: INR ${subState.currentPriceInr} / 31 days",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text("Auto-syncing plan price, UPI QR & subscription status live.", color = TextSecondary, fontSize = 10.sp)
                            }
                        }

                        TradingCard {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("ADMIN UPI QR CODE & INSTANT PAYMENT", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                if (decodedQrBitmap != null) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(androidx.compose.ui.graphics.Color.White)
                                            .padding(10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        androidx.compose.foundation.Image(
                                            bitmap = decodedQrBitmap,
                                            contentDescription = "Admin UPI QR Code",
                                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 170.dp, max = 280.dp)
                                        )
                                    }
                                } else {
                                    Text(
                                        text = if (subState.upiId.isNotBlank()) "QR image not uploaded by Admin — use UPI ID or Pay button below."
                                               else "Waiting for Admin UPI ID & QR sync. Tap 'Sync UPI QR & Plan from Admin' above.",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }

                                if (subState.upiId.isNotBlank()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(ElevatedSubSurface)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Admin UPI ID: ${subState.upiId}", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            Text("Payee: ${subState.payeeName}", color = TextSecondary, fontSize = 10.sp)
                                        }
                                        TextButton(onClick = {
                                            val cm = subCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                            cm.setPrimaryClip(android.content.ClipData.newPlainText("UPI ID", subState.upiId))
                                            subIsError = false
                                            subFeedback = "Copied UPI ID: ${subState.upiId}"
                                        }) {
                                            Text("Copy", color = EmeraldAccent, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    fun launchSetUpiApp(pkgName: String?) {
                                        try {
                                            val uri = android.net.Uri.parse(amountLockedSetUri)
                                            if (!pkgName.isNullOrBlank()) {
                                                val direct = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply { setPackage(pkgName) }
                                                if (direct.resolveActivity(subCtx.packageManager) != null) {
                                                    upiLauncher.launch(direct)
                                                    return
                                                }
                                            }
                                            val fallback = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                                            upiLauncher.launch(android.content.Intent.createChooser(fallback, "Pay INR ${subState.currentPriceInr} via UPI"))
                                        } catch (_: Throwable) {
                                            subIsError = true
                                            subFeedback = "No UPI app installed on this phone. Scan the QR code above with GPay / PhonePe / Paytm."
                                        }
                                    }

                                    Text("PAY INR ${subState.currentPriceInr} DIRECTLY VIA UPI APP", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { launchSetUpiApp("com.phonepe.app") },
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("PhonePe", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                        Button(
                                            onClick = { launchSetUpiApp("com.google.android.apps.nbu.paisa.user") },
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Google Pay", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { launchSetUpiApp("net.one97.paytm") },
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Paytm", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                        OutlinedButton(
                                            onClick = { launchSetUpiApp(null) },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Other UPI App", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                    }
                                }

                                var setSizeAlertMsg by remember { mutableStateOf<String?>(null) }
                                if (setSizeAlertMsg != null) {
                                    AlertDialog(
                                        onDismissRequest = { setSizeAlertMsg = null },
                                        containerColor = CardSurface,
                                        title = { Text("Screenshot Too Large", color = AlertRed, fontWeight = FontWeight.ExtraBold) },
                                        text = { Text(setSizeAlertMsg!!, color = TextPrimary, fontSize = 12.sp) },
                                        confirmButton = {
                                            TextButton(onClick = { setSizeAlertMsg = null }) {
                                                Text("OK", color = EmeraldAccent, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    )
                                }
                                val setScreenshotPicker = rememberLauncherForActivityResult(
                                    ActivityResultContracts.GetContent()
                                ) { uri ->
                                    if (uri != null) {
                                        subScope.launch {
                                            isSyncingSub = true
                                            val upRes = com.autonomous.aitrading.security.DeviceAccessManager.submitPaymentScreenshot(subCtx, uri, utrInput)
                                            upRes.onSuccess { msg ->
                                                subIsError = false
                                                subFeedback = msg
                                            }.onFailure { err ->
                                                val m = err.message ?: "Upload failed"
                                                subIsError = true
                                                subFeedback = m
                                                if (m.contains("15 MB")) setSizeAlertMsg = m
                                            }
                                            isSyncingSub = false
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = utrInput,
                                    onValueChange = { utrInput = it },
                                    label = { Text("Optional: 12-Digit UTR Number (Auto-read from screenshot)", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = { setScreenshotPicker.launch("image/*") },
                                    enabled = !isSyncingSub,
                                    colors = ButtonDefaults.buttonColors(containerColor = WarningAmber, contentColor = PrimaryCanvas),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (isSyncingSub) "UPLOADING SCREENSHOT..." else "UPLOAD PAYMENT SCREENSHOT", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                Text(
                                    text = "Note: After payment screenshot submission, within 24 hrs (or sometimes within 48 hrs, mostly within 24 hrs) your account will get activated. You can upload a photo under 15 MB (max 20 MB limit).",
                                    color = WarningAmber,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )

                                if (subFeedback != null) {
                                    Text(
                                        text = subFeedback!!,
                                        color = if (subIsError) AlertRed else EmeraldAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SettingsSection.API -> {
                item {
                    var apiKey by remember(uiState.activeAccount) { mutableStateOf(acct.bybitApiKey) }
                    var apiSecret by remember(uiState.activeAccount) { mutableStateOf(acct.bybitApiSecret) }
                    var connectionFeedback by remember(uiState.activeAccount) {
                        mutableStateOf("Verified (${uiState.activeAccount.label}): ContractTrade ON • Withdraw OFF")
                    }

                    val isApiConnected = apiKey.isNotBlank() && apiSecret.isNotBlank()
                    val apiStatusLabel = if (isApiConnected) {
                        if (isLive) "CONNECTED (Bybit Real Account)" else "CONNECTED (Bybit Demo Account)"
                    } else {
                        "DISCONNECTED"
                    }
                    val apiStatusColor = if (isApiConnected) EmeraldAccent else AlertRed

                    TradingCard(borderColor = if (isLive) AlertRed.copy(alpha = 0.45f) else CardBorder) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BYBIT V5 API (${uiState.activeAccount.label})",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(text = apiStatusLabel, color = apiStatusColor)
                        }

                        EdgeToEdgePillRow(
                            options = listOf("Mainnet", "Testnet"),
                            selectedIndex = if (acct.bybitEndpoint == "Mainnet") 0 else 1,
                            onSelect = { idx ->
                                val ep = if (idx == 0) "Mainnet" else "Testnet"
                                onUpdateAccountSettings(uiState.activeAccount) { it.copy(bybitEndpoint = ep) }
                            }
                        )

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("${uiState.activeAccount.label} API Key", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        OutlinedTextField(
                            value = apiSecret,
                            onValueChange = { apiSecret = it },
                            label = { Text("${uiState.activeAccount.label} API Secret", fontSize = 12.sp) },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AlertRed.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = AlertRed, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Security Warning: Enable Contract / Trade permissions only. DO NOT enable Withdrawal while creating your Bybit API key.",
                                color = WarningAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 15.sp
                            )
                        }

                        val apiCtx = LocalContext.current
                        val apiBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(apiCtx) }
                        val apiScope = rememberCoroutineScope()
                        var apiRateLimit by remember(uiState.activeAccount) { mutableStateOf(apiBridge.getApiRateLimit(uiState.activeAccount)) }
                        var apiUsageStatus by remember(uiState.activeAccount) { mutableStateOf(apiBridge.getApiStatusText(uiState.activeAccount)) }
                        var apiLastErr by remember(uiState.activeAccount) { mutableStateOf(apiBridge.getApiLastError(uiState.activeAccount)) }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "API Status (${uiState.activeAccount.label}): $apiUsageStatus",
                                color = if (acct.bybitApiKey.isNotBlank()) EmeraldAccent else WarningAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Bybit Rate Limit: $apiRateLimit",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                            Text(
                                text = "Last API Error: $apiLastErr",
                                color = if (apiLastErr == "None") TextSecondary else AlertRed,
                                fontSize = 11.sp
                            )
                        }

                        Text(text = connectionFeedback, color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Medium)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onUpdateAccountSettings(uiState.activeAccount) {
                                        it.copy(bybitApiKey = apiKey.trim(), bybitApiSecret = apiSecret.trim())
                                    }
                                    val st = "Saved & Actively Used by ${uiState.activeAccount.label} Only"
                                    apiBridge.saveApiTelemetry(uiState.activeAccount, apiRateLimit, st, "None")
                                    apiUsageStatus = st
                                    apiLastErr = "None"
                                    connectionFeedback = "Saved encrypted credentials for ${uiState.activeAccount.label}."
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, CardBorder)
                            ) {
                                Text("Save Credentials", color = TextPrimary, fontSize = 11.sp, maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    apiScope.launch {
                                        onUpdateAccountSettings(uiState.activeAccount) {
                                            it.copy(bybitApiKey = apiKey.trim(), bybitApiSecret = apiSecret.trim())
                                        }
                                        val res = apiBridge.testAndSyncBybitFunds(uiState.activeAccount)
                                        val rl = res.optString("rate_limit", "120 / 120 req")
                                        apiRateLimit = rl
                                        if (res.optBoolean("ok", false)) {
                                            val st = "Verified & Getting Used by ${uiState.activeAccount.label} (${acct.bybitEndpoint})"
                                            apiBridge.saveApiTelemetry(uiState.activeAccount, rl, st, "None")
                                            apiUsageStatus = st
                                            apiLastErr = "None"
                                            val eq = res.optDouble("total_equity", 0.0)
                                            val wb = res.optDouble("wallet_balance", 0.0)
                                            val am = res.optDouble("available_margin", 0.0)
                                            val lat = res.optInt("latency_ms", 40)
                                            val nowSync = SimpleDateFormat("HH:mm 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
                                            onUpdateAccountSettings(uiState.activeAccount) {
                                                it.copy(
                                                    bybitApiKey = apiKey.trim(),
                                                    bybitApiSecret = apiSecret.trim(),
                                                    totalEquity = eq,
                                                    walletBalance = wb,
                                                    availableMargin = am,
                                                    apiLatencyMs = lat,
                                                    lastSyncTime = nowSync,
                                                    equityHistory = (it.equityHistory + eq.toFloat()).takeLast(20)
                                                )
                                            }
                                            connectionFeedback = "Test OK (${acct.bybitEndpoint}): Equity $${String.format(Locale.US, "%.2f", eq)} | Rate Limit: $rl"
                                        } else {
                                            val err = res.optString("error", "API authentication failed")
                                            val st = "Error on ${uiState.activeAccount.label} API"
                                            apiBridge.saveApiTelemetry(uiState.activeAccount, rl, st, err)
                                            apiUsageStatus = st
                                            apiLastErr = err
                                            connectionFeedback = "API Error: $err"
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                            ) {
                                Text("Test & Fetch Funds", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }

            SettingsSection.ML_MODEL -> {
                item {
                    val settingsContext = LocalContext.current
                    val settingsBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(settingsContext) }
                    var importedModelTagOverride by remember(uiState.activeAccount) {
                        mutableStateOf(settingsBridge.getImportedModelTag(uiState.activeAccount))
                    }
                    var importedCoinsOverride by remember(uiState.activeAccount) {
                        mutableStateOf(settingsBridge.getImportedModelCoins(uiState.activeAccount))
                    }
                    var importedStatsOverride by remember(uiState.activeAccount) {
                        mutableStateOf(settingsBridge.getImportedModelStats(uiState.activeAccount))
                    }

                    var retrainingStatus by remember(uiState.activeAccount) {
                        mutableStateOf("Ready (${uiState.activeAccount.label} • Model Active)")
                    }
                    var showComparison by remember { mutableStateOf(false) }
                    val retrainOptions = listOf(3, 7, 14, 30)
                    val scope = rememberCoroutineScope()
                    val activeModelTag = importedModelTagOverride ?: settingsBridge.getImportedModelTag(uiState.activeAccount) ?: "UNIFIED_PORTFOLIO_MASTER.json"
                    val modeModelFile = java.io.File(java.io.File(settingsBridge.modelsDir, uiState.activeAccount.name), "UNIFIED_PORTFOLIO_MASTER.json")
                    val isModelInUse = modeModelFile.exists() && modeModelFile.length() > 0L

                    var importedNetPnlOverride by remember(uiState.activeAccount) {
                        mutableStateOf(settingsBridge.getImportedModelNetPnl(uiState.activeAccount))
                    }
                    val fallbackComparisons = uiState.coinModelComparisons.filter {
                        if (isLive) it.liveWinRatePct > 0.0 || it.liveNetPnlUsdt != 0.0
                        else it.paperWinRatePct > 0.0 || it.paperNetPnlUsdt != 0.0
                    }
                    val effectiveNetPnl = importedNetPnlOverride ?: if (fallbackComparisons.isNotEmpty()) {
                        fallbackComparisons.sumOf { if (isLive) it.liveNetPnlUsdt else it.paperNetPnlUsdt }
                    } else null
                    val modelNetPnlText = effectiveNetPnl?.let {
                        String.format(Locale.US, "%+.2f USDT", it)
                    } ?: "Not in Model"
                    val liveAvgWr = run {
                        val validStats = (0 until importedStatsOverride.length())
                            .map { importedStatsOverride.getJSONObject(it).optDouble("win_rate_pct", 0.0) }
                            .filter { it > 0.0 }
                        when {
                            validStats.isNotEmpty() -> validStats.average()
                            fallbackComparisons.isNotEmpty() -> fallbackComparisons.map {
                                if (isLive) it.liveWinRatePct else it.paperWinRatePct
                            }.average()
                            else -> 0.0
                        }
                    }

                    val modelPickerLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.GetContent()
                    ) { uri ->
                        if (uri != null) {
                            try {
                                val rawText = settingsContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                                if (rawText.isBlank()) {
                                    retrainingStatus = "Error: Selected ML model file is empty."
                                    settingsBridge.queueDeferredError(uiState.activeAccount, "ML Model Import", "Selected ML model file is empty.")
                                } else {
                                    val fileName = uri.lastPathSegment?.substringAfterLast("/") ?: "UNIFIED_PORTFOLIO_MASTER.json"
                                    val result = settingsBridge.importMasterModelFromJson(uiState.activeAccount, rawText, fileName)
                                    if (result.optBoolean("ok", false)) {
                                        val tag = result.optString("model_tag", fileName)
                                        val coinsArr = result.optJSONArray("coins") ?: org.json.JSONArray()
                                        val coinsList = (0 until coinsArr.length()).map { coinsArr.getString(it) }
                                        importedModelTagOverride = tag
                                        importedCoinsOverride = coinsList
                                        importedStatsOverride = result.optJSONArray("stats") ?: org.json.JSONArray()
                                        importedNetPnlOverride = settingsBridge.getImportedModelNetPnl(uiState.activeAccount)
                                        retrainingStatus = if (importedNetPnlOverride == null) {
                                            "Imported $tag (${coinsList.size} coins). Note: Coins Net PnL not in file — retrain & upload to include PnL."
                                        } else {
                                            "Imported $tag into ${uiState.activeAccount.label} (${coinsList.size} coins active)."
                                        }

                                        // Instantly update app uiState so StrategiesScreen reflects imported coins & model
                                        if (uiState.activeAccount == AccountMode.LIVE) {
                                            onUpdateAccountSettings(AccountMode.LIVE) { it }
                                        } else {
                                            onUpdateAccountSettings(AccountMode.PAPER) { it }
                                        }
                                    } else {
                                        val err = result.optString("error", "Failed to parse ML model JSON")
                                        retrainingStatus = "Import Error: $err"
                                        settingsBridge.queueDeferredError(uiState.activeAccount, "ML Model Import", err)
                                    }
                                }
                            } catch (e: Exception) {
                                val err = e.message ?: "Unable to read selected file"
                                retrainingStatus = "Import Error: $err"
                                settingsBridge.queueDeferredError(uiState.activeAccount, "ML Model Import", err)
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        TradingCard(borderColor = if (isLive) AlertRed.copy(alpha = 0.45f) else CardBorder) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "MODEL USAGE & FILE STATUS — ${uiState.activeAccount.label}", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                StatusBadge(text = if (isModelInUse) "GETTING USED" else "NOT LOADED", color = if (isModelInUse) EmeraldAccent else AlertRed)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(text = "File Name: UNIFIED_PORTFOLIO_MASTER.json", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(text = "Status: ${if (isModelInUse) "Actively loaded and used by ${uiState.activeAccount.label} Engine" else "No model file found in models directory"}", color = EmeraldAccent, fontSize = 11.sp)
                            

                        }
                        TradingCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "ML MODEL DETAILS (${uiState.activeAccount.label})",
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                StatusBadge(text = activeModelTag, color = if (isLive) AlertRed else EmeraldAccent)
                            }

                            if (isLive) {
                                // LIVE ACCOUNT: Model Details, Model Accuracy & Coins Net PnL only (No Auto-Retrain)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ElevatedSubSurface)
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val effectiveLiveCoins = uiState.liveTrainedCoins; SettingStatChip("Model Coins", "${effectiveLiveCoins.size} Active")
                                    SettingStatChip("Model Accuracy", String.format(Locale.US, "%.1f%%", liveAvgWr))
                                    SettingStatChip("Coins Net PnL", modelNetPnlText)
                                }

                                if (uiState.liveTrainedCoins.isNotEmpty()) {
                                    Text(
                                        text = "ACTIVE LIVE MODEL COINS (TAP REMOVE TO STOP TRADING COIN)",
                                        color = TextSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        uiState.liveTrainedCoins.forEach { liveSym ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(ElevatedSubSurface)
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = liveSym,
                                                    color = TextPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = AlertRed.copy(alpha = 0.16f),
                                                    border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.65f)),
                                                    modifier = Modifier.clickable {
                                                        onRemoveCoinFromLive(liveSym)
                                                        importedCoinsOverride = uiState.liveTrainedCoins.filterNot { it == liveSym }
                                                        retrainingStatus = "Removed $liveSym from Live ML Model — live trading stopped for $liveSym."
                                                    }
                                                ) {
                                                    Text(
                                                        text = "REMOVE",
                                                        color = AlertRed,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                Text(text = retrainingStatus, color = TextSecondary, fontSize = 11.sp)


                                OutlinedButton(
                                    onClick = {
                                        val latestDiskComps = settingsBridge.loadPersistedComparisons()
                                        if (latestDiskComps.isNotEmpty()) {
                                            val tag = settingsBridge.getImportedModelTag(AccountMode.PAPER) ?: uiState.paperModelVersion
                                            onPaperModelTrained(latestDiskComps, tag)
                                        }
                                        showComparison = !showComparison
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, CardBorder)
                                ) {
                                    Icon(Icons.Default.CompareArrows, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (showComparison) "Hide Compare" else "Compare Paper vs Live",
                                        color = EmeraldAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                // PAPER ACCOUNT: Training, Import & Compare
                                val paperAvgWr = if (uiState.coinModelComparisons.isNotEmpty()) {
                                    uiState.coinModelComparisons.sumOf { it.paperWinRatePct } / uiState.coinModelComparisons.size
                                } else {
                                    0.0
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ElevatedSubSurface)
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    SettingStatChip("Paper Coins", "${uiState.paperCoins.size} Pairs")
                                    SettingStatChip("Paper Avg WR", String.format(Locale.US, "%.1f%%", paperAvgWr))
                                    SettingStatChip("Auto-Retrain", "Every ${acct.autoRetrainDays}d")
                                }

                                Text("Auto-Retrain Interval (Days)", color = TextPrimary, fontSize = 12.sp)
                                EdgeToEdgePillRow(
                                    options = retrainOptions.map { "${it}d" },
                                    selectedIndex = retrainOptions.indexOf(acct.autoRetrainDays).coerceAtLeast(1),
                                    onSelect = { idx ->
                                        onUpdateAccountSettings(uiState.activeAccount) {
                                            it.copy(autoRetrainDays = retrainOptions[idx])
                                        }
                                    }
                                )

                                val isBgTraining by settingsBridge.isPaperTrainingFlow.collectAsState()
                                val bgTrainingMsg by settingsBridge.paperTrainingStatusFlow.collectAsState()
                                val displayTrainStatus = bgTrainingMsg ?: retrainingStatus

                                Text(
                                    text = displayTrainStatus,
                                    color = if (isBgTraining) EmeraldAccent else TextSecondary,
                                    fontSize = 11.sp
                                )

                                Button(
                                    onClick = {
                                        if (!isBgTraining) {
                                            settingsBridge.startBackgroundPaperTraining(
                                                paperCoins = uiState.paperCoins,
                                                strategies = uiState.strategies
                                            ) { comps, newTag ->
                                                importedModelTagOverride = newTag
                                                importedCoinsOverride = uiState.paperCoins
                                                showComparison = true
                                                onPaperModelTrained(comps, newTag)
                                            }
                                        }
                                    },
                                    enabled = !isBgTraining,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                                ) {
                                    Text(
                                        text = if (isBgTraining) "TRAINING IN BACKGROUND..." else "TRAIN / RETRAIN PAPER MODELS",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }


                                OutlinedButton(
                                    onClick = {
                                        val latestDiskComps = settingsBridge.loadPersistedComparisons()
                                        if (latestDiskComps.isNotEmpty()) {
                                            val tag = settingsBridge.getImportedModelTag(AccountMode.PAPER) ?: uiState.paperModelVersion
                                            onPaperModelTrained(latestDiskComps, tag)
                                        }
                                        showComparison = !showComparison
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, EmeraldAccent)
                                ) {
                                    Icon(Icons.Default.CompareArrows, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (showComparison) "Hide Compare" else "Compare Paper vs Live (Select Single Coin)",
                                        color = EmeraldAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }


                        if (showComparison) {
                            val activeComparisons = uiState.coinModelComparisons.ifEmpty { settingsBridge.loadPersistedComparisons() }
                            val paperWinsCount = activeComparisons.count { it.isPaperBetter }
                            val totalCoins = activeComparisons.size

                            TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.45f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "PAPER VS LIVE MODEL COMPARISON",
                                        color = TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    StatusBadge(
                                        text = "$paperWinsCount/$totalCoins COINS BETTER IN PAPER",
                                        color = if (paperWinsCount > 0) EmeraldAccent else WarningAmber
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ElevatedSubSurface)
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = if (paperWinsCount > 0) {
                                            "Per-Coin Selective Promotion Active: Move any profitable Paper coin's trained weights & config directly into the Live ML model."
                                        } else {
                                            "Train coins in Paper Account first to compare win rate, profit factor & net PnL against Live."
                                        },
                                        color = TextPrimary,
                                        fontSize = 11.sp
                                    )
                                }

                                activeComparisons.forEach { item ->
                                    val isInLive = uiState.liveTrainedCoins.any {
                                        it.equals(item.symbol, ignoreCase = true) ||
                                            it.replace("/", "").equals(item.symbol.replace("/", ""), ignoreCase = true)
                                    }
                                    val paperBetter = item.isPaperBetter || (!isInLive && item.paperWinRatePct > 0.0)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(ElevatedSubSurface)
                                            .border(
                                                1.dp,
                                                if (paperBetter) EmeraldAccent.copy(alpha = 0.5f) else CardBorder,
                                                RoundedCornerShape(10.dp)
                                            )
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = item.symbol,
                                                color = TextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            StatusBadge(
                                                text = when {
                                                    !isInLive && item.paperWinRatePct > 0.0 -> "READY TO MOVE"
                                                    !isInLive -> "NOT IN LIVE"
                                                    paperBetter -> "PAPER BETTER"
                                                    else -> "LIVE ACTIVE"
                                                },
                                                color = when {
                                                    !isInLive && item.paperWinRatePct > 0.0 -> EmeraldAccent
                                                    !isInLive -> TextSecondary
                                                    paperBetter -> EmeraldAccent
                                                    else -> WarningAmber
                                                }
                                            )
                                        }

                                        val paperPnlSign = if (item.paperNetPnlUsdt >= 0.0) "+" else ""
                                        val livePnlSign = if (item.liveNetPnlUsdt >= 0.0) "+" else ""
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = "Paper (4.5Mo): ${item.paperWinRatePct}% WR • PF ${item.paperProfitFactor} • ${item.paperTrades} Trades • ${paperPnlSign}$${String.format(Locale.US, "%.2f", item.paperNetPnlUsdt)}",
                                                color = if (paperBetter) EmeraldAccent else TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = if (isInLive) {
                                                    "Live Active: ${item.liveWinRatePct}% WR • PF ${item.liveProfitFactor} • ${item.liveTrades} Trades • ${livePnlSign}$${String.format(Locale.US, "%.2f", item.liveNetPnlUsdt)}"
                                                } else {
                                                    "Live: Not Active"
                                                },
                                                color = if (isInLive && !paperBetter) EmeraldAccent else TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }

                                        if (paperBetter) {
                                            Button(
                                                onClick = {
                                                    onPromoteSingleCoinToLive(item.symbol)
                                                    retrainingStatus = "Moved ${item.symbol} trained stats & model -> Live ML Model."
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(vertical = 6.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = EmeraldAccent,
                                                    contentColor = PrimaryCanvas
                                                )
                                            ) {
                                                Text(
                                                    text = "MOVE ONLY ${item.symbol} MODEL TO LIVE",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            SettingsSection.AI_COPILOT -> {
                item {
                    val aiCtx = androidx.compose.ui.platform.LocalContext.current
                    val aiBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(aiCtx) }
                    var isAiMode by remember { mutableStateOf(aiBridge.isAiAutomationEnabled()) }

                    TradingCard(borderColor = if (isAiMode) EmeraldAccent.copy(alpha = 0.45f) else WarningAmber.copy(alpha = 0.45f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "AUTOMATION MODE: ${if (isAiMode) "AGENTIC AI" else "MANUAL"}",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (isAiMode) {
                                        "AI selects daily coins/strategies, trains Paper ML, promotes top coins to Live & tunes parameters automatically."
                                    } else {
                                        "Manual control active: you pick coins, strategies, training runs & Live promotions."
                                    },
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = isAiMode,
                                onCheckedChange = { checked ->
                                    isAiMode = checked
                                    aiBridge.setAiAutomationEnabled(checked)
                                }
                            )
                        }
                    }
                }

                item {
                    val aiCtx = androidx.compose.ui.platform.LocalContext.current
                    val aiBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(aiCtx) }
                    var geminiKeyInput by remember { mutableStateOf(aiBridge.getGeminiApiKey()) }
                    var geminiStatusMsg by remember { mutableStateOf(aiBridge.getGeminiDiscoveryStatus()) }

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.35f)) {
                        Text(
                            text = "GEMINI WEB STRATEGY DISCOVERY (FREE TIER)",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Optional free Google AI Studio key (gemini-3.8-flash / 3.5-flash-lite). Searches once/day for new strategies, tests on Paper coins & auto-adopts winners. If blank, Agentic AI runs 100% locally with the 31 built-in strategies and Layer 1 Human Brain.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        OutlinedTextField(
                            value = geminiKeyInput,
                            onValueChange = { geminiKeyInput = it },
                            label = { Text("Google AI Studio API Key (Optional)", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                aiBridge.saveGeminiApiKey(geminiKeyInput.trim())
                                geminiStatusMsg = "Saved • Discovering & testing online strategies..."
                                aiBridge.triggerGeminiStrategyDiscoveryNow { status ->
                                    geminiStatusMsg = status
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldAccent,
                                contentColor = PrimaryCanvas
                            )
                        ) {
                            Text(
                                text = "Save & Test Online Strategies",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (geminiStatusMsg.isNotBlank()) {
                            Text(
                                text = geminiStatusMsg,
                                color = EmeraldAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                    }
                }
            }
            SettingsSection.LAYER1_COMPARE -> {
                item {
                    val l1Ctx = androidx.compose.ui.platform.LocalContext.current
                    val l1Bridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(l1Ctx) }
                    var shadowCompareOn by remember { mutableStateOf(l1Bridge.isGeminiShadowCompareEnabled()) }

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.45f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "LAYER 1 HUMAN PRICE-ACTION BRAIN ($0 LOCAL)",
                                    color = EmeraldAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = "Evaluates multi-timeframe structure, liquidity sweeps, ATR regime & orderflow locally before any trade.",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            StatusBadge(text = "ACTIVE", color = EmeraldAccent)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Gemini Shadow Comparison Mode", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("Logs side-by-side diffs between Layer 1 local brain and Gemini AI without risking orders", color = TextSecondary, fontSize = 10.sp)
                            }
                            Switch(
                                checked = shadowCompareOn,
                                onCheckedChange = { checked ->
                                    shadowCompareOn = checked
                                    l1Bridge.setGeminiShadowCompareEnabled(checked)
                                }
                            )
                        }
                    }
                }
            }
            SettingsSection.GITHUB -> {
                item(key = "all_five_modules_card") {

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.50f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ALL 5 AI & BOT CODES SYNC",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(
                                text = "PAPER & LIVE",
                                color = EmeraldAccent
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Synced Scope", color = TextSecondary, fontSize = 12.sp)
                                Text(text = "Paper + Live + 3 AI Modules", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Sync Status", color = TextSecondary, fontSize = 12.sp)
                                Text(
                                    text = allFiveStatus,
                                    color = EmeraldAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (!com.autonomous.aitrading.security.DeviceAccessManager.isGithubActivated(allCtx)) {
                                    showActivationDialog = true
                                } else {
                                    performRealGithubSyncNow()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldAccent,
                                contentColor = PrimaryCanvas
                            )
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SYNC ALL 5 AI & BOT CODES NOW",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                item {
                    val botFileName = if (isLive) "live_bot.py" else "paper_bot.py"
                    val cleanBotLastUpdated = remember(botFileName, githubConfig.lastSyncedStatus, allFiveStatus, hasRealCode) {
                        val raw = githubConfig.lastSyncedStatus
                            .replace("All 5 AI/Bot modules synced", botFileName)
                            .replace(" \u2022 ", " \u2022 ")
                        if (raw.startsWith(botFileName) && raw.contains("\u2022")) {
                            raw
                        } else {
                            allBridge.getGitHubConfig(uiState.activeAccount).lastSyncedStatus.replace(" \u2022 ", " \u2022 ")
                        }
                    }

                    TradingCard(borderColor = if (isLive) AlertRed.copy(alpha = 0.45f) else CardBorder) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BOT CODE SYNC — ${uiState.activeAccount.label}",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(
                                text = if (isLive) "LIVE ENGINE" else "PAPER ENGINE",
                                color = if (isLive) AlertRed else EmeraldAccent
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Bot File Name", color = TextSecondary, fontSize = 12.sp)
                                Text(text = botFileName, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Last Updated", color = TextSecondary, fontSize = 12.sp)
                                Text(
                                    text = cleanBotLastUpdated,
                                    color = if (isLive) WarningAmber else EmeraldAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (!com.autonomous.aitrading.security.DeviceAccessManager.isGithubActivated(allCtx)) {
                                    showActivationDialog = true
                                } else {
                                    performRealGithubSyncNow()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isLive) AlertRed else EmeraldAccent,
                                contentColor = if (isLive) TextPrimary else PrimaryCanvas
                            )
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SYNC $botFileName NOW",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                val sharedGithubModules = listOf(
                    Triple("ai_regime_copilot.py", "AI COPILOT CODE SYNC", "AGENTIC AI"),
                    Triple("dynamic_bot_runner.py", "RUNTIME BRIDGE SYNC", "PYTHON BRIDGE"),
                    Triple("radar_engine.py", "RADAR ENGINE SYNC", "SIGNAL RADAR")
                )

                sharedGithubModules.forEach { (modFileName, cardHeader, badgeLabel) ->
                    item(key = modFileName) {
                    val modCtx = LocalContext.current
                    val modBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(modCtx) }
                    val modScope = rememberCoroutineScope()
                    var modStatusText by remember(modFileName, githubConfig.lastSyncedStatus) {
                        mutableStateOf(modBridge.getSharedModuleSyncStatus(modFileName))
                    }
                    var isModSyncing by remember(modFileName) { mutableStateOf(false) }

                    TradingCard(borderColor = if (isLive) AlertRed.copy(alpha = 0.45f) else CardBorder) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = cardHeader,
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(
                                text = badgeLabel,
                                color = if (isLive) AlertRed else EmeraldAccent
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Bot File Name", color = TextSecondary, fontSize = 12.sp)
                                Text(text = modFileName, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Last Updated", color = TextSecondary, fontSize = 12.sp)
                                Text(
                                    text = modStatusText,
                                    color = if (isLive) WarningAmber else EmeraldAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (!com.autonomous.aitrading.security.DeviceAccessManager.isGithubActivated(allCtx)) {
                                    showActivationDialog = true
                                } else {

                                if (!isModSyncing && !isSyncingAllFive) {
                                    isModSyncing = true
                                    modStatusText = "Syncing $modFileName..."
                                    modScope.launch {
                                        try {
                                            val activeSecret = githubConfig.secretKey.ifBlank {
                                                if (isLive) uiState.paperGithubConfig.secretKey else uiState.liveGithubConfig.secretKey
                                            }
                                            val res = modBridge.syncSingleSharedModuleFromGithub(
                                                fileName = modFileName,
                                                branch = githubConfig.branch.ifBlank { "main" },
                                                secretKey = activeSecret
                                            )
                                            modStatusText = if (res.optBoolean("ok", false)) {
                                                hasRealCode = com.autonomous.aitrading.security.DeviceAccessManager.hasRealSyncedCodeOnDevice(allCtx)
                                                allFiveStatus = allBridge.getAllFiveModulesSyncStatus()
                                                res.optString("status_label", modBridge.getSharedModuleSyncStatus(modFileName))
                                            } else {
                                                "Error: ${res.optString("error", "Sync failed")}"
                                            }
                                        } catch (t: Throwable) {
                                            modStatusText = "Sync error: ${t.message ?: "Failed"}"
                                        } finally {
                                            isModSyncing = false
                                        }
                                    }
                                }
                            
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isLive) AlertRed else EmeraldAccent,
                                contentColor = if (isLive) TextPrimary else PrimaryCanvas
                            )
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SYNC $modFileName NOW",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    }
                }
            }

            SettingsSection.GOOGLE_DRIVE -> {
                item {
                    val context = LocalContext.current
                    val scope = rememberCoroutineScope()
                    val driveManager = remember { GoogleDriveSyncManager(context) }

                    suspend fun performInitialDriveSync(token: String) {
                        val initPayload = org.json.JSONObject().apply {
                            put("app", "AutonomousAITrading")
                            put("synced_at", System.currentTimeMillis())
                            put("paper_equity", uiState.paperState.totalEquity)
                            put("live_equity", uiState.liveState.totalEquity)
                            put("paper_coins", org.json.JSONArray(uiState.paperCoins))
                            put("live_coins", org.json.JSONArray(uiState.liveTrainedCoins))
                        }.toString(2)
                        val res = driveManager.syncAllAppBackupsToDrive(
                            accessToken = token,
                            syncReports = driveConfig.syncReports,
                            syncMlModels = driveConfig.syncMlModels,
                            syncAppData = driveConfig.syncAppData,
                            reportsSnapshotJson = initPayload
                        )
                        val sdf = SimpleDateFormat("HH:mm 'UTC'", Locale.US).apply {
                            timeZone = TimeZone.getTimeZone("UTC")
                        }
                        val now = sdf.format(Date())
                        val status = res.fold(
                            onSuccess = { "Connected \u2022 $it \u2022 $now" },
                            onFailure = { "Drive Upload Error: ${it.message}" }
                        )
                        onUpdateGoogleDriveConfig(
                            driveConfig.copy(
                                connectedEmail = "Google Drive Authorized",
                                isConnected = true,
                                lastSyncStatus = status
                            )
                        )
                    }

                    LaunchedEffect(Unit) {
                        val loaded = driveManager.loadConfig()
                        if (loaded != driveConfig) {
                            onUpdateGoogleDriveConfig(loaded)
                        }
                    }

                    val authLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.StartIntentSenderForResult()
                    ) { activityResult ->
                        if (activityResult.resultCode == Activity.RESULT_OK) {
                            val authResult = driveManager.extractAuthorizationFromIntent(activityResult.data)
                            val token = authResult?.accessToken
                            if (!token.isNullOrBlank()) {
                                driveManager.saveConnectedAccount("Google Drive Authorized", token)
                                onUpdateGoogleDriveConfig(
                                    driveConfig.copy(
                                        connectedEmail = "Google Drive Authorized",
                                        isConnected = true,
                                        lastSyncStatus = "Connected \u2022 Creating /AutonomousAITrading/ folder on Drive..."
                                    )
                                )
                                scope.launch { performInitialDriveSync(token) }
                            } else {
                                onUpdateGoogleDriveConfig(
                                    driveConfig.copy(
                                        isConnected = false,
                                        lastSyncStatus = "Google Drive consent returned no access token. Please tap Sign in again."
                                    )
                                )
                            }
                        } else {
                            val diagMsg = driveManager.diagnoseCanceledAuthIntent(activityResult.data)
                            onUpdateGoogleDriveConfig(
                                driveConfig.copy(
                                    isConnected = false,
                                    lastSyncStatus = diagMsg
                                )
                            )
                        }
                    }

                    val createDriveBackupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.CreateDocument("application/json")
                    ) { uri ->
                        if (uri != null) {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                try {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                    val histFile = java.io.File(context.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json")
                                    val histJson = if (histFile.exists()) {
                                        try { org.json.JSONObject(histFile.readText(Charsets.UTF_8)) } catch (_: Exception) { org.json.JSONObject() }
                                    } else {
                                        org.json.JSONObject()
                                    }
                                    val payload = org.json.JSONObject().apply {
                                        put("app", "AutonomousAITrading")
                                        put("exported_at", System.currentTimeMillis())
                                        put("paper_equity", uiState.paperState.totalEquity)
                                        put("live_equity", uiState.liveState.totalEquity)
                                        put("paper_coins", org.json.JSONArray(uiState.paperCoins))
                                        put("live_coins", org.json.JSONArray(uiState.liveTrainedCoins))
                                        put("live_reports_history", histJson)
                                    }.toString(2)

                                    context.contentResolver.openOutputStream(uri)?.use { out ->
                                        out.write(payload.toByteArray(Charsets.UTF_8))
                                    }
                                    val backupDir = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "backups")
                                    backupDir.mkdirs()
                                    java.io.File(backupDir, "AutonomousAITrading_Backup_$stamp.json").writeText(payload, Charsets.UTF_8)

                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        onUpdateGoogleDriveConfig(
                                            driveConfig.copy(
                                                connectedEmail = "Google Drive & Android Auto-Backup",
                                                isConnected = true,
                                                lastSyncStatus = "Backup saved to Google Drive / Files ($stamp)"
                                            )
                                        )
                                    }
                                } catch (e: Exception) {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        onUpdateGoogleDriveConfig(
                                            driveConfig.copy(lastSyncStatus = "Backup error: ${e.message}")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val restoreDriveBackupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                try {
                                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                                        ?: throw IllegalStateException("Unable to read selected backup file")
                                    val rootObj = org.json.JSONObject(raw)
                                    val pCoinsArr = rootObj.optJSONArray("paper_coins")
                                    if (pCoinsArr != null && pCoinsArr.length() > 0) {
                                        val botPrefs = context.getSharedPreferences("autonomous_bot_prefs", android.content.Context.MODE_PRIVATE)
                                        botPrefs.edit().putString("PAPER_persisted_coins", pCoinsArr.toString()).apply()
                                    }
                                    val histObj = rootObj.optJSONObject("live_reports_history")
                                    if (histObj != null && histObj.has("trades")) {
                                        val histFile = java.io.File(context.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json")
                                        histFile.parentFile?.mkdirs()
                                        histFile.writeText(histObj.toString(2), Charsets.UTF_8)
                                    }
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        onUpdateGoogleDriveConfig(
                                            driveConfig.copy(
                                                connectedEmail = "Google Drive & Android Auto-Backup",
                                                isConnected = true,
                                                lastSyncStatus = "Backup restored successfully from Google Drive / Files"
                                            )
                                        )
                                    }
                                } catch (e: Exception) {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        onUpdateGoogleDriveConfig(
                                            driveConfig.copy(lastSyncStatus = "Restore error: ${e.message}")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.45f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "GOOGLE DRIVE & DEVICE BACKUP",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(
                                text = "UNLIMITED USERS",
                                color = EmeraldAccent
                            )
                        }

                        Text(
                            text = "Bound Account: ${com.autonomous.aitrading.security.DeviceAccessManager.getSavedUserEmail(allCtx).ifBlank { "Logged-in User" }} • Save or restore your bot coins, settings & performance reports directly to Google Drive with zero Gmail permissions required.",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )

                        Button(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                createDriveBackupLauncher.launch("AutonomousAITrading_Backup_$stamp.json")
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                        ) {
                            Icon(Icons.Default.AddToDrive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("SAVE BACKUP TO GOOGLE DRIVE", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }

                        OutlinedButton(
                            onClick = {
                                restoreDriveBackupLauncher.launch(arrayOf("application/json", "*/*"))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("RESTORE BACKUP FROM GOOGLE DRIVE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        if (driveConfig.lastSyncStatus.isNotBlank()) {
                            Text(
                                text = driveConfig.lastSyncStatus,
                                color = EmeraldAccent,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            SettingsSection.PORTFOLIO_CAPS -> {
                item {
                    TradingCard {
                        Text(
                            text = "PORTFOLIO & POSITION CAPS (${uiState.activeAccount.label})",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text("Max Open Positions", color = TextPrimary, fontSize = 12.sp)
                        EdgeToEdgePillRow(
                            options = listOf("1", "2", "3"),
                            selectedIndex = (acct.maxOpenPositions - 1).coerceIn(0, 2),
                            onSelect = { idx ->
                                onUpdateAccountSettings(uiState.activeAccount) {
                                    it.copy(maxOpenPositions = idx + 1)
                                }
                            }
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val capCtx = LocalContext.current
                            val capBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(capCtx) }
                            val modelRiskPct = remember(uiState.activeAccount) { capBridge.getModelRiskPerTradePct(uiState.activeAccount) }
                            val modelTagShort = remember(uiState.activeAccount) {
                                capBridge.getImportedModelTag(uiState.activeAccount) ?: "UNIFIED_PORTFOLIO_MASTER.json"
                            }
                            SettingStatChip("Live Risk / Trade", String.format(Locale.US, "%.2f%% / Trade", modelRiskPct))
                            SettingStatChip("Risk Source", modelTagShort)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Orderbook Liquidity Filter", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Reject entries when top-of-book spread > 0.08%", color = TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = acct.orderbookLiquidityFilter,
                                onCheckedChange = { checked ->
                                    onUpdateAccountSettings(uiState.activeAccount) {
                                        it.copy(orderbookLiquidityFilter = checked)
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }

                        if (isLive) {
                            HorizontalDivider(color = CardBorder)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Daily Loss Circuit Breaker", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = if (acct.dailyLossGuardEnabled) "Halt new live trades if daily loss reaches ${acct.maxDailyLossPct}%" else "Protection OFF (Dashboard shows warning)",
                                        color = if (acct.dailyLossGuardEnabled) TextSecondary else WarningAmber,
                                        fontSize = 11.sp
                                    )
                                }
                                Switch(
                                    checked = acct.dailyLossGuardEnabled,
                                    onCheckedChange = { checked ->
                                        onUpdateAccountSettings(uiState.activeAccount) {
                                            it.copy(dailyLossGuardEnabled = checked)
                                        }
                                    },
                                    colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                                )
                            }

                            if (acct.dailyLossGuardEnabled) {
                                var dailyLossInput by remember(uiState.activeAccount, acct.maxDailyLossPct) {
                                    mutableStateOf(String.format(Locale.US, "%.1f", acct.maxDailyLossPct))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = dailyLossInput,
                                        onValueChange = { raw ->
                                            dailyLossInput = raw.filter { it.isDigit() || it == '.' }
                                        },
                                        label = { Text("Max Daily Loss Cap (%)", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = EmeraldAccent,
                                            unfocusedBorderColor = CardBorder,
                                            focusedTextColor = TextPrimary,
                                            unfocusedTextColor = TextPrimary
                                        )
                                    )
                                    Button(
                                        onClick = {
                                            val parsed = dailyLossInput.toDoubleOrNull()?.coerceIn(0.5, 50.0) ?: 3.0
                                            dailyLossInput = String.format(Locale.US, "%.1f", parsed)
                                            onUpdateAccountSettings(uiState.activeAccount) {
                                                it.copy(maxDailyLossPct = parsed)
                                            }
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                                    ) {
                                        Text("Set Cap %", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SettingsSection.MTF_GUARDS -> {
                item {
                    TradingCard {
                        Text(
                            text = "MULTI-TIMEFRAME & TREND GUARDS (${uiState.activeAccount.label})",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text("4H MTF Alignment Mode", color = TextPrimary, fontSize = 12.sp)
                        val mtfValues = MtfMode.entries
                        EdgeToEdgePillRow(
                            options = mtfValues.map { it.label },
                            selectedIndex = mtfValues.indexOf(acct.mtfMode),
                            onSelect = { idx ->
                                onUpdateAccountSettings(uiState.activeAccount) {
                                    it.copy(mtfMode = mtfValues[idx])
                                }
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("BTC Macro Correlation Guard", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Halt altcoin longs during sharp BTC 1H drawdowns", color = TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = acct.btcMacroGuard,
                                onCheckedChange = { checked ->
                                    onUpdateAccountSettings(uiState.activeAccount) {
                                        it.copy(btcMacroGuard = checked)
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }
                    }
                }
            }

            SettingsSection.ERROR_LOGS -> {
                item {
                    var errLogs by remember {
                        mutableStateOf(com.autonomous.aitrading.security.UserErrorLogger.getLogs(allCtx))
                    }
                    val isSrvConnected = com.autonomous.aitrading.security.DeviceAccessManager.isAdminServerReachable(allCtx)

                    TradingCard(borderColor = if (errLogs.isNotEmpty() || !isSrvConnected) AlertRed.copy(alpha = 0.5f) else EmeraldAccent.copy(alpha = 0.45f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("SERVER & APP ERROR LOGS", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                StatusBadge(
                                    text = if (isSrvConnected) "SERVER CONNECTED" else "SERVER NOT CONNECTED",
                                    color = if (isSrvConnected) EmeraldAccent else AlertRed
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        allScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                            com.autonomous.aitrading.security.DeviceAccessManager.discoverSelfHostedAdminServer(allCtx, forceRescan = true)
                                            com.autonomous.aitrading.security.DeviceAccessManager.refreshSubscriptionAndPaymentState(allCtx)
                                            val latestLogs = com.autonomous.aitrading.security.UserErrorLogger.getLogs(allCtx)
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                errLogs = latestLogs
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("RECHECK & REFRESH", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        com.autonomous.aitrading.security.UserErrorLogger.clearLogs(allCtx)
                                        errLogs = emptyList()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("CLEAR LOGS", color = WarningAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            if (errLogs.isEmpty()) {
                                Text(
                                    text = "No connection or runtime errors logged.",
                                    color = EmeraldAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else {
                                errLogs.forEach { entry ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(ElevatedSubSurface)
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("[${entry.category}] ${entry.severity}", color = AlertRed, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                                            Text(entry.timeIst, color = TextSecondary, fontSize = 9.sp)
                                        }
                                        Text(entry.title, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        if (entry.detail.isNotBlank()) {
                                            Text(entry.detail, color = TextSecondary, fontSize = 10.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SettingsSection.SUPPORT_CHAT -> {
                item {
                    val chatCtx = LocalContext.current
                    val chatScope = rememberCoroutineScope()
                    val myDevId = remember { com.autonomous.aitrading.security.DeviceAccessManager.getDeviceId(chatCtx) }
                    var messages by remember { mutableStateOf<List<com.autonomous.aitrading.security.ChatMessageItem>>(emptyList()) }
                    var draftText by remember { mutableStateOf("") }
                    var attachedPhotoB64 by remember { mutableStateOf("") }
                    var chatErrorMsg by remember { mutableStateOf<String?>(null) }
                    var isSending by remember { mutableStateOf(false) }

                    val supportPhotoPicker = rememberLauncherForActivityResult(
                        ActivityResultContracts.GetContent()
                    ) { uri ->
                        if (uri != null) {
                            chatScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val res = com.autonomous.aitrading.security.DeviceAccessManager.encodeChatAttachmentMax30Mb(chatCtx, uri)
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    res.onSuccess { b64 ->
                                        attachedPhotoB64 = b64
                                        chatErrorMsg = null
                                    }.onFailure { err ->
                                        chatErrorMsg = err.message ?: "Photo exceeds 30 MB limit."
                                    }
                                }
                            }
                        }
                    }

                    LaunchedEffect(Unit) {
                        while (true) {
                            messages = com.autonomous.aitrading.security.DeviceAccessManager.fetchSupportChatMessages(chatCtx, myDevId)
                            kotlinx.coroutines.delay(5_000L)
                        }
                    }

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.55f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("DIRECT SUPPORT CHAT WITH ADMIN", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                Text("Your Device ID: $myDevId", color = TextSecondary, fontSize = 10.sp)
                            }
                            TextButton(onClick = {
                                chatScope.launch {
                                    messages = com.autonomous.aitrading.security.DeviceAccessManager.fetchSupportChatMessages(chatCtx, myDevId)
                                }
                            }) {
                                Text("Refresh", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (messages.isEmpty()) {
                            Text(
                                text = "Send a message or attach a gallery photo (up to 30 MB) below if you have questions about your subscription, UPI payment, or setup.",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        } else {
                            messages.forEach { m ->
                                val isAdmin = m.sender == "ADMIN" || m.sender == "SYSTEM"
                                val msgBmp = remember(m.imageBase64) {
                                    try {
                                        if (m.imageBase64.isNotBlank()) {
                                            val clean = m.imageBase64.substringAfter("base64,", m.imageBase64)
                                            val bytes = android.util.Base64.decode(clean, android.util.Base64.DEFAULT)
                                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                        } else null
                                    } catch (_: Throwable) { null }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isAdmin) EmeraldAccent.copy(alpha = 0.14f) else ElevatedSubSurface)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = if (isAdmin) "Admin" else "You",
                                        color = if (isAdmin) EmeraldAccent else WarningAmber,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (m.text.isNotBlank()) {
                                        Text(text = m.text, color = TextPrimary, fontSize = 12.sp)
                                    }
                                    if (msgBmp != null) {
                                        androidx.compose.foundation.Image(
                                            bitmap = msgBmp,
                                            contentDescription = "Chat Attachment",
                                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 120.dp, max = 240.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(PrimaryCanvas)
                                        )
                                    }
                                }
                            }
                        }

                        if (attachedPhotoB64.isNotBlank()) {
                            val draftBmp = remember(attachedPhotoB64) {
                                try {
                                    val bytes = android.util.Base64.decode(attachedPhotoB64, android.util.Base64.DEFAULT)
                                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                } catch (_: Throwable) { null }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ElevatedSubSurface)
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (draftBmp != null) {
                                        androidx.compose.foundation.Image(
                                            bitmap = draftBmp,
                                            contentDescription = "Selected Photo",
                                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp))
                                        )
                                    }
                                    Text("Photo attached (Max 30 MB)", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                TextButton(onClick = { attachedPhotoB64 = "" }) {
                                    Text("Remove", color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (!chatErrorMsg.isNullOrBlank()) {
                            Text(text = chatErrorMsg!!, color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }

                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { draftText = it },
                            label = { Text("Type your message to Admin...") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { supportPhotoPicker.launch("image/*") },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(0.9f)
                            ) {
                                Text("ATTACH PHOTO (30MB)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = WarningAmber)
                            }
                            Button(
                                onClick = {
                                    if (draftText.isNotBlank() || attachedPhotoB64.isNotBlank()) {
                                        chatScope.launch {
                                            isSending = true
                                            chatErrorMsg = null
                                            val res = com.autonomous.aitrading.security.DeviceAccessManager.sendSupportChatMessage(
                                                context = chatCtx,
                                                targetDeviceId = myDevId,
                                                isFromAdmin = false,
                                                messageText = draftText,
                                                imageBase64 = attachedPhotoB64
                                            )
                                            res.onSuccess { updated ->
                                                messages = updated
                                                draftText = ""
                                                attachedPhotoB64 = ""
                                            }.onFailure { err ->
                                                chatErrorMsg = err.message ?: "Failed to send."
                                            }
                                            isSending = false
                                        }
                                    }
                                },
                                enabled = !isSending && (draftText.isNotBlank() || attachedPhotoB64.isNotBlank()),
                                modifier = Modifier.weight(1.1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                            ) {
                                Text(if (isSending) "SENDING..." else "SEND TO ADMIN", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                }
            }

            SettingsSection.ABOUT -> {
                item {
                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.5f)) {
                        Text(
                            text = "AUTONOMOUS AI TRADING - COMPLETE SYSTEM GUIDE",
                            color = EmeraldAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "End-to-end architecture for PAPER simulation and LIVE Bybit V5 perpetual execution using Chaquopy Python (XGBoost, Meta-Labeling, Regime & Price-Action AIs) and Jetpack Compose.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
                item {
                    TradingCard {
                        Text("1. CORE MODES & WORKFLOW", color = EmeraldAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "1. PAPER vs LIVE ACCOUNT: PAPER trains 135-day multi-regime history, tests strategies across 5m, 15m, 30m, 1h & 4h, and promotes qualifying winners into LIVE/UNIFIED_PORTFOLIO_MASTER.json. LIVE scans Bybit V5 linear markets, manages positions/SL/TP/trailing stops, and executes live orders when armed.\n" +
                                   "2. AI Mode (Autonomous ON) vs Manual Mode (OFF): In AI Mode, coins, strategies, training, and Live promotions run autonomously. In Manual Mode, you control coins, strategy toggles, manual strategy additions (which persist across modes), training, and promotions.\n" +
                                   "3. Sandbox / Dry-Run: Simulates trades, virtual SL/TP/time-stops, and post-trade reflections without sending exchange orders until live orders are armed.",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
                item {
                    TradingCard {
                        Text("2. DUAL-GEAR ENGINE (GEAR 1 TREND + GEAR 2 CHOP)", color = WarningAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "1. Separate Training & Storage: Each coin trains and stores Gear 1 (directional trend/breakout/SMC on 15m-4h) and Gear 2 (range-box rejection, Keltner snapback & BB+RSI exhaustion fade on 5m/15m) side-by-side (gear2_model) inside UNIFIED_PORTFOLIO_MASTER.json.\n" +
                                   "2. Automatic Live Regime Switching: When a coin has a trained gear2_model and live ADX enters chop (< 20.5 with 4H ADX < 25.0), live_bot.py automatically switches to Gear 2 [G2-5M/15M] using PostOnly maker entries, 1.65x ATR SL, 0.88-1.15R TP, and a 2-hour stagnant time-stop; when trending (>= 20.5 ADX), it runs Gear 1.",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
                item {
                    TradingCard {
                        Text("3. ALL AIs & HOW THEY SELF-LEARN", color = EmeraldAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "1. Primary XGBoost Long/Short Classifiers: Trained per coin & timeframe on 18 technical/volatility/momentum/VWAP features (60% train / 40% out-of-sample split) with 2x fee stress checks and walk-forward validation.\n" +
                                   "2. Meta-Labeler (Secondary Trade Quality Model): Scores setup probability P(TP1 before SL) using raw model probability, margin, ADX, NATR, VWAP deviation, OI delta, and L/S skew.\n" +
                                   "3. Agentic AI Copilot & Regime Planner: Ranks coins/strategies, detects feature drift, enforces 72h return correlation & sector caps, quarantines unsupported symbols, and auto-promotes qualifying winners.\n" +
                                   "4. Layer 1 Local Human Price-Action Brain ($0 Offline Gatekeeper): Evaluates candle structure, liquidity-trap wicks (>=46%), S/R walls, stop-hunt sweeps, volume climax, and G1 anti-chase/counter-spike/high-ADX chop rules (inverted for G2 chop). Learns via G1/G2 rule buckets, tag weights, Bayesian session/coin buckets, conformal thresholds, and a failure playbook.\n" +
                                   "5. Gemini Shadow-Compare & Strategy Discovery: Runs in shadow mode (never blocking orders directly) with G1 vs G2 chop-aware prompts, logging agreements/disagreements to promote recurring patterns into Layer 1 rules and discovering/pruning candidate strategies.",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
                item {
                    TradingCard {
                        Text("4. EVERY SCREEN & SETTINGS OPTION EXPLAINED", color = EmeraldAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "1. Home / Dashboard: Shows account balance, engine status, live radar signals, active positions, and Run Agentic AI Now.\n" +
                                   "2. Strategies: Lists PAPER/LIVE strategies (35 built-in + Gemini + manually added), toggles active strategies, adds online catalog strategies, and manages coins.\n" +
                                   "3. Reports: Shows Weekly, Monthly, Yearly & Overall performance, win rate, profit factor, drawdown, and per-coin attribution with scheduled/manual resets.\n" +
                                   "4. Error Log: Displays recent order rejections, trade blocks, API errors, and scan diagnostics.\n" +
                                   "5. Settings -> API Settings: Configures Bybit Mainnet/Demo/Testnet endpoint and API Key/Secret.\n" +
                                   "6. Settings -> ML Model Settings: Compares Paper vs Live metrics, promotes individual coins or full models, and removes coins.\n" +
                                   "7. Settings -> Automation & Agentic AI: Toggles AI Mode, triggers AI planning/discovery, and views agentic status.\n" +
                                   "8. Settings -> Layer 1 vs Gemini AI: Toggles Gemini Shadow-Compare, saves Gemini API key, and reviews disagreements & Layer 1 improvement tips.\n" +
                                   "9. Settings -> GitHub Settings: Connects private repo/branch and syncs all 5 AI & Bot modules (paper_bot.py, live_bot.py, ai_regime_copilot.py, dynamic_bot_runner.py & radar_engine.py).\n" +
                                   "10. Settings -> Google Drive Sync: Configures dual local + Google Drive backup and auto-sync for reports, ML models & state.\n" +
                                   "11. Settings -> Portfolio & Position Caps: Sets max open positions, risk % per trade, leverage, and stop-loss rules.\n" +
                                   "12. Settings -> Multi-Timeframe & Trend Guards: Configures 4H MTF alignment mode (OFF/SOFT/STRICT) and BTC 4H macro guard.\n" +
                                   "13. Settings -> Bot Logs: Toggles activity logging and inspects real-time scan/execution logs.",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsOptionCard(
    icon: ImageVector,
    title: String,
    summary: String,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    TradingCard(
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = summary,
                        color = TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open $title",
                tint = TextSecondary
            )
        }
    }
}

@Composable
private fun SettingStatChip(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = TextMuted, fontSize = 10.sp)
        Text(text = value, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}


















