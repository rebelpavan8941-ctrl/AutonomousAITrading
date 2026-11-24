package com.autonomous.aitrading.model

enum class AccountMode(val label: String) {
    PAPER("PAPER"),
    LIVE("LIVE ACCOUNT")
}

enum class EngineStatus(val label: String) {
    RUNNING("RUNNING"),
    PAUSED("PAUSED"),
    STOPPED("STOPPED"),
    DISCONNECTED("DISCONNECTED")
}

enum class MtfMode(val label: String) {
    OFF("OFF"),
    SOFT("SOFT"),
    STRICT("STRICT")
}

data class StrategyItemUi(
    val id: String,
    val name: String,
    val timeframe: String,
    val description: String,
    val enabledInPaper: Boolean,
    val activeInLiveTrading: Boolean,
    val usedInMlTraining: Boolean,
    val winRatePct: Double,
    val underperformingReason: String? = null
)

data class OnlineStrategyCatalogItemUi(
    val id: String,
    val name: String,
    val timeframe: String,
    val description: String,
    val benchmarkWinRatePct: Double,
    val sourceFeed: String
)

data class GitHubRepoConfigUi(
    val repoUrl: String,
    val branch: String,
    val secretKey: String,
    val lastSyncedStatus: String
)

data class GoogleDriveConfigUi(
    val connectedEmail: String = "",
    val isConnected: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val syncReports: Boolean = true,
    val syncMlModels: Boolean = true,
    val syncAppData: Boolean = true,
    val lastSyncStatus: String = "Not connected • Sign in with Google to auto-sync"
)

data class CoinModelComparisonUi(
    val symbol: String,
    val paperWinRatePct: Double,
    val liveWinRatePct: Double,
    val paperProfitFactor: Double,
    val liveProfitFactor: Double,
    val paperModelTag: String,
    val liveModelTag: String,
    val paperTrades: Int = 0,
    val paperNetPnlUsdt: Double = 0.0,
    val liveTrades: Int = 0,
    val liveNetPnlUsdt: Double = 0.0
) {
    val isPaperBetter: Boolean
        get() = (paperWinRatePct > liveWinRatePct) && (paperProfitFactor >= liveProfitFactor)
}

data class AccountState(
    val totalEquity: Double = 0.0,
    val walletBalance: Double = 0.0,
    val availableMargin: Double = 0.0,
    val unrealizedPnl: Double = 0.0,
    val leverage: Int = 10,
    val maxOpenPositions: Int = 3,
    val engineStatus: EngineStatus = EngineStatus.STOPPED,
    val liveOrdersArmed: Boolean = false,
    val apiLatencyMs: Int = 0,
    val lastSyncTime: String = "Not synced",
    val dailyLossGuardEnabled: Boolean = true,
    val dailyDrawdownPct: Double = 0.0,
    val maxDailyLossPct: Double = 3.0,
    val equityHistory: List<Float> = emptyList(),
    val bybitEndpoint: String = "Mainnet",
    val bybitApiKey: String = "",
    val bybitApiSecret: String = "",
    val riskPerTradePct: Double = 1.5,
    val stopLossPct: Double = 0.8,
    val takeProfitPct: Double = 2.4,
    val orderbookLiquidityFilter: Boolean = true,
    val mtfMode: MtfMode = MtfMode.STRICT,
    val btcMacroGuard: Boolean = true,
    val autoRetrainDays: Int = 7,
    val cryptoEnabled: Boolean = true,
    val forexEnabled: Boolean = false
)

data class OpenPositionUi(
    val symbol: String,
    val side: String,
    val entryPrice: Double,
    val markPrice: Double,
    val leverage: Int,
    val unrealizedPnl: Double,
    val unrealizedPnlPct: Double,
    val qty: Double = 0.0,
    val margin: Double = 0.0,
    val stopLoss: Double = 0.0,
    val takeProfit: Double = 0.0
)

data class MlSignalCandidateUi(
    val symbol: String,
    val direction: String,
    val confidencePct: Int,
    val mtfAligned: Boolean
)

data class CoinAttributionUi(
    val symbol: String,
    val account: AccountMode,
    val timeframe: String,
    val trades: Int,
    val winRatePct: Double,
    val realizedPnl: Double,
    val qualifiedForLive: Boolean
)

data class ErrorLogEntryUi(
    val timestamp: String,
    val source: String,
    val message: String
)

data class AppUiState(
    val activeAccount: AccountMode = AccountMode.PAPER,
    val paperState: AccountState = AccountState(
        totalEquity = 10000.0,
        walletBalance = 10000.0,
        availableMargin = 10000.0,
        unrealizedPnl = 0.0,
        leverage = 10,
        maxOpenPositions = 3,
        engineStatus = EngineStatus.STOPPED,
        bybitEndpoint = "Testnet"
    ),
    val liveState: AccountState = AccountState(
        totalEquity = 0.0,
        walletBalance = 0.0,
        availableMargin = 0.0,
        unrealizedPnl = 0.0,
        leverage = 10,
        maxOpenPositions = 2,
        engineStatus = EngineStatus.STOPPED,
        bybitEndpoint = "Mainnet"
    ),
    val openPositions: List<OpenPositionUi> = emptyList(),
    val mlRadarCandidates: List<MlSignalCandidateUi> = emptyList(),
    val strategies: List<StrategyItemUi> = listOf(
        StrategyItemUi(
            id = "xgb_mtf_v2",
            name = "XGBoost 1H/4H Momentum Classifier",
            timeframe = "1H + 4H",
            description = "Primary gradient-boosted alpha model with 4H trend filter",
            enabledInPaper = true,
            activeInLiveTrading = true,
            usedInMlTraining = true,
            winRatePct = 0.0
        )
    ),
    val onlineStrategyCatalog: List<OnlineStrategyCatalogItemUi> = listOf(
        OnlineStrategyCatalogItemUi(
            id = "cvd_orderflow_div",
            name = "CVD Orderflow & Delta Absorption",
            timeframe = "15M + 1H",
            description = "Detects aggressive market-order absorption via Cumulative Volume Delta divergence",
            benchmarkWinRatePct = 66.4,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "funding_arb_mom",
            name = "Funding Rate Squeeze & OI Surge",
            timeframe = "1H + 4H",
            description = "Detects crowded perpetual funding extremes paired with rising open interest",
            benchmarkWinRatePct = 65.1,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "ict_fvg_retest",
            name = "Smart Money FVG + Orderblock Retest",
            timeframe = "1H + 4H",
            description = "Enters high-probability Fair Value Gap imbalances aligned with 4H market structure",
            benchmarkWinRatePct = 64.3,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "vwap_reclaim_pro",
            name = "Anchored VWAP Session Reclaim",
            timeframe = "15M + 1H",
            description = "Trades institutional VWAP deviation reclaims with volume delta confirmation",
            benchmarkWinRatePct = 63.4,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "liq_sweep_reversal",
            name = "Swing High/Low Liquidity Sweep",
            timeframe = "30M + 1H",
            description = "Captures stop-hunt wick rejections at prior session highs and lows",
            benchmarkWinRatePct = 62.0,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "donchian_turtle_v2",
            name = "Donchian Channel Trend Breakout",
            timeframe = "4H",
            description = "Captures multi-day directional trends on 20-period channel breakouts with ATR stops",
            benchmarkWinRatePct = 61.7,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "ema_ribbon_pullback",
            name = "EMA 21/55 Dynamic Trend Pullback",
            timeframe = "1H",
            description = "Buys high-momentum pullbacks into the 21/55 EMA zone during 4H uptrends",
            benchmarkWinRatePct = 60.8,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "volume_profile_poc",
            name = "Volume Profile POC & VAH/VAL Bounce",
            timeframe = "1H",
            description = "Fades value-area extremes and rides Point-of-Control acceptance breakouts",
            benchmarkWinRatePct = 60.5,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "ichimoku_cloud_mtf",
            name = "Ichimoku Kumo Twist + TK Cross",
            timeframe = "1H + 4H",
            description = "Confirms bullish/bearish cloud breakouts with lagging span clearance",
            benchmarkWinRatePct = 60.1,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "supertrend_adx_filter",
            name = "Supertrend + ADX Regime Filter",
            timeframe = "1H",
            description = "Filters chop when ADX is below 22 and rides strong directional expansions",
            benchmarkWinRatePct = 59.5,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "macd_hist_zero_cross",
            name = "MACD Histogram Impulse + Zero Cross",
            timeframe = "1H + 4H",
            description = "Catches early momentum shifts when histogram expansion aligns with 4H EMA200",
            benchmarkWinRatePct = 59.0,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "bb_keltner_squeeze",
            name = "TTM Volatility Squeeze Release",
            timeframe = "1H",
            description = "Fires entries on Bollinger Band expansion outside Keltner Channels with momentum bias",
            benchmarkWinRatePct = 58.9,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "london_ny_orb",
            name = "London / NY Session Opening Range Breakout",
            timeframe = "15M + 1H",
            description = "Trades high-volume opening range breakouts during peak liquidity overlap",
            benchmarkWinRatePct = 58.6,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "stoch_rsi_trend_dip",
            name = "Stochastic RSI Oversold Trend Dip",
            timeframe = "30M + 4H",
            description = "Enters oversold Stochastic RSI resets strictly in the direction of the 4H trend",
            benchmarkWinRatePct = 57.8,
            sourceFeed = "QuantHub Daily Feed"
        ),
        OnlineStrategyCatalogItemUi(
            id = "parabolic_sar_trail",
            name = "Parabolic SAR + Chaikin Money Flow",
            timeframe = "1H",
            description = "Pairs SAR trend flips with positive CMF institutional accumulation",
            benchmarkWinRatePct = 57.2,
            sourceFeed = "QuantHub Daily Feed"
        )
    ),
    val lastStrategyCatalogSync: String = "Daily Auto-Sync Ready",
    val paperCoins: List<String> = listOf(
        "BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT", "ADA/USDT", "DOGE/USDT", "AVAX/USDT", "LINK/USDT",
        "EUR/USD", "GBP/USD", "USD/JPY", "AUD/USD", "USD/CAD"
    ),
    val liveTrainedCoins: List<String> = emptyList(),
    val paperModelVersion: String = "UNIFIED_XGB_V2_PAPER",
    val liveModelVersion: String = "UNIFIED_XGB_V1_LIVE",
    val coinModelComparisons: List<CoinModelComparisonUi> = emptyList(),
    val paperGithubConfig: GitHubRepoConfigUi = GitHubRepoConfigUi(
        repoUrl = "",
        branch = "main",
        secretKey = "",
        lastSyncedStatus = "No Paper repository imported yet"
    ),
    val liveGithubConfig: GitHubRepoConfigUi = GitHubRepoConfigUi(
        repoUrl = "",
        branch = "main",
        secretKey = "",
        lastSyncedStatus = "No Live repository imported yet"
    ),
    val googleDriveConfig: GoogleDriveConfigUi = GoogleDriveConfigUi(),
    val selectedTimeframe: String = "Monthly",
    val attributions: List<CoinAttributionUi> = emptyList(),
    val paperErrorLogs: List<ErrorLogEntryUi> = emptyList(),
    val liveErrorLogs: List<ErrorLogEntryUi> = emptyList()
) {
    val currentAccountState: AccountState
        get() = if (activeAccount == AccountMode.PAPER) paperState else liveState
}



enum class MarketClass(val label: String) {
    CRYPTO("CRYPTO"),
    FOREX("FOREX")
}

fun classifySymbolMarket(symbol: String): MarketClass {
    val clean = symbol.trim().uppercase()
    val forexBases = setOf("EUR", "GBP", "JPY", "AUD", "NZD", "CAD", "CHF")
    val parts = clean.split("/", "-", "_")
    if (parts.size >= 2 && parts[0] in forexBases && parts[1] in (forexBases + "USD")) {
        return MarketClass.FOREX
    }
    if (clean.length == 6 && clean.take(3) in forexBases && clean.drop(3) in (forexBases + "USD")) {
        return MarketClass.FOREX
    }
    return MarketClass.CRYPTO
}
