package com.autonomous.aitrading

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.autonomous.aitrading.bridge.BotRuntimeBridge
import com.autonomous.aitrading.model.*
import com.autonomous.aitrading.service.BotForegroundService
import com.autonomous.aitrading.ui.screens.*
import com.autonomous.aitrading.ui.theme.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private enum class BottomTab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Default.Dashboard),
    STRATEGIES("strategies", "Strategies", Icons.Default.Tune),
    REPORTS("reports", "Reports", Icons.Default.Analytics),
    ERROR_LOG("error_log", "Error Log", Icons.Default.BugReport),
    SETTINGS("settings", "Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); try { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(applicationContext).bootstrapAiCopilotIfNeeded() } catch (_: Throwable) {}
        listOf(
            java.io.File(filesDir, "ml_models/PAPER/UNIFIED_PORTFOLIO_MASTER.json"),
            java.io.File(filesDir, "ml_models/LIVE/UNIFIED_PORTFOLIO_MASTER.json"),
            java.io.File(filesDir, "ml_models/UNIFIED_PORTFOLIO_MASTER.json")
        ).forEach { f ->
            if (f.exists()) {
                try {
                    if (f.length() > 8_000_000L) {
                        f.delete()
                    } else {
                        org.json.JSONObject(f.readText())
                    }
                } catch (_: Throwable) {
                    try { f.delete() } catch (_: Throwable) {}
                }
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#121C21"))
        )
        setContent {
            AutonomousAITradingTheme {
                AutonomousTradingAppShell()
            }
        }
    }
}

@Composable
private fun AutonomousTradingAppShell() {
    var reportResetPopup by remember { mutableStateOf<Pair<String, String>?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridge = remember { BotRuntimeBridge.getInstance(context) }

    val navController = rememberNavController()
    var uiState by remember {
        mutableStateOf(
            AppUiState().let { initial ->
                initial.copy(
                    paperState = bridge.loadFullAccountConfig(AccountMode.PAPER, initial.paperState).copy(
                        bybitEndpoint = bridge.getEndpoint(AccountMode.PAPER),
                        bybitApiKey = bridge.getApiKey(AccountMode.PAPER),
                        bybitApiSecret = bridge.getApiSecret(AccountMode.PAPER)
                    ),
                    liveState = bridge.loadFullAccountConfig(AccountMode.LIVE, initial.liveState).copy(
                        bybitEndpoint = bridge.getEndpoint(AccountMode.LIVE),
                        bybitApiKey = bridge.getApiKey(AccountMode.LIVE),
                        bybitApiSecret = bridge.getApiSecret(AccountMode.LIVE)
                    ),
                    paperGithubConfig = bridge.getGitHubConfig(AccountMode.PAPER),
                    liveGithubConfig = bridge.getGitHubConfig(AccountMode.LIVE),
                    paperCoins = bridge.loadPaperCoins(initial.paperCoins),
                    strategies = bridge.loadPaperStrategies(initial.strategies),
                    paperModelVersion = bridge.getImportedModelTag(AccountMode.PAPER) ?: initial.paperModelVersion,
                    liveModelVersion = bridge.getImportedModelTag(AccountMode.LIVE) ?: initial.liveModelVersion,
                    liveTrainedCoins = bridge.getImportedModelCoins(AccountMode.LIVE),
                    coinModelComparisons = bridge.loadPersistedComparisons()
                )
            }
        )
    }

    suspend fun syncAllLiveAccountData() {
        val liveKey = bridge.getApiKey(AccountMode.LIVE)
        val liveSecret = bridge.getApiSecret(AccountMode.LIVE)
        if (liveKey.isNotBlank() && liveSecret.isNotBlank()) {
            val res = bridge.testAndSyncBybitFunds(AccountMode.LIVE)
            if (res.optBoolean("ok", false)) {
                val eq = res.optDouble("total_equity", uiState.liveState.totalEquity)
                val wb = res.optDouble("wallet_balance", uiState.liveState.walletBalance)
                val am = res.optDouble("available_margin", uiState.liveState.availableMargin)
                val lat = res.optInt("latency_ms", 40)
                val nowSync = SimpleDateFormat("HH:mm 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
                val updatedLive = uiState.liveState.copy(
                    bybitApiKey = liveKey,
                    bybitApiSecret = liveSecret,
                    totalEquity = eq,
                    walletBalance = wb,
                    availableMargin = am,
                    apiLatencyMs = lat,
                    lastSyncTime = nowSync,
                    equityHistory = (uiState.liveState.equityHistory + eq.toFloat()).takeLast(20)
                )
                bridge.saveFullAccountConfig(AccountMode.LIVE, updatedLive)
                uiState = uiState.copy(liveState = updatedLive)
            }
        }
        val latestLiveCoins = bridge.getImportedModelCoins(AccountMode.LIVE)
        val latestLiveTag = bridge.getImportedModelTag(AccountMode.LIVE)
        if (latestLiveCoins.isNotEmpty() || latestLiveTag != null) {
            uiState = uiState.copy(
                liveTrainedCoins = if (latestLiveCoins.isNotEmpty()) latestLiveCoins else uiState.liveTrainedCoins,
                liveModelVersion = latestLiveTag ?: uiState.liveModelVersion
            )
        }
    }

    // Auto-sync Live account, restore background running engine state & check Paper auto-retrain schedule on launch
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                (context as? android.app.Activity)?.requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    1002
                )
            }
        }
        if (bridge.isServiceMarkedRunning()) {
            val savedMode = bridge.getSavedServiceMode()
            BotForegroundService.start(context, savedMode)
            uiState = if (savedMode == AccountMode.LIVE) {
                uiState.copy(liveState = uiState.liveState.copy(engineStatus = EngineStatus.RUNNING))
            } else {
                uiState.copy(paperState = uiState.paperState.copy(engineStatus = EngineStatus.RUNNING))
            }
        }
        syncAllLiveAccountData()
        val scheduledResetPopup = bridge.checkAndApplyScheduledIstReportResets(uiState.attributions)
        if (scheduledResetPopup != null) {
            reportResetPopup = scheduledResetPopup
        }
        val rankedOnLaunch = bridge.discoverAndRankOnlineStrategies(uiState.onlineStrategyCatalog)
        val auditedStrategies = bridge.evaluateActiveStrategiesHealth(uiState.strategies)
        uiState = uiState.copy(
            onlineStrategyCatalog = if (rankedOnLaunch.isNotEmpty()) rankedOnLaunch else uiState.onlineStrategyCatalog,
            strategies = auditedStrategies
        )
        val intervalMs = uiState.paperState.autoRetrainDays.coerceAtLeast(1) * 24L * 60L * 60L * 1000L
        val lastTrainMs = bridge.getLastPaperTrainTimestampMs()
        if (lastTrainMs > 0L && (System.currentTimeMillis() - lastTrainMs) >= intervalMs && uiState.paperCoins.isNotEmpty()) {
            val comps = bridge.trainPaperModelAndCompare(
                uiState.paperCoins,
                uiState.strategies,
                uiState.coinModelComparisons
            )
            bridge.saveLastPaperTrainTimestampMs()
            val newTag = bridge.getImportedModelTag(AccountMode.PAPER) ?: "UNIFIED_PAPER_${uiState.paperCoins.size}C"
            uiState = uiState.copy(
                coinModelComparisons = comps,
                paperModelVersion = newTag
            )
        }
    }

    // Observe internet connectivity so Dashboard immediately switches to DISCONNECTED and auto-resumes to RUNNING
    val isServiceNetOnline by BotForegroundService.isNetworkConnected.collectAsState()
    LaunchedEffect(isServiceNetOnline) {
        if (bridge.isServiceMarkedRunning()) {
            val savedMode = bridge.getSavedServiceMode()
            val nowStamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            if (!isServiceNetOnline) {
                val msg = "Internet is disconnected — the bot has stopped and will auto-resume when internet reconnects."
                val logEntry = ErrorLogEntryUi(nowStamp, "Network Monitor", msg)
                uiState = if (savedMode == AccountMode.LIVE) {
                    uiState.copy(
                        liveState = uiState.liveState.copy(engineStatus = EngineStatus.DISCONNECTED),
                        liveErrorLogs = (listOf(logEntry) + uiState.liveErrorLogs).take(100)
                    )
                } else {
                    uiState.copy(
                        paperState = uiState.paperState.copy(engineStatus = EngineStatus.DISCONNECTED),
                        paperErrorLogs = (listOf(logEntry) + uiState.paperErrorLogs).take(100)
                    )
                }
            } else {
                val wasDisconnected = (savedMode == AccountMode.LIVE && uiState.liveState.engineStatus == EngineStatus.DISCONNECTED) ||
                    (savedMode == AccountMode.PAPER && uiState.paperState.engineStatus == EngineStatus.DISCONNECTED)
                val logEntry = ErrorLogEntryUi(nowStamp, "Network Monitor", "Internet connected — trading bot auto-resumed and scanning market.")
                uiState = if (savedMode == AccountMode.LIVE) {
                    uiState.copy(
                        liveState = uiState.liveState.copy(engineStatus = EngineStatus.RUNNING),
                        liveErrorLogs = if (wasDisconnected) (listOf(logEntry) + uiState.liveErrorLogs).take(100) else uiState.liveErrorLogs
                    )
                } else {
                    uiState.copy(
                        paperState = uiState.paperState.copy(engineStatus = EngineStatus.RUNNING),
                        paperErrorLogs = if (wasDisconnected) (listOf(logEntry) + uiState.paperErrorLogs).take(100) else uiState.paperErrorLogs
                    )
                }
            }
        }
    }

    fun parseLiveClosedSummaryToAttributions(closedArr: org.json.JSONArray?): List<com.autonomous.aitrading.model.CoinAttributionUi> {
        if (closedArr == null || closedArr.length() == 0) return emptyList()
        val periods = listOf("Weekly", "Monthly", "Yearly", "Overall")
        val out = mutableListOf<com.autonomous.aitrading.model.CoinAttributionUi>()
        for (i in 0 until closedArr.length()) {
            val obj = closedArr.optJSONObject(i) ?: continue
            val sym = obj.optString("symbol", "").ifBlank { continue }
            val wins = obj.optInt("wins", 0)
            val losses = obj.optInt("losses", 0)
            val trades = obj.optInt("trades", wins + losses)
            val wr = if (obj.has("win_rate_pct")) obj.optDouble("win_rate_pct", 0.0) else if (trades > 0) (wins * 100.0 / trades) else 0.0
            val pnl = if (obj.has("realized_pnl")) obj.optDouble("realized_pnl", 0.0) else obj.optDouble("pnl", 0.0)
            for (period in periods) {
                out.add(
                    com.autonomous.aitrading.model.CoinAttributionUi(
                        symbol = sym,
                        account = AccountMode.LIVE,
                        timeframe = period,
                        trades = trades,
                        winRatePct = wr,
                        realizedPnl = pnl,
                        qualifiedForLive = true
                    )
                )
            }
        }
        return out
    }

    // Auto-sync Live Wallet Balance, Equity & Open Positions from Bybit every 10 seconds
    LaunchedEffect(uiState.activeAccount) {
        while (uiState.activeAccount == AccountMode.LIVE) {
            val snap = bridge.syncLiveAccountSnapshot()
            if (snap.optBoolean("ok", false)) {
                val liveEq = snap.optDouble("total_equity", 0.0)
                val liveBal = snap.optDouble("wallet_balance", 0.0)
                val liveUnreal = snap.optDouble("unrealized_pnl", 0.0)
                val liveLat = snap.optInt("latency_ms", uiState.liveState.apiLatencyMs)
                val livePosList = mutableListOf<OpenPositionUi>()
                val pArr = snap.optJSONArray("open_positions")
                if (pArr != null) {
                    for (i in 0 until pArr.length()) {
                        val obj = pArr.getJSONObject(i)
                        val entry = obj.optDouble("entry_price", 0.0)
                        val mark = obj.optDouble("mark_price", 0.0)
                        val pnl = obj.optDouble("unrealized_pnl", 0.0)
                        val posSide = obj.optString("side")
                        val lev = obj.optInt("leverage", 10)
                        val rawMovePct = if (entry > 0.0) {
                            if (posSide.equals("SHORT", ignoreCase = true)) ((entry - mark) / entry) * 100.0 else ((mark - entry) / entry) * 100.0
                        } else 0.0
                        livePosList.add(
                            OpenPositionUi(
                                symbol = obj.optString("symbol"),
                                side = posSide,
                                entryPrice = entry,
                                markPrice = mark,
                                leverage = lev,
                                unrealizedPnl = pnl,
                                unrealizedPnlPct = rawMovePct * lev,
                                qty = obj.optDouble("qty", 0.0),
                                margin = obj.optDouble("margin", 0.0),
                                stopLoss = obj.optDouble("stop_loss", 0.0),
                                takeProfit = obj.optDouble("take_profit", 0.0)
                            )
                        )
                    }
                }
                val liveAttrs = parseLiveClosedSummaryToAttributions(snap.optJSONArray("closed_summary"))
                val snapSignals = mutableListOf<MlSignalCandidateUi>()
                val sArr = snap.optJSONArray("signals")
                if (sArr != null) {
                    for (i in 0 until sArr.length()) {
                        val sObj = sArr.getJSONObject(i)
                        snapSignals.add(
                            MlSignalCandidateUi(
                                symbol = sObj.optString("symbol"),
                                direction = sObj.optString("direction").ifBlank { sObj.optString("side", "LONG") },
                                confidencePct = if (sObj.optInt("confidence_pct", 0) > 0) sObj.optInt("confidence_pct") else sObj.optInt("conviction_pct", 50),
                                mtfAligned = if (sObj.has("mtf_aligned")) sObj.optBoolean("mtf_aligned") else sObj.optBoolean("aligned_4h", false)
                            )
                        )
                    }
                }
                uiState = uiState.copy(
                    liveState = uiState.liveState.copy(
                        totalEquity = if (liveEq > 0.0) liveEq else uiState.liveState.totalEquity,
                        walletBalance = if (liveBal > 0.0) liveBal else uiState.liveState.walletBalance,
                        unrealizedPnl = liveUnreal,
                        apiLatencyMs = liveLat
                    ),
                    openPositions = livePosList,
                    mlRadarCandidates = if (snapSignals.isNotEmpty()) snapSignals else uiState.mlRadarCandidates,
                    attributions = liveAttrs
                )
            }
            kotlinx.coroutines.delay(15_000L)
        }
    }

    // Observe live engine ticks from BotForegroundService
    val latestTick by BotForegroundService.latestTickResult.collectAsState()
    val latestServiceError by BotForegroundService.latestError.collectAsState()

    LaunchedEffect(latestTick) {
        val tick = latestTick ?: return@LaunchedEffect
        if (tick.optBoolean("ok", false)) {
            val modeStr = tick.optString("account_mode", AccountMode.PAPER.name)
            val latency = tick.optInt("latency_ms", 38)
            val totalEq = tick.optDouble("total_equity", 0.0)
            val walletBal = tick.optDouble("wallet_balance", 0.0)
            val unrealPnl = tick.optDouble("unrealized_pnl", 0.0)
            val tickDailyDd = tick.optDouble("daily_drawdown_pct", 0.0)

            val parsedPositions = mutableListOf<OpenPositionUi>()
            val posArray = tick.optJSONArray("open_positions")
            if (posArray != null) {
                for (i in 0 until posArray.length()) {
                    val obj = posArray.getJSONObject(i)
                    val entry = obj.optDouble("entry_price", 0.0)
                    val mark = obj.optDouble("mark_price", 0.0)
                    val pnl = obj.optDouble("unrealized_pnl", 0.0)
                    val posSide = obj.optString("side")
                    val lev = obj.optInt("leverage", 10)
                    val rawMovePct = if (entry > 0.0) {
                        if (posSide.equals("SHORT", ignoreCase = true)) ((entry - mark) / entry) * 100.0 else ((mark - entry) / entry) * 100.0
                    } else 0.0
                    val pct = rawMovePct * lev
                    parsedPositions.add(
                        OpenPositionUi(
                            symbol = obj.optString("symbol"),
                            side = posSide,
                            entryPrice = entry,
                            markPrice = mark,
                            leverage = lev,
                            unrealizedPnl = pnl,
                            unrealizedPnlPct = pct,
                            qty = obj.optDouble("qty", 0.0),
                            margin = obj.optDouble("margin", 0.0),
                            stopLoss = obj.optDouble("stop_loss", 0.0),
                            takeProfit = obj.optDouble("take_profit", 0.0)
                        )
                    )
                }
            }

            val parsedSignals = mutableListOf<MlSignalCandidateUi>()
            val sigArray = tick.optJSONArray("signals")
            if (sigArray != null) {
                for (i in 0 until sigArray.length()) {
                    val s = sigArray.getJSONObject(i)
                    parsedSignals.add(
                        MlSignalCandidateUi(
                            symbol = s.optString("symbol"),
                            direction = s.optString("direction").ifBlank { s.optString("side", "LONG") },
                            confidencePct = if (s.optInt("confidence_pct", 0) > 0) s.optInt("confidence_pct") else s.optInt("conviction_pct", 50),
                            mtfAligned = if (s.has("mtf_aligned")) s.optBoolean("mtf_aligned") else s.optBoolean("aligned_4h", false)
                        )
                    )
                }
            }

            uiState = if (modeStr == AccountMode.PAPER.name) {
                uiState.copy(
                    paperState = uiState.paperState.copy(
                        totalEquity = totalEq,
                        walletBalance = walletBal,
                        unrealizedPnl = unrealPnl,
                        dailyDrawdownPct = tickDailyDd,
                        apiLatencyMs = latency,
                        equityHistory = (uiState.paperState.equityHistory + totalEq.toFloat()).takeLast(20)
                    ),
                    openPositions = parsedPositions,
                    mlRadarCandidates = if (parsedSignals.isNotEmpty()) parsedSignals else uiState.mlRadarCandidates
                )
            } else {
                val tickLiveAttrs = parseLiveClosedSummaryToAttributions(tick.optJSONArray("closed_summary"))
                uiState.copy(
                    liveState = uiState.liveState.copy(
                        apiLatencyMs = latency,
                        dailyDrawdownPct = tickDailyDd
                    ),
                    mlRadarCandidates = if (parsedSignals.isNotEmpty()) parsedSignals else uiState.mlRadarCandidates,
                    attributions = if (tickLiveAttrs.isNotEmpty()) tickLiveAttrs else uiState.attributions
                )
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: BottomTab.HOME.route
    var missingPrereqPopupTitle by remember { mutableStateOf<String?>(null) }
    var missingPrereqPopupItems by remember { mutableStateOf<List<String>>(emptyList()) }
    var runtimeErrorPopup by remember { mutableStateOf<Pair<String, String>?>(null) }
    var repoUpdateModesPopup by remember { mutableStateOf<List<AccountMode>>(emptyList()) }
    var modelUpdateModesPopup by remember { mutableStateOf<List<AccountMode>>(emptyList()) }
    var showPaperComparePopup by remember { mutableStateOf(false) }
    var isAppInForeground by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current

    fun recordAndNotifyError(mode: AccountMode, source: String, message: String) {
        val entry = ErrorLogEntryUi("ERROR", source, message)
        uiState = if (mode == AccountMode.PAPER) {
            uiState.copy(paperErrorLogs = listOf(entry) + uiState.paperErrorLogs)
        } else {
            uiState.copy(liveErrorLogs = listOf(entry) + uiState.liveErrorLogs)
        }
        if (isAppInForeground) {
            runtimeErrorPopup = "${mode.label} • $source" to message
        } else {
            bridge.queueDeferredError(mode, source, message)
        }
    }

    LaunchedEffect(latestServiceError) {
        val err = latestServiceError ?: return@LaunchedEffect
        recordAndNotifyError(uiState.activeAccount, "Engine / API / ML", err)
    }

        LaunchedEffect(Unit) {
        val timeFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
        while (true) {
            try {
                val pending = bridge.consumeDeferredError()
                if (pending != null) {
                    val (errMode, errSource, errMsg) = pending
                    val stamp = timeFmt.format(java.util.Date())
                    val entry = ErrorLogEntryUi(stamp, errSource, errMsg)
                    uiState = if (errMode == AccountMode.PAPER) {
                        if (uiState.paperErrorLogs.none { it.message == errMsg }) {
                            uiState.copy(paperErrorLogs = (listOf(entry) + uiState.paperErrorLogs).take(100))
                        } else uiState
                    } else {
                        if (uiState.liveErrorLogs.none { it.message == errMsg }) {
                            uiState.copy(liveErrorLogs = (listOf(entry) + uiState.liveErrorLogs).take(100))
                        } else uiState
                    }
                }
                val stFile = java.io.File(context.filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
                if (stFile.exists()) {
                    val stObj = org.json.JSONObject(stFile.readText(Charsets.UTF_8))
                    val stamp = timeFmt.format(java.util.Date())
                    val newEntries = mutableListOf<ErrorLogEntryUi>()
                    val rejArr = stObj.optJSONArray("last_order_rejections")
                    if (rejArr != null) {
                        for (i in 0 until rejArr.length()) {
                            val m = rejArr.optString(i).trim()
                            if (m.isNotEmpty() && uiState.liveErrorLogs.none { it.message == m }) {
                                newEntries.add(ErrorLogEntryUi(stamp, "Live Engine", m))
                            }
                        }
                    }

                    if (newEntries.isNotEmpty()) {
                        uiState = uiState.copy(
                            liveErrorLogs = (newEntries + uiState.liveErrorLogs).take(100)
                        )
                    }
                }
            } catch (_: Throwable) {}
            kotlinx.coroutines.delay(4000L)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAppInForeground = true
                val pending = bridge.consumeDeferredError()
                if (pending != null) {
                    val (errMode, errSource, errMsg) = pending
                    val entry = ErrorLogEntryUi("DEFERRED", errSource, errMsg)
                    uiState = if (errMode == AccountMode.PAPER) {
                        uiState.copy(paperErrorLogs = listOf(entry) + uiState.paperErrorLogs)
                    } else {
                        uiState.copy(liveErrorLogs = listOf(entry) + uiState.liveErrorLogs)
                    }
                    runtimeErrorPopup = "${errMode.label} • $errSource" to errMsg
                }
                scope.launch {
                    val outdated = bridge.checkForFixedRepoUpdates()
                    if (outdated.isNotEmpty()) {
                        repoUpdateModesPopup = outdated
                    }
                    val outdatedModels = bridge.checkForFixedModelUpdates()
                    val modesNeedingPopup = mutableListOf<AccountMode>()
                    for (m in outdatedModels) {
                        val localModel = java.io.File(java.io.File(bridge.modelsDir, m.name), "UNIFIED_PORTFOLIO_MASTER.json")
                        if (!localModel.exists() || localModel.length() == 0L) {
                            val cfg = if (m == AccountMode.PAPER) uiState.paperGithubConfig else uiState.liveGithubConfig
                            val res = bridge.syncModelFromGithub(m, BotRuntimeBridge.FIXED_GITHUB_REPO_URL, cfg.branch, cfg.secretKey)
                            if (res.optBoolean("ok", false) && localModel.exists()) {
                                bridge.importMasterModelFromJson(m, localModel.readText(), "UNIFIED_PORTFOLIO_MASTER.json")
                                bridge.markModelSyncedLatest(m)
                                uiState = uiState.copy(
                                    paperModelVersion = bridge.getImportedModelTag(AccountMode.PAPER) ?: uiState.paperModelVersion,
                                    liveModelVersion = bridge.getImportedModelTag(AccountMode.LIVE) ?: uiState.liveModelVersion,
                                    liveTrainedCoins = bridge.getImportedModelCoins(AccountMode.LIVE)
                                )
                            }
                        } else {
                            modesNeedingPopup.add(m)
                        }
                    }
                    if (modesNeedingPopup.isNotEmpty()) {
                        modelUpdateModesPopup = emptyList()
                    }
                }
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                isAppInForeground = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun validateEnginePrerequisites(mode: AccountMode): List<String> {
        val missing = mutableListOf<String>()
        val acctState = if (mode == AccountMode.PAPER) uiState.paperState else uiState.liveState
        val apiKey = acctState.bybitApiKey.ifBlank { bridge.getApiKey(mode) }
        val apiSecret = acctState.bybitApiSecret.ifBlank { bridge.getApiSecret(mode) }
        if (apiKey.isBlank() || apiSecret.isBlank()) {
            missing.add("• Bybit API Key & Secret not added for ${mode.label}")
        }

        val expectedBotFile = bridge.getExpectedBotFileName(mode)
        if (!bridge.isBotCodeActiveAndLoaded(mode)) {
            missing.add("• Bot Code ($expectedBotFile) not synced or not being used for ${mode.label}")
        }

        val masterModelFile = java.io.File(bridge.modelsDir, "UNIFIED_PORTFOLIO_MASTER.json")
        if (!masterModelFile.exists() || masterModelFile.length() == 0L) {
            missing.add("• ML Model (UNIFIED_PORTFOLIO_MASTER.json) not imported")
        } else if (mode == AccountMode.LIVE && uiState.liveTrainedCoins.isEmpty()) {
            missing.add("• Live ML Model has 0 qualified coins configured")
        }
        return missing
    }



    fun navigateToTab(route: String) {
        if (currentRoute == route) return
        if (route == BottomTab.HOME.route) {
            val popped = navController.popBackStack(BottomTab.HOME.route, inclusive = false)
            if (!popped) {
                navController.navigate(BottomTab.HOME.route) {
                    launchSingleTop = true
                }
            }
        } else {
            navController.navigate(route) {
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    

    

    

    if (missingPrereqPopupTitle != null) {
        AlertDialog(
            onDismissRequest = { missingPrereqPopupTitle = null },
            containerColor = CardSurface,
            title = {
                Text(text = missingPrereqPopupTitle ?: "Cannot Start Engine", color = AlertRed)
            },
            text = {
                Text(
                    text = "Please configure the following in Settings before running:\n\n" + missingPrereqPopupItems.joinToString("\n"),
                    color = TextPrimary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        missingPrereqPopupTitle = null
                        navigateToTab(BottomTab.SETTINGS.route)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                ) {
                    Text("Go to Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { missingPrereqPopupTitle = null }) {
                    Text("Close", color = TextSecondary)
                }
            }
        )
    }

    if (reportResetPopup != null) {
        val (rstTitle, rstBody) = reportResetPopup!!
        AlertDialog(
            onDismissRequest = {
                bridge.consumePendingReportResetPopup()
                reportResetPopup = null
            },
            containerColor = CardSurface,
            title = {
                Text(text = rstTitle, color = EmeraldAccent, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(text = rstBody, color = TextPrimary, fontSize = 13.sp)
            },
            confirmButton = {
                Button(
                    onClick = {
                        bridge.consumePendingReportResetPopup()
                        reportResetPopup = null
                        navigateToTab(BottomTab.REPORTS.route)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                ) {
                    Text("Open Reports")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        bridge.consumePendingReportResetPopup()
                        reportResetPopup = null
                    }
                ) {
                    Text("OK", color = TextSecondary)
                }
            }
        )
    }

    if (runtimeErrorPopup != null) {
        val (errTitle, errBody) = runtimeErrorPopup!!
        AlertDialog(
            onDismissRequest = { runtimeErrorPopup = null },
            containerColor = CardSurface,
            title = {
                Text(text = "Error Detected ($errTitle)", color = AlertRed)
            },
            text = {
                Text(text = errBody, color = TextPrimary, fontSize = 13.sp)
            },
            confirmButton = {
                Button(
                    onClick = {
                        runtimeErrorPopup = null
                        navigateToTab(BottomTab.ERROR_LOG.route)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = TextPrimary)
                ) {
                    Text("View Error Log")
                }
            },
            dismissButton = {
                TextButton(onClick = { runtimeErrorPopup = null }) {
                    Text("Dismiss", color = TextSecondary)
                }
            }
        )
    }

    if (repoUpdateModesPopup.isNotEmpty()) {
        val targetLabels = repoUpdateModesPopup.joinToString(" & ") { it.label }
        AlertDialog(
            onDismissRequest = { repoUpdateModesPopup = emptyList() },
            containerColor = CardSurface,
            title = {
                Text(text = "Bot Code Updated", color = EmeraldAccent)
            },
            text = {
                Text(
                    text = "The bot code is updated for $targetLabels. Sync now and update your app.",
                    color = TextPrimary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val modesToSync = repoUpdateModesPopup
                        repoUpdateModesPopup = emptyList()
                        scope.launch {
                            modesToSync.forEach { m ->
                                val cfg = if (m == AccountMode.PAPER) uiState.paperGithubConfig else uiState.liveGithubConfig
                                val res = bridge.syncPrivateGithub(
                                    m,
                                    BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                                    cfg.branch,
                                    cfg.secretKey
                                )
                                if (res.optBoolean("ok", false)) {
                                    bridge.markRepoSyncedLatest(m)
                                    val updated = cfg.copy(
                                        repoUrl = BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                                        lastSyncedStatus = "${bridge.getExpectedBotFileName(m)} • " + java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                                    )
                                    bridge.saveGitHubConfig(m, updated.repoUrl, updated.branch, updated.secretKey, updated.lastSyncedStatus)
                                    uiState = if (m == AccountMode.PAPER) {
                                        uiState.copy(paperGithubConfig = updated)
                                    } else {
                                        uiState.copy(liveGithubConfig = updated)
                                    }
                                } else {
                                    recordAndNotifyError(m, "Bot Code Update", res.optString("error", "Sync failed"))
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                ) {
                    Text("Sync Now")
                }
            },
            dismissButton = {
                TextButton(onClick = { repoUpdateModesPopup = emptyList() }) {
                    Text("Later", color = TextSecondary)
                }
            }
        )
    }



    val popupLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(popupLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val unseen = bridge.checkAndLoadUnseenTrainingPopup()
                if (!unseen.isNullOrEmpty()) {
                    uiState = uiState.copy(
                        coinModelComparisons = bridge.loadPersistedComparisons(),
                        paperModelVersion = bridge.getImportedModelTag(AccountMode.PAPER) ?: uiState.paperModelVersion
                    )
                }
            }
        }
        popupLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { popupLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val liveCoinsReactive by bridge.liveModelCoinsFlow.collectAsState()
    val liveTagReactive by bridge.liveModelVersionFlow.collectAsState()
    val liveRadarReactive by bridge.liveRadarCandidatesFlow.collectAsState()
    androidx.compose.runtime.LaunchedEffect(liveCoinsReactive, liveTagReactive) {
        if (liveCoinsReactive != uiState.liveTrainedCoins || liveTagReactive != uiState.liveModelVersion) {
            uiState = uiState.copy(
                liveTrainedCoins = liveCoinsReactive,
                liveModelVersion = liveTagReactive
            )
        }
        bridge.refreshLiveRadarForCoins(liveCoinsReactive)
    }
    androidx.compose.runtime.LaunchedEffect(liveRadarReactive) {
        if (liveRadarReactive != uiState.mlRadarCandidates) {
            uiState = uiState.copy(mlRadarCandidates = liveRadarReactive)
        }
    }

    val completedTrainingResults by bridge.completedTrainingResultsFlow.collectAsState()
    if (!completedTrainingResults.isNullOrEmpty()) {
        val trainedList = completedTrainingResults!!
        val totalTradesAll = trainedList.sumOf { it.paperTrades }
        val totalPnlAll = trainedList.sumOf { it.paperNetPnlUsdt }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { bridge.dismissTrainingPopup() },
            containerColor = com.autonomous.aitrading.ui.theme.CardSurface,
            title = {
                androidx.compose.material3.Text(
                    text = "Paper ML Training Complete (4.5 Mo)",
                    color = com.autonomous.aitrading.ui.theme.TextPrimary,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                ) {
                    androidx.compose.material3.Text(
                        text = "Total: $totalTradesAll Trades • Net PnL: ${if (totalPnlAll >= 0) "+" else ""}$${String.format(java.util.Locale.US, "%.2f", totalPnlAll)}",
                        color = if (totalPnlAll >= 0) com.autonomous.aitrading.ui.theme.EmeraldAccent else com.autonomous.aitrading.ui.theme.AlertRed,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    trainedList.forEach { c ->
                        val pnlSign = if (c.paperNetPnlUsdt >= 0) "+" else ""
                        androidx.compose.material3.Text(
                            text = "${c.symbol}: ${c.paperTrades} trades • ${c.paperWinRatePct}% WR • PF ${c.paperProfitFactor} • ${pnlSign}$${String.format(java.util.Locale.US, "%.2f", c.paperNetPnlUsdt)}",
                            color = com.autonomous.aitrading.ui.theme.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        try {
                            bridge.dismissTrainingPopup()
                        } catch (_: Throwable) {}
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val comps = try { bridge.loadPersistedComparisons() } catch (_: Throwable) { emptyList() }
                            val tag = try { bridge.getImportedModelTag(AccountMode.PAPER) } catch (_: Throwable) { null }
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                uiState = uiState.copy(
                                    coinModelComparisons = if (comps.isNotEmpty()) comps else uiState.coinModelComparisons,
                                    paperModelVersion = tag ?: uiState.paperModelVersion
                                )
                            }
                        }
                    }
                ) {
                    androidx.compose.material3.Text(
                        text = "OK",
                        color = com.autonomous.aitrading.ui.theme.EmeraldAccent,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                }
            }
        )
    }

    Scaffold(
        containerColor = PrimaryCanvas,
        bottomBar = {
            NavigationBar(
                containerColor = CardSurface,
                tonalElevation = 0.dp
            ) {
                BottomTab.entries.filter { !(it == BottomTab.REPORTS && uiState.activeAccount == AccountMode.PAPER) }.forEach { tab ->
                    val selected = currentRoute == tab.route
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navigateToTab(tab.route) },
                        icon = { Icon(imageVector = tab.icon, contentDescription = tab.label) },
                        label = {
                            Text(
                                text = tab.label,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = EmeraldAccent,
                            selectedTextColor = EmeraldAccent,
                            indicatorColor = EmeraldAccent.copy(alpha = 0.16f),
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = BottomTab.HOME.route,
            modifier = Modifier.padding(innerPadding),
            enterTransition = { fadeIn(animationSpec = tween(220)) },
            exitTransition = { fadeOut(animationSpec = tween(220)) }
        ) {
            composable(BottomTab.HOME.route) {
                HomeScreen(
                    uiState = uiState,
                    onSelectAccount = { mode ->
                        uiState = uiState.copy(activeAccount = mode)
                    },
                    onSelectLeverage = { lev ->
                        bridge.saveAccountRiskConfig(uiState.activeAccount, lev, uiState.currentAccountState.maxOpenPositions)
                        if (uiState.activeAccount == AccountMode.PAPER) {
                            uiState = uiState.copy(paperState = uiState.paperState.copy(leverage = lev))
                        } else {
                            uiState = uiState.copy(liveState = uiState.liveState.copy(leverage = lev))
                        }
                    },
                    onToggleLiveOrders = { armed ->
                        val updatedLive = uiState.liveState.copy(liveOrdersArmed = armed)
                        bridge.saveFullAccountConfig(AccountMode.LIVE, updatedLive)
                        uiState = uiState.copy(liveState = updatedLive)
                    },
                    onEngineAction = { newStatus ->
                        if (newStatus == EngineStatus.RUNNING) {
                            val missing = validateEnginePrerequisites(uiState.activeAccount)
                            if (missing.isNotEmpty()) {
                                missingPrereqPopupTitle = "Engine Start Blocked (${uiState.activeAccount.label})"
                                missingPrereqPopupItems = missing
                                val errEntry = ErrorLogEntryUi(
                                    timestamp = "BLOCKED",
                                    source = "Pre-Flight Check",
                                    message = missing.joinToString(" | ")
                                )
                                uiState = if (uiState.activeAccount == AccountMode.PAPER) {
                                    uiState.copy(paperErrorLogs = listOf(errEntry) + uiState.paperErrorLogs)
                                } else {
                                    uiState.copy(liveErrorLogs = listOf(errEntry) + uiState.liveErrorLogs)
                                }
                                return@HomeScreen
                            }
                            try {
                                val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                                if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
                                    val batteryIntent = android.content.Intent(
                                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        android.net.Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(batteryIntent)
                                }
                            } catch (_: Exception) {}
                            try {
                                val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                                if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
                                    val batteryIntent = android.content.Intent(
                                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        android.net.Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(batteryIntent)
                                }
                            } catch (_: Exception) {}
                            BotForegroundService.start(context, uiState.activeAccount)
                        } else if (newStatus == EngineStatus.STOPPED || newStatus == EngineStatus.PAUSED) {
                            BotForegroundService.stop(context)
                        }
                        if (uiState.activeAccount == AccountMode.PAPER) {
                            uiState = uiState.copy(paperState = uiState.paperState.copy(engineStatus = newStatus))
                        } else {
                            uiState = uiState.copy(liveState = uiState.liveState.copy(engineStatus = newStatus))
                        }
                    },
                    onEmergencyKillSwitch = {
                        BotForegroundService.stop(context)
                        if (uiState.activeAccount == AccountMode.PAPER) {
                            uiState = uiState.copy(
                                paperState = uiState.paperState.copy(
                                    engineStatus = EngineStatus.STOPPED,
                                    unrealizedPnl = 0.0
                                ),
                                openPositions = emptyList()
                            )
                        } else {
                            val positionsToClose = uiState.openPositions.toList()
                            val disarmedLive = uiState.liveState.copy(
                                engineStatus = EngineStatus.STOPPED,
                                liveOrdersArmed = false
                            )
                            bridge.saveFullAccountConfig(AccountMode.LIVE, disarmedLive)
                            uiState = uiState.copy(
                                liveState = disarmedLive,
                                openPositions = emptyList()
                            )
                            if (positionsToClose.isNotEmpty()) {
                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    bridge.emergencyCloseAllLive()
                                    syncAllLiveAccountData()
        val rankedOnLaunch = bridge.discoverAndRankOnlineStrategies(uiState.onlineStrategyCatalog)
        val auditedStrategies = bridge.evaluateActiveStrategiesHealth(uiState.strategies)
        uiState = uiState.copy(
            onlineStrategyCatalog = if (rankedOnLaunch.isNotEmpty()) rankedOnLaunch else uiState.onlineStrategyCatalog,
            strategies = auditedStrategies
        )
                                }
                            }
                        }
                    },
                    onResetPaperWallet = {
                        uiState = uiState.copy(
                            paperState = uiState.paperState.copy(
                                totalEquity = 10000.0,
                                walletBalance = 10000.0,
                                availableMargin = 10000.0,
                                unrealizedPnl = 0.0,
                                equityHistory = listOf(10000f, 10000f)
                            ),
                            openPositions = emptyList()
                        )
                    },
                    onClosePosition = { symbol ->
                        val targetPos = uiState.openPositions.find { it.symbol == symbol }
                        uiState = uiState.copy(
                            openPositions = uiState.openPositions.filterNot { it.symbol == symbol }
                        )
                        if (uiState.activeAccount == AccountMode.LIVE && targetPos != null && targetPos.qty > 0.0) {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                bridge.closeSingleLivePosition(targetPos.symbol)
                                syncAllLiveAccountData()
        val rankedOnLaunch = bridge.discoverAndRankOnlineStrategies(uiState.onlineStrategyCatalog)
        val auditedStrategies = bridge.evaluateActiveStrategiesHealth(uiState.strategies)
        uiState = uiState.copy(
            onlineStrategyCatalog = if (rankedOnLaunch.isNotEmpty()) rankedOnLaunch else uiState.onlineStrategyCatalog,
            strategies = auditedStrategies
        )
                            }
                        }
                    },
                    onNavigateToCodeSettings = {
                        navigateToTab(BottomTab.SETTINGS.route)
                    },
                    onToggleMarketFilter = { isCrypto, enabled ->
                        val mode = uiState.activeAccount
                        if (mode == AccountMode.PAPER) {
                            val updated = if (isCrypto) uiState.paperState.copy(cryptoEnabled = enabled) else uiState.paperState.copy(forexEnabled = enabled)
                            bridge.saveFullAccountConfig(AccountMode.PAPER, updated)
                            uiState = uiState.copy(paperState = updated)
                        } else {
                            val updated = if (isCrypto) uiState.liveState.copy(cryptoEnabled = enabled) else uiState.liveState.copy(forexEnabled = enabled)
                            bridge.saveFullAccountConfig(AccountMode.LIVE, updated)
                            uiState = uiState.copy(liveState = updated)
                        }
                    },
                    onSyncLiveFunds = {
                        scope.launch {
                            syncAllLiveAccountData()
        val rankedOnLaunch = bridge.discoverAndRankOnlineStrategies(uiState.onlineStrategyCatalog)
        val auditedStrategies = bridge.evaluateActiveStrategiesHealth(uiState.strategies)
        uiState = uiState.copy(
            onlineStrategyCatalog = if (rankedOnLaunch.isNotEmpty()) rankedOnLaunch else uiState.onlineStrategyCatalog,
            strategies = auditedStrategies
        )
                        }
                    },
                    onUpdateAutoRetrainDays = { days ->
                        val updated = uiState.paperState.copy(autoRetrainDays = days)
                        bridge.saveFullAccountConfig(AccountMode.PAPER, updated)
                        uiState = uiState.copy(paperState = updated)
                    },
                    onTrainPaperModelNow = { onProgress, onDone ->
                        scope.launch {
                            val activeStratsCount = uiState.strategies.count { it.enabledInPaper }.coerceAtLeast(1)
                            val comps = bridge.trainPaperModelAndCompare(
                                paperCoins = uiState.paperCoins,
                                strategies = uiState.strategies,
                                liveComparisons = uiState.coinModelComparisons,
                                onProgress = onProgress
                            )
                            bridge.saveLastPaperTrainTimestampMs()
                            val newTag = bridge.getImportedModelTag(AccountMode.PAPER) ?: "UNIFIED_PAPER_${uiState.paperCoins.size}C"
                            uiState = uiState.copy(
                                coinModelComparisons = comps,
                                paperModelVersion = newTag
                            )
                            onDone("Trained ${uiState.paperCoins.size} coins x $activeStratsCount strategies (15m/1h/4h) & compiled $newTag.")
                        }
                    },
                    onAddRecommendedCoin = { sym ->
                        val norm = sym.trim().uppercase().let { if (!it.contains("/") && it.endsWith("USDT")) it.removeSuffix("USDT") + "/USDT" else it }
                        if (norm.isNotBlank() && uiState.paperCoins.none { it.equals(norm, ignoreCase = true) }) {
                            val updated = uiState.paperCoins + norm
                            bridge.savePaperCoins(updated)
                            uiState = uiState.copy(paperCoins = updated)
                        }
                    },
                    onRemoveWeakCoin = { sym ->
                        val norm = sym.trim().uppercase().let { if (!it.contains("/") && it.endsWith("USDT")) it.removeSuffix("USDT") + "/USDT" else it }
                        if (uiState.activeAccount == AccountMode.LIVE) {
                            val updatedLive = uiState.liveTrainedCoins.filterNot { it.equals(norm, ignoreCase = true) || it.equals(sym, ignoreCase = true) }
                            val updatedComps = uiState.coinModelComparisons.map { item ->
                                if (item.symbol.equals(norm, ignoreCase = true) || item.symbol.equals(sym, ignoreCase = true)) {
                                    item.copy(liveWinRatePct = 0.0, liveProfitFactor = 0.0, liveModelTag = "REMOVED")
                                } else item
                            }
                            uiState = uiState.copy(
                                liveTrainedCoins = updatedLive,
                                liveModelVersion = "LIVE_PORTFOLIO_${updatedLive.size}C",
                                coinModelComparisons = updatedComps
                            )
                            scope.launch { bridge.removeCoinFromLiveMaster(norm) }
                        } else {
                            val updatedPaper = uiState.paperCoins.filterNot { it.equals(norm, ignoreCase = true) || it.equals(sym, ignoreCase = true) }
                            bridge.savePaperCoins(updatedPaper)
                            uiState = uiState.copy(paperCoins = updatedPaper)
                        }
                    }
                )
            }

            composable(BottomTab.STRATEGIES.route) {
                StrategiesScreen(
                    uiState = uiState,
                    onSelectAccount = { mode ->
                        uiState = uiState.copy(activeAccount = mode)
                    },
                    onTogglePaperStrategy = { id, enabled ->
                        val updated = uiState.strategies.map {
                            if (it.id == id) it.copy(enabledInPaper = enabled) else it
                        }
                        bridge.savePaperStrategies(updated)
                        uiState = uiState.copy(strategies = updated)
                    },
                    onRemovePaperStrategy = { id ->
                        val updated = uiState.strategies.filterNot { it.id == id }
                        bridge.savePaperStrategies(updated)
                        uiState = uiState.copy(strategies = updated)
                    },
                    onAddOnlineStrategy = { onlineItem ->
                        if (uiState.strategies.none { it.id == onlineItem.id }) {
                            val addedStrategy = StrategyItemUi(
                                id = onlineItem.id,
                                name = onlineItem.name,
                                timeframe = onlineItem.timeframe,
                                description = onlineItem.description,
                                enabledInPaper = true,
                                activeInLiveTrading = false,
                                usedInMlTraining = false,
                                winRatePct = onlineItem.benchmarkWinRatePct
                            )
                            val updated = uiState.strategies + addedStrategy
                            bridge.savePaperStrategies(updated)
                            uiState = uiState.copy(strategies = updated)
                        }
                    },
                    onRefreshOnlineCatalog = {
                        scope.launch {
                            uiState = uiState.copy(lastStrategyCatalogSync = "Scanning top 25 online strategies & auditing active strategies...")
                            val ranked = bridge.discoverAndRankOnlineStrategies(uiState.onlineStrategyCatalog)
                            val audited = bridge.evaluateActiveStrategiesHealth(uiState.strategies)
                            val sdf = SimpleDateFormat("HH:mm 'UTC'", Locale.US).apply {
                                timeZone = TimeZone.getTimeZone("UTC")
                            }
                            val timeNow = sdf.format(Date())
                            uiState = uiState.copy(
                                onlineStrategyCatalog = ranked,
                                strategies = audited,
                                lastStrategyCatalogSync = "Top ${ranked.size} Ranked & Active Audited • Synced $timeNow"
                            )
                        }
                    },
                    onAddPaperCoin = { coin ->
                        if (coin !in uiState.paperCoins) {
                            val updated = uiState.paperCoins + coin
                            bridge.savePaperCoins(updated)
                            uiState = uiState.copy(paperCoins = updated)
                        }
                    },
                    onRemovePaperCoin = { coin ->
                        val updated = uiState.paperCoins.filterNot { it == coin }
                        bridge.savePaperCoins(updated)
                        uiState = uiState.copy(paperCoins = updated)
                    }
                )
            }

            composable(BottomTab.REPORTS.route) {
                ReportsScreen(
                    uiState = uiState,
                    onSelectAccount = { mode ->
                        uiState = uiState.copy(activeAccount = mode)
                    },
                    onSelectTimeframe = { tf ->
                        uiState = uiState.copy(selectedTimeframe = tf)
                    },
                    onResetReport = { accountMode, timeframe ->
                        if (accountMode == AccountMode.LIVE) {
                            bridge.saveLiveReportsResetTimestamp(System.currentTimeMillis())
                        }
                        uiState = uiState.copy(
                            attributions = uiState.attributions.filterNot {
                                it.account == accountMode && (timeframe.equals("Overall", ignoreCase = true) || timeframe.equals("ALL", ignoreCase = true) || it.timeframe.equals(timeframe, ignoreCase = true))
                            }
                        )
                    }
                )
            }

            composable(BottomTab.ERROR_LOG.route) {
                ErrorLogScreen(
                    uiState = uiState,
                    onSelectAccount = { mode ->
                        uiState = uiState.copy(activeAccount = mode)
                    },
                    onClearLogs = { mode ->
                        if (mode == AccountMode.PAPER) {
                            uiState = uiState.copy(paperErrorLogs = emptyList())
                        } else {
                            uiState = uiState.copy(liveErrorLogs = emptyList())
                        }
                    }
                )
            }

            composable(BottomTab.SETTINGS.route) {
                SettingsScreen(
                    uiState = uiState,
                    onSelectAccount = { mode ->
                        uiState = uiState.copy(activeAccount = mode)
                    },
                    onUpdateAccountSettings = { mode, transform ->
                        val updated = transform(
                            if (mode == AccountMode.PAPER) uiState.paperState else uiState.liveState
                        )
                        bridge.saveApiCredentials(mode, updated.bybitEndpoint, updated.bybitApiKey, updated.bybitApiSecret)
                        bridge.saveFullAccountConfig(mode, updated)
                            val latestLiveCoins = bridge.getImportedModelCoins(AccountMode.LIVE)
                            val latestPaperTag = bridge.getImportedModelTag(AccountMode.PAPER)
                            val latestLiveTag = bridge.getImportedModelTag(AccountMode.LIVE)
                            uiState = uiState.copy(
                                liveTrainedCoins = latestLiveCoins,
                                paperModelVersion = latestPaperTag ?: uiState.paperModelVersion,
                                liveModelVersion = latestLiveTag ?: uiState.liveModelVersion
                            )

                        if (mode == AccountMode.PAPER) {
                            uiState = uiState.copy(paperState = updated)
                        } else {
                            uiState = uiState.copy(liveState = updated)
                            // Auto-sync live funds, balance, latency & model from Bybit V5 when credentials are saved
                            scope.launch {
                                syncAllLiveAccountData()
        val rankedOnLaunch = bridge.discoverAndRankOnlineStrategies(uiState.onlineStrategyCatalog)
        val auditedStrategies = bridge.evaluateActiveStrategiesHealth(uiState.strategies)
        uiState = uiState.copy(
            onlineStrategyCatalog = if (rankedOnLaunch.isNotEmpty()) rankedOnLaunch else uiState.onlineStrategyCatalog,
            strategies = auditedStrategies
        )
                            }
                        }
                    },
                    onSyncGithubRepo = { accountMode, config ->
                        scope.launch {
                            val res = bridge.syncPrivateGithub(
                                accountMode,
                                config.repoUrl,
                                config.branch,
                                config.secretKey
                            )
                            val updatedConfig = if (res.optBoolean("ok", false)) {
                                bridge.markRepoSyncedLatest(accountMode)
                                config.copy(
                                    repoUrl = BotRuntimeBridge.FIXED_GITHUB_REPO_URL,
                                    lastSyncedStatus = "${bridge.getExpectedBotFileName(accountMode)} • " + java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                                )
                            } else {
                                val errText = res.optString("error", "Bot code sync failed")
                                recordAndNotifyError(accountMode, "Bot Code Sync", errText)
                                config.copy(lastSyncedStatus = "Sync error: $errText")
                            }
                            bridge.saveGitHubConfig(accountMode, config.repoUrl, config.branch, config.secretKey, updatedConfig.lastSyncedStatus)
                            if (accountMode == AccountMode.PAPER) {
                                uiState = uiState.copy(paperGithubConfig = updatedConfig)
                            } else {
                                uiState = uiState.copy(liveGithubConfig = updatedConfig)
                            }
                        }
                    },
                    onUpdateGoogleDriveConfig = { updatedDrive ->
                        uiState = uiState.copy(googleDriveConfig = updatedDrive)
                    },
                    onPromoteSingleCoinToLive = { symbol ->
                        val normSym = symbol.trim().uppercase().let { if (!it.contains("/") && it.endsWith("USDT")) it.removeSuffix("USDT") + "/USDT" else it }
                        val updatedComparisons = uiState.coinModelComparisons.map { item ->
                            if (item.symbol.equals(normSym, ignoreCase = true) || item.symbol.equals(symbol, ignoreCase = true)) {
                                item.copy(
                                    liveWinRatePct = item.paperWinRatePct,
                                    liveProfitFactor = item.paperProfitFactor,
                                    liveModelTag = item.paperModelTag,
                                    liveTrades = item.paperTrades,
                                    liveNetPnlUsdt = item.paperNetPnlUsdt
                                )
                            } else {
                                item
                            }
                        }
                        val immediateLiveCoins = (uiState.liveTrainedCoins + normSym).distinct()
                        uiState = uiState.copy(
                            coinModelComparisons = updatedComparisons,
                            liveTrainedCoins = immediateLiveCoins,
                            liveModelVersion = "LIVE_PORTFOLIO_${immediateLiveCoins.size}C"
                        )
                        scope.launch {
                            bridge.promoteCoinToLiveMaster(normSym)
                            val refreshedLive = bridge.getImportedModelCoins(AccountMode.LIVE)
                            val refreshedTag = bridge.getImportedModelTag(AccountMode.LIVE)
                            uiState = uiState.copy(
                                liveTrainedCoins = refreshedLive,
                                liveModelVersion = refreshedTag ?: uiState.liveModelVersion
                            )
                        }
                    },
                    onRemoveCoinFromLive = { symbol ->
                        val normSym = symbol.trim().uppercase().let { if (!it.contains("/") && it.endsWith("USDT")) it.removeSuffix("USDT") + "/USDT" else it }
                        val updatedLiveCoins = uiState.liveTrainedCoins.filterNot {
                            it.equals(normSym, ignoreCase = true) || it.equals(symbol, ignoreCase = true)
                        }
                        val updatedComps = uiState.coinModelComparisons.map { item ->
                            if (item.symbol.equals(normSym, ignoreCase = true) || item.symbol.equals(symbol, ignoreCase = true)) {
                                item.copy(liveWinRatePct = 0.0, liveProfitFactor = 0.0, liveModelTag = "REMOVED")
                            } else item
                        }
                        uiState = uiState.copy(
                            liveTrainedCoins = updatedLiveCoins,
                            liveModelVersion = "LIVE_PORTFOLIO_${updatedLiveCoins.size}C",
                            coinModelComparisons = updatedComps
                        )
                        scope.launch {
                            bridge.removeCoinFromLiveMaster(normSym)
                        }
                    },
                    onMoveFullModel = { fromAccount, toAccount ->
                        if (fromAccount == AccountMode.PAPER && toAccount == AccountMode.LIVE) {
                            scope.launch {
                                bridge.promoteFullPaperModelToLive()
                                val refreshedLive = bridge.getImportedModelCoins(AccountMode.LIVE)
                                val refreshedTag = bridge.getImportedModelTag(AccountMode.LIVE) ?: uiState.paperModelVersion
                                uiState = uiState.copy(
                                    liveTrainedCoins = if (refreshedLive.isNotEmpty()) refreshedLive else uiState.liveTrainedCoins,
                                    liveModelVersion = refreshedTag
                                )
                            }
                            val promoted = uiState.coinModelComparisons.map {
                                it.copy(
                                    liveWinRatePct = it.paperWinRatePct,
                                    liveProfitFactor = it.paperProfitFactor,
                                    liveModelTag = it.paperModelTag
                                )
                            }
                            uiState = uiState.copy(
                                liveModelVersion = uiState.paperModelVersion,
                                coinModelComparisons = promoted
                            )
                        } else if (fromAccount == AccountMode.LIVE && toAccount == AccountMode.PAPER) {
                            val clonedToPaper = uiState.coinModelComparisons.map {
                                it.copy(
                                    paperWinRatePct = it.liveWinRatePct,
                                    paperProfitFactor = it.liveProfitFactor,
                                    paperModelTag = it.liveModelTag
                                )
                            }
                            uiState = uiState.copy(
                                paperModelVersion = uiState.liveModelVersion,
                                coinModelComparisons = clonedToPaper
                            )
                        }
                    }
                )
            }
        }
    }
}
















