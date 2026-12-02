package com.autonomous.aitrading.ui.screens

import androidx.compose.foundation.BorderStroke

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.model.*
import com.autonomous.aitrading.ui.components.*
import com.autonomous.aitrading.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun StrategiesScreen(
    uiState: AppUiState,
    onSelectAccount: (AccountMode) -> Unit,
    onTogglePaperStrategy: (String, Boolean) -> Unit,
    onRemovePaperStrategy: (String) -> Unit = {},
    onAddOnlineStrategy: (OnlineStrategyCatalogItemUi) -> Unit,
    onRefreshOnlineCatalog: () -> Unit,
    onAddPaperCoin: (String) -> Unit,
    onRemovePaperCoin: (String) -> Unit
) {
    val isLive = uiState.activeAccount == AccountMode.LIVE
    val stratCtx = androidx.compose.ui.platform.LocalContext.current
    val isAiModeOn by remember { com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(stratCtx) }.aiAutomationEnabledFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableStateOf(0) } // 0: Active, 1: Add Strategy (Top 25), 2: Coins
    LaunchedEffect(isLive, isAiModeOn) {
        if ((isLive || isAiModeOn) && selectedTab == 1) {
            selectedTab = 0
        }
    }
    var newCoinInput by remember { mutableStateOf("") }
    var bybitApiCoins by remember { mutableStateOf<List<String>>(emptyList()) }
    var isFetchingApiCoins by remember { mutableStateOf(false) }
    var apiCoinFetchStatus by remember { mutableStateOf("Tap 'Fetch Bybit API Coins' to load tradable pairs") }

    // Top 25 Strategies ranked by past 4-5 months out-of-sample performance
    val top25RankedCatalog = remember {
        val extraStrategies = listOf(
            OnlineStrategyCatalogItemUi("xrp_donchian_breakout", "XRP Donchian Breakout + Supertrend", "1h", "Donchian 20-bar channel breakout gated by Supertrend direction (#1 5-Mo PF 3.33)", 66.7, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("btc_vol_surge_adx", "BTC Volume Surge & ADX Momentum", "1h", "Captures directional impulse when Vol_Surge >= 1.25 and ADX >= 20", 64.8, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("link_bb_expansion", "LINK Bollinger Band Width Expansion", "1h", "Volatility squeeze release paired with %B boundary momentum", 62.5, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("eth_rsi_stoch_reversal", "ETH Stoch-RSI Mean Reversion", "1h", "Oversold/overbought Stochastic-RSI snapback tuned for 1H ETH", 61.2, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("sol_ema_ribbon_atr", "SOL Triple EMA Ribbon & ATR Trail", "1h", "Fast EMA alignment with Chandelier ATR trailing protection", 60.4, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("ada_macd_hist_accel", "ADA MACD Histogram Acceleration", "1h", "Momentum continuation filter keyed to MACD histogram slope", 59.7, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("doge_supertrend_scalp", "DOGE Supertrend Volatility Scalp", "15m", "High-velocity trend following with tight ATR stop-loss", 59.1, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("bnb_ob_imbalance", "BNB Orderbook Imbalance & Spread Gate", "1h", "Executes when bid/ask depth skew > 65% and spread < 0.08%", 58.5, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("avax_fib_ml_confluence", "AVAX Fibonacci ML Confluence", "1h", "XGBoost alpha confirmation at key 0.618 retracement zones", 58.0, "QuantHub Daily Feed"),
            OnlineStrategyCatalogItemUi("near_vwap_profile", "NEAR Session VWAP Deviation Bounce", "1h", "Mean-reversion entries off 2-sigma VWAP bands", 57.5, "QuantHub Daily Feed")
        )
        (uiState.onlineStrategyCatalog + extraStrategies)
            .distinctBy { it.id }
            .sortedByDescending { it.benchmarkWinRatePct }
            .take(25)
    }

    suspend fun fetchCoinsFromConnectedBybitApi(): List<String> = withContext(Dispatchers.IO) {
        val liveKey = uiState.liveState.bybitApiKey.trim()
        val liveSecret = uiState.liveState.bybitApiSecret.trim()
        if (liveKey.isBlank() || liveSecret.isBlank()) {
            throw IllegalStateException("Connect your Live Account API Key in Settings -> API Settings first.")
        }
        val url = URL("https://api.bytick.com/v5/market/instruments-info?category=linear&limit=1000")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-BAPI-API-KEY", liveKey)
            connectTimeout = 8000
            readTimeout = 8000
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val list = json.optJSONObject("result")?.optJSONArray("list") ?: return@withContext emptyList()
        val symbols = mutableListOf<String>()
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            val sym = item.optString("symbol")
            val status = item.optString("status")
            if (sym.endsWith("USDT") && status.equals("Trading", ignoreCase = true)) {
                val formatted = sym.removeSuffix("USDT") + "/USDT"
                if (formatted !in symbols) symbols.add(formatted)
            }
        }
        symbols.sorted()
    }

    LaunchedEffect(selectedTab, isLive) {
        if (selectedTab == 2 && !isLive && bybitApiCoins.isEmpty() && !isFetchingApiCoins) {
            isFetchingApiCoins = true
            try {
                val fetched = fetchCoinsFromConnectedBybitApi()
                bybitApiCoins = fetched
                apiCoinFetchStatus = if (fetched.isNotEmpty()) {
"Fetched ${fetched.size} USDT perpetual pairs from Live Account Bybit API"
                } else {
                    "No symbols returned from Bybit API"
                }
            } catch (e: Exception) {
                apiCoinFetchStatus = "Bybit API fetch note: ${e.message ?: "Check connection"}"
            } finally {
                isFetchingApiCoins = false
            }
        }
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardSurface)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AccountMode.entries.forEach { mode ->
                        val selected = uiState.activeAccount == mode
                        val bg = if (selected) {
                            if (mode == AccountMode.LIVE) AlertRed.copy(alpha = 0.2f) else EmeraldAccent.copy(alpha = 0.2f)
                        } else Color.Transparent
                        val txtColor = if (selected) {
                            if (mode == AccountMode.LIVE) AlertRed else EmeraldAccent
                        } else TextSecondary
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .clickable { onSelectAccount(mode) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = mode.label, color = txtColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val activeCount = if (isLive) uiState.liveTrainedCoins.size else uiState.strategies.count { it.enabledInPaper }
                    val tabs = if (isLive) {
                        listOf(0 to "Active ($activeCount)", 2 to "Coins")
                    } else if (isAiModeOn) {
                        listOf(0 to "Active ($activeCount)", 2 to "Agentic AI")
                    } else {
                        listOf(0 to "Active ($activeCount)", 1 to "Add Strategy", 2 to "Coins")
                    }
                    tabs.forEach { (tabIdx, title) ->
                        val selected = selectedTab == tabIdx
                        Button(
                            onClick = { selectedTab = tabIdx },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selected) EmeraldAccent else ElevatedSubSurface,
                                contentColor = if (selected) PrimaryCanvas else TextSecondary
                            ),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        ) {
                            Text(text = title, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }

        // TAB 0: ACTIVE STRATEGIES
        if (selectedTab == 0) {
            if (isLive) {
                item {
                    TradingCard(borderColor = AlertRed.copy(alpha = 0.45f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "LIVE ML MODEL STRATEGIES & COINS", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            StatusBadge(text = "${uiState.liveTrainedCoins.size} IN LIVE MODEL", color = AlertRed)
                        }
                        Text(
                            text = if (uiState.liveTrainedCoins.isNotEmpty()) {
                                "Showing only the strategies and coins present inside your imported Live ML Model (UNIFIED_PORTFOLIO_MASTER.json)."
                            } else {
                                "No Live ML Model imported yet. Import UNIFIED_PORTFOLIO_MASTER.json in Settings or promote a trained coin from Paper Account."
                            },
                            color = TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }

                items(uiState.liveTrainedCoins, key = { "live_strat_$it" }) { symbol ->
                    val stratContext = androidx.compose.ui.platform.LocalContext.current
                    val coinStrategyLabel = remember(symbol) {
                        val stats = com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(stratContext)
                            .getImportedModelStats(AccountMode.LIVE)
                        var found = "XGBoost Multi-Feature Alpha (1H)"
                        for (i in 0 until stats.length()) {
                            val obj = stats.optJSONObject(i)
                            if (obj?.optString("symbol") == symbol) {
                                found = obj.optString("strategy", found)
                                break
                            }
                        }
                        found
                    }
                    TradingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = symbol, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    val mkt = classifySymbolMarket(symbol)
                                    StatusBadge(text = mkt.label, color = if (mkt == MarketClass.FOREX) WarningAmber else EmeraldAccent)
                                }
                                Text(text = "Strategy: $coinStrategyLabel", color = TextSecondary, fontSize = 11.sp)
                            }
                            StatusBadge(text = "LIVE ML ACTIVE", color = EmeraldAccent)
                        }
                    }
                }
            } else {
                if (isAiModeOn) {
                    item {
                        TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.50f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "AGENTIC AI ACTIVE STRATEGIES",
                                    color = EmeraldAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                StatusBadge(text = "AUTO-SELECTED", color = EmeraldAccent)
                            }
                            Text(
                                text = "Agentic AI automatically ranks and tests the top strategies below across selected Crypto & Forex pairs during Paper ML training:",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                val displayedPaperStrats = if (isAiModeOn) uiState.strategies.filter { it.enabledInPaper } else uiState.strategies
                items(displayedPaperStrats, key = { it.id }) { strat ->
                    val warnReason = strat.underperformingReason
                    TradingCard(
                        borderColor = if (warnReason != null) WarningAmber.copy(alpha = 0.7f) else CardBorder
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = strat.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                                    if (warnReason != null) {
                                        StatusBadge(text = "WEAK", color = WarningAmber)
                                    }
                                }
                                Text(text = strat.description, color = TextSecondary, fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = "4-5Mo WR: ${strat.winRatePct}%",
                                        color = if (warnReason != null) WarningAmber else EmeraldAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(text = "TF: ${strat.timeframe}", color = TextSecondary, fontSize = 11.sp)
                                    if (strat.isGeminiAdded) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(EmeraldAccent.copy(alpha = 0.16f))
                                                .border(1.dp, EmeraldAccent.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = "GEMINI",
                                                color = EmeraldAccent,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                            Switch(
                                checked = strat.enabledInPaper,
                                onCheckedChange = { enabled -> if (!isAiModeOn) onTogglePaperStrategy(strat.id, enabled) },
                                colors = SwitchDefaults.colors(checkedThumbColor = PrimaryCanvas, checkedTrackColor = EmeraldAccent)
                            )
                        }

                        if (warnReason != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(WarningAmber.copy(alpha = 0.14f))
                                    .border(1.dp, WarningAmber.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = warnReason,
                                    color = WarningAmber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = AlertRed.copy(alpha = 0.18f),
                                    border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.7f)),
                                    modifier = Modifier.clickable { onRemovePaperStrategy(strat.id) }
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
            }
        }

        // TAB 1: ADD STRATEGY (TOP 25 RANKED BY PAST 4-5 MONTHS PERFORMANCE + DAILY AUTO-UPDATE)
        else if (selectedTab == 1) {
            item {
                TradingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "TOP ${top25RankedCatalog.size} STRATEGIES (4-5 MO RANKED)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(text = uiState.lastStrategyCatalogSync, color = EmeraldAccent, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onRefreshOnlineCatalog() }) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "Sync Now", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            items(top25RankedCatalog, key = { it.id }) { item ->
                val alreadyAdded = uiState.strategies.any { it.id == item.id }
                TradingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text = item.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(text = item.description, color = TextSecondary, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(text = "4-5Mo Win Rate: ${item.benchmarkWinRatePct}%", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(text = "TF: ${item.timeframe}", color = WarningAmber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Button(
                            onClick = { onAddOnlineStrategy(item) },
                            enabled = !alreadyAdded && !isLive,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (alreadyAdded) ElevatedSubSurface else EmeraldAccent,
                                contentColor = if (alreadyAdded) TextSecondary else PrimaryCanvas
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(text = if (alreadyAdded) "ADDED" else "ADD", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // TAB 2: COINS (FETCHED FROM CONNECTED BYBIT API FOR PAPER; STRICTLY LIVE ML MODEL FOR LIVE)
        else if (selectedTab == 2) {
            if (isLive) {
                item {
                    TradingCard(borderColor = AlertRed.copy(alpha = 0.45f)) {
                        Text(text = "LIVE ACCOUNT COINS (FROM LIVE ML MODEL ONLY)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (uiState.liveTrainedCoins.isNotEmpty()) {
                                "Only coins compiled inside your Live ML Model are traded in Live Account."
                            } else {
                                "No coins in Live ML Model yet. Import your Live ML model in Settings."
                            },
                            color = TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }

                items(uiState.liveTrainedCoins, key = { "live_coin_$it" }) { coin ->
                    TradingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CurrencyBitcoin, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(20.dp))
                                Column {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(text = coin, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        val mkt = classifySymbolMarket(coin)
                                        StatusBadge(text = mkt.label, color = if (mkt == MarketClass.FOREX) WarningAmber else EmeraldAccent)
                                    }
                                    Text(text = "Loaded from Live ML Model", color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                            StatusBadge(text = "LIVE ML MODEL", color = AlertRed)
                        }
                    }
                }
            } else if (isAiModeOn) {
                item {
                    TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.50f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "4-LAYER AGENTIC AI ARCHITECTURE",
                                color = EmeraldAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            StatusBadge(text = "4-LAYER AI", color = EmeraldAccent)
                        }
                        Text(
                            text = "Layer 1 \u2022 Quantitative XGBoost ML Engine: Trains dual Long/Short boosters across 135 days of 1H/4H market data, optimizing per-coin ATR Stop-Loss, Take-Profit, and Trailing Stop multipliers inside UNIFIED_PORTFOLIO_MASTER.json.",
                            color = TextPrimary,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "Layer 2 \u2022 Human Price-Action Brain (Offline Gatekeeper): Inspects the last 12 candles before every trade?blocking ADX chop (<17.5), >=46% liquidity-trap wicks, nearby S/R walls (<0.90 ATR), and climax volume exhaustion with $0 API cost.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "Layer 3 \u2022 Agentic AI Supervisor & Self-Learning Memory: Scans 940+ pairs every 4h, audits weak Live coins, auto-tunes risk/MTF settings to BTC 4H regime shifts, and updates coin & session weights after every closed trade.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "Layer 4 \u2022 Gemini LLM Strategy Researcher & Shadow Compare: Discovers new rule-based strategies, shadow-tests price action against Layer 1, and prepares Paper-vs-Live comparison reports so you approve every Live coin promotion.",
                            color = EmeraldAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

            } else {
                item {
                    TradingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "ADD COINS FROM CONNECTED BYBIT API", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        isFetchingApiCoins = true
                                        try {
                                            val fetched = fetchCoinsFromConnectedBybitApi()
                                            bybitApiCoins = fetched
                                            apiCoinFetchStatus = "Fetched ${fetched.size} pairs from Bybit API"
                                        } catch (e: Exception) {
                                            apiCoinFetchStatus = "API fetch error: ${e.message}"
                                        } finally {
                                            isFetchingApiCoins = false
                                        }
                                    }
                                }
                            ) {
                                Text(text = if (isFetchingApiCoins) "Fetching..." else "Refresh API Coins", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        var coinSearchMarketTab by remember { mutableStateOf(0) } // 0: Crypto Coins, 1: Forex Coins
                        val forexCatalog = remember {
                            listOf(
                                "EUR/USD", "GBP/USD", "USD/JPY", "AUD/USD", "USD/CAD",
                                "USD/CHF", "NZD/USD", "EUR/GBP", "EUR/JPY", "GBP/JPY"
                            )
                        }

                        EdgeToEdgePillRow(
                            options = listOf("Crypto Coins", "Forex Coins"),
                            selectedIndex = coinSearchMarketTab,
                            onSelect = { idx ->
                                coinSearchMarketTab = idx
                                newCoinInput = ""
                            },
                            activeColor = if (coinSearchMarketTab == 1) WarningAmber else EmeraldAccent
                        )

                        Text(
                            text = if (coinSearchMarketTab == 1) {
                                "Forex Pairs (${forexCatalog.size} major & cross pairs available)"
                            } else {
                                apiCoinFetchStatus
                            },
                            color = if (coinSearchMarketTab == 1) WarningAmber else EmeraldAccent,
                            fontSize = 11.sp
                        )

                        var searchExpanded by remember { mutableStateOf(false) }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = newCoinInput,
                                onValueChange = {
                                    newCoinInput = it.uppercase()
                                    searchExpanded = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused) {
                                            searchExpanded = true
                                            if (bybitApiCoins.isEmpty() && !isFetchingApiCoins) {
                                                scope.launch {
                                                    isFetchingApiCoins = true
                                                    try {
                                                        val fetched = fetchCoinsFromConnectedBybitApi()
                                                        bybitApiCoins = fetched
                                                        apiCoinFetchStatus = if (fetched.isNotEmpty()) {
                                                            "Connected Live API: ${fetched.size} pairs available"
                                                        } else {
                                                            "No pairs returned from Live API"
                                                        }
                                                    } catch (e: Exception) {
                                                        apiCoinFetchStatus = "Demo API error: ${e.message}"
                                                    } finally {
                                                        isFetchingApiCoins = false
                                                    }
                                                }
                                            }
                                        }
                                    },
                                placeholder = { Text(if (coinSearchMarketTab == 1) "Search Forex pairs (EUR/USD, GBP/USD...)" else "Search Crypto coins (BTC, SOL, XRP...)", color = TextSecondary, fontSize = 12.sp) },
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = "Search Coins", tint = EmeraldAccent)
                                },
                                trailingIcon = {
                                    if (newCoinInput.isNotEmpty() || searchExpanded) {
                                        IconButton(onClick = {
                                            if (newCoinInput.isNotEmpty()) newCoinInput = "" else searchExpanded = false
                                        }) {
                                            Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                                        }
                                    }
                                },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EmeraldAccent,
                                    unfocusedBorderColor = CardBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                )
                            )
                            Button(
                                onClick = {
                                    val raw = newCoinInput.trim().uppercase()
                                    val formatted = when {
                                        "/" in raw -> raw
                                        coinSearchMarketTab == 1 && raw.length == 6 -> "${raw.take(3)}/${raw.drop(3)}"
                                        coinSearchMarketTab == 1 && raw.length == 3 -> "$raw/USD"
                                        else -> "$raw/USDT"
                                    }
                                    if (formatted.length >= 6 && formatted !in uiState.paperCoins) {
                                        onAddPaperCoin(formatted)
                                        newCoinInput = ""
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                            ) {
                                Text("Add", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        val sourceListForTab = if (coinSearchMarketTab == 1) forexCatalog else bybitApiCoins
                        val matchingApiCoins = sourceListForTab.filter {
                            it !in uiState.paperCoins && (newCoinInput.isBlank() || it.contains(newCoinInput.trim(), ignoreCase = true))
                        }

                        if (searchExpanded || newCoinInput.isNotBlank() || coinSearchMarketTab == 1) {
                            if (coinSearchMarketTab == 0 && isFetchingApiCoins) {
                                Text(text = "Loading Crypto coins from connected Bybit API...", color = WarningAmber, fontSize = 11.sp)
                            } else if (matchingApiCoins.isNotEmpty()) {
                                Text(
                                    text = if (coinSearchMarketTab == 1) {
                                        "Forex Pairs (${matchingApiCoins.size} available — Tap to Add):"
                                    } else {
                                        "Crypto API Coins (${matchingApiCoins.size} available — Scroll & Tap to Add):"
                                    },
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val dropdownScrollState = rememberScrollState()
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(ElevatedSubSurface)
                                        .verticalScroll(dropdownScrollState)
                                        .padding(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    matchingApiCoins.forEach { apiSym ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    onAddPaperCoin(apiSym)
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(text = apiSym, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            Text(text = "+ ADD", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = if (uiState.liveState.bybitApiKey.isBlank()) {
                                        "Connect your Live Account API key in Settings -> API Settings to load coins."
                                    } else {
                                        "No matching coins found on Live Account API."
                                    },
                                    color = WarningAmber,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                items(uiState.paperCoins, key = { "paper_coin_$it" }) { coin ->
                    TradingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CurrencyBitcoin, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(20.dp))
                                Column {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(text = coin, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        val mkt = classifySymbolMarket(coin)
                                        StatusBadge(text = mkt.label, color = if (mkt == MarketClass.FOREX) WarningAmber else EmeraldAccent)
                                    }
                                    Text(text = "Active in Paper Testing & ML Training", color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                            IconButton(onClick = { onRemovePaperCoin(coin) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove", tint = AlertRed)
                            }
                        }
                    }
                }
            }
        }
    }
}


