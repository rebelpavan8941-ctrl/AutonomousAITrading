package com.autonomous.aitrading.ui.screens
import androidx.compose.animation.core.*

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.model.*
import com.autonomous.aitrading.ui.components.*
import com.autonomous.aitrading.ui.theme.*
import java.util.Locale

@Composable
fun HomeScreen(
    uiState: AppUiState,
    onSelectAccount: (AccountMode) -> Unit,
    onSelectLeverage: (Int) -> Unit,
    onToggleLiveOrders: (Boolean) -> Unit,
    onEngineAction: (EngineStatus) -> Unit,
    onEmergencyKillSwitch: () -> Unit,
    onResetPaperWallet: () -> Unit,
    onClosePosition: (String) -> Unit,
    onNavigateToCodeSettings: () -> Unit,
    onToggleMarketFilter: (isCrypto: Boolean, enabled: Boolean) -> Unit = { _, _ -> },
    onSyncLiveFunds: () -> Unit = {},
    onUpdateAutoRetrainDays: (Int) -> Unit = {},
    onTrainPaperModelNow: (onProgress: (String) -> Unit, onDone: (String) -> Unit) -> Unit = { _, _ -> },
    onAddRecommendedCoin: (String) -> Unit = {},
    onRemoveWeakCoin: (String) -> Unit = {}
) {
    val acct = uiState.currentAccountState
    val isLive = uiState.activeAccount == AccountMode.LIVE
    val leverageOptions = listOf(1, 2, 3, 5, 10, 20)
    val haptic = LocalHapticFeedback.current

    var showArmLiveDialog by remember { mutableStateOf(false) }
    var showKillSwitchDialog by remember { mutableStateOf(false) }

    val animatedEquity by animateFloatAsState(
        targetValue = acct.totalEquity.toFloat(),
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "equityRoll"
    )

    if (showArmLiveDialog) {
        AlertDialog(
            onDismissRequest = { showArmLiveDialog = false },
            containerColor = CardSurface,
            title = { Text("Arm Bybit Live Orders?", color = AlertRed, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Real USDT capital on Bybit Mainnet will be used for automated perpetual futures entries (${acct.leverage}x Isolated). Ensure your Stop-Loss and daily drawdown limits are verified.",
                    color = TextPrimary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleLiveOrders(true)
                        showArmLiveDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = TextPrimary)
                ) {
                    Text("ARM LIVE EXECUTION", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showArmLiveDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showKillSwitchDialog) {
        AlertDialog(
            onDismissRequest = { showKillSwitchDialog = false },
            containerColor = CardSurface,
            title = { Text("Trigger Emergency Kill Switch?", color = AlertRed, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This immediately sends market-close orders for all open positions on ${uiState.activeAccount.label} and halts the trading engine.",
                    color = TextPrimary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onEmergencyKillSwitch()
                        showKillSwitchDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = TextPrimary)
                ) {
                    Text("CLOSE ALL & STOP", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showKillSwitchDialog = false }) {
                    Text("Abort", color = TextSecondary)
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
        // 1. Top Header & Account Mode Switcher
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Dashboard",
                            color = TextPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Autonomous AI Trading Engine",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    StatusBadge(
                        text = if (isLive) "MAINNET" else "SANDBOX",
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

                // Compact Market Class Filter (Crypto vs Forex)
                val activeSymbolsForMarket = if (isLive) uiState.liveTrainedCoins else uiState.paperCoins
                val hasForexInSource = activeSymbolsForMarket.any { classifySymbolMarket(it) == MarketClass.FOREX }
                val hasCryptoInSource = activeSymbolsForMarket.any { classifySymbolMarket(it) == MarketClass.CRYPTO }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "MARKETS (${uiState.activeAccount.label})",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Crypto", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Switch(
                                    checked = acct.cryptoEnabled,
                                    onCheckedChange = { onToggleMarketFilter(true, it) },
                                    modifier = Modifier.scale(0.75f).height(26.dp),
                                    colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Forex", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Switch(
                                    checked = acct.forexEnabled,
                                    onCheckedChange = { onToggleMarketFilter(false, it) },
                                    modifier = Modifier.scale(0.75f).height(26.dp),
                                    colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = WarningAmber)
                                )
                            }
                        }
                    }

                    if (acct.forexEnabled && !hasForexInSource) {
                        Text(
                            text = if (isLive) {
                                "⚠ No Forex coins available in Live ML Model or Bybit API."
                            } else {
                                "⚠ No Forex coins available in Paper coins list or Bybit API."
                            },
                            color = WarningAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (acct.cryptoEnabled && !hasCryptoInSource && activeSymbolsForMarket.isNotEmpty()) {
                        Text(
                            text = "⚠ No Crypto coins available in ${uiState.activeAccount.label} model or API.",
                            color = WarningAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 1B. AI Copilot Live Status, Selection Reasons & On-Demand Trigger (Paper Account + AI Mode ON Only)
        if (!isLive) {
        item {
            val aiCtx = androidx.compose.ui.platform.LocalContext.current
            val aiBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(aiCtx) }
            val aiStatusText by aiBridge.aiCopilotStatusFlow.collectAsState()
            val aiReasonText by aiBridge.aiCopilotReasonFlow.collectAsState()
            val isAiOn by aiBridge.aiAutomationEnabledFlow.collectAsState()

            var liveTopStatusPill by remember { androidx.compose.runtime.mutableStateOf("") }
            androidx.compose.runtime.LaunchedEffect(aiCtx) {
                var lastPillModMs = 0L
                while (true) {
                    try {
                        val summary = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val stFile = java.io.File(aiCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
                            if (!stFile.exists()) return@withContext ""
                            val mod = stFile.lastModified()
                            if (mod == lastPillModMs) return@withContext null
                            lastPillModMs = mod
                            org.json.JSONObject(stFile.readText(Charsets.UTF_8)).optString("top_status_summary", "")
                        }
                        if (summary != null && summary != liveTopStatusPill) liveTopStatusPill = summary
                    } catch (_: Throwable) {}
                    kotlinx.coroutines.delay(2_000L)
                }
            }
            if (liveTopStatusPill.isNotBlank()) {
                TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.35f)) {
                    Text(
                        text = "LIVE IST ENGINE STATUS",
                        color = EmeraldAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    androidx.compose.foundation.layout.Spacer(
                        modifier = androidx.compose.ui.Modifier.height(4.dp)
                    )
                    Text(
                        text = liveTopStatusPill,
                        color = androidx.compose.ui.graphics.Color(0xFFE2E8F0),
                        fontSize = 12.sp
                    )
                }
                androidx.compose.foundation.layout.Spacer(
                    modifier = androidx.compose.ui.Modifier.height(10.dp)
                )
            }

            if (isAiOn) {
            TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.50f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "AGENTIC AI AUTO-PILOT",
                        color = if (isAiOn) EmeraldAccent else WarningAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    StatusBadge(
                        text = if (isAiOn) "AUTO AI ACTIVE" else "MANUAL MODE",
                        color = if (isAiOn) EmeraldAccent else WarningAmber
                    )
                }
                Text(
                    text = aiStatusText,
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (aiReasonText.isNotBlank()) {
                    Text(
                        text = "Reason: $aiReasonText",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        aiBridge.triggerAiCopilotNow("Manual Run Agentic AI triggered from Dashboard.")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldAccent,
                        contentColor = PrimaryCanvas
                    )
                ) {
                    Text(
                        text = "RUN AGENTIC AI NOW (SCAN, TRAIN & COMPARE)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
            }
        }
        }

        // 2. Funds, Sparkline & Circuit Breaker Card (Live Account Only)
        if (isLive) {
            item {
                TradingCard(
                    borderColor = if (acct.liveOrdersArmed) AlertRed else CardBorder
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "BYBIT LIVE FUNDS",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ElevatedSubSurface,
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.clickable { onSyncLiveFunds() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = EmeraldAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Sync Funds",
                                    color = EmeraldAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(Locale.US, "$%.4f USDT", animatedEquity),
                            color = TextPrimary,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    // Equity Sparkline
                    EquitySparkline(
                        points = acct.equityHistory,
                        lineColor = if (acct.liveOrdersArmed) AlertRed else EmeraldAccent
                    )

                    // 3-Column Metric Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSubSurface)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricColumn(
                            label = "WALLET BALANCE",
                            value = String.format(Locale.US, "$%.2f", acct.walletBalance),
                            modifier = Modifier.weight(1f)
                        )
                        MetricColumn(
                            label = "AVAILABLE",
                            value = String.format(Locale.US, "$%.2f", acct.availableMargin),
                            modifier = Modifier.weight(1f)
                        )
                        MetricColumn(
                            label = "EXECUTION",
                            value = if (acct.liveOrdersArmed) "Live Orders" else "Simulated",
                            valueColor = if (acct.liveOrdersArmed) AlertRed else EmeraldAccent,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Daily Circuit Breaker Health Bar
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (acct.dailyLossGuardEnabled) EmeraldAccent else WarningAmber,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "DAILY LOSS CIRCUIT BREAKER",
                                    color = TextMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = if (acct.dailyLossGuardEnabled) {
                                    String.format(Locale.US, "-%.2f%% / -%.1f%% Cap", acct.dailyDrawdownPct, acct.maxDailyLossPct)
                                } else {
                                    "CIRCUIT BREAKER OFF"
                                },
                                color = if (acct.dailyLossGuardEnabled) TextSecondary else WarningAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                        if (acct.dailyLossGuardEnabled) {
                            val safeCap = acct.maxDailyLossPct.coerceAtLeast(0.1)
                            LinearProgressIndicator(
                                progress = { (acct.dailyDrawdownPct / safeCap).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (acct.dailyDrawdownPct / safeCap > 0.7) WarningAmber else EmeraldAccent,
                                trackColor = ElevatedSubSurface
                            )
                        } else {
                            Text(
                                text = "Daily loss protection is turned OFF in Settings -> Portfolio & Position Caps.",
                                color = WarningAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSubSurface)
                            .border(
                                1.dp,
                                if (acct.liveOrdersArmed) AlertRed else CardBorder,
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "EXCHANGE LIVE ORDERS",
                                    color = if (acct.liveOrdersArmed) AlertRed else TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Real capital at risk on Bybit V5 Perpetuals",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = acct.liveOrdersArmed,
                                onCheckedChange = { wantArmed ->
                                    if (wantArmed) showArmLiveDialog = true else onToggleLiveOrders(false)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = PrimaryCanvas,
                                    checkedTrackColor = AlertRed
                                )
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "API: ContractTrade ON • Withdraw OFF",
                                color = EmeraldAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Synced ${acct.lastSyncTime}",
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        // 3. Leverage Multiplier Card (Hidden in Paper Account when AI Mode is ON)
        item {
            val levAiCtx = androidx.compose.ui.platform.LocalContext.current
            val levAiOn by remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(levAiCtx) }.aiAutomationEnabledFlow.collectAsState()
            if (isLive || !levAiOn) {
            TradingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LEVERAGE MULTIPLIER (${uiState.activeAccount.label})",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${acct.leverage}x Isolated",
                        color = EmeraldAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                EdgeToEdgePillRow(
                    options = leverageOptions.map { "${it}x" },
                    selectedIndex = leverageOptions.indexOf(acct.leverage).coerceAtLeast(0),
                    onSelect = { idx -> onSelectLeverage(leverageOptions[idx]) }
                )
            }
            }
        }

        // 4. Engine Controls (Live) OR ML Model Settings & Auto-Retrain (Paper)
        item {
            if (isLive) {
                val statusColor = when (acct.engineStatus) {
                    EngineStatus.RUNNING -> EmeraldAccent
                    EngineStatus.PAUSED -> WarningAmber
                    EngineStatus.STOPPED, EngineStatus.DISCONNECTED -> AlertRed
                }

                TradingCard {
                    val lastScanClock by com.autonomous.aitrading.service.BotForegroundService.lastScanTimestamp.collectAsState()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ENGINE CONTROLS (${uiState.activeAccount.label})",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        StatusBadge(
                            text = acct.engineStatus.label,
                            color = statusColor,
                            pulsing = acct.engineStatus == EngineStatus.RUNNING
                        )
                    }

                    if (acct.engineStatus == EngineStatus.DISCONNECTED) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AlertRed.copy(alpha = 0.16f))
                                .border(1.dp, AlertRed.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = AlertRed, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Internet is disconnected — the bot has stopped. It will auto-resume scanning as soon as internet reconnects.",
                                color = AlertRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else if (acct.engineStatus == EngineStatus.RUNNING) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(EmeraldAccent.copy(alpha = 0.12f))
                                .border(1.dp, EmeraldAccent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Scanning Bybit Market (${uiState.liveTrainedCoins.size} coins)",
                                color = EmeraldAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Last Check: $lastScanClock (${acct.apiLatencyMs}ms)",
                                color = TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        @Suppress("OPT_IN_USAGE")
                        Text(
                            text = "Bybit LIVE \u2022 1h ML \u2022 ${uiState.liveTrainedCoins.size}M \u2022 ${acct.leverage}x \u2022 Max ${acct.maxOpenPositions} Pos",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .weight(1f)
                                .basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    velocity = 36.dp
                                ),
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${acct.apiLatencyMs} ms",
                            color = EmeraldAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EngineButton(
                            label = "START",
                            color = EmeraldAccent,
                            isActive = acct.engineStatus == EngineStatus.RUNNING,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onEngineAction(EngineStatus.RUNNING)
                            },
                            modifier = Modifier.weight(1f)
                        )
                        EngineButton(
                            label = "PAUSE",
                            color = WarningAmber,
                            isActive = acct.engineStatus == EngineStatus.PAUSED,
                            onClick = { onEngineAction(EngineStatus.PAUSED) },
                            modifier = Modifier.weight(1f)
                        )
                        EngineButton(
                            label = "RESUME",
                            color = EmeraldAccent,
                            isActive = false,
                            onClick = { onEngineAction(EngineStatus.RUNNING) },
                            modifier = Modifier.weight(1f)
                        )
                        EngineButton(
                            label = "STOP",
                            color = AlertRed,
                            isActive = acct.engineStatus == EngineStatus.STOPPED,
                            onClick = { onEngineAction(EngineStatus.STOPPED) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showKillSwitchDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, AlertRed),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = AlertRed.copy(alpha = 0.10f),
                            contentColor = AlertRed
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "EMERGENCY KILL SWITCH (CLOSE ALL & STOP)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            } else {
                val pModeCtx = androidx.compose.ui.platform.LocalContext.current
                val pAiEnabled by remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(pModeCtx) }.aiAutomationEnabledFlow.collectAsState()
                if (!pAiEnabled) {
                // Paper Account (Manual Mode): ML Model Settings & Auto-Retrain
                val retrainOptions = listOf(3, 7, 14, 30)
                val paperAvgWr = if (uiState.coinModelComparisons.isNotEmpty()) {
                    uiState.coinModelComparisons.sumOf { it.paperWinRatePct } / uiState.coinModelComparisons.size
                } else {
                    0.0
                }
                val paperDashContext = androidx.compose.ui.platform.LocalContext.current
                val paperDashBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(paperDashContext) }
                val isTrainingPaper by paperDashBridge.isPaperTrainingFlow.collectAsState()
                val bgPaperTrainMsg by paperDashBridge.paperTrainingStatusFlow.collectAsState()
                var paperTrainFeedback by remember(acct.autoRetrainDays) {
                    mutableStateOf("Auto-retrains every ${acct.autoRetrainDays} days • Manual retrain ready")
                }
                val activeTrainDisplayText = bgPaperTrainMsg ?: paperTrainFeedback

                TradingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ML MODEL SETTINGS (PAPER)",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        StatusBadge(
                            text = uiState.paperModelVersion,
                            color = EmeraldAccent
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSubSurface)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricColumn(
                            label = "PAPER COINS",
                            value = "${uiState.paperCoins.size} Pairs",
                            modifier = Modifier.weight(1f)
                        )
                        MetricColumn(
                            label = "AVG ACCURACY",
                            value = String.format(Locale.US, "%.1f%%", paperAvgWr),
                            valueColor = EmeraldAccent,
                            modifier = Modifier.weight(1f)
                        )
                        MetricColumn(
                            label = "AUTO-RETRAIN",
                            value = "Every ${acct.autoRetrainDays}d",
                            valueColor = EmeraldAccent,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = "Auto-Retrain Interval (Days)",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    EdgeToEdgePillRow(
                        options = retrainOptions.map { "${it}d" },
                        selectedIndex = retrainOptions.indexOf(acct.autoRetrainDays).coerceAtLeast(0),
                        onSelect = { idx ->
                            val days = retrainOptions[idx]
                            onUpdateAutoRetrainDays(days)
                            paperTrainFeedback = "Auto-retrain interval updated to every $days days."
                        }
                    )

                    Text(
                        text = activeTrainDisplayText,
                        color = if (isTrainingPaper) EmeraldAccent else TextSecondary,
                        fontSize = 11.sp
                    )

                    Button(
                        onClick = {
                            if (!isTrainingPaper) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                paperDashBridge.startBackgroundPaperTraining(
                                    paperCoins = uiState.paperCoins,
                                    strategies = uiState.strategies
                                )
                            }
                        },
                        enabled = !isTrainingPaper,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldAccent,
                            contentColor = PrimaryCanvas
                        )
                    ) {
                        Text(
                            text = if (isTrainingPaper) "TRAINING IN BACKGROUND (4.5 MO)..." else "TRAIN / RETRAIN PAPER MODELS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    if (isTrainingPaper) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                paperDashBridge.cancelPaperTraining()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, AlertRed),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertRed)
                        ) {
                            Text(
                                text = "CANCEL TRAINING & ERASE PARTIAL MODELS",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                }
            }
        }

        // 5. Live Orders & XGBoost Signal Radar Card (Live Account Only)
        if (isLive) {
            item {
                val activeList = uiState.openPositions
                TradingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Live orders & trade details",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "OPEN EXPOSURE (${activeList.size}/${acct.maxOpenPositions})",
                                color = if (activeList.isNotEmpty()) EmeraldAccent else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(
                                onClick = { onSyncLiveFunds() },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("SYNC", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }

                    if (activeList.isEmpty()) {
                        Text(
                            text = if (!acct.liveOrdersArmed) "No active simulated positions right now." else "No active positions open on Bybit right now.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    } else {
                        activeList.forEach { pos ->
                            val isPosLong = pos.side.equals("LONG", ignoreCase = true)
                            val pnlColor = if (pos.unrealizedPnl >= 0.0) EmeraldAccent else AlertRed
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ElevatedSubSurface)
                                    .border(1.dp, pnlColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(

                                        verticalAlignment = Alignment.CenterVertically,

                                        horizontalArrangement = Arrangement.spacedBy(6.dp)

                                    ) {

                                        Text(

                                            text = "${pos.symbol} \u2022 ${pos.side} (${pos.leverage}x)",

                                            color = if (isPosLong) EmeraldAccent else AlertRed,

                                            fontSize = 12.sp,

                                            fontWeight = FontWeight.Bold

                                        )

                                        if (pos.isSimulated) {

                                            StatusBadge(text = "SIMULATED", color = WarningAmber)

                                        }

                                    }
                                    Text(
                                        text = String.format(Locale.US, "%+.4f USDT (%+.2f%%)", pos.unrealizedPnl, pos.unrealizedPnlPct),
                                        color = pnlColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                Text(
                                    text = "Entry: ${String.format(Locale.US, "%.4f", pos.entryPrice)}  |  Mark: ${String.format(Locale.US, "%.4f", pos.markPrice)}  |  Qty: ${String.format(Locale.US, "%.3f", pos.qty)}",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val slText = if (pos.stopLoss > 0.0) String.format(Locale.US, "%.4f", pos.stopLoss) else "N/A"
                                    val tpText = if (pos.takeProfit > 0.0) String.format(Locale.US, "%.4f", pos.takeProfit) else "N/A"
                                    Text(
                                        text = "SL: $slText  |  TP: $tpText  |  Margin: $${String.format(Locale.US, "%.2f", pos.margin)}",
                                        color = TextMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    TextButton(
                                        onClick = { onClosePosition(pos.symbol) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("CLOSE", color = AlertRed, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    }

                    // Live XGBoost Signal Confidence Radar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSubSurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = null,
                                tint = EmeraldAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Column {
                                val radarScanClock by com.autonomous.aitrading.service.BotForegroundService.lastScanTimestamp.collectAsState()
                                Text(
                                    text = "AI COPILOT SIGNAL SPEEDOMETER • SCAN: $radarScanClock",
                                    color = TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (uiState.liveTrainedCoins.isNotEmpty()) {
                                        "AI + XGBoost (${uiState.liveModelVersion}) • ${uiState.liveTrainedCoins.size} Active Pairs"
                                    } else {
                                        "ML Model Not Connected • Train & Promote in Settings"
                                    },
                                    color = if (uiState.liveTrainedCoins.isNotEmpty()) EmeraldAccent else AlertRed,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Primary Agentic AI Speedometer Gauge (Smooth Bike-Speedometer Physics + Tap-to-Inspect)
                        var selectedRadarSym by remember { mutableStateOf<String?>(null) }
                        val topSignal = uiState.mlRadarCandidates.firstOrNull { it.symbol == selectedRadarSym }
                            ?: uiState.mlRadarCandidates.maxByOrNull { it.confidencePct }
                        val targetPct = (topSignal?.confidencePct ?: 0).coerceIn(0, 100)
                        val pulseTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "needleIdle")
                        val idleFlutter by pulseTransition.animateFloat(
                            initialValue = -0.45f,
                            targetValue = 0.45f,
                            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                animation = androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                            ),
                            label = "needleFlutter"
                        )
                        val animatedGaugePct by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = targetPct.toFloat(),
                            animationSpec = androidx.compose.animation.core.spring(
                                dampingRatio = 0.72f,
                                stiffness = 125f
                            ),
                            label = "speedometerSweep"
                        )
                        val needleDisplayPct = if (targetPct > 0) (animatedGaugePct + idleFlutter).coerceIn(0f, 100f) else 0f
                        val gaugePct = animatedGaugePct.toInt().coerceIn(0, 100)
                        val gaugeColor = when {
                            targetPct >= 98 && (topSignal?.mtfAligned == true) -> EmeraldAccent
                            targetPct >= 45 -> WarningAmber
                            else -> AlertRed
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ElevatedSubSurface)
                                .padding(vertical = 10.dp, horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                androidx.compose.foundation.Canvas(
                                    modifier = Modifier
                                        .width(170.dp)
                                        .height(92.dp)
                                ) {
                                    val strokeW = 14.dp.toPx()
                                    val arcDiameter = size.width - strokeW
                                    val topLeft = androidx.compose.ui.geometry.Offset(strokeW / 2f, strokeW / 2f)
                                    val arcSize = androidx.compose.ui.geometry.Size(arcDiameter, arcDiameter)

                                    // Background 180-degree speedometer track
                                    drawArc(
                                        color = CardBorder,
                                        startAngle = 180f,
                                        sweepAngle = 180f,
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                                            width = strokeW,
                                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                                        )
                                    )
                                    // Active conviction arc
                                    drawArc(
                                        color = gaugeColor,
                                        startAngle = 180f,
                                        sweepAngle = 180f * (needleDisplayPct / 100f),
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                                            width = strokeW,
                                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                                        )
                                    )
                                    // Speedometer needle
                                    val pivot = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height - 6.dp.toPx())
                                    val needleLen = (arcDiameter / 2f) - 10.dp.toPx()
                                    val angleRad = Math.toRadians((180.0 + (180.0 * (needleDisplayPct / 100.0))))
                                    val tip = androidx.compose.ui.geometry.Offset(
                                        x = pivot.x + (needleLen * kotlin.math.cos(angleRad)).toFloat(),
                                        y = pivot.y + (needleLen * kotlin.math.sin(angleRad)).toFloat()
                                    )
                                    drawLine(
                                        color = TextPrimary,
                                        start = pivot,
                                        end = tip,
                                        strokeWidth = 3.dp.toPx(),
                                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                                    )
                                    drawCircle(
                                        color = gaugeColor,
                                        radius = 5.dp.toPx(),
                                        center = pivot
                                    )
                                }

                                Text(
                                    text = if (topSignal != null) {
                                        "${topSignal.symbol} • ${topSignal.direction} • ${gaugePct}% CONVICTION"
                                    } else {
                                        "WAITING FOR AI TELEMETRY"
                                    },
                                    color = gaugeColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                if (topSignal != null) {
                                    Text(
                                        text = if (!uiState.liveState.liveOrdersArmed) "Sandbox Mode • Enable Live Orders Armed in Settings to Trade" else if (topSignal.mtfAligned) "4H Trend Aligned • Armed for Execution" else "4H Trend Counter-Aligned • Monitoring",
                                        color = TextSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }

                        // Individual Coin Mini-Speedometer Rows
                        uiState.mlRadarCandidates.forEach { signal ->
                            val animRowPct by androidx.compose.animation.core.animateFloatAsState(
                                targetValue = signal.confidencePct.coerceIn(0, 100).toFloat(),
                                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.75f, stiffness = 140f),
                                label = "rowArc_${signal.symbol}"
                            )
                            val rowColor = when {
                                signal.mtfAligned && signal.confidencePct >= 98 -> EmeraldAccent
                                signal.confidencePct >= 45 -> WarningAmber
                                else -> AlertRed
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (topSignal?.symbol == signal.symbol) ElevatedSubSurface
                                        else ElevatedSubSurface.copy(alpha = 0.60f)
                                    )
                                    .clickable { selectedRadarSym = signal.symbol }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Mini Speedometer Arc Dial
                                    androidx.compose.foundation.Canvas(
                                        modifier = Modifier
                                            .width(28.dp)
                                            .height(16.dp)
                                    ) {
                                        val sw = 3.dp.toPx()
                                        val d = size.width - sw
                                        drawArc(
                                            color = CardBorder,
                                            startAngle = 180f,
                                            sweepAngle = 180f,
                                            useCenter = false,
                                            topLeft = androidx.compose.ui.geometry.Offset(sw / 2f, sw / 2f),
                                            size = androidx.compose.ui.geometry.Size(d, d),
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                                        )
                                        drawArc(
                                            color = rowColor,
                                            startAngle = 180f,
                                            sweepAngle = 180f * (animRowPct / 100f),
                                            useCenter = false,
                                            topLeft = androidx.compose.ui.geometry.Offset(sw / 2f, sw / 2f),
                                            size = androidx.compose.ui.geometry.Size(d, d),
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "${signal.symbol} • ${signal.direction}",
                                            color = TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = if (signal.mtfAligned && signal.confidencePct >= 98) "READY \u2022 98% \u2022 EXECUTING" else if (signal.mtfAligned) "4H ALIGNED \u2022 WAITING GATE" else "4H BLOCKED",
                                            color = if (signal.mtfAligned && signal.confidencePct >= 98) EmeraldAccent else WarningAmber,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                StatusBadge(
                                    text = "${signal.confidencePct}%",
                                    color = rowColor
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5B. Daily AI Market Analyzer & Coin Advisor (Paper Manual Mode Only)
        if (!isLive) {
        item {
            val advAiCtx = androidx.compose.ui.platform.LocalContext.current
            val advAiEnabled by remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(advAiCtx) }.aiAutomationEnabledFlow.collectAsState()
            if (!advAiEnabled) {
            val homeContext = androidx.compose.ui.platform.LocalContext.current
            val homeBridge = remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(homeContext) }
            val advisorScope = rememberCoroutineScope()
            var activeCoinAdvice by remember {
                mutableStateOf<List<com.autonomous.aitrading.bridge.BotRuntimeBridge.DailyCoinAdvice>>(emptyList())
            }
            var suggestedNewCoins by remember {
                mutableStateOf<List<com.autonomous.aitrading.bridge.BotRuntimeBridge.DailyCoinAdvice>>(emptyList())
            }
            var isAnalyzingMarket by remember { mutableStateOf(false) }
            var advisorStatus by remember {
                mutableStateOf("Once-daily market analysis cached for today.")
            }

            LaunchedEffect(uiState.paperCoins) {
                isAnalyzingMarket = true
                val (activeRes, newRes) = homeBridge.analyzeDailyMarketAndSuggestCoins(AccountMode.PAPER, uiState.paperCoins, forceRefresh = false)
                activeCoinAdvice = activeRes
                suggestedNewCoins = newRes
                isAnalyzingMarket = false
                val removeCount = activeRes.count { it.action == "REMOVE" }
                advisorStatus = "Today's Daily Scan: $removeCount weak coin(s) flagged • ${newRes.size} strong new coin(s) suggested."
            }

            TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.40f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "DAILY AI MARKET ANALYZER (${uiState.activeAccount.label})",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    StatusBadge(
                        text = if (isAnalyzingMarket) "SCANNING..." else "LIVE MARKET AI",
                        color = EmeraldAccent
                    )
                }

                Text(text = advisorStatus, color = TextSecondary, fontSize = 11.sp)

                OutlinedButton(
                    onClick = {
                        if (!isAnalyzingMarket) {
                            isAnalyzingMarket = true
                            advisorScope.launch {
                                val (activeRes, newRes) = homeBridge.analyzeDailyMarketAndSuggestCoins(AccountMode.PAPER, uiState.paperCoins, forceRefresh = true)
                                activeCoinAdvice = activeRes
                                suggestedNewCoins = newRes
                                isAnalyzingMarket = false
                                val removeCount = activeRes.count { it.action == "REMOVE" }
                                advisorStatus = "Updated: $removeCount active coin(s) flagged weak • ${newRes.size} new coin(s) suggested."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, EmeraldAccent)
                ) {
                    Text(
                        text = if (isAnalyzingMarket) "ANALYZING MARKET TRENDS..." else "SCAN MARKET: KEEP / REMOVE & NEW COINS",
                        color = EmeraldAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                val filteredCoinAdvice = activeCoinAdvice.filter { adv ->
                    uiState.paperCoins.any { it.equals(adv.symbol, ignoreCase = true) }
                }
                if (filteredCoinAdvice.isNotEmpty()) {
                    Text(
                        text = "ACTIVE ${uiState.activeAccount.label} COINS HEALTH",
                        color = TextPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        filteredCoinAdvice.forEach { adv ->
                            val isWeak = adv.action == "REMOVE"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ElevatedSubSurface)
                                    .border(
                                        1.dp,
                                        if (isWeak) AlertRed.copy(alpha = 0.55f) else CardBorder,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "${adv.symbol} • ${if (isWeak) "UNDERPERFORMING" else "HEALTHY"}",
                                        color = if (isWeak) AlertRed else EmeraldAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = adv.reason,
                                        color = TextSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                                if (isWeak) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(AlertRed.copy(alpha = 0.16f))
                                            .border(1.dp, AlertRed, RoundedCornerShape(6.dp))
                                            .clickable {
                                                onRemoveWeakCoin(adv.symbol)
                                                activeCoinAdvice = activeCoinAdvice.filterNot { it.symbol == adv.symbol }
                                                advisorStatus = "Removed weak coin ${adv.symbol} from ${uiState.activeAccount.label}."
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "REMOVE",
                                            color = AlertRed,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                } else {
                                    StatusBadge(text = "KEEP", color = EmeraldAccent)
                                }
                            }
                        }
                    }
                }

                if (suggestedNewCoins.isNotEmpty()) {
                    Text(
                        text = "SUGGESTED STRONG COINS TO ADD",
                        color = TextPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        suggestedNewCoins.forEach { sug ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ElevatedSubSurface)
                                    .border(1.dp, EmeraldAccent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = sug.symbol,
                                        color = TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = sug.reason,
                                        color = TextSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(EmeraldAccent.copy(alpha = 0.16f))
                                        .border(1.dp, EmeraldAccent, RoundedCornerShape(6.dp))
                                        .clickable {
                                            onAddRecommendedCoin(sug.symbol)
                                            suggestedNewCoins = suggestedNewCoins.filterNot { it.symbol == sug.symbol }
                                            advisorStatus = if (isLive) {
                                                "Added ${sug.symbol} to Paper watchlist — train & promote to Live when ready."
                                            } else {
                                                "Added ${sug.symbol} to Paper coins! Tap Train Paper Model to auto-tune."
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "+ ADD",
                                        color = EmeraldAccent,
                                        fontSize = 10.sp,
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

        // 6. Developer Tools Quick-Access Footer
        item {
            TradingCard(
                modifier = Modifier.clickable { onNavigateToCodeSettings() }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Code,
                            contentDescription = null,
                            tint = EmeraldAccent
                        )
                        Column {
                            Text(
                                text = "CODE & SETTINGS",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Inspect synced Python strategy overrides & API setup",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Text(
                        text = "OPEN →",
                        color = EmeraldAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
}

@Composable
private fun MetricColumn(
    label: String,
    value: String,
    valueColor: Color = TextPrimary,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            text = value,
            color = valueColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
private fun EngineButton(
    label: String,
    color: Color,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (isActive) color else ElevatedSubSurface)
            .border(1.dp, if (isActive) color else CardBorder, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isActive) PrimaryCanvas else color,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false
        )
    }
}