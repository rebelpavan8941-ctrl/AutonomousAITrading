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
    API("API Settings", "Bybit V5 Endpoint & Encrypted Credentials"),
    ML_MODEL("ML Model Settings", "XGBoost Versioning, Comparison & Model Transfer"),
    AI_COPILOT("Automation & AI Copilot", "Autonomous Mode, Free Gemini Discovery & Strategy Rules"),
    LAYER1_COMPARE("Layer 1 vs Gemini AI", "Human Price-Action Brain vs Gemini Shadow Comparison & Diffs"),
    GITHUB("GitHub Settings", "Private Repository Code Import & Branch Sync"),
    GOOGLE_DRIVE("Google Drive Sync", "Dual Local + Google Drive Cloud Backup & Auto-Sync"),
    PORTFOLIO_CAPS("Portfolio & Position Caps", "Position Limits, Risk Sizing & Liquidity Filter"),
    MTF_GUARDS("Multi-Timeframe & Trend Guards", "4H Trend Alignment & BTC Macro Protection"),
    BOT_LOGS("Bot Logs", "Live Bot Execution, Scan Activity & Filter Diagnostics")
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
                    StatusBadge(
                        text = if (isLive) "LIVE SCOPE" else "PAPER SCOPE",
                        color = if (isLive) AlertRed else EmeraldAccent
                    )
                }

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

        when (activeSection) {
            SettingsSection.MENU -> {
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
                        title = "Automation & AI Copilot",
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
            }

            SettingsSection.LAYER1_COMPARE -> {
                item {
                    val cmpCtx = androidx.compose.ui.platform.LocalContext.current
                    val cmpBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(cmpCtx) }
                    var geminiShadowOn by remember { mutableStateOf(cmpBridge.isGeminiShadowCompareEnabled()) }
                    var refreshTick by remember { mutableStateOf(0) }
                    var totalTested by remember { mutableStateOf(0) }
                    var agreements by remember { mutableStateOf(0) }
                    var disagreements by remember { mutableStateOf(0) }
                    var agreeRate by remember { mutableStateOf(100.0) }
                    var lastSummary by remember { mutableStateOf("No trades compared yet. Waiting for next trade candidate.") }
                    var diffRows by remember { mutableStateOf<List<String>>(emptyList()) }

                    LaunchedEffect(geminiShadowOn, refreshTick) {
                        cmpBridge.syncShadowConfigToDisk()
                        try {
                            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val memFile = java.io.File(cmpCtx.filesDir, "bot_data/LIVE_ACCOUNT/ai_copilot_memory.json")
                                if (!memFile.exists()) return@withContext null
                                val sc = org.json.JSONObject(memFile.readText(Charsets.UTF_8)).optJSONObject("shadow_compare")
                                    ?: return@withContext null
                                val list = mutableListOf<String>()
                                val arr = sc.optJSONArray("recent_diffs")
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val d = arr.optJSONObject(i) ?: continue
                                        val sym = d.optString("symbol", "")
                                        val side = d.optString("side", "")
                                        val l1 = d.optString("layer1", "")
                                        val l1s = d.optInt("layer1_score", 0)
                                        val gm = d.optString("gemini", "")
                                        val gmc = d.optInt("gemini_conf", 0)
                                        val why = d.optString("why_different", "")
                                        val tip = d.optString("improvement_tip", "")
                                        list.add("$sym $side | Layer 1: $l1 ($l1s) vs Gemini: $gm ($gmc%)\nWhy: $why\nImprove Layer 1: $tip")
                                    }
                                }
                                Pair(sc, list)
                            }
                            if (loaded != null) {
                                val sc = loaded.first
                                totalTested = sc.optInt("total", 0)
                                agreements = sc.optInt("agreements", 0)
                                disagreements = sc.optInt("disagreements", 0)
                                agreeRate = sc.optDouble("agreement_rate_pct", 100.0)
                                lastSummary = sc.optString("last_summary", lastSummary).ifBlank { lastSummary }
                                diffRows = loaded.second
                            }
                        } catch (_: Throwable) {}
                    }

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.45f)) {
                        Text(
                            text = "LAYER 1 LOCAL HUMAN BRAIN (ALWAYS ACTIVE • $0)",
                            color = EmeraldAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Strict v2 Gatekeeper: Rejects chop (ADX < 17.5), >=46% liquidity-trap wicks, <0.90 ATR S/R walls, opposing candles, and volume climax exhaustion. Runs 100% offline with zero API dependency.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    TradingCard(borderColor = if (geminiShadowOn) EmeraldAccent.copy(alpha = 0.45f) else WarningAmber.copy(alpha = 0.45f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "GEMINI SHADOW-COMPARE TEST",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Shadow-tests Gemini on the exact same 12-candle setup. Never blocks orders if API stops working.",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = geminiShadowOn,
                                onCheckedChange = { checked ->
                                    geminiShadowOn = checked
                                    cmpBridge.setGeminiShadowCompareEnabled(checked)
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.35f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "AGENTIC AI COMPARISON SCOREBOARD",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${String.format(java.util.Locale.US, "%.1f", agreeRate)}% MATCH",
                                color = if (agreeRate >= 75.0) EmeraldAccent else WarningAmber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tested: $totalTested  •  Matches: $agreements  •  Disagreements: $disagreements",
                            color = TextPrimary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = lastSummary,
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { refreshTick += 1 },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Refresh Results", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                                        try {
                                            val memFile = java.io.File(cmpCtx.filesDir, "bot_data/LIVE_ACCOUNT/ai_copilot_memory.json")
                                            if (memFile.exists()) {
                                                val root = org.json.JSONObject(memFile.readText(Charsets.UTF_8))
                                                root.remove("shadow_compare")
                                                memFile.writeText(root.toString(2), Charsets.UTF_8)
                                            }
                                        } catch (_: Throwable) {}
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                            totalTested = 0
                                            agreements = 0
                                            disagreements = 0
                                            agreeRate = 100.0
                                            lastSummary = "Comparison history cleared."
                                            diffRows = emptyList()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Clear History", color = AlertRed, fontSize = 11.sp)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "DISAGREEMENTS & LAYER 1 IMPROVEMENT TIPS (${diffRows.size})",
                        color = WarningAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (diffRows.isEmpty()) {
                        TradingCard {
                            Text(
                                text = "No Layer 1 vs Gemini disagreements recorded yet. When Layer 1 and Gemini disagree on a trade, Agentic AI will explain why and show how to upgrade Layer 1 here.",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    } else {
                        diffRows.forEach { entry ->
                            TradingCard(borderColor = WarningAmber.copy(alpha = 0.35f)) {
                                Text(text = entry, color = TextPrimary, fontSize = 11.sp)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }

            SettingsSection.BOT_LOGS -> {
                item {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val prefs = remember { ctx.getSharedPreferences("autonomous_bot_prefs", android.content.Context.MODE_PRIVATE) }
                    var logsEnabled by remember { mutableStateOf(prefs.getBoolean("bot_logs_enabled", true)) }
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
                    val modelNetPnlText = importedNetPnlOverride?.let {
                        String.format(Locale.US, "%+.2f USDT", it)
                    } ?: "Not in Model"
                    val liveAvgWr = if (importedStatsOverride.length() > 0) {
                        var sum = 0.0
                        for (i in 0 until importedStatsOverride.length()) {
                            sum += importedStatsOverride.getJSONObject(i).optDouble("win_rate_pct", 0.0)
                        }
                        sum / importedStatsOverride.length()
                    } else if (uiState.coinModelComparisons.isNotEmpty()) {
                        uiState.coinModelComparisons.sumOf { it.liveWinRatePct } / uiState.coinModelComparisons.size
                    } else {
                        0.0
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
                                    text = "AUTOMATION MODE: ${if (isAiMode) "AI COPILOT" else "MANUAL"}",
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
                            text = "Optional free Google AI Studio key (gemini-3.8-flash / 3.5-flash-lite). Searches once/day for new strategies, tests on Paper coins & auto-adopts winners. If blank, AI Copilot uses the 31 built-in strategies.",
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
            SettingsSection.GITHUB -> {
                item {
                    val botFileName = if (isLive) "live_bot.py" else "paper_bot.py"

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
                                    text = githubConfig.lastSyncedStatus,
                                    color = if (isLive) WarningAmber else EmeraldAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val nowStamp = java.text.SimpleDateFormat("dd MMM yyyy, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                                onSyncGithubRepo(
                                    uiState.activeAccount,
                                    GitHubRepoConfigUi(
                                        repoUrl = com.autonomous.aitrading.bridge.BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                                        branch = githubConfig.branch.ifBlank { "main" },
                                        secretKey = githubConfig.secretKey,
                                        lastSyncedStatus = "Updated: $nowStamp"
                                    )
                                )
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
            }

            SettingsSection.GOOGLE_DRIVE -> {
                item {
                    val context = LocalContext.current
                    val scope = rememberCoroutineScope()
                    val driveManager = remember { GoogleDriveSyncManager(context) }

                    LaunchedEffect(Unit) {
                        if (!driveConfig.isConnected && driveManager.isSavedConnected()) {
                            val savedEmail = driveManager.getSavedConnectedEmail()
                            onUpdateGoogleDriveConfig(
                                driveConfig.copy(
                                    connectedEmail = savedEmail,
                                    isConnected = true,
                                    lastSyncStatus = "Connected ($savedEmail) • Local + Drive Sync Active"
                                )
                            )
                        }
                    }

                    val accountPickerLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.StartActivityForResult()
                    ) { activityResult ->
                        val chosenEmail = activityResult.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)
                        if (activityResult.resultCode == Activity.RESULT_OK && !chosenEmail.isNullOrBlank()) {
                            driveManager.saveConnectedAccount(chosenEmail)
                            onUpdateGoogleDriveConfig(
                                driveConfig.copy(
                                    connectedEmail = chosenEmail,
                                    isConnected = true,
                                    lastSyncStatus = "Connected ($chosenEmail) • Local + Drive Sync Active"
                                )
                            )
                        } else {
                            onUpdateGoogleDriveConfig(
                                driveConfig.copy(
                                    lastSyncStatus = "Select a Google account on your device to link Drive backup"
                                )
                            )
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
                                        lastSyncStatus = "Connected • Creating /AutonomousAITrading/ folder on Drive..."
                                    )
                                )
                                scope.launch {
                                    val initPayload = org.json.JSONObject().apply {
                                        put("app", "AutonomousAITrading")
                                        put("connected_at", System.currentTimeMillis())
                                        put("paper_coins", org.json.JSONArray(uiState.paperCoins))
                                        put("live_coins", org.json.JSONArray(uiState.liveTrainedCoins))
                                    }.toString(2)
                                    val res = driveManager.syncAllAppBackupsToDrive(
                                        accessToken = token,
                                        syncReports = true,
                                        syncMlModels = true,
                                        syncAppData = true,
                                        reportsSnapshotJson = initPayload
                                    )
                                    val status = res.fold(
                                        onSuccess = { "Connected • $it" },
                                        onFailure = { "Connected • Folder init: ${it.message}" }
                                    )
                                    onUpdateGoogleDriveConfig(
                                        driveConfig.copy(
                                            connectedEmail = "Google Drive Authorized",
                                            isConnected = true,
                                            lastSyncStatus = status
                                        )
                                    )
                                }
                            } else {
                                accountPickerLauncher.launch(driveManager.createGoogleAccountPickerIntent())
                            }
                        } else {
                            accountPickerLauncher.launch(driveManager.createGoogleAccountPickerIntent())
                        }
                    }

                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.45f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "GOOGLE DRIVE CLOUD & LOCAL STORAGE",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(
                                text = if (driveConfig.isConnected) "CONNECTED" else "NOT LINKED",
                                color = if (driveConfig.isConnected) EmeraldAccent else WarningAmber
                            )
                        }

                        if (!driveConfig.isConnected) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        try {
                                            val result = driveManager.requestDriveAuthorization()
                                            if (result.hasResolution()) {
                                                val pendingIntent = result.pendingIntent
                                                if (pendingIntent != null) {
                                                    authLauncher.launch(
                                                        IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                                    )
                                                } else {
                                                    accountPickerLauncher.launch(driveManager.createGoogleAccountPickerIntent())
                                                }
                                            } else if (!result.accessToken.isNullOrBlank()) {
                                                onUpdateGoogleDriveConfig(
                                                    driveConfig.copy(
                                                        connectedEmail = "Google Drive Authorized",
                                                        isConnected = true,
                                                        lastSyncStatus = "Connected to Google Drive • Auto-sync active"
                                                    )
                                                )
                                            } else {
                                                accountPickerLauncher.launch(driveManager.createGoogleAccountPickerIntent())
                                            }
                                        } catch (_: Exception) {
                                            // Fallback to Android Google Account Chooser when Play Services OAuth SHA-1 is unconfigured
                                            try {
                                                accountPickerLauncher.launch(driveManager.createGoogleAccountPickerIntent())
                                            } catch (e2: Exception) {
                                                onUpdateGoogleDriveConfig(
                                                    driveConfig.copy(
                                                        lastSyncStatus = "Account picker unavailable: ${e2.localizedMessage ?: "No Google account on device"}"
                                                    )
                                                )
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                            ) {
                                Icon(Icons.Default.AddToDrive, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("SIGN IN WITH GOOGLE (1-TAP CONNECT)", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ElevatedSubSurface)
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = driveConfig.connectedEmail,
                                        color = TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Dual Storage: context.filesDir + Drive /AutonomousAITrading/",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        driveManager.saveConnectedAccount("", "")
                                        onUpdateGoogleDriveConfig(
                                            driveConfig.copy(
                                                connectedEmail = "",
                                                isConnected = false,
                                                lastSyncStatus = "Disconnected • Local storage active"
                                            )
                                        )
                                    }
                                ) {
                                    Text(
                                        text = "Disconnect",
                                        color = AlertRed,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Automatic Local + Drive Sync", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Automatically save & upload updates in background", color = TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = driveConfig.autoSyncEnabled,
                                onCheckedChange = {
                                    onUpdateGoogleDriveConfig(driveConfig.copy(autoSyncEnabled = it))
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sync Performance Reports", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Weekly, Monthly, Yearly & Overall Paper/Live reports", color = TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = driveConfig.syncReports,
                                onCheckedChange = {
                                    onUpdateGoogleDriveConfig(driveConfig.copy(syncReports = it))
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sync ML Models & Weights", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("UNIFIED_PORTFOLIO_MASTER.json & XGBoost snapshots", color = TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = driveConfig.syncMlModels,
                                onCheckedChange = {
                                    onUpdateGoogleDriveConfig(driveConfig.copy(syncMlModels = it))
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sync Account Data & Trade History", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Paper & Live ledger, strategy configs & error logs", color = TextSecondary, fontSize = 11.sp)
                            }
                            Switch(
                                checked = driveConfig.syncAppData,
                                onCheckedChange = {
                                    onUpdateGoogleDriveConfig(driveConfig.copy(syncAppData = it))
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }

                        Text(
                            text = driveConfig.lastSyncStatus,
                            color = EmeraldAccent,
                            fontSize = 11.sp
                        )

                        Button(
                            onClick = {
                                scope.launch {
                                    onUpdateGoogleDriveConfig(
                                        driveConfig.copy(lastSyncStatus = "Uploading files to Google Drive /AutonomousAITrading/...")
                                    )
                                    var token = driveManager.getSavedAccessToken()
                                    if (token.isBlank()) {
                                        try {
                                            val authRes = driveManager.requestDriveAuthorization()
                                            val freshTok = authRes.accessToken ?: ""
                                            if (freshTok.isNotBlank()) {
                                                token = freshTok
                                                val email = driveManager.getSavedConnectedEmail().ifBlank { "Google Drive Authorized" }
                                                driveManager.saveConnectedAccount(email, token)
                                            }
                                        } catch (_: Exception) {}
                                    }
                                    val reportPayload = org.json.JSONObject().apply {
                                        put("exported_at", System.currentTimeMillis())
                                        put("paper_equity", uiState.paperState.totalEquity)
                                        put("live_equity", uiState.liveState.totalEquity)
                                        put("paper_coins", org.json.JSONArray(uiState.paperCoins))
                                        put("live_coins", org.json.JSONArray(uiState.liveTrainedCoins))
                                    }.toString(2)
                                    val syncRes = driveManager.syncAllAppBackupsToDrive(
                                        accessToken = token,
                                        syncReports = driveConfig.syncReports,
                                        syncMlModels = driveConfig.syncMlModels,
                                        syncAppData = driveConfig.syncAppData,
                                        reportsSnapshotJson = reportPayload
                                    )
                                    val sdf = SimpleDateFormat("HH:mm 'UTC'", Locale.US).apply {
                                        timeZone = TimeZone.getTimeZone("UTC")
                                    }
                                    val now = sdf.format(Date())
                                    val statusText = syncRes.fold(
                                        onSuccess = { "$it • $now" },
                                        onFailure = { "Drive Sync Error: ${it.message}" }
                                    )
                                    onUpdateGoogleDriveConfig(
                                        driveConfig.copy(
                                            isConnected = token.isNotBlank() || driveConfig.isConnected,
                                            lastSyncStatus = statusText
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("SAVE LOCALLY & SYNC TO DRIVE NOW", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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


















