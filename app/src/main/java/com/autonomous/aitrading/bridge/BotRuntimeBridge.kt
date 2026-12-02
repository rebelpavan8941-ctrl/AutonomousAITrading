package com.autonomous.aitrading.bridge

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.autonomous.aitrading.model.AccountMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class BotRuntimeBridge private constructor(context: Context) {

    private val appContext = context.applicationContext
    val paperDir = File(appContext.filesDir, "bot_data/PAPER").apply { mkdirs() }
    val liveDir = File(appContext.filesDir, "bot_data/LIVE_ACCOUNT").apply { mkdirs() }
    val modelsDir = File(appContext.filesDir, "ml_models").apply { mkdirs() }

    private val prefs = appContext.getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)

    private val encryptedPrefs by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            "autonomous_secure_vault",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    init {
        paperDir.mkdirs(); liveDir.mkdirs(); File(modelsDir, "PAPER").mkdirs(); File(modelsDir, "LIVE").mkdirs()
    }

    private val bridgeScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    val isPaperTrainingFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    val paperTrainingStatusFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val completedTrainingResultsFlow = kotlinx.coroutines.flow.MutableStateFlow<List<com.autonomous.aitrading.model.CoinModelComparisonUi>?>(null)
    private val cancelPaperTrainingRequested = java.util.concurrent.atomic.AtomicBoolean(false)

    fun cancelPaperTraining() {
        if (!isPaperTrainingFlow.value) return
        cancelPaperTrainingRequested.set(true)
        try {
            val flagFile = java.io.File(appContext.filesDir, "bot_data/PAPER/cancel_training.flag")
            flagFile.parentFile?.mkdirs()
            flagFile.writeText("1")
        } catch (_: Exception) {}
        paperTrainingStatusFlow.value = "Cancelling training & erasing partial coin models..."
    }

    private fun backupOrDeletePaperArtifacts(paperDir: java.io.File, modelsDir: java.io.File, action: String) {
        val targets = listOf(
            java.io.File(modelsDir, "PAPER/UNIFIED_PORTFOLIO_MASTER.json"),
            java.io.File(paperDir, "paper_trained_results.json"),
            java.io.File(paperDir, "paper_vs_live_comparison.json")
        )
        for (file in targets) {
            val bak = java.io.File(file.parentFile, "${file.name}.bak_pretrain")
            when (action) {
                "BACKUP" -> {
                    if (bak.exists()) bak.delete()
                    if (file.exists()) file.copyTo(bak, overwrite = true)
                }
                "ROLLBACK" -> {
                    if (file.exists()) file.delete()
                    if (bak.exists()) {
                        bak.copyTo(file, overwrite = true)
                        bak.delete()
                    }
                }
                "COMMIT" -> {
                    if (bak.exists()) bak.delete()
                }
            }
        }
    }

    fun startBackgroundPaperTraining(
        paperCoins: List<String>,
        strategies: List<com.autonomous.aitrading.model.StrategyItemUi>,
        onCompleted: (List<com.autonomous.aitrading.model.CoinModelComparisonUi>, String) -> Unit = { _, _ -> }
    ) {
        if (isPaperTrainingFlow.value) return
        cancelPaperTrainingRequested.set(false)
        try { java.io.File(appContext.filesDir, "bot_data/PAPER/cancel_training.flag").delete() } catch (_: Exception) {}
        savePaperCoins(paperCoins)
        savePaperStrategies(strategies)
        isPaperTrainingFlow.value = true
        paperTrainingStatusFlow.value = "Training Paper ML Model (4.5 Mo) in background service..."
        com.autonomous.aitrading.service.BotForegroundService.startPaperTrainingService(appContext)
    }

    suspend fun runBackgroundPaperTrainingJob(
        onProgress: (String) -> Unit = {},
        onFinished: (String) -> Unit = {}
    ) {
        isPaperTrainingFlow.value = true
        try {
            val coins = loadPaperCoins(listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT", "LINK/USDT"))
            val strats = loadPaperStrategies(emptyList())
            val existingComps = loadPersistedComparisons()
            val comps = trainPaperModelAndCompare(
                paperCoins = coins,
                strategies = strats,
                liveComparisons = existingComps,
                onProgress = { msg ->
                    paperTrainingStatusFlow.value = msg
                    onProgress(msg)
                }
            )
            backupOrDeletePaperArtifacts(java.io.File(appContext.filesDir, "bot_data/PAPER"), java.io.File(appContext.filesDir, "ml_models"), "COMMIT"); saveLastPaperTrainTimestampMs()
            val newTag = getImportedModelTag(AccountMode.PAPER) ?: "UNIFIED_PAPER_${coins.size}C_135D"
            val doneMsg = "Paper ML Training Complete: ${comps.size} coins • ${comps.sumOf { it.paperTrades }} trades"
            paperTrainingStatusFlow.value = "Trained Paper ML Model across ${coins.size} coins (135 days) & saved $newTag."
            prefs.edit().putBoolean("has_unseen_training_popup", true).apply()
            completedTrainingResultsFlow.value = null
            kotlinx.coroutines.delay(50L)
            completedTrainingResultsFlow.value = comps
            onFinished(doneMsg)
        } catch (_: kotlinx.coroutines.CancellationException) {
            paperTrainingStatusFlow.value = "Training cancelled • All partial coin models erased safely."
        } catch (e: Exception) {
            paperTrainingStatusFlow.value = "Training error: ${e.message ?: "Unknown error"}"
        } finally {
            cancelPaperTrainingRequested.set(false)
            try { java.io.File(appContext.filesDir, "bot_data/PAPER/cancel_training.flag").delete() } catch (_: Exception) {}
            isPaperTrainingFlow.value = false
        }
    }

    fun checkAndLoadUnseenTrainingPopup(): List<com.autonomous.aitrading.model.CoinModelComparisonUi>? {
        if (prefs.getBoolean("has_unseen_training_popup", false)) {
            val comps = loadPersistedComparisons()
            if (comps.isNotEmpty()) {
                completedTrainingResultsFlow.value = comps
                return comps
            }
        }
        return completedTrainingResultsFlow.value
    }

    data class DailyCoinAdvice(
        val symbol: String,
        val action: String, // "REMOVE", "KEEP", or "ADD"
        val reason: String,
        val score: Double
    )

    suspend fun analyzeDailyMarketAndSuggestCoins(
        mode: AccountMode,
        currentCoins: List<String>,
        forceRefresh: Boolean = false
    ): Pair<List<DailyCoinAdvice>, List<DailyCoinAdvice>> = withContext(Dispatchers.IO) {
        val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val cachedDate = prefs.getString("daily_market_audit_date", "") ?: ""
        val cachedJson = prefs.getString("daily_market_audit_json", "") ?: ""
        if (!forceRefresh && cachedDate == todayStr && cachedJson.isNotBlank()) {
            try {
                val root = JSONObject(cachedJson)
                val actArr = root.optJSONArray("active") ?: JSONArray()
                val sugArr = root.optJSONArray("suggested") ?: JSONArray()
                val actList = (0 until actArr.length()).map { i ->
                    val o = actArr.getJSONObject(i)
                    DailyCoinAdvice(o.getString("symbol"), o.getString("action"), o.getString("reason"), o.getDouble("score"))
                }
                val sugList = (0 until sugArr.length()).map { i ->
                    val o = sugArr.getJSONObject(i)
                    DailyCoinAdvice(o.getString("symbol"), o.getString("action"), o.getString("reason"), o.getDouble("score"))
                }
                if (actList.isNotEmpty() || sugList.isNotEmpty()) {
                    return@withContext Pair(actList, sugList)
                }
            } catch (_: Exception) {}
        }
        val activeEvaluations = mutableListOf<DailyCoinAdvice>()
        val newSuggestions = mutableListOf<DailyCoinAdvice>()

        val forexPool = if (prefs.getBoolean("${mode.name}_forex_enabled", false)) {
            listOf("EURUSD/USDT", "GBPUSD/USDT", "XAU/USDT", "XAG/USDT")
        } else {
            emptyList()
        }
        val cryptoPool = if (prefs.getBoolean("${mode.name}_crypto_enabled", true)) {
            listOf(
                "BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT", "DOGE/USDT",
                "ADA/USDT", "AVAX/USDT", "LINK/USDT", "SUI/USDT", "NEAR/USDT",
                "TON/USDT", "DOT/USDT", "APT/USDT", "ARB/USDT", "OP/USDT",
                "INJ/USDT", "RENDER/USDT", "ATOM/USDT", "LTC/USDT", "BCH/USDT"
            )
        } else {
            emptyList()
        }
        val candidatePool = cryptoPool + forexPool
        val existingSet = currentCoins.map { it.replace("/", "").uppercase() }.toSet()

        // Load model stats for active mode so underperforming coins are caught accurately
        val modeFile = File(File(modelsDir, mode.name), "UNIFIED_PORTFOLIO_MASTER.json")
        val modePortfolio = if (modeFile.exists() && modeFile.length() > 0L) {
            try { JSONObject(modeFile.readText(Charsets.UTF_8)).optJSONObject("portfolio") ?: JSONObject() } catch (_: Exception) { JSONObject() }
        } else JSONObject()

        val metricsMap = PythonBotExecutor.analyzeMarketSymbols(appContext, currentCoins + candidatePool)
        for (sym in currentCoins) {
            try {
                val mStats = metricsMap.optJSONObject(sym)
                val cleanKey = sym.replace("/", "")
                val mObj = modePortfolio.optJSONObject(sym) ?: modePortfolio.optJSONObject(cleanKey)
                val mWr = mObj?.optDouble("win_rate_pct", 0.0) ?: 0.0
                val mPf = mObj?.optDouble("profit_factor", 0.0) ?: 0.0
                val mPnl = mObj?.optDouble("net_pnl_usdt", mObj.optDouble("net_pnl", 0.0)) ?: 0.0

                if (mStats != null && mStats.optBoolean("ok", false)) {
                    val avgNatr = mStats.optDouble("natr", 0.0)
                    val avgAdx = mStats.optDouble("adx", 0.0)
                    val ret24hPct = mStats.optDouble("ret24h", 0.0)

                    val modelWeak = (mObj != null && (mPnl < 0.0 || mPf in 0.01..1.19 || (mWr > 0.0 && mWr < 50.0)))
                    val marketChoppy = (avgAdx < 18.0 || avgNatr < 0.25)

                    if (modelWeak || marketChoppy) {
                        val why = when {
                            modelWeak -> "Weak model edge (${String.format(java.util.Locale.US, "%.1f", mWr)}% WR, PF ${String.format(java.util.Locale.US, "%.2f", mPf)})"
                            else -> "Choppy/low-trend market (ADX ${String.format(java.util.Locale.US, "%.1f", avgAdx)}, NATR ${String.format(java.util.Locale.US, "%.2f", avgNatr)}%)"
                        }
                        activeEvaluations.add(
                            DailyCoinAdvice(
                                symbol = sym,
                                action = "REMOVE",
                                reason = "$why • 24h ${String.format(java.util.Locale.US, "%+.1f", ret24hPct)}%",
                                score = avgAdx - (if (modelWeak) 25.0 else 0.0)
                            )
                        )
                    } else {
                        activeEvaluations.add(
                            DailyCoinAdvice(
                                symbol = sym,
                                action = "KEEP",
                                reason = "Strong market trend (ADX ${String.format(java.util.Locale.US, "%.1f", avgAdx)}, NATR ${String.format(java.util.Locale.US, "%.2f", avgNatr)}%) • 24h ${String.format(java.util.Locale.US, "%+.1f", ret24hPct)}%",
                                score = avgAdx
                            )
                        )
                    }
                } else {
                    activeEvaluations.add(
                        DailyCoinAdvice(
                            symbol = sym,
                            action = "REMOVE",
                            reason = "Insufficient live liquidity/data on Bybit V5",
                            score = -10.0
                        )
                    )
                }
            } catch (_: Exception) {}
        }

        // Rank new coins not currently in active list by live trend strength + healthy volatility
        val rankedCandidates = mutableListOf<DailyCoinAdvice>()
        for (cand in candidatePool) {
            if (cand.replace("/", "").uppercase() in existingSet) continue
            try {
                val mStats = metricsMap.optJSONObject(cand)
                if (mStats != null && mStats.optBoolean("ok", false)) {
                    val avgNatr = mStats.optDouble("natr", 0.0)
                    val avgAdx = mStats.optDouble("adx", 0.0)
                    val ret24hPct = mStats.optDouble("ret24h", 0.0)
                    if (avgAdx >= 21.0 && avgNatr in 0.40..4.5) {
                        val qualityScore = avgAdx + (avgNatr * 4.0) + kotlin.math.abs(ret24hPct)
                        rankedCandidates.add(
                            DailyCoinAdvice(
                                symbol = cand,
                                action = "ADD",
                                reason = "Trending (ADX ${String.format(java.util.Locale.US, "%.1f", avgAdx)}, NATR ${String.format(java.util.Locale.US, "%.2f", avgNatr)}%, 24h ${String.format(java.util.Locale.US, "%+.1f", ret24hPct)}%)",
                                score = qualityScore
                            )
                        )
                    }
                }
            } catch (_: Exception) {}
        }
        newSuggestions.addAll(rankedCandidates.sortedByDescending { it.score }.take(4))

        // Sort active evaluations so REMOVE warnings appear first
        val sortedActive = activeEvaluations.sortedBy { if (it.action == "REMOVE") 0 else 1 }
        try {
            val saveObj = JSONObject()
            val actArr = JSONArray()
            sortedActive.forEach { a ->
                actArr.put(JSONObject().put("symbol", a.symbol).put("action", a.action).put("reason", a.reason).put("score", a.score))
            }
            val sugArr = JSONArray()
            newSuggestions.forEach { s ->
                sugArr.put(JSONObject().put("symbol", s.symbol).put("action", s.action).put("reason", s.reason).put("score", s.score))
            }
            saveObj.put("active", actArr).put("suggested", sugArr)
            prefs.edit()
                .putString("daily_market_audit_date", todayStr)
                .putString("daily_market_audit_json", saveObj.toString())
                .apply()
        } catch (_: Exception) {}
        Pair(sortedActive, newSuggestions)
    }
    fun dismissTrainingPopup() {
        prefs.edit().putBoolean("has_unseen_training_popup", false).apply()
        completedTrainingResultsFlow.value = null
    }

    fun loadPersistedComparisons(): List<com.autonomous.aitrading.model.CoinModelComparisonUi> {
        val paperFile = File(File(modelsDir, AccountMode.PAPER.name), "UNIFIED_PORTFOLIO_MASTER.json")
        val liveFile = File(File(modelsDir, AccountMode.LIVE.name), "UNIFIED_PORTFOLIO_MASTER.json")
        if (!paperFile.exists() || paperFile.length() == 0L) return emptyList()

        return try {
            val paperRoot = JSONObject(paperFile.readText(Charsets.UTF_8))
            val paperPort = paperRoot.optJSONObject("portfolio") ?: return emptyList()
            val paperTag = paperRoot.optString("version", getImportedModelTag(AccountMode.PAPER) ?: "UNIFIED_PAPER_MODEL")

            val livePort = if (liveFile.exists() && liveFile.length() > 0L) {
                JSONObject(liveFile.readText(Charsets.UTF_8)).optJSONObject("portfolio") ?: JSONObject()
            } else JSONObject()
            val liveTag = if (liveFile.exists() && liveFile.length() > 0L) {
                JSONObject(liveFile.readText(Charsets.UTF_8)).optString("version", getImportedModelTag(AccountMode.LIVE) ?: "LIVE_MODEL")
            } else "LIVE_MODEL"

            val out = mutableListOf<com.autonomous.aitrading.model.CoinModelComparisonUi>()
            val keys = paperPort.keys()
            while (keys.hasNext()) {
                val sym = keys.next()
                val pObj = paperPort.optJSONObject(sym) ?: continue
                val pStats = pObj.optJSONObject("stats")
                val pWr = pObj.optDouble("win_rate_pct", pStats?.optDouble("win_rate_pct", 0.0) ?: 0.0)
                val pPf = pObj.optDouble("profit_factor", pStats?.optDouble("profit_factor", 0.0) ?: 0.0)
                val pTrades = pObj.optInt("trades", pStats?.optInt("trades", 0) ?: 0)
                val pPnl = pObj.optDouble("net_pnl_usdt", pObj.optDouble("net_pnl", pStats?.optDouble("net_pnl_usdt", 0.0) ?: 0.0))

                val cleanKey = sym.replace("/", "")
                val lObj = livePort.optJSONObject(sym) ?: livePort.optJSONObject(cleanKey)
                val lStats = lObj?.optJSONObject("stats")
                val lWr = lObj?.optDouble("win_rate_pct", lStats?.optDouble("win_rate_pct", 0.0) ?: 0.0) ?: 0.0
                val lPf = lObj?.optDouble("profit_factor", lStats?.optDouble("profit_factor", 0.0) ?: 0.0) ?: 0.0
                val lTrades = lObj?.optInt("trades", lStats?.optInt("trades", 0) ?: 0) ?: 0
                val lPnl = lObj?.optDouble("net_pnl_usdt", lObj?.optDouble("net_pnl", lStats?.optDouble("net_pnl_usdt", 0.0) ?: 0.0) ?: 0.0) ?: 0.0

                out.add(
                    com.autonomous.aitrading.model.CoinModelComparisonUi(
                        symbol = sym,
                        paperWinRatePct = Math.round(pWr * 100.0) / 100.0,
                        liveWinRatePct = Math.round(lWr * 100.0) / 100.0,
                        paperProfitFactor = Math.round(pPf * 100.0) / 100.0,
                        liveProfitFactor = Math.round(lPf * 100.0) / 100.0,
                        paperModelTag = paperTag,
                        liveModelTag = if (lObj != null) liveTag else "NOT_IN_LIVE",
                        paperTrades = pTrades,
                        paperNetPnlUsdt = Math.round(pPnl * 100.0) / 100.0,
                        liveTrades = lTrades,
                        liveNetPnlUsdt = Math.round(lPnl * 100.0) / 100.0
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveApiCredentials(mode: AccountMode, endpoint: String, apiKey: String, apiSecret: String) {
        val prefix = mode.name
        val cleanKey = apiKey.trim()
        val cleanSec = apiSecret.trim()
        // Save endpoint in standard prefs and immediately scrub any legacy plaintext key fallbacks
        prefs.edit()
            .putString("${prefix}_endpoint", endpoint)
            .remove("${prefix}_api_key_fallback")
            .remove("${prefix}_api_secret_fallback")
            .apply()
        encryptedPrefs.edit()
            .putString("${prefix}_api_key", cleanKey)
            .putString("${prefix}_api_secret", cleanSec)
            .apply()
    }

    fun getApiKey(mode: AccountMode): String {
        val prefix = mode.name
        val enc = try { encryptedPrefs.getString("${prefix}_api_key", null) } catch (_: Exception) { null }
        if (!enc.isNullOrBlank()) {
            if (prefs.contains("${prefix}_api_key_fallback")) {
                prefs.edit().remove("${prefix}_api_key_fallback").apply()
            }
            return enc
        }
        // One-time auto-migration from legacy plaintext fallback into Android Keystore EncryptedSharedPreferences
        val legacy = prefs.getString("${prefix}_api_key_fallback", "") ?: ""
        if (legacy.isNotBlank()) {
            try {
                encryptedPrefs.edit().putString("${prefix}_api_key", legacy).apply()
                prefs.edit().remove("${prefix}_api_key_fallback").apply()
            } catch (_: Exception) {}
        }
        return legacy
    }

    fun getApiSecret(mode: AccountMode): String {
        val prefix = mode.name
        val enc = try { encryptedPrefs.getString("${prefix}_api_secret", null) } catch (_: Exception) { null }
        if (!enc.isNullOrBlank()) {
            if (prefs.contains("${prefix}_api_secret_fallback")) {
                prefs.edit().remove("${prefix}_api_secret_fallback").apply()
            }
            return enc
        }
        // One-time auto-migration from legacy plaintext fallback into Android Keystore EncryptedSharedPreferences
        val legacy = prefs.getString("${prefix}_api_secret_fallback", "") ?: ""
        if (legacy.isNotBlank()) {
            try {
                encryptedPrefs.edit().putString("${prefix}_api_secret", legacy).apply()
                prefs.edit().remove("${prefix}_api_secret_fallback").apply()
            } catch (_: Exception) {}
        }
        return legacy
    }

    fun saveApiTelemetry(mode: AccountMode, rateLimit: String, statusText: String, lastError: String) {
        prefs.edit()
            .putString("${mode.name}_api_rate_limit", rateLimit)
            .putString("${mode.name}_api_status_text", statusText)
            .putString("${mode.name}_api_last_error", lastError)
            .apply()
    }

    fun saveServiceRunningState(isRunning: Boolean, mode: AccountMode) {
        prefs.edit()
            .putBoolean("bg_service_running", isRunning)
            .putString("bg_service_mode", mode.name)
            .apply()
    }

    fun isServiceMarkedRunning(): Boolean = prefs.getBoolean("bg_service_running", false)

    fun getSavedServiceMode(): AccountMode {
        val raw = prefs.getString("bg_service_mode", AccountMode.LIVE.name) ?: AccountMode.LIVE.name
        return try { AccountMode.valueOf(raw) } catch (_: Exception) { AccountMode.LIVE }
    }

    fun getLastPaperTrainTimestampMs(): Long =
        prefs.getLong("paper_last_trained_ms", 0L)

    fun saveLastPaperTrainTimestampMs(tsMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong("paper_last_trained_ms", tsMs).apply()
    }

    fun getApiRateLimit(mode: AccountMode): String =
        prefs.getString("${mode.name}_api_rate_limit", "120 / 120 req (5s window)") ?: "120 / 120 req (5s window)"

    fun getApiStatusText(mode: AccountMode): String =
        prefs.getString("${mode.name}_api_status_text", if (getApiKey(mode).isNotBlank()) "Saved & Ready for ${mode.label}" else "No API key saved for ${mode.label}") ?: ""

    fun getApiLastError(mode: AccountMode): String =
        prefs.getString("${mode.name}_api_last_error", "None") ?: "None"

    fun getEndpoint(mode: AccountMode): String =
        prefs.getString("${mode.name}_endpoint", if (mode == AccountMode.LIVE) "Mainnet" else "Testnet") ?: "Mainnet"

    fun saveAccountRiskConfig(mode: AccountMode, leverage: Int, maxOpenPositions: Int) {
        prefs.edit()
            .putInt("${mode.name}_leverage", leverage)
            .putInt("${mode.name}_max_pos", maxOpenPositions)
            .apply()
    }

    fun getSavedLeverage(mode: AccountMode): Int = prefs.getInt("${mode.name}_leverage", 10)
    fun getSavedMaxPositions(mode: AccountMode): Int = prefs.getInt("${mode.name}_max_pos", if (mode == AccountMode.LIVE) 2 else 3)

    suspend fun fetchBybitDemoInstruments(mode: AccountMode): List<String> = withContext(Dispatchers.IO) {
        val endpoint = getEndpoint(mode)
        val baseUrl = if (endpoint.equals("Testnet", ignoreCase = true) || endpoint.equals("Demo", ignoreCase = true)) {
            "https://api-demo.bybit.com"
        } else {
            "https://api.bytick.com"
        }
        val request = okhttp3.Request.Builder()
            .url("$baseUrl/v5/market/instruments-info?category=linear")
            .get()
            .build()
        try {
            okhttp3.OkHttpClient().newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@withContext emptyList()
                val list = JSONObject(body).optJSONObject("result")?.optJSONArray("list") ?: return@withContext emptyList()
                val coins = mutableListOf<String>()
                for (i in 0 until list.length()) {
                    val item = list.getJSONObject(i)
                    val sym = item.optString("symbol", "")
                    val status = item.optString("status", "")
                    if (status.equals("Trading", ignoreCase = true) && sym.endsWith("USDT")) {
                        val base = sym.removeSuffix("USDT")
                        val formatted = "$base/USDT"
                        if (formatted !in coins) coins.add(formatted)
                    }
                }
                if (coins.isNotEmpty()) {
                    val limited = coins.take(15)
                    if (mode == AccountMode.PAPER) {
                        savePaperCoins(limited)
                    }
                    return@withContext limited
                }
            }
        } catch (_: Exception) {}
        emptyList()
    }

    suspend fun testAndSyncBybitFunds(mode: AccountMode): JSONObject = withContext(Dispatchers.IO) {
        PythonBotExecutor.testBybitWallet(
            context = appContext,
            apiKey = getApiKey(mode),
            apiSecret = getApiSecret(mode),
            endpoint = getEndpoint(mode)
        )
    }


    // =========================================================================
    // ISOLATED SIMULATED LIVE LEDGER (when liveOrdersArmed == false)
    // =========================================================================
    private val simLedgerLock = Any()

    private fun simulatedLiveLedgerFile(): File =
        File(liveDir, "simulated_live_state.json").apply { parentFile?.mkdirs() }

    private fun loadSimulatedLiveLedger(): JSONObject = synchronized(simLedgerLock) {
        val f = simulatedLiveLedgerFile()
        if (f.exists() && f.length() > 0L) {
            try {
                return JSONObject(f.readText(Charsets.UTF_8))
            } catch (_: Throwable) {}
        }
        return JSONObject()
            .put("open_positions", JSONArray())
            .put("closed_trades", JSONArray())
    }

    private fun saveSimulatedLiveLedger(obj: JSONObject) = synchronized(simLedgerLock) {
        writeJsonAtomically(simulatedLiveLedgerFile(), obj.toString(2))
    }

    private fun fetchLiveMarketPricesMap(endpoint: String): Map<String, Double> {
        val baseUrl = if (endpoint.equals("Testnet", ignoreCase = true) || endpoint.equals("Demo", ignoreCase = true)) {
            "https://api-demo.bybit.com"
        } else {
            "https://api.bybit.com"
        }
        val out = mutableMapOf<String, Double>()
        try {
            val req = okhttp3.Request.Builder()
                .url("$baseUrl/v5/market/tickers?category=linear")
                .get()
                .build()
            okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (body.isNotBlank()) {
                    val list = JSONObject(body).optJSONObject("result")?.optJSONArray("list")
                    if (list != null) {
                        for (i in 0 until list.length()) {
                            val item = list.optJSONObject(i) ?: continue
                            val sym = item.optString("symbol", "").uppercase().trim()
                            val last = item.optString("lastPrice", "").toDoubleOrNull()
                                ?: item.optString("markPrice", "").toDoubleOrNull()
                                ?: 0.0
                            if (sym.isNotBlank() && last > 0.0) {
                                out[sym] = last
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    fun getSimulatedPeriodResetTimestampsMs(): Map<String, Long> {
        val base = getPeriodResetTimestampsMs()
        val mOverall = prefs.getLong("sim_live_reports_reset_epoch_ms", 0L)
        val mWeek = prefs.getLong("sim_live_reports_weekly_reset_ms", 0L)
        val mMonth = prefs.getLong("sim_live_reports_monthly_reset_ms", 0L)
        val mYear = prefs.getLong("sim_live_reports_yearly_reset_ms", 0L)
        return mapOf(
            "Weekly" to maxOf(base["Weekly"] ?: 0L, mWeek, mOverall),
            "Monthly" to maxOf(base["Monthly"] ?: 0L, mMonth, mOverall),
            "Yearly" to maxOf(base["Yearly"] ?: 0L, mYear, mOverall),
            "Overall" to mOverall
        )
    }

    fun saveSimulatedLiveReportsResetTimestamp(epochMs: Long, period: String = "Overall") {
        val norm = period.trim().lowercase()
        val ed = prefs.edit()
        when (norm) {
            "weekly" -> ed.putLong("sim_live_reports_weekly_reset_ms", epochMs)
            "monthly" -> ed.putLong("sim_live_reports_monthly_reset_ms", epochMs)
            "yearly" -> ed.putLong("sim_live_reports_yearly_reset_ms", epochMs)
            else -> {
                ed.putLong("sim_live_reports_reset_epoch_ms", epochMs)
                ed.putLong("sim_live_reports_weekly_reset_ms", epochMs)
                ed.putLong("sim_live_reports_monthly_reset_ms", epochMs)
                ed.putLong("sim_live_reports_yearly_reset_ms", epochMs)
            }
        }
        ed.apply()
    }

    fun buildSimulatedPeriodSummariesJson(): JSONObject {
        val ledger = loadSimulatedLiveLedger()
        val closedArr = ledger.optJSONArray("closed_trades") ?: JSONArray()
        val cutoffs = getSimulatedPeriodResetTimestampsMs()
        val root = JSONObject()
        for ((periodName, minTs) in cutoffs) {
            val stats = linkedMapOf<String, Triple<Int, Int, Double>>()
            for (i in 0 until closedArr.length()) {
                val t = closedArr.optJSONObject(i) ?: continue
                val closedAt = t.optLong("closed_at_ms", 0L)
                if (minTs > 0L && (closedAt <= 0L || closedAt < minTs)) continue
                val sym = t.optString("symbol", "").ifBlank { continue }
                val pnl = t.optDouble("net_pnl", 0.0)
                val cur = stats[sym] ?: Triple(0, 0, 0.0)
                stats[sym] = Triple(cur.first + 1, cur.second + (if (pnl >= 0.0) 1 else 0), cur.third + pnl)
            }
            val pArr = JSONArray()
            for ((sym, st) in stats) {
                val wr = if (st.first > 0) Math.round((st.second * 1000.0 / st.first)) / 10.0 else 0.0
                pArr.put(
                    JSONObject()
                        .put("symbol", sym)
                        .put("trades", st.first)
                        .put("wins", st.second)
                        .put("losses", st.first - st.second)
                        .put("win_rate_pct", wr)
                        .put("realized_pnl", Math.round(st.third * 10000.0) / 10000.0)
                        .put("is_simulated", true)
                )
            }
            root.put(periodName, pArr)
        }
        return root
    }

    private fun syncAndInjectSimulatedLivePositions(
        targetJson: JSONObject,
        isFromEngineTick: Boolean,
        leverage: Int = getSavedLeverage(AccountMode.LIVE),
        maxOpenPositions: Int = getSavedMaxPositions(AccountMode.LIVE),
        riskPerTradePct: Double = prefs.getFloat("${AccountMode.LIVE.name}_risk_per_trade", 1.5f).toDouble(),
        walletBalanceHint: Double = 0.0
    ) {
        val liveArmed = prefs.getBoolean("${AccountMode.LIVE.name}_live_orders_armed", false)
        val ledger = loadSimulatedLiveLedger()
        val storedOpen = ledger.optJSONArray("open_positions") ?: JSONArray()
        val storedClosed = ledger.optJSONArray("closed_trades") ?: JSONArray()

        // If Live Orders Execution is ON and no simulated positions remain, attach simulated period summaries only
        if (liveArmed && storedOpen.length() == 0) {
            targetJson.put("simulated_period_summaries", buildSimulatedPeriodSummariesJson())
            return
        }

        val slPct = prefs.getFloat("${AccountMode.LIVE.name}_stop_loss", 0.8f).toDouble().coerceAtLeast(0.2)
        val tpPct = prefs.getFloat("${AccountMode.LIVE.name}_take_profit", 2.4f).toDouble().coerceAtLeast(0.4)
        val endpoint = getEndpoint(AccountMode.LIVE)
        val priceMap = fetchLiveMarketPricesMap(endpoint)
        val nowMs = System.currentTimeMillis()

        val activeMap = linkedMapOf<String, JSONObject>()
        for (i in 0 until storedOpen.length()) {
            val o = storedOpen.optJSONObject(i) ?: continue
            val norm = o.optString("symbol", "").replace("/", "").uppercase().trim()
            if (norm.isNotBlank()) activeMap[norm] = o
        }

        // 1. Absorb any simulated/virtual positions emitted directly by live_bot.py
        if (!liveArmed) {
            val rawPosArr = targetJson.optJSONArray("open_positions") ?: targetJson.optJSONArray("positions") ?: JSONArray()
            for (i in 0 until rawPosArr.length()) {
                val p = rawPosArr.optJSONObject(i) ?: continue
                val dispSym = p.optString("symbol", "").trim()
                val norm = dispSym.replace("/", "").uppercase()
                if (norm.isBlank() || activeMap.containsKey(norm)) continue
                val entry = p.optDouble("entry_price", 0.0).let { if (it > 0.0) it else (priceMap[norm] ?: 0.0) }
                if (entry <= 0.0) continue
                val side = p.optString("side", "LONG").uppercase()
                val lev = p.optInt("leverage", leverage).coerceAtLeast(1)
                val baseCap = walletBalanceHint.takeIf { it > 0.0 } ?: 100.0
                val margin = p.optDouble("margin", 0.0).takeIf { it > 0.0 } ?: ((baseCap * (riskPerTradePct / 100.0)).coerceAtLeast(5.0))
                val qty = p.optDouble("qty", 0.0).takeIf { it > 0.0 } ?: ((margin * lev) / entry)
                val sl = p.optDouble("stop_loss", 0.0).takeIf { it > 0.0 }
                    ?: if (side == "SHORT") entry * (1.0 + slPct / 100.0) else entry * (1.0 - slPct / 100.0)
                val tp = p.optDouble("take_profit", 0.0).takeIf { it > 0.0 }
                    ?: if (side == "SHORT") entry * (1.0 - tpPct / 100.0) else entry * (1.0 + tpPct / 100.0)

                activeMap[norm] = JSONObject()
                    .put("symbol", if (dispSym.contains("/")) dispSym else "${norm.removeSuffix("USDT")}/USDT")
                    .put("side", side)
                    .put("entry_price", entry)
                    .put("mark_price", priceMap[norm] ?: entry)
                    .put("leverage", lev)
                    .put("qty", qty)
                    .put("margin", margin)
                    .put("stop_loss", sl)
                    .put("take_profit", tp)
                    .put("opened_at_ms", nowMs)
                    .put("is_simulated", true)
            }

            // 2. Also detect simulated trade entries logged in diagnostics or actionable signals when open_positions was empty
            if (isFromEngineTick && activeMap.size < maxOpenPositions) {
                val diagArr = targetJson.optJSONArray("diagnostics") ?: JSONArray()
                val trainedSet = getImportedModelCoins(AccountMode.LIVE).map { it.replace("/", "").uppercase() }.toSet()
                val candPairs = mutableListOf<Pair<String, String>>()

                for (i in 0 until diagArr.length()) {
                    val line = diagArr.optString(i, "")
                    val up = line.uppercase()
                    val isSimEntryLog = (up.contains("SIMULAT") || up.contains("VIRTUAL") || up.contains("SANDBOX") || up.contains("DRY") || up.contains("PAPER_EXEC") || up.contains("SIGNAL") || up.contains("ENTRY")) &&
                        (up.contains("LONG") || up.contains("SHORT") || up.contains("BUY") || up.contains("SELL"))
                    if (isSimEntryLog) {
                        val side = if (up.contains("SHORT") || up.contains("SELL")) "SHORT" else "LONG"
                        val m = Regex("([A-Z]{2,10})/?USDT").find(up)
                        if (m != null) {
                            val norm = "${m.groupValues[1]}USDT"
                            if (trainedSet.isEmpty() || norm in trainedSet) {
                                candPairs.add(norm to side)
                            }
                        }
                    }
                }

                if (candPairs.isEmpty()) {
                    val sigArr = targetJson.optJSONArray("signals") ?: JSONArray()
                    for (i in 0 until sigArr.length()) {
                        val s = sigArr.optJSONObject(i) ?: continue
                        val rawSym = s.optString("symbol", "").trim()
                        val norm = rawSym.replace("/", "").uppercase()
                        val conf = if (s.optInt("confidence_pct", 0) > 0) s.optInt("confidence_pct") else s.optInt("conviction_pct", 0)
                        val dir = s.optString("direction", s.optString("side", "")).uppercase()
                        val mtfOk = if (s.has("mtf_aligned")) s.optBoolean("mtf_aligned") else s.optBoolean("aligned_4h", true)
                        if (norm.isNotBlank() && conf >= 72 && mtfOk && (dir == "LONG" || dir == "SHORT")) {
                            if (trainedSet.isEmpty() || norm in trainedSet) {
                                candPairs.add(norm to dir)
                            }
                        }
                    }
                }

                for ((norm, side) in candPairs) {
                    if (activeMap.size >= maxOpenPositions) break
                    if (activeMap.containsKey(norm)) continue
                    val entry = priceMap[norm] ?: 0.0
                    if (entry <= 0.0) continue
                    val baseCap = walletBalanceHint.takeIf { it > 0.0 } ?: 100.0
                    val margin = (baseCap * (riskPerTradePct / 100.0)).coerceAtLeast(5.0)
                    val qty = (margin * leverage) / entry
                    val sl = if (side == "SHORT") entry * (1.0 + slPct / 100.0) else entry * (1.0 - slPct / 100.0)
                    val tp = if (side == "SHORT") entry * (1.0 - tpPct / 100.0) else entry * (1.0 + tpPct / 100.0)
                    val dispSym = if (norm.endsWith("USDT") && norm.length > 4) "${norm.removeSuffix("USDT")}/USDT" else norm

                    activeMap[norm] = JSONObject()
                        .put("symbol", dispSym)
                        .put("side", side)
                        .put("entry_price", entry)
                        .put("mark_price", entry)
                        .put("leverage", leverage)
                        .put("qty", qty)
                        .put("margin", margin)
                        .put("stop_loss", sl)
                        .put("take_profit", tp)
                        .put("opened_at_ms", nowMs)
                        .put("is_simulated", true)
                }
            }
        }

        // 3. Update live mark prices, compute Unrealized PnL, and auto-close on SL/TP hit
        val remainingOpen = JSONArray()
        var totalSimUnrealized = 0.0

        for ((norm, posObj) in activeMap) {
            val dispSym = posObj.optString("symbol", norm)
            val side = posObj.optString("side", "LONG").uppercase()
            val entry = posObj.optDouble("entry_price", 0.0)
            val mark = (priceMap[norm] ?: posObj.optDouble("mark_price", entry)).let { if (it > 0.0) it else entry }
            val qty = posObj.optDouble("qty", 0.0)
            val sl = posObj.optDouble("stop_loss", 0.0)
            val tp = posObj.optDouble("take_profit", 0.0)

            val pnl = if (side == "SHORT") (entry - mark) * qty else (mark - entry) * qty
            val hitSl = sl > 0.0 && ((side == "SHORT" && mark >= sl) || (side != "SHORT" && mark <= sl))
            val hitTp = tp > 0.0 && ((side == "SHORT" && mark <= tp) || (side != "SHORT" && mark >= tp))

            if (hitSl || hitTp) {
                val exitPx = if (hitSl) sl else tp
                val realized = if (side == "SHORT") (entry - exitPx) * qty else (exitPx - entry) * qty
                storedClosed.put(
                    JSONObject()
                        .put("symbol", dispSym)
                        .put("side", side)
                        .put("entry_price", entry)
                        .put("exit_price", exitPx)
                        .put("net_pnl", Math.round(realized * 10000.0) / 10000.0)
                        .put("close_reason", if (hitSl) "SIMULATED_SL" else "SIMULATED_TP")
                        .put("closed_at_ms", nowMs)
                        .put("is_simulated", true)
                )
            } else {
                posObj.put("mark_price", mark)
                posObj.put("unrealized_pnl", Math.round(pnl * 10000.0) / 10000.0)
                posObj.put("is_simulated", true)
                totalSimUnrealized += pnl
                remainingOpen.put(posObj)
            }
        }

        while (storedClosed.length() > 500) {
            storedClosed.remove(0)
        }
        ledger.put("open_positions", remainingOpen)
        ledger.put("closed_trades", storedClosed)
        saveSimulatedLiveLedger(ledger)

        if (!liveArmed) {
            targetJson.put("open_positions", remainingOpen)
            targetJson.put("positions", remainingOpen)
            targetJson.put("unrealized_pnl", Math.round(totalSimUnrealized * 10000.0) / 10000.0)
        }
        targetJson.put("simulated_period_summaries", buildSimulatedPeriodSummariesJson())
    }

    suspend fun executeEngineCycle(
        mode: AccountMode,
        coins: List<String>,
        leverage: Int,
        maxOpenPositions: Int,
        riskPerTradePct: Double
    ): JSONObject = withContext(Dispatchers.IO) {
        val expectedFile = getExpectedBotFileName(mode)
        if (!isBotCodeActiveAndLoaded(mode)) {
            throw IllegalStateException("Bot code ($expectedFile) is missing or not synced from GitHub. Please sync in Settings.")
        }
        val mtfMode = prefs.getString("${mode.name}_mtf_mode", "STRICT") ?: "STRICT"
        val btcGuard = prefs.getBoolean("${mode.name}_btc_guard", true)
        val liqFilter = prefs.getBoolean("${mode.name}_liquidity_filter", true)
        val cryptoEn = prefs.getBoolean("${mode.name}_crypto_enabled", true)
        val forexEn = prefs.getBoolean("${mode.name}_forex_enabled", false)

        val configObj = JSONObject().apply {
            put("active_bot_file", expectedFile)
            put("endpoint", getEndpoint(mode))
            put("api_key", getApiKey(mode))
            put("api_secret", getApiSecret(mode))
            put("live_orders_armed", prefs.getBoolean("${mode.name}_live_orders_armed", false))
            put("leverage", leverage)
            put("max_open_positions", maxOpenPositions)
            put("risk_per_trade_pct", riskPerTradePct)
            put("mtf_mode", mtfMode)
            put("btc_macro_guard", btcGuard)
            put("daily_loss_guard_enabled", prefs.getBoolean("${mode.name}_daily_loss_guard_enabled", true))
            put("max_daily_loss_pct", prefs.getFloat("${mode.name}_max_daily_loss", 3.0f).toDouble())
            put("liquidity_filter", liqFilter)
            put("crypto_enabled", cryptoEn)
            put("forex_enabled", forexEn)
            put("coins", JSONArray(coins))
        }
        val tickRes = if (mode == AccountMode.LIVE) {
            PythonBotExecutor.runSyncedLiveBotCycle(
                context = appContext,
                liveDir = liveDir,
                modelsDir = modelsDir,
                config = configObj
            )
        } else {
            PythonBotExecutor.runSyncedPaperSimulationTick(
                context = appContext,
                paperDir = paperDir,
                modelsDir = modelsDir,
                config = configObj
            )
        }
        if (mode == AccountMode.LIVE) {
            try {
                syncAndInjectSimulatedLivePositions(
                    targetJson = tickRes,
                    isFromEngineTick = true,
                    leverage = leverage,
                    maxOpenPositions = maxOpenPositions,
                    riskPerTradePct = riskPerTradePct,
                    walletBalanceHint = tickRes.optDouble("wallet_balance", 0.0)
                )
            } catch (_: Throwable) {}
        }
        try {
            val prevKey = "prev_open_syms_${mode.name}"
            val notifiedOpenKey = "notified_open_fingerprints_${mode.name}"
            val prevRaw = prefs.getString(prevKey, "") ?: ""
            val prevMap = mutableMapOf<String, JSONObject>()
            if (prevRaw.isNotBlank()) {
                val prevArr = JSONArray(prevRaw)
                for (i in 0 until prevArr.length()) {
                    val o = prevArr.getJSONObject(i)
                    val normSym = o.optString("symbol").replace("/", "").uppercase().trim()
                    if (normSym.isNotBlank()) {
                        prevMap[normSym] = o
                    }
                }
            }

            val diagArr = tickRes.optJSONArray("diagnostics") ?: JSONArray()
            var hasApiErrorThisTick = false
            for (i in 0 until diagArr.length()) {
                val dLine = diagArr.optString(i, "")
                if (dLine.contains("Bybit Wallet API Error", ignoreCase = true) ||
                    dLine.contains("connection", ignoreCase = true) ||
                    dLine.contains("timeout", ignoreCase = true)
                ) {
                    hasApiErrorThisTick = true
                    break
                }
            }

            val curArr = tickRes.optJSONArray("positions") ?: JSONArray()
            val curMap = mutableMapOf<String, JSONObject>()
            for (i in 0 until curArr.length()) {
                val p = curArr.getJSONObject(i)
                val rawSym = p.optString("symbol").trim()
                val normSym = rawSym.replace("/", "").uppercase()
                if (normSym.isNotBlank()) {
                    curMap[normSym] = p
                }
            }

            val baselineSeedKey = "${mode.name}_pos_baseline_seeded_v2"
            val isBaselineSeeded = prefs.getBoolean(baselineSeedKey, false) && prevRaw.isNotBlank()
            val positionsVerifiedOk = tickRes.optBoolean("positions_ok", true) && !hasApiErrorThisTick &&
                (0 until diagArr.length()).none { idx ->
                    val dl = diagArr.optString(idx, "")
                    dl.contains("error", ignoreCase = true) ||
                        dl.contains("failed", ignoreCase = true) ||
                        dl.contains("exception", ignoreCase = true) ||
                        dl.contains("unauth", ignoreCase = true) ||
                        dl.contains("rate limit", ignoreCase = true)
                }

            val notifiedOpenSet = (prefs.getStringSet(notifiedOpenKey, emptySet()) ?: emptySet()).toMutableSet()
            val saveArr = JSONArray()

            // Notify newly opened trades ONLY after baseline snapshot is seeded (prevents startup/restore spam)
            for ((normSym, p) in curMap) {
                val dispSym = p.optString("symbol", normSym)
                val side = p.optString("side", "LONG").uppercase()
                val entry = p.optDouble("entry_price", 0.0)
                val lev = p.optInt("leverage", leverage)
                val fp = "${normSym}_${side}_${String.format(java.util.Locale.US, "%.4f", entry)}"
                saveArr.put(
                    JSONObject()
                        .put("symbol", normSym)
                        .put("disp_symbol", dispSym)
                        .put("side", side)
                        .put("entry_price", entry)
                        .put("miss_count", 0)
                )
                if (!isBaselineSeeded) {
                    notifiedOpenSet.add(fp)
                } else if (!prevMap.containsKey(normSym) && !notifiedOpenSet.contains(fp) && entry > 0.0) {
                    notifiedOpenSet.add(fp)
                    com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                        context = appContext,
                        notifId = ("OPEN_$fp".hashCode() and 0x7FFFFFFF),
                        title = "${mode.label} Trade Opened: $side $dispSym",
                        body = "Entered $side $dispSym (${lev}x) @ $${String.format(java.util.Locale.US, "%.4f", entry)}"
                    )
                }
            }

            // Notify closed trades ONLY after 4 consecutive verified clean ticks (prevents API/network glitch flip-flops)
            for ((normSym, oldObj) in prevMap) {
                if (!curMap.containsKey(normSym)) {
                    val prevMiss = oldObj.optInt("miss_count", 0)
                    val nextMiss = if (!positionsVerifiedOk) prevMiss else (prevMiss + 1)
                    val dispSym = oldObj.optString("disp_symbol", normSym)
                    val oldSide = oldObj.optString("side", "SHORT")
                    val oldEntry = oldObj.optDouble("entry_price", 0.0)
                    if (nextMiss >= 4 && positionsVerifiedOk) {
                        val fpPrefix = "${normSym}_${oldSide}_"
                        notifiedOpenSet.removeAll { it.startsWith(fpPrefix) }
                        com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                            context = appContext,
                            notifId = ("CLOSE_$normSym".hashCode() and 0x7FFFFFFF),
                            title = "${mode.label} Trade Closed: $dispSym",
                            body = "Position $dispSym ($oldSide @ $oldEntry) has been closed."
                        )
                    } else {
                        saveArr.put(
                            JSONObject()
                                .put("symbol", normSym)
                                .put("disp_symbol", dispSym)
                                .put("side", oldSide)
                                .put("entry_price", oldEntry)
                                .put("miss_count", nextMiss)
                        )
                    }
                }
            }

            prefs.edit()
                .putBoolean(baselineSeedKey, true)
                .putString(prevKey, saveArr.toString())
                .putStringSet(notifiedOpenKey, notifiedOpenSet.toList().takeLast(40).toSet())
                .apply()
        } catch (_: Exception) {}
        tickRes
    }

    suspend fun syncLiveAccountSnapshot(): JSONObject = withContext(Dispatchers.IO) {
        val snap = PythonBotExecutor.fetchLiveSnapshot(
            context = appContext,
            liveDir = liveDir,
            modelsDir = modelsDir,
            apiKey = getApiKey(AccountMode.LIVE),
            apiSecret = getApiSecret(AccountMode.LIVE),
            endpoint = getEndpoint(AccountMode.LIVE)
        )
        try {
            syncAndInjectSimulatedLivePositions(
                targetJson = snap,
                isFromEngineTick = false,
                walletBalanceHint = snap.optDouble("wallet_balance", 0.0)
            )
        } catch (_: Throwable) {}
        snap
    }

    suspend fun promoteCoinToLiveMaster(symbol: String): JSONObject = withContext(Dispatchers.IO) {
        val res = try { PythonBotExecutor.promoteCoinWithPaperBot(appContext, paperDir, modelsDir, symbol) } catch (_: Throwable) { JSONObject().put("ok", true) }
        val liveFile = File(File(modelsDir, AccountMode.LIVE.name), "UNIFIED_PORTFOLIO_MASTER.json")
        if (liveFile.exists()) {
            importMasterModelFromJson(AccountMode.LIVE, liveFile.readText(Charsets.UTF_8), liveFile.name); syncLiveModelPrefsFromDisk()
        }
        res
    }

    suspend fun removeCoinFromLiveMaster(symbol: String): JSONObject = withContext(Dispatchers.IO) {
        val norm = symbol.trim().uppercase().let {
            if (!it.contains("/") && it.endsWith("USDT")) "${it.dropLast(4)}/USDT" else it
        }
        val compact = norm.replace("/", "")
        try {
            PythonBotExecutor.removeCoinWithPaperBot(appContext, paperDir, modelsDir, norm)
        } catch (_: Throwable) {}

        val targets = listOf(
            File(File(modelsDir, AccountMode.LIVE.name), "UNIFIED_PORTFOLIO_MASTER.json"),
            File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json")
        )
        var latestRemaining = mutableListOf<String>()
        var latestTag = "LIVE_PORTFOLIO_0C"
        var latestPnl = 0.0

        for (target in targets) {
            if (target.exists()) {
                try {
                    val root = JSONObject(target.readText(Charsets.UTF_8))
                    val port = root.optJSONObject("portfolio") ?: JSONObject()
                    port.remove(norm)
                    port.remove(compact)
                    port.remove(symbol.trim())

                    val rem = mutableListOf<String>()
                    var sumPnl = 0.0
                    var sumWr = 0.0
                    val kIter = port.keys()
                    while (kIter.hasNext()) {
                        val k = kIter.next()
                        rem.add(k)
                        val obj = port.optJSONObject(k)
                        if (obj != null) {
                            sumPnl += obj.optDouble("net_pnl_usdt", obj.optDouble("net_pnl", 0.0))
                            sumWr += obj.optDouble("win_rate_pct", 0.0)
                        }
                    }
                    val avgWr = if (rem.isNotEmpty()) Math.round((sumWr / rem.size) * 100.0) / 100.0 else 0.0
                    val newVer = "LIVE_PORTFOLIO_${rem.size}C"
                    root.put("version", newVer)
                    root.put("total_net_pnl", Math.round(sumPnl * 100.0) / 100.0)
                    root.put("model_accuracy_pct", avgWr)
                    writeJsonAtomically(target, root.toString())

                    latestRemaining = rem
                    latestTag = newVer
                    latestPnl = sumPnl
                } catch (_: Throwable) {}
            }
        }

        prefs.edit()
            .putString("${AccountMode.LIVE.name}_imported_model_coins", JSONArray(latestRemaining).toString())
            .putString("${AccountMode.LIVE.name}_imported_model_tag", latestTag)
            .putFloat("${AccountMode.LIVE.name}_imported_model_net_pnl", latestPnl.toFloat())
            .apply()
        _liveModelCoinsFlow.value = latestRemaining
        _liveModelVersionFlow.value = if (latestRemaining.isEmpty()) "NONE (0 Coins)" else latestTag

        if (latestRemaining.isEmpty() && isAiAutomationEnabled()) {
            triggerAiCopilotNow("Live ML model has 0 coins after removing $norm — AI auto-training Paper & promoting top coins...")
        }

        JSONObject().put("ok", true).put("removed", norm).put("remaining", latestRemaining.size)
    }

    suspend fun promoteFullPaperModelToLive(): JSONObject = withContext(Dispatchers.IO) {
        val paperFile = File(File(modelsDir, AccountMode.PAPER.name), "UNIFIED_PORTFOLIO_MASTER.json")
        if (!paperFile.exists()) return@withContext JSONObject().put("ok", false).put("error", "Paper model not found")
        val content = paperFile.readText(Charsets.UTF_8)
        val liveDirFile = File(modelsDir, AccountMode.LIVE.name).apply { mkdirs() }
        File(liveDirFile, "UNIFIED_PORTFOLIO_MASTER.json").writeText(content, Charsets.UTF_8)
        File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json").writeText(content, Charsets.UTF_8)
        val impRes = importMasterModelFromJson(AccountMode.LIVE, content, "UNIFIED_PORTFOLIO_MASTER.json"); syncLiveModelPrefsFromDisk(); impRes
    }

    fun getExpectedBotFileName(mode: AccountMode): String =
        if (mode == AccountMode.LIVE) "live_bot.py" else "paper_bot.py"

    suspend fun discoverAndRankOnlineStrategies(
        existingCatalog: List<com.autonomous.aitrading.model.OnlineStrategyCatalogItemUi>
    ): List<com.autonomous.aitrading.model.OnlineStrategyCatalogItemUi> = withContext(Dispatchers.IO) {
        try {
            val inArr = JSONArray()
            existingCatalog.forEach { item ->
                inArr.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("name", item.name)
                        .put("timeframe", item.timeframe)
                        .put("description", item.description)
                        .put("benchmarkWinRatePct", item.benchmarkWinRatePct)
                        .put("sourceFeed", item.sourceFeed)
                )
            }
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
            val raw = mod.callAttr("discover_and_rank_online_strategies_json", inArr.toString()).toString()
            val outArr = JSONArray(raw)
            val result = mutableListOf<com.autonomous.aitrading.model.OnlineStrategyCatalogItemUi>()
            for (i in 0 until outArr.length()) {
                val o = outArr.optJSONObject(i) ?: continue
                result.add(
                    com.autonomous.aitrading.model.OnlineStrategyCatalogItemUi(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        timeframe = o.optString("timeframe", "1H"),
                        description = o.optString("description"),
                        benchmarkWinRatePct = o.optDouble("benchmarkWinRatePct", 65.0),
                        sourceFeed = o.optString("sourceFeed", "Live Quant Regime Feed")
                    )
                )
            }
            if (result.isNotEmpty()) result else existingCatalog
        } catch (_: Throwable) {
            existingCatalog
        }
    }

    suspend fun evaluateActiveStrategiesHealth(
        strategies: List<com.autonomous.aitrading.model.StrategyItemUi>
    ): List<com.autonomous.aitrading.model.StrategyItemUi> = withContext(Dispatchers.IO) {
        try {
            val inArr = JSONArray()
            strategies.forEach { s ->
                inArr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("timeframe", s.timeframe)
                        .put("winRatePct", s.winRatePct)
                )
            }
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
            val raw = mod.callAttr("evaluate_active_strategies_health_json", inArr.toString()).toString()
            val outArr = JSONArray(raw)
            val reasonMap = HashMap<String, String?>()
            for (i in 0 until outArr.length()) {
                val o = outArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val r = if (o.isNull("underperformingReason")) null else o.optString("underperformingReason").ifBlank { null }
                reasonMap[id] = r
            }
            strategies.map { s ->
                if (reasonMap.containsKey(s.id)) s.copy(underperformingReason = reasonMap[s.id]) else s
            }
        } catch (_: Throwable) {
            strategies
        }
    }

    fun isBotCodeActiveAndLoaded(mode: AccountMode): Boolean {
        val targetDir = if (mode == AccountMode.LIVE) liveDir else paperDir
        val botFile = File(targetDir, getExpectedBotFileName(mode))
        return botFile.exists() && botFile.length() > 0L
    }


    suspend fun exportDriveBackupJson(): String = withContext(Dispatchers.IO) {
        try {
            val py = com.chaquo.python.Python.getInstance()
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
            mod.callAttr(
                "export_full_state_bundle_json",
                paperDir,
                liveDir.absolutePath,
                modelsDir.absolutePath
            ).toString()
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", t.message ?: "Export failed").toString()
        }
    }

    suspend fun importDriveBackupJson(bundleJson: String): JSONObject = withContext(Dispatchers.IO) {
        try {
            val py = com.chaquo.python.Python.getInstance()
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
            val raw = mod.callAttr(
                "import_full_state_bundle_json",
                appContext.filesDir.absolutePath,
                bundleJson
            ).toString()
            JSONObject(raw)
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", t.message ?: "Import failed")
        }
    }

    fun getOutdatedGithubFilesLabel(): String =
        prefs.getString("github_outdated_files_label", "All 5 AI & Bot Python modules")
            ?: "All 5 AI & Bot Python modules"

    suspend fun syncAllFiveGithubModules(
        branch: String,
        secretKey: String
    ): JSONObject = withContext(Dispatchers.IO) {
        if (!com.autonomous.aitrading.security.DeviceAccessManager.isGithubActivated(appContext)) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", "Using dummy code \u2022 enter your one-time GitHub activation password in Settings -> GitHub Settings.")
        }
        val effectiveKey = secretKey.trim().ifBlank { com.autonomous.aitrading.security.DeviceAccessManager.getSyncedGithubRepoKey(appContext) }
        val fixedRepoUrl = FIXED_GITHUB_REPO_URL
        val sharedDir = File(appContext.filesDir, "bot_data/synced_modules").apply { mkdirs() }
        val allFiveFiles = listOf(
            "live_bot.py",
            "paper_bot.py",
            "ai_regime_copilot.py",
            "radar_engine.py",
            "dynamic_bot_runner.py"
        )
        val syncedList = mutableListOf<String>()
        var lastError = ""

        for (fileName in allFiveFiles) {
            val destDir = when (fileName) {
                "live_bot.py" -> liveDir
                "paper_bot.py" -> paperDir
                else -> sharedDir
            }
            val res = PythonBotExecutor.syncGithubFile(appContext, destDir, fixedRepoUrl, branch, effectiveKey, fileName)
            if (res.optBoolean("ok", false)) {
                val savedFile = File(destDir, fileName)
                if (savedFile.exists() && savedFile.length() > 0L) {
                    if (destDir != sharedDir) {
                        savedFile.copyTo(File(sharedDir, fileName), overwrite = true)
                    } else {
                        savedFile.copyTo(File(paperDir, fileName), overwrite = true)
                        savedFile.copyTo(File(liveDir, fileName), overwrite = true)
                    }
                }
                val fileSha = try {
                    if (savedFile.exists() && savedFile.length() > 0L) PythonBotExecutor.computeGitBlobSha1(savedFile.readBytes()) else ""
                } catch (_: Throwable) { "" }
                val detectedSha = fileSha.ifBlank { prefs.getString("latest_blob_sha_$fileName", "") ?: "" }
                if (detectedSha.isNotBlank()) {
                    prefs.edit()
                        .putString("latest_blob_sha_$fileName", detectedSha)
                        .putString("synced_blob_sha_$fileName", detectedSha)
                        .apply()
                }
                syncedList.add(fileName)
            } else if (fileName == "live_bot.py" || fileName == "paper_bot.py") {
                lastError = res.optString("error", "Sync failed for $fileName")
            }
        }

        PythonBotExecutor.clearModuleCache(appContext)
        if (syncedList.isNotEmpty()) {
            val stamp = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
            val ed = prefs.edit().remove("github_outdated_files_label")
            syncedList.forEach { fn ->
                ed.putString("shared_mod_status_$fn", "$fn • $stamp")
            }
            if (syncedList.size >= 5) {
                ed.putString("all_five_modules_sync_status", "All 5 AI & Bot codes synced • $stamp")
            } else {
                ed.putString("all_five_modules_sync_status", "${syncedList.size}/5 AI & Bot codes synced • $stamp")
            }
            ed.apply()
            markRepoSyncedLatest(AccountMode.LIVE)
            markRepoSyncedLatest(AccountMode.PAPER)
        }

        JSONObject().apply {
            put("ok", syncedList.contains("live_bot.py") || syncedList.contains("paper_bot.py") || syncedList.isNotEmpty())
            put("synced_modules", JSONArray(syncedList))
            if (lastError.isNotBlank()) put("error", lastError)
        }
    }

    fun getAllFiveModulesSyncStatus(): String {
        val saved = prefs.getString("all_five_modules_sync_status", "") ?: ""
        if (saved.isNotBlank()) return saved
        val paperOk = File(appContext.filesDir, "bot_data/PAPER/paper_bot.py").let { it.exists() && it.length() > 0L }
        val liveOk = File(appContext.filesDir, "bot_data/LIVE_ACCOUNT/live_bot.py").let { it.exists() && it.length() > 0L }
        val sharedOk = listOf("ai_regime_copilot.py", "dynamic_bot_runner.py", "radar_engine.py").all { fn ->
            File(appContext.filesDir, "bot_data/synced_modules/$fn").let { it.exists() && it.length() > 0L }
        }
        return if (paperOk && liveOk && sharedOk) {
            "All 5 AI & Bot codes synced (Paper & Live)"
        } else {
            "Ready to sync all 5 AI & Bot codes"
        }
    }

    fun getSharedModuleSyncStatus(fileName: String): String {
        val saved = prefs.getString("shared_mod_status_$fileName", "") ?: ""
        if (saved.isNotBlank()) return saved
        val diskFile = File(appContext.filesDir, "bot_data/synced_modules/$fileName")
        return if (diskFile.exists() && diskFile.length() > 0L) {
            val stamp = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault())
                .format(java.util.Date(diskFile.lastModified()))
            "$fileName • $stamp"
        } else {
            "App Bundled (Sync Ready)"
        }
    }

    suspend fun syncSingleSharedModuleFromGithub(
        fileName: String,
        branch: String,
        secretKey: String
    ): JSONObject = withContext(Dispatchers.IO) {
        if (!com.autonomous.aitrading.security.DeviceAccessManager.isGithubActivated(appContext)) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", "Using dummy code \u2022 enter your one-time GitHub activation password in Settings -> GitHub Settings.")
        }
        val sharedDir = File(appContext.filesDir, "bot_data/synced_modules").apply { mkdirs() }
        val res = PythonBotExecutor.syncGithubFile(
            appContext,
            sharedDir,
            FIXED_GITHUB_REPO_URL,
            branch.ifBlank { "main" },
            secretKey,
            fileName
        )
        if (res.optBoolean("ok", false)) {
            val savedFile = File(sharedDir, fileName)
            if (savedFile.exists() && savedFile.length() > 0L) {
                savedFile.copyTo(File(paperDir, fileName), overwrite = true)
                savedFile.copyTo(File(liveDir, fileName), overwrite = true)
            }
            val stamp = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
            val statusStr = "$fileName • $stamp"
            val fileSha = try {
                if (savedFile.exists() && savedFile.length() > 0L) PythonBotExecutor.computeGitBlobSha1(savedFile.readBytes()) else ""
            } catch (_: Throwable) { "" }
            val detectedSha = fileSha.ifBlank { prefs.getString("latest_blob_sha_$fileName", "") ?: "" }
            val ed = prefs.edit().putString("shared_mod_status_$fileName", statusStr)
            if (detectedSha.isNotBlank()) {
                ed.putString("latest_blob_sha_$fileName", detectedSha)
                ed.putString("synced_blob_sha_$fileName", detectedSha)
            }
            ed.apply()
            PythonBotExecutor.clearModuleCache(appContext)
            res.put("status_label", statusStr)
        }
        res
    }

    suspend fun syncPrivateGithub(
        mode: AccountMode,
        repoUrl: String,
        branch: String,
        secretKey: String
    ): JSONObject = syncAllFiveGithubModules(branch, secretKey)

    
    fun isForexPairSymbol(symbol: String): Boolean {
        val clean = symbol.replace("/", "").replace("-", "").replace("_", "").trim().uppercase()
        val forexLinear = setOf("EURUSDUSDT", "GBPUSDUSDT", "USDJPYUSDT", "AUDUSDUSDT", "USDCADUSDT", "XAUUSDT", "XAGUSDT", "XAUTUSDT")
        if (clean in forexLinear) return true
        val fxBases = setOf("EUR", "GBP", "JPY", "AUD", "NZD", "CAD", "CHF")
        return clean.length == 6 && clean.substring(0, 3) in fxBases && clean.substring(3, 6) in (fxBases + "USD")
    }

    private fun filterRadarByMarketToggles(
        mode: AccountMode,
        signals: List<com.autonomous.aitrading.model.MlSignalCandidateUi>
    ): List<com.autonomous.aitrading.model.MlSignalCandidateUi> {
        val cryptoOn = prefs.getBoolean("${mode.name}_crypto_enabled", true)
        val forexOn = prefs.getBoolean("${mode.name}_forex_enabled", false)
        return signals.filter { sig ->
            val isFx = isForexPairSymbol(sig.symbol)
            (isFx && forexOn) || (!isFx && cryptoOn)
        }
    }

    fun saveFullAccountConfig(mode: AccountMode, state: com.autonomous.aitrading.model.AccountState) {
        prefs.edit()
            .putInt("${mode.name}_leverage", state.leverage)
            .putInt("${mode.name}_max_pos", state.maxOpenPositions)
            .putString("${mode.name}_mtf_mode", state.mtfMode.name)
            .putBoolean("${mode.name}_btc_guard", state.btcMacroGuard)
            .putBoolean("${mode.name}_daily_loss_guard_enabled", state.dailyLossGuardEnabled)
            .putFloat("${mode.name}_max_daily_loss", state.maxDailyLossPct.toFloat())
            .putBoolean("${mode.name}_liquidity_filter", state.orderbookLiquidityFilter)
            .putBoolean("${mode.name}_crypto_enabled", state.cryptoEnabled)
            .putBoolean("${mode.name}_forex_enabled", state.forexEnabled)
            .putBoolean("market_crypto_${mode.name}", state.cryptoEnabled)
            .putBoolean("market_forex_${mode.name}", state.forexEnabled)
            .putInt("${mode.name}_auto_retrain_days", state.autoRetrainDays)
            .putBoolean("${mode.name}_live_orders_armed", state.liveOrdersArmed)
            .apply()
    }

    fun loadFullAccountConfig(mode: AccountMode, defaultState: com.autonomous.aitrading.model.AccountState): com.autonomous.aitrading.model.AccountState {
        val lev = prefs.getInt("${mode.name}_leverage", defaultState.leverage)
        val maxPos = prefs.getInt("${mode.name}_max_pos", defaultState.maxOpenPositions)
        val mtfName = prefs.getString("${mode.name}_mtf_mode", defaultState.mtfMode.name) ?: defaultState.mtfMode.name
        val mtf = try { com.autonomous.aitrading.model.MtfMode.valueOf(mtfName) } catch (_: Exception) { defaultState.mtfMode }
        val btcGuard = prefs.getBoolean("${mode.name}_btc_guard", defaultState.btcMacroGuard)
        val dailyLossEnabled = prefs.getBoolean("${mode.name}_daily_loss_guard_enabled", defaultState.dailyLossGuardEnabled)
        val maxDailyLoss = prefs.getFloat("${mode.name}_max_daily_loss", defaultState.maxDailyLossPct.toFloat()).toDouble()
        val liqFilter = prefs.getBoolean("${mode.name}_liquidity_filter", defaultState.orderbookLiquidityFilter)
        val cryptoEn = prefs.getBoolean("${mode.name}_crypto_enabled", defaultState.cryptoEnabled)
        val forexEn = prefs.getBoolean("${mode.name}_forex_enabled", defaultState.forexEnabled)
        val retrainDays = prefs.getInt("${mode.name}_auto_retrain_days", defaultState.autoRetrainDays)
        val liveArmed = prefs.getBoolean("${mode.name}_live_orders_armed", defaultState.liveOrdersArmed)

        return defaultState.copy(
            leverage = lev,
            maxOpenPositions = maxPos,
            mtfMode = mtf,
            dailyLossGuardEnabled = dailyLossEnabled,
            maxDailyLossPct = maxDailyLoss,
            btcMacroGuard = btcGuard,
            orderbookLiquidityFilter = liqFilter,
            cryptoEnabled = cryptoEn,
            forexEnabled = forexEn,
            autoRetrainDays = retrainDays,
            liveOrdersArmed = liveArmed
        )
    }

    fun saveGitHubConfig(mode: AccountMode, repoUrl: String, branch: String, secretKey: String, status: String) {
        prefs.edit()
            .putString("${mode.name}_gh_repo", FIXED_GITHUB_REPO_URL)
            .putString("${mode.name}_gh_branch", branch.ifBlank { "main" })
            .putString("${mode.name}_gh_secret", secretKey)
            .putString("${mode.name}_gh_status", status)
            .apply()
    }

    fun getGitHubConfig(mode: AccountMode): com.autonomous.aitrading.model.GitHubRepoConfigUi {
        val branch = prefs.getString("${mode.name}_gh_branch", "main") ?: "main"
        val secret = (prefs.getString("${mode.name}_gh_secret", "") ?: "").ifBlank { com.autonomous.aitrading.security.DeviceAccessManager.getSyncedGithubRepoKey(appContext) }
        val expectedFile = getExpectedBotFileName(mode)
        val botFile = File(if (mode == AccountMode.LIVE) liveDir else paperDir, expectedFile)
        val savedStatus = (prefs.getString("${mode.name}_gh_status", "") ?: "").replace(" \u2022 ", " \u2022 ")
        val status = if (savedStatus.startsWith(expectedFile) && savedStatus.contains("\u2022")) {
            savedStatus.also { formatted ->
                prefs.edit().putString("${mode.name}_gh_status", formatted).apply()
            }
        } else if (botFile.exists() && botFile.length() > 2000L) {
            val stamp = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault())
                .format(java.util.Date(botFile.lastModified()))
            "$expectedFile \u2022 $stamp".also { formatted ->
                prefs.edit().putString("${mode.name}_gh_status", formatted).apply()
            }
        } else if (savedStatus.isNotBlank()) {
            savedStatus
        } else {
            "Using dummy code \u2014 sync real codes via GitHub"
        }
        return com.autonomous.aitrading.model.GitHubRepoConfigUi(
            repoUrl = FIXED_GITHUB_REPO_URL,
            branch = branch,
            secretKey = secret,
            lastSyncedStatus = status
        )
    }

    fun markRepoSyncedLatest(mode: AccountMode) {
        val latestSha = prefs.getString("${mode.name}_latest_detected_sha", "") ?: ""
        if (latestSha.isNotBlank()) {
            prefs.edit().putString("${mode.name}_synced_repo_sha", latestSha).apply()
        }
    }

    suspend fun checkForFixedRepoUpdates(): List<AccountMode> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val outdatedModes = mutableListOf<AccountMode>()
        val outdatedFiles = mutableListOf<String>()
        val token = (prefs.getString("LIVE_gh_secret", "") ?: "")
            .ifBlank { prefs.getString("PAPER_gh_secret", "") ?: "" }
            .ifBlank { com.autonomous.aitrading.security.DeviceAccessManager.getSyncedGithubRepoKey(appContext) }
            .trim()
        val branch = (prefs.getString("LIVE_gh_branch", "main") ?: "main").trim().ifBlank { "main" }

        val allFiveFiles = listOf(
            "live_bot.py",
            "paper_bot.py",
            "ai_regime_copilot.py",
            "dynamic_bot_runner.py",
            "radar_engine.py"
        )

        for (fileName in allFiveFiles) {
            try {
                var detectedBlobSha = ""
                // Primary check: raw.githubusercontent.com with cache-buster (zero REST API rate-limit usage)
                try {
                    val rawUrl = java.net.URL("https://raw.githubusercontent.com/rebelpavan8941-ctrl/App/$branch/$fileName?t=${System.currentTimeMillis()}")
                    val rConn = (rawUrl.openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        useCaches = false
                        setRequestProperty("Accept", "text/plain")
                        setRequestProperty("User-Agent", "AutonomousAITrading-Android")
                        setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
                        setRequestProperty("Pragma", "no-cache")
                        if (token.isNotBlank() && !token.contains("?") && !token.contains("*")) {
                            val authScheme = if (token.startsWith("github_pat_")) "Bearer" else "token"
                            setRequestProperty("Authorization", "$authScheme $token")
                        }
                    }
                    if (rConn.responseCode in 200..299) {
                        val rawBytes = rConn.inputStream.use { it.readBytes() }
                        val preview = String(rawBytes, Charsets.UTF_8).trimStart()
                        if (preview.isNotEmpty() && !preview.startsWith("<!DOCTYPE") && !preview.startsWith("<html")) {
                            detectedBlobSha = PythonBotExecutor.computeGitBlobSha1(rawBytes)
                        }
                    }
                } catch (_: Exception) {}

                // Fallback check: GitHub Contents API if raw CDN was unreachable
                if (detectedBlobSha.isBlank()) {
                    val contentUrl = java.net.URL("https://api.github.com/repos/rebelpavan8941-ctrl/App/contents/$fileName?ref=$branch")
                    val cConn = (contentUrl.openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        useCaches = false
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("User-Agent", "AutonomousAITrading-Android")
                        setRequestProperty("Cache-Control", "no-cache")
                        if (token.isNotBlank() && !token.contains("?") && !token.contains("*")) {
                            val authScheme = if (token.startsWith("github_pat_")) "Bearer" else "token"
                            setRequestProperty("Authorization", "$authScheme $token")
                        }
                    }
                    if (cConn.responseCode in 200..299) {
                        val obj = org.json.JSONObject(cConn.inputStream.bufferedReader().use { it.readText() })
                        detectedBlobSha = obj.optString("sha", "")
                    }
                }

                if (detectedBlobSha.isNotBlank()) {
                    prefs.edit().putString("latest_blob_sha_$fileName", detectedBlobSha).apply()
                    if (fileName == "live_bot.py") {
                        prefs.edit().putString("LIVE_latest_detected_sha", detectedBlobSha).apply()
                    } else if (fileName == "paper_bot.py") {
                        prefs.edit().putString("PAPER_latest_detected_sha", detectedBlobSha).apply()
                    }

                    val activeShas = PythonBotExecutor.getActiveModuleBlobShas(appContext, fileName)
                    val storedSha = prefs.getString("synced_blob_sha_$fileName", "") ?: ""
                    val isUpToDate = (detectedBlobSha in activeShas) || (storedSha == detectedBlobSha && activeShas.isNotEmpty())

                    if (!isUpToDate) {
                        outdatedFiles.add(fileName)
                        when (fileName) {
                            "live_bot.py" -> if (AccountMode.LIVE !in outdatedModes) outdatedModes.add(AccountMode.LIVE)
                            "paper_bot.py" -> if (AccountMode.PAPER !in outdatedModes) outdatedModes.add(AccountMode.PAPER)
                            else -> {
                                if (AccountMode.LIVE !in outdatedModes) outdatedModes.add(AccountMode.LIVE)
                                if (AccountMode.PAPER !in outdatedModes) outdatedModes.add(AccountMode.PAPER)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        if (outdatedFiles.isNotEmpty()) {
            prefs.edit().putString("github_outdated_files_label", outdatedFiles.joinToString(", ")).apply()
        } else {
            prefs.edit().remove("github_outdated_files_label").apply()
        }
        outdatedModes
    }

    fun onNetworkInterfaceChanged() {
        try {
            if (!com.chaquo.python.Python.isStarted()) return
            val py = com.chaquo.python.Python.getInstance()
            try { PythonBotExecutor.getSyncedOrBundledModule(appContext, "dynamic_bot_runner").callAttr("reset_network_pools", true) } catch (_: Throwable) {}
            try { PythonBotExecutor.getSyncedOrBundledModule(appContext, "radar_engine").callAttr("reset_network_pools") } catch (_: Throwable) {}
        } catch (_: Throwable) {}
    }

    private fun isTransientNetworkSwitchError(message: String): Boolean {
        val m = message.lowercase()
        val isNetErr = m.contains("errno 101") ||
            m.contains("network is unreachable") ||
            m.contains("newconnectionerror") ||
            m.contains("nameresolutionerror") ||
            m.contains("temporary failure in name resolution") ||
            m.contains("connection aborted") ||
            m.contains("remotedisconnected") ||
            (m.contains("max retries exceeded") && m.contains("by"))
        if (!isNetErr) return false
        val sinceSwitchMs = System.currentTimeMillis() - com.autonomous.aitrading.service.BotForegroundService.lastNetworkSwitchMs
        return sinceSwitchMs in 0..15000L
    }

    fun queueDeferredError(mode: AccountMode, source: String, message: String) {
        if (message.contains("_tmp_live_") && message.contains("No such file or directory")) {
            return
        }
        if (isTransientNetworkSwitchError(message)) {
            onNetworkInterfaceChanged()
            android.util.Log.w("AutonomousAITrading", "Suppressed transient network-handover error [$source]: $message")
            return
        }
        prefs.edit()
            .putString("deferred_err_mode", mode.name)
            .putString("deferred_err_source", source)
            .putString("deferred_err_msg", message)
            .apply()
    }

    fun consumeDeferredError(): Triple<AccountMode, String, String>? {
        val msg = prefs.getString("deferred_err_msg", null) ?: return null
        val modeStr = prefs.getString("deferred_err_mode", AccountMode.PAPER.name) ?: AccountMode.PAPER.name
        val source = prefs.getString("deferred_err_source", "System") ?: "System"
        prefs.edit()
            .remove("deferred_err_mode")
            .remove("deferred_err_source")
            .remove("deferred_err_msg")
            .apply()
        val mode = try { AccountMode.valueOf(modeStr) } catch (_: Exception) { AccountMode.PAPER }
        return Triple(mode, source, msg)
    }

    fun importMasterModelFromJson(
        mode: AccountMode,
        rawJson: String,
        displayFileName: String
    ): JSONObject {
        return try {
            val root = JSONObject(rawJson)
            modelsDir.mkdirs()

            // Save in isolated mode-specific folder (ml_models/PAPER/ and ml_models/LIVE/) + master path
            val modeModelDir = File(modelsDir, mode.name).apply { mkdirs() }
            File(modeModelDir, "UNIFIED_PORTFOLIO_MASTER.json").writeText(rawJson)
            if (mode == AccountMode.LIVE) {
                File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json").writeText(rawJson)
            }

            val extractedCoins = linkedSetOf<String>()
            val coinStatsArray = JSONArray()
            var hasNetPnlField = false
            var totalModelNetPnl = 0.0

            if (root.has("net_pnl") || root.has("total_net_pnl") || root.has("coins_net_pnl")) {
                hasNetPnlField = true
                totalModelNetPnl = root.optDouble("net_pnl",
                    root.optDouble("total_net_pnl", root.optDouble("coins_net_pnl", 0.0))
                )
            }

            // Primary container in UNIFIED_PORTFOLIO_MASTER.json is "portfolio" (fallback to "coins", "models", "assets")
            val portfolioObj = root.optJSONObject("portfolio")
                ?: root.optJSONObject("coins")
                ?: root.optJSONObject("assets")

            val reservedKeys = setOf(
                "version", "exported_at", "created_at", "updated_at", "timestamp",
                "features", "metadata", "summary", "config", "portfolio", "coins", "models", "assets", "symbols",
                "net_pnl", "total_net_pnl", "coins_net_pnl"
            )

            val targetMap = portfolioObj ?: root
            val keys = targetMap.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                if (portfolioObj == null && rawKey.lowercase() in reservedKeys) continue

                val normSym = rawKey.trim().uppercase().let { k ->
                    if (!k.contains("/") && k.endsWith("USDT") && k.length > 4) {
                        k.removeSuffix("USDT") + "/USDT"
                    } else k
                }
                val entryObj = targetMap.optJSONObject(rawKey)
                val cfgObj = entryObj?.optJSONObject("config")

                if (entryObj != null || normSym.contains("/")) {
                    extractedCoins.add(normSym)

                    val metricsObj = entryObj?.optJSONObject("metrics")
                        ?: entryObj?.optJSONObject("stats")
                        ?: entryObj?.optJSONObject("backtest")
                        ?: cfgObj?.optJSONObject("metrics")
                        ?: cfgObj?.optJSONObject("stats")

                    fun extractPct(vararg objs: JSONObject?): Double? {
                        val keysToCheck = listOf("win_rate_pct", "accuracy_pct", "win_rate", "accuracy", "val_accuracy", "test_accuracy", "oos_win_rate")
                        for (o in objs) {
                            if (o == null) continue
                            for (k in keysToCheck) {
                                if (o.has(k)) {
                                    val v = o.optDouble(k, Double.NaN)
                                    if (!v.isNaN() && v > 0.0) return if (v <= 1.0) v * 100.0 else v
                                }
                            }
                        }
                        return null
                    }

                    fun extractPnl(vararg objs: JSONObject?): Double? {
                        val pnlKeys = listOf("net_pnl", "net_pnl_usdt", "total_net_pnl", "coins_net_pnl", "total_pnl", "profit_usdt", "backtest_pnl", "pnl")
                        for (o in objs) {
                            if (o == null) continue
                            for (k in pnlKeys) {
                                if (o.has(k)) {
                                    val v = o.optDouble(k, Double.NaN)
                                    if (!v.isNaN()) return v
                                }
                            }
                        }
                        return null
                    }

                    val wr = extractPct(entryObj, cfgObj, metricsObj, root) ?: 0.0

                    val pf = (entryObj?.optDouble("profit_factor", Double.NaN)?.takeIf { !it.isNaN() }
                        ?: cfgObj?.optDouble("profit_factor", Double.NaN)?.takeIf { !it.isNaN() }
                        ?: metricsObj?.optDouble("profit_factor", Double.NaN)?.takeIf { !it.isNaN() }
                        ?: entryObj?.optDouble("pf", Double.NaN)?.takeIf { !it.isNaN() }
                        ?: 0.0)

                    val coinPnlVal = extractPnl(entryObj, cfgObj, metricsObj) ?: Double.NaN
                    if (!coinPnlVal.isNaN()) {
                        hasNetPnlField = true
                    }
                    if (!coinPnlVal.isNaN()) {
                        totalModelNetPnl += coinPnlVal
                    }

                    val detectedStrategy = cfgObj?.optString("strategy", "")?.takeIf { it.isNotBlank() }
                        ?: entryObj?.optString("strategy", "")?.takeIf { it.isNotBlank() }
                        ?: when {
                            cfgObj?.optBoolean("is_xrp_momentum", false) == true -> "XRP Momentum + XGBoost (1H)"
                            cfgObj?.optBoolean("is_donchian", false) == true -> "Donchian Breakout + XGBoost (1H)"
                            else -> "XGBoost Multi-Feature Alpha (1H)"
                        }

                    coinStatsArray.put(
                        JSONObject()
                            .put("symbol", normSym)
                            .put("strategy", detectedStrategy)
                            .put("win_rate_pct", Math.round(wr * 10.0) / 10.0)
                            .put("profit_factor", Math.round(pf * 100.0) / 100.0)
                            .put("has_net_pnl", !coinPnlVal.isNaN())
                            .put("net_pnl", if (coinPnlVal.isNaN()) 0.0 else coinPnlVal)
                    )
                }
            }

            if (extractedCoins.isEmpty()) {
                return JSONObject()
                    .put("ok", false)
                    .put("error", "No coins found inside portfolio block of $displayFileName")
            }

            val versionTag = root.optString("version", "").ifBlank {
                displayFileName.substringBeforeLast(".").ifBlank { "UNIFIED_MASTER" }
            }
            val modelLabel = "$versionTag (${extractedCoins.size} Coins)"

            prefs.edit()
                .putString("${mode.name}_imported_model_tag", modelLabel)
                .putString("${mode.name}_imported_model_coins", JSONArray(extractedCoins.toList()).toString())
                .putString("${mode.name}_imported_model_stats", coinStatsArray.toString())
                .putBoolean("${mode.name}_imported_model_has_pnl", hasNetPnlField)
                .putFloat("${mode.name}_imported_model_net_pnl", totalModelNetPnl.toFloat())
                .apply()

            JSONObject()
                .put("ok", true)
                .put("model_tag", modelLabel)
                .put("coins", JSONArray(extractedCoins.toList()))
                .put("stats", coinStatsArray)
                .put("has_net_pnl", hasNetPnlField)
                .put("net_pnl", totalModelNetPnl)
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("error", "Invalid ML model JSON (${e.message ?: "parse error"})")
        }
    }

    fun getImportedModelTag(mode: AccountMode): String? =
        prefs.getString("${mode.name}_imported_model_tag", null)?.takeIf { it.isNotBlank() }

    fun getImportedModelCoins(mode: AccountMode): List<String> {
        val raw = prefs.getString("${mode.name}_imported_model_coins", null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            } catch (_: Exception) {
            }
        }
        // Fallback: parse directly from disk file if present
        val diskFile = File(File(modelsDir, mode.name), "UNIFIED_PORTFOLIO_MASTER.json").takeIf { it.exists() }
            ?: File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json").takeIf { it.exists() && mode == AccountMode.LIVE }
        if (diskFile != null) {
            val res = importMasterModelFromJson(mode, diskFile.readText(), diskFile.name)
            if (res.optBoolean("ok", false)) {
                val arr = res.optJSONArray("coins") ?: JSONArray()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }
        }
        return emptyList()
    }

    fun getModelRiskPerTradePct(mode: AccountMode): Double {
        val diskFile = File(File(modelsDir, mode.name), "UNIFIED_PORTFOLIO_MASTER.json").takeIf { it.exists() }
            ?: File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json").takeIf { it.exists() }
        if (diskFile != null) {
            try {
                val root = JSONObject(diskFile.readText(Charsets.UTF_8))
                if (root.has("risk_per_trade_pct")) {
                    val topRisk = root.optDouble("risk_per_trade_pct", 0.0)
                    if (topRisk > 0.0) return topRisk
                }
                val portfolio = root.optJSONObject("portfolio")
                if (portfolio != null) {
                    val keys = portfolio.keys()
                    if (keys.hasNext()) {
                        val firstCoin = portfolio.optJSONObject(keys.next())
                        val cfg = firstCoin?.optJSONObject("config")
                        val r = cfg?.optDouble("risk_per_trade_pct", 0.0) ?: 0.0
                        if (r > 0.0) return r
                    }
                }
            } catch (_: Exception) {}
        }
        return 1.5
    }

    fun getImportedModelStats(mode: AccountMode): JSONArray {
        val raw = prefs.getString("${mode.name}_imported_model_stats", null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    fun getImportedModelNetPnl(mode: AccountMode): Double? {
        if (!prefs.getBoolean("${mode.name}_imported_model_has_pnl", false)) return null
        return prefs.getFloat("${mode.name}_imported_model_net_pnl", 0f).toDouble()
    }

    fun saveLiveReportsResetTimestamp(epochMs: Long, period: String = "Overall") {
        val normPeriod = period.trim().lowercase()
        val resetsFile = java.io.File(appContext.filesDir, "bot_data/LIVE_ACCOUNT/report_resets.json")
        resetsFile.parentFile?.mkdirs()
        val obj = try {
            if (resetsFile.exists()) org.json.JSONObject(resetsFile.readText(Charsets.UTF_8)) else org.json.JSONObject()
        } catch (_: Throwable) {
            org.json.JSONObject()
        }

        val ed = prefs.edit()
        when (normPeriod) {
            "weekly" -> {
                ed.putLong("live_reports_weekly_reset_ms", epochMs)
                obj.put("weekly_reset_ms", epochMs)
            }
            "monthly" -> {
                ed.putLong("live_reports_monthly_reset_ms", epochMs)
                obj.put("monthly_reset_ms", epochMs)
            }
            "yearly" -> {
                ed.putLong("live_reports_yearly_reset_ms", epochMs)
                obj.put("yearly_reset_ms", epochMs)
            }
            else -> {
                ed.putLong("live_reports_reset_epoch_ms", epochMs)
                ed.putLong("live_reports_weekly_reset_ms", epochMs)
                ed.putLong("live_reports_monthly_reset_ms", epochMs)
                ed.putLong("live_reports_yearly_reset_ms", epochMs)
                obj.put("overall_reset_ms", epochMs)
                obj.put("weekly_reset_ms", epochMs)
                obj.put("monthly_reset_ms", epochMs)
                obj.put("yearly_reset_ms", epochMs)
                val legacyFile = java.io.File(appContext.filesDir, "bot_data/LIVE_ACCOUNT/reports_reset_ts.txt")
                legacyFile.writeText(epochMs.toString())
            }
        }
        ed.apply()
        resetsFile.writeText(obj.toString(2), Charsets.UTF_8)

        try {
            appContext.getSharedPreferences("autonomous_reports_cache", android.content.Context.MODE_PRIVATE)
                .edit()
                .remove("cached_live_period_summaries")
                .remove("cached_live_closed_summary")
                .apply()
        } catch (_: Throwable) {}
    }

    fun getPeriodResetTimestampsMs(): Map<String, Long> {
        val istZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        val cal = java.util.Calendar.getInstance(istZone)

        val weekCal = (cal.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            val dow = get(java.util.Calendar.DAY_OF_WEEK)
            val daysSinceMon = if (dow == java.util.Calendar.SUNDAY) 6 else (dow - java.util.Calendar.MONDAY)
            add(java.util.Calendar.DAY_OF_MONTH, -daysSinceMon)
        }
        val monthCal = (cal.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val yearCal = (cal.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.MONTH, java.util.Calendar.JANUARY)
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }

        val mOverall = prefs.getLong("live_reports_reset_epoch_ms", 0L)
        val mWeek = prefs.getLong("live_reports_weekly_reset_ms", 0L)
        val mMonth = prefs.getLong("live_reports_monthly_reset_ms", 0L)
        val mYear = prefs.getLong("live_reports_yearly_reset_ms", 0L)

        return mapOf(
            "Weekly" to maxOf(weekCal.timeInMillis, mWeek, mOverall),
            "Monthly" to maxOf(monthCal.timeInMillis, mMonth, mOverall),
            "Yearly" to maxOf(yearCal.timeInMillis, mYear, mOverall),
            "Overall" to mOverall
        )
    }

    private fun computeCompletedPeriodSnapshotText(startMs: Long, endMs: Long): String {
        return try {
            val histFile = java.io.File(appContext.filesDir, "bot_data/LIVE_ACCOUNT/live_reports_history.json")
            if (!histFile.exists()) return "Closing Snapshot: 0 closed trades in the completed period."
            val root = org.json.JSONObject(histFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("trades") ?: return "Closing Snapshot: 0 closed trades in the completed period."
            var trades = 0
            var wins = 0
            var netPnl = 0.0
            val coinCounts = linkedMapOf<String, Int>()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                if (t.optBoolean("virtual", false)) continue
                val ts = t.optLong("closed_at_ms", 0L)
                if (ts <= 0L || ts < startMs || ts >= endMs) continue
                val pnl = t.optDouble("net_pnl", 0.0)
                val sym = t.optString("symbol", "")
                trades++
                if (pnl >= 0.0) wins++
                netPnl += pnl
                if (sym.isNotBlank()) coinCounts[sym] = (coinCounts[sym] ?: 0) + 1
            }
            if (trades == 0) {
                "Closing Snapshot: 0 closed trades in the completed period."
            } else {
                val wr = (wins * 100.0) / trades
                val topCoins = coinCounts.entries.joinToString(", ") { "${it.key} (${it.value})" }
                "Closing Snapshot: $trades closed trades \u2022 Net PnL ${String.format(java.util.Locale.US, "%+.4f", netPnl)} USDT \u2022 Win Rate ${String.format(java.util.Locale.US, "%.1f", wr)}%\nCoins Traded: $topCoins"
            }
        } catch (_: Throwable) {
            "Closing Snapshot: Period completed and archived to Overall."
        }
    }

    fun checkAndApplyScheduledIstReportResets(currentAttributions: List<com.autonomous.aitrading.model.CoinAttributionUi> = emptyList()): Pair<String, String>? {
        return try {
            val istZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
            val cal = java.util.Calendar.getInstance(istZone)
            val nowMs = System.currentTimeMillis()

            // Sunday night 12:00 AM IST (= Monday 00:00:00 IST)
            val weekCal = (cal.clone() as java.util.Calendar).apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
                val dow = get(java.util.Calendar.DAY_OF_WEEK)
                val daysSinceMon = if (dow == java.util.Calendar.SUNDAY) 6 else (dow - java.util.Calendar.MONDAY)
                add(java.util.Calendar.DAY_OF_MONTH, -daysSinceMon)
            }
            val weekBoundaryMs = weekCal.timeInMillis
            val prevWeekBoundaryMs = weekBoundaryMs - 7L * 24L * 60L * 60L * 1000L
            val weekTag = java.text.SimpleDateFormat("yyyy-'W'ww", java.util.Locale.US).apply { timeZone = istZone }.format(weekCal.time)

            // Month end last day night 12:00 AM IST (= 1st of new month 00:00:00 IST)
            val monthCal = (cal.clone() as java.util.Calendar).apply {
                set(java.util.Calendar.DAY_OF_MONTH, 1)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val monthBoundaryMs = monthCal.timeInMillis
            val prevMonthBoundaryMs = (monthCal.clone() as java.util.Calendar).apply {
                add(java.util.Calendar.MONTH, -1)
            }.timeInMillis
            val monthTag = java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).apply { timeZone = istZone }.format(monthCal.time)

            // Year end Dec 31 night 12:00 AM IST (= Jan 1 of new year 00:00:00 IST)
            val yearCal = (cal.clone() as java.util.Calendar).apply {
                set(java.util.Calendar.MONTH, java.util.Calendar.JANUARY)
                set(java.util.Calendar.DAY_OF_MONTH, 1)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val yearBoundaryMs = yearCal.timeInMillis
            val prevYearBoundaryMs = (yearCal.clone() as java.util.Calendar).apply {
                add(java.util.Calendar.YEAR, -1)
            }.timeInMillis
            val yearTag = java.text.SimpleDateFormat("yyyy", java.util.Locale.US).apply { timeZone = istZone }.format(yearCal.time)

            val triggered = mutableListOf<Triple<String, Long, Long>>()
            val lastWeekTag = prefs.getString("ist_report_last_week_tag", "") ?: ""
            val lastMonthTag = prefs.getString("ist_report_last_month_tag", "") ?: ""
            val lastYearTag = prefs.getString("ist_report_last_year_tag", "") ?: ""

            if (lastWeekTag.isNotEmpty() && lastWeekTag != weekTag && nowMs >= weekBoundaryMs) {
                triggered.add(Triple("Weekly Report Auto-Reset (Sunday Night 12:00 AM IST)", prevWeekBoundaryMs, weekBoundaryMs))
                saveLiveReportsResetTimestamp(weekBoundaryMs, "Weekly")
            }
            if (lastMonthTag.isNotEmpty() && lastMonthTag != monthTag && nowMs >= monthBoundaryMs) {
                triggered.add(Triple("Monthly Report Auto-Reset (Month End 12:00 AM IST)", prevMonthBoundaryMs, monthBoundaryMs))
                saveLiveReportsResetTimestamp(monthBoundaryMs, "Monthly")
            }
            if (lastYearTag.isNotEmpty() && lastYearTag != yearTag && nowMs >= yearBoundaryMs) {
                triggered.add(Triple("Yearly Report Auto-Reset (Dec 31 Night 12:00 AM IST)", prevYearBoundaryMs, yearBoundaryMs))
                saveLiveReportsResetTimestamp(yearBoundaryMs, "Yearly")
            }

            prefs.edit()
                .putString("ist_report_last_week_tag", weekTag)
                .putString("ist_report_last_month_tag", monthTag)
                .putString("ist_report_last_year_tag", yearTag)
                .apply()

            if (triggered.isNotEmpty()) {
                val earliestPrevStart = triggered.minOf { it.second }
                val latestBoundary = triggered.maxOf { it.third }
                val snapshotText = computeCompletedPeriodSnapshotText(earliestPrevStart, latestBoundary)
                val body = triggered.joinToString("\n? ", prefix = "? ") { it.first } +
                    "\n\nYour period report & per-coin list have been reset to 0 for the new IST cycle (Overall lifetime history preserved).\n\n$snapshotText"
                val title = if (triggered.size > 1) "Scheduled IST Reports Auto-Reset" else triggered.first().first
                prefs.edit()
                    .putString("pending_report_reset_popup_title", title)
                    .putString("pending_report_reset_popup_body", body)
                    .apply()
                try {
                    com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                        context = appContext,
                        notifId = 9942,
                        title = title,
                        body = snapshotText
                    )
                } catch (_: Throwable) {}
            }

            val pTitle = prefs.getString("pending_report_reset_popup_title", "") ?: ""
            val pBody = prefs.getString("pending_report_reset_popup_body", "") ?: ""
            if (pTitle.isNotBlank() && pBody.isNotBlank()) (pTitle to pBody) else null
        } catch (_: Throwable) {
            null
        }
    }

    fun consumePendingReportResetPopup() {
        prefs.edit()
            .remove("pending_report_reset_popup_title")
            .remove("pending_report_reset_popup_body")
            .apply()
    }

    fun getLiveReportsResetTimestamp(): Long {
        return prefs.getLong("live_reports_reset_epoch_ms", 0L)
    }

    private val _liveRadarCandidatesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<com.autonomous.aitrading.model.MlSignalCandidateUi>>(emptyList())
    val liveRadarCandidatesFlow: kotlinx.coroutines.flow.StateFlow<List<com.autonomous.aitrading.model.MlSignalCandidateUi>> = _liveRadarCandidatesFlow

    private val _liveModelCoinsFlow = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val liveModelCoinsFlow: kotlinx.coroutines.flow.StateFlow<List<String>> = _liveModelCoinsFlow

    private val _liveModelVersionFlow = kotlinx.coroutines.flow.MutableStateFlow("NONE (0 Coins)")
    val liveModelVersionFlow: kotlinx.coroutines.flow.StateFlow<String> = _liveModelVersionFlow

    private fun isInProgressCopilotStatus(txt: String): Boolean {
        return txt.contains("running", ignoreCase = true) ||
            txt.contains("training Paper ML", ignoreCase = true) ||
            txt.contains("Scanning & training", ignoreCase = true) ||
            txt.contains("Executing synced GitHub", ignoreCase = true)
    }

    private val _aiCopilotStatusFlow = kotlinx.coroutines.flow.MutableStateFlow(
        run {
            val saved = prefs.getString("ai_copilot_status_text", "AI Copilot active — monitors 0-coin Live model, 4H schedule & trend changes.")
                ?: "AI Copilot active"
            if (isInProgressCopilotStatus(saved)) {
                val recovered = "AI Copilot active — ready (tap Run Agentic AI Now to train)"
                prefs.edit().putString("ai_copilot_status_text", recovered).apply()
                recovered
            } else {
                saved
            }
        }
    )
    val aiCopilotStatusFlow: kotlinx.coroutines.flow.StateFlow<String> = _aiCopilotStatusFlow

    private val _aiCopilotReasonFlow = kotlinx.coroutines.flow.MutableStateFlow(
        prefs.getString("ai_copilot_reason_text", "") ?: ""
    )
    val aiCopilotReasonFlow: kotlinx.coroutines.flow.StateFlow<String> = _aiCopilotReasonFlow

    fun updateAiCopilotUiState(status: String, reason: String) {
        _aiCopilotStatusFlow.value = status
        _aiCopilotReasonFlow.value = reason
        prefs.edit()
            .putString("ai_copilot_status_text", status)
            .putString("ai_copilot_reason_text", reason)
            .apply()
    }

    private val aiCopilotRunningLock = java.util.concurrent.atomic.AtomicBoolean(false)
    private val aiCopilotLockStartedMs = java.util.concurrent.atomic.AtomicLong(0L)

    fun triggerAiCopilotNow(customReason: String = "Manual or automatic AI Copilot check triggered.") {
        val nowMs = System.currentTimeMillis()
        val prevStart = aiCopilotLockStartedMs.get()
        if (aiCopilotRunningLock.get() && prevStart > 0L && (nowMs - prevStart) > 12 * 60_000L) {
            aiCopilotRunningLock.set(false)
        }
        if (!aiCopilotRunningLock.compareAndSet(false, true)) {
            return
        }
        aiCopilotLockStartedMs.set(nowMs)
        cancelPaperTrainingRequested.set(false)
        try { java.io.File(appContext.filesDir, "bot_data/PAPER/cancel_training.flag").delete() } catch (_: Exception) {}

        updateAiCopilotUiState(
            "AI Copilot running — scanning Bybit markets & training Paper ML...",
            customReason
        )
        try {
            com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                context = appContext,
                notifId = 9998,
                title = "AI Copilot Started Auto-Selection & Training",
                body = customReason
            )
        } catch (_: Throwable) {}

        bridgeScope.launch {
            try {
                val summary = kotlinx.coroutines.withTimeout(12 * 60_000L) {
                    runAutonomousAiCopilot(AccountMode.PAPER, force = true)
                }
                if (!summary.isNullOrBlank()) {
                    try {
                        com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                            context = appContext,
                            notifId = 9997,
                            title = "AI Copilot Completed & Synced Live Model",
                            body = summary
                        )
                    } catch (_: Throwable) {}
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                updateAiCopilotUiState(
                    "AI Copilot active — timed out after 12m (tap Run to retry)",
                    "Network or Bybit API took too long; lock released safely."
                )
            } catch (t: Throwable) {
                updateAiCopilotUiState(
                    "AI Copilot error: ${t.message ?: "Retry pending"}",
                    "Tap Run Agentic AI Now to retry."
                )
            } finally {
                aiCopilotRunningLock.set(false)
                aiCopilotLockStartedMs.set(0L)
                val curTxt = _aiCopilotStatusFlow.value
                if (isInProgressCopilotStatus(curTxt)) {
                    updateAiCopilotUiState(
                        "AI Copilot active — ready (${_liveModelCoinsFlow.value.size} Live coins)",
                        _aiCopilotReasonFlow.value
                    )
                }
            }
        }
    }

    private val aiMonitorStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun refreshLiveRadarForCoins(coins: List<String>) = withContext(Dispatchers.IO) {
        if (coins.isEmpty()) {
            _liveRadarCandidatesFlow.value = emptyList()
            return@withContext
        }
        val liveMaster = File(File(modelsDir, AccountMode.LIVE.name), "UNIFIED_PORTFOLIO_MASTER.json")
        val portObj = if (liveMaster.exists()) {
            try { JSONObject(liveMaster.readText(Charsets.UTF_8)).optJSONObject("portfolio") ?: JSONObject() } catch (_: Throwable) { JSONObject() }
        } else JSONObject()

        if (_liveRadarCandidatesFlow.value.isEmpty()) {
            _liveRadarCandidatesFlow.value = coins.map { rawSym ->
                val norm = rawSym.trim().uppercase().let {
                    if (!it.contains("/") && it.endsWith("USDT")) "${it.dropLast(4)}/USDT" else it
                }
                com.autonomous.aitrading.model.MlSignalCandidateUi(
                    symbol = norm,
                    direction = "SCANNING",
                    confidencePct = 50,
                    mtfAligned = true
                )
            }
        }
        try {
            val py = com.chaquo.python.Python.getInstance()
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "dynamic_bot_runner")
            modelsDir.mkdirs()
            val liveDir = File(appContext.filesDir, "bot_data/LIVE_ACCOUNT").apply { mkdirs() }.absolutePath
            val rawOut = mod.callAttr(
                "compute_live_radar_json",
                liveDir,
                modelsDir.absolutePath,
                "Mainnet",
                true,
                true
            ).toString()
            val obj = JSONObject(rawOut)
            val sigArr = obj.optJSONArray("signals")
            if (sigArr != null && sigArr.length() > 0) {
                updateLiveRadarFromSignals(sigArr)
                try {
                    com.autonomous.aitrading.service.BotForegroundService.markScannedNow()
                } catch (_: Throwable) {}
                return@withContext
            }
        } catch (_: Throwable) {}
        try {
            com.autonomous.aitrading.service.BotForegroundService.markScannedNow()
        } catch (_: Throwable) {}
    }

    fun updateLiveRadarFromSignals(sigArray: org.json.JSONArray?) {
        if (sigArray == null || sigArray.length() == 0) return
        val liveList = mutableListOf<com.autonomous.aitrading.model.MlSignalCandidateUi>()
        for (i in 0 until sigArray.length()) {
            val s = sigArray.optJSONObject(i) ?: continue
            val sym = s.optString("symbol").trim()
            if (sym.isBlank()) continue
            liveList.add(
                com.autonomous.aitrading.model.MlSignalCandidateUi(
                    symbol = sym,
                    direction = s.optString("direction").ifBlank { s.optString("side", "LONG") },
                    confidencePct = if (s.optInt("confidence_pct", 0) > 0) s.optInt("confidence_pct") else s.optInt("conviction_pct", 50),
                    mtfAligned = if (s.has("mtf_aligned")) s.optBoolean("mtf_aligned") else s.optBoolean("aligned_4h", false)
                )
            )
        }
        if (liveList.isNotEmpty()) {
            _liveRadarCandidatesFlow.value = liveList
        }
    }

    private fun runSelfLearningAndCodeUpgradeAudit() {
        try {
            val py = com.chaquo.python.Python.getInstance()
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
            val paperDir = File(appContext.filesDir, "bot_data/PAPER").apply { mkdirs() }.absolutePath
            val liveDir = File(appContext.filesDir, "bot_data/LIVE_ACCOUNT").apply { mkdirs() }.absolutePath
            val resetEpoch = prefs.getLong("live_reports_reset_epoch_ms", 0L)
            val rawOut = mod.callAttr(
                "audit_bot_codes_for_upgrades",
                paperDir,
                liveDir,
                modelsDir.absolutePath,
                resetEpoch
            ).toString()
            val obj = JSONObject(rawOut)
            val upgrades = obj.optJSONArray("new_upgrades")
            if (upgrades != null) {
                for (i in 0 until upgrades.length()) {
                    val adviceMsg = upgrades.optString(i).trim()
                    if (adviceMsg.isNotEmpty()) {
                        appendBotActivityLog(adviceMsg)
                    }
                }
            }
        } catch (_: Throwable) {}
    }
    private fun appendBotActivityLog(msg: String) {
        try {
            val logPrefs = appContext.getSharedPreferences("autonomous_bot_prefs", android.content.Context.MODE_PRIVATE)
            if (!logPrefs.getBoolean("bot_logs_enabled", true)) return
            val stFile = File(appContext.filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
            val st = if (stFile.exists()) JSONObject(stFile.readText(Charsets.UTF_8)) else JSONObject()
            val arr = st.optJSONArray("last_bot_logs") ?: JSONArray()
            val stamp = java.text.SimpleDateFormat("HH:mm:ss 'UTC'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(java.util.Date())
            arr.put("[$stamp] $msg")
            val trimmed = JSONArray()
            val startIdx = (arr.length() - 60).coerceAtLeast(0)
            for (i in startIdx until arr.length()) trimmed.put(arr.get(i))
            st.put("last_bot_logs", trimmed)
            writeJsonAtomically(stFile, st.toString(2))
        } catch (_: Throwable) {}
    }
    fun isGeminiShadowCompareEnabled(): Boolean =
        prefs.getBoolean("gemini_shadow_compare_enabled", false)

    fun setGeminiShadowCompareEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("gemini_shadow_compare_enabled", enabled).apply()
        syncShadowConfigToDisk()
    }

    fun syncShadowConfigToDisk() {
        try {
            val payload = JSONObject()
                .put("gemini_shadow_enabled", isGeminiShadowCompareEnabled())
                .put("gemini_api_key", getGeminiApiKey())
                .toString()
            listOf("bot_data/LIVE_ACCOUNT", "bot_data/PAPER").forEach { rel ->
                val dir = File(appContext.filesDir, rel).apply { mkdirs() }
                File(dir, "ai_shadow_config.json").writeText(payload, Charsets.UTF_8)
            }
        } catch (_: Throwable) {}
    }

    fun getGeminiApiKey(): String {
        val enc = try { encryptedPrefs.getString("gemini_ai_studio_api_key", null) } catch (_: Exception) { null }
        if (!enc.isNullOrBlank()) {
            if (prefs.contains("gemini_ai_studio_api_key")) {
                prefs.edit().remove("gemini_ai_studio_api_key").apply()
            }
            return enc
        }
        val legacy = prefs.getString("gemini_ai_studio_api_key", "") ?: ""
        if (legacy.isNotBlank()) {
            try {
                encryptedPrefs.edit().putString("gemini_ai_studio_api_key", legacy).apply()
                prefs.edit().remove("gemini_ai_studio_api_key").apply()
            } catch (_: Exception) {}
        }
        return legacy
    }

    fun saveGeminiApiKey(key: String) {
        val clean = key.trim()
        encryptedPrefs.edit().putString("gemini_ai_studio_api_key", clean).apply()
        prefs.edit()
            .remove("gemini_ai_studio_api_key")
            .putBoolean("gemini_missing_notice_shown", false)
            .apply()
        syncShadowConfigToDisk()
    }

    fun getGeminiDiscoveryStatus(): String =
        prefs.getString("gemini_discovery_last_status", "Using 35 built-in strategies (Add free Gemini key to invent & test new web strategies)") ?: ""

    fun triggerGeminiStrategyDiscoveryNow(onComplete: (String) -> Unit = {}) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val status = runDailyGeminiStrategyDiscovery(force = true)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onComplete(status)
            }
        }
    }

    private fun currentIstDateString(): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        return fmt.format(java.util.Date())
    }

    private fun runDailyGeminiStrategyDiscovery(force: Boolean = false): String {
        val apiKey = getGeminiApiKey().trim()
        val nowMs = System.currentTimeMillis()
        val todayIst = currentIstDateString()
        val lastIstDate = prefs.getString("gemini_discovery_last_ist_date", "") ?: ""

        // Automatically run once every day at/after 12:00 AM IST (Asia/Kolkata)
        if (!force && todayIst == lastIstDate) {
            return getGeminiDiscoveryStatus()
        }

        if (apiKey.isBlank()) {
            val notice = "Gemini API key is missing — AI Copilot will use the 35 built-in strategies."
            prefs.edit()
                .putString("gemini_discovery_last_status", notice)
                .putString("gemini_discovery_last_ist_date", todayIst)
                .putLong("gemini_discovery_last_epoch_ms", nowMs)
                .apply()
            if (force || !prefs.getBoolean("gemini_missing_notice_shown", false)) {
                prefs.edit().putBoolean("gemini_missing_notice_shown", true).apply()
                queueDeferredError(AccountMode.PAPER, "AI Copilot Strategy Engine", notice)
            }
            return notice
        }

        return try {
            val py = com.chaquo.python.Python.getInstance()
            val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
            val paperDir = File(appContext.filesDir, "bot_data/PAPER").apply { mkdirs() }.absolutePath
            val liveDir = File(appContext.filesDir, "bot_data/LIVE_ACCOUNT").apply { mkdirs() }.absolutePath
            val rawOut = mod.callAttr(
                "discover_and_sync_gemini_strategies",
                apiKey,
                paperDir,
                liveDir
            ).toString()
            val obj = JSONObject(rawOut)
            val ok = obj.optBoolean("ok", false)
            var msg = obj.optString("message", "AI Copilot using 35 built-in strategies.")
            prefs.edit()
                .putString("gemini_discovery_last_status", msg)
                .apply {
                    if (ok) putString("gemini_discovery_last_ist_date", todayIst)
                }
                .putLong("gemini_discovery_last_epoch_ms", nowMs)
                .apply()
            appendBotActivityLog("[GEMINI STRATEGY DISCOVERY] $msg")

            if (!ok) {
                if (force || !prefs.getBoolean("gemini_missing_notice_shown", false)) {
                    prefs.edit().putBoolean("gemini_missing_notice_shown", true).apply()
                    queueDeferredError(AccountMode.PAPER, "AI Copilot Strategy Engine", msg)
                }
            } else {
                // Immediately test new Gemini strategies across coins with multi-parameter sweeps & auto-fix winners
                try {
                    val cfgFile = File(paperDir, "paper_runtime_config.json")
                    val rCfg = if (cfgFile.exists()) JSONObject(cfgFile.readText(Charsets.UTF_8)) else JSONObject()
                    val coinsArr = rCfg.optJSONArray("coins") ?: JSONArray(listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT", "LINK/USDT"))
                    val coinsList = mutableListOf<String>()
                    for (i in 0 until coinsArr.length()) {
                        val c = coinsArr.optString(i).trim()
                        if (c.isNotEmpty()) coinsList.add(c)
                    }
                    val pyListCoins = py.builtins.callAttr("list")
                    coinsList.forEach { pyListCoins.callAttr("append", it) }

                    val pyListStrats = py.builtins.callAttr("list")
                    pyListStrats.callAttr("append", "xgb_mtf_v2")

                    val sysMod = py.getModule("sys")
                    val pyPath = sysMod["path"]
                    pyPath?.callAttr("insert", 0, paperDir)
                    val paperMod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "paper_bot")
                    val trainer = paperMod.callAttr("PaperStrategyTrainerAndTester", paperDir, modelsDir.absolutePath)
                    trainer.callAttr(
                        "train_and_evaluate_paper_coins",
                        pyListCoins,
                        pyListStrats,
                        null,
                        rCfg.optInt("leverage", 10),
                        10000.0,
                        rCfg.optBoolean("crypto_enabled", true),
                        rCfg.optBoolean("forex_enabled", false)
                    )

                    val adoptedFile = File(paperDir, "ai_adopted_strategies.json")
                    if (adoptedFile.exists()) {
                        val aObj = JSONObject(adoptedFile.readText(Charsets.UTF_8)).optJSONObject("strategies")
                        val countAdopted = aObj?.length() ?: 0
                        msg = "12 AM IST Gemini Discovery: Tested on ${coinsList.size} coins -> $countAdopted profitable strategies fixed & saved!"
                        prefs.edit().putString("gemini_discovery_last_status", msg).apply()
                        val refreshedAfterGemini = loadPaperStrategies(emptyList()).map { st ->
                            if (isAiAutomationEnabled()) st.copy(enabledInPaper = true, usedInMlTraining = true) else st
                        }
                        if (refreshedAfterGemini.isNotEmpty()) savePaperStrategies(refreshedAfterGemini)
                        try {
                            com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                                context = appContext,
                                notifId = 9995,
                                title = "AI Copilot: New Gemini Strategy Tested & Saved",
                                body = msg
                            )
                        } catch (_: Throwable) {}
                    }
                } catch (_: Throwable) {}
            }
            msg
        } catch (_: Throwable) {
            val fallbackMsg = "Gemini API unavailable — AI Copilot will use the 35 built-in strategies."
            prefs.edit()
                .putString("gemini_discovery_last_status", fallbackMsg)
                .apply()
            fallbackMsg
        }
    }
    fun bootstrapAiCopilotIfNeeded() {
        if (!aiMonitorStarted.compareAndSet(false, true)) return
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            syncLiveModelPrefsFromDisk(allowFallbackFromPaper = false)
            refreshLiveRadarForCoins(_liveModelCoinsFlow.value)
            while (true) {
                try {
                    if (isAiAutomationEnabled()) {
                        syncLiveModelPrefsFromDisk(allowFallbackFromPaper = false)
                        if (_liveModelCoinsFlow.value.isEmpty()) {
                            triggerAiCopilotNow("Live ML model has 0 coins — AI auto-selecting coins, training Paper ML & promoting best coins.")
                        } else {
                            val summary = runAutonomousAiCopilot(AccountMode.PAPER, force = false)
                            if (!summary.isNullOrBlank()) {
                                try {
                                    com.autonomous.aitrading.service.BotForegroundService.sendAlertNotification(
                                        context = appContext,
                                        notifId = 9997,
                                        title = "AI Copilot Scheduled / Trend Update",
                                        body = summary
                                    )
                                } catch (_: Throwable) {}
                            }
                        }
                        refreshLiveRadarForCoins(_liveModelCoinsFlow.value)
                    }
                    runDailyGeminiStrategyDiscovery(force = false)
                    runSelfLearningAndCodeUpgradeAudit()
                    try {
                        val py = com.chaquo.python.Python.getInstance()
                        val mod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")
                        mod.callAttr(
                            "cleanup_storage_and_artifacts",
                            paperDir,
                            liveDir.absolutePath,
                            modelsDir.absolutePath
                        )
                    } catch (_: Throwable) {}
                } catch (_: Throwable) {}
                kotlinx.coroutines.delay(30 * 60_000L)
            }
        }
    }

    private val _aiAutomationEnabledFlow = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("ai_copilot_auto_mode", true))
    val aiAutomationEnabledFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _aiAutomationEnabledFlow

    private val _paperStrategiesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<com.autonomous.aitrading.model.StrategyItemUi>>(emptyList())
    val paperStrategiesFlow: kotlinx.coroutines.flow.StateFlow<List<com.autonomous.aitrading.model.StrategyItemUi>> = _paperStrategiesFlow

    fun isAiAutomationEnabled(): Boolean = _aiAutomationEnabledFlow.value

    fun setAiAutomationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("ai_copilot_auto_mode", enabled).apply(); _aiAutomationEnabledFlow.value = enabled
        if (enabled) {
            val allActive = loadPaperStrategies(emptyList()).map { st ->
                st.copy(enabledInPaper = true, usedInMlTraining = true)
            }
            if (allActive.isNotEmpty()) {
                savePaperStrategies(allActive)
            }
            triggerAiCopilotNow("AI Copilot enabled — auto-selecting coins & strategies, training Paper ML & syncing Live.")
        } else {
            updateAiCopilotUiState(
                "AI Copilot paused (Manual Mode active)",
                "Manual control active: you pick coins, strategies, training & Live promotions."
            )
        }
    }

    private fun syncLiveModelPrefsFromDisk(allowFallbackFromPaper: Boolean = false) {
        val liveDirFile = File(modelsDir, AccountMode.LIVE.name).apply { mkdirs() }
        val liveMaster = File(liveDirFile, "UNIFIED_PORTFOLIO_MASTER.json")
        val rootMaster = File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json")
        val paperMaster = File(File(modelsDir, AccountMode.PAPER.name), "UNIFIED_PORTFOLIO_MASTER.json")

        val sourceFile = when {
            liveMaster.exists() && liveMaster.length() > 0L -> liveMaster
            rootMaster.exists() && rootMaster.length() > 0L -> rootMaster
            allowFallbackFromPaper && paperMaster.exists() && paperMaster.length() > 0L -> paperMaster
            else -> null
        }

        if (sourceFile == null) {
            _liveModelCoinsFlow.value = emptyList()
            _liveModelVersionFlow.value = "NONE (0 Coins)"
            return
        }

        try {
            val raw = sourceFile.readText(Charsets.UTF_8)
            val root = JSONObject(raw)
            val port = root.optJSONObject("portfolio") ?: JSONObject()
            val coins = mutableListOf<String>()
            var sumPnl = 0.0
            val keys = port.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                coins.add(k)
                val obj = port.optJSONObject(k)
                if (obj != null) {
                    sumPnl += obj.optDouble("net_pnl_usdt", obj.optDouble("net_pnl", 0.0))
                }
            }
            val tag = if (coins.isNotEmpty()) root.optString("version", "LIVE_PORTFOLIO_${coins.size}C") else "NONE (0 Coins)"
            writeJsonAtomically(liveMaster, root.toString())
            writeJsonAtomically(rootMaster, root.toString())
            prefs.edit()
                .putString("${AccountMode.LIVE.name}_imported_model_coins", JSONArray(coins).toString())
                .putString("${AccountMode.LIVE.name}_imported_model_tag", tag)
                .putFloat("${AccountMode.LIVE.name}_imported_model_net_pnl", sumPnl.toFloat())
                .apply()
            _liveModelCoinsFlow.value = coins
            _liveModelVersionFlow.value = tag
        } catch (_: Throwable) {}
    }

    private fun mergePromotedCoinsIntoLiveNonDestructive(symbolsToPromote: List<String>): List<String> {
        if (symbolsToPromote.isEmpty()) return emptyList()
        val paperMaster = File(File(modelsDir, AccountMode.PAPER.name), "UNIFIED_PORTFOLIO_MASTER.json")
        if (!paperMaster.exists() || paperMaster.length() == 0L) return emptyList()

        val liveDirFile = File(modelsDir, AccountMode.LIVE.name).apply { mkdirs() }
        val liveMaster = File(liveDirFile, "UNIFIED_PORTFOLIO_MASTER.json")
        val rootMaster = File(modelsDir, "UNIFIED_PORTFOLIO_MASTER.json")

        val paperRoot = JSONObject(paperMaster.readText(Charsets.UTF_8))
        val paperPort = paperRoot.optJSONObject("portfolio") ?: return emptyList()

        val liveRoot = if (liveMaster.exists() && liveMaster.length() > 0L) {
            try { JSONObject(liveMaster.readText(Charsets.UTF_8)) } catch (_: Throwable) { JSONObject() }
        } else {
            JSONObject()
        }
        val livePort = liveRoot.optJSONObject("portfolio") ?: JSONObject().also { liveRoot.put("portfolio", it) }

        fun scoreCoinJson(obj: JSONObject): Double {
            val pnl = obj.optDouble("net_pnl_usdt", obj.optDouble("net_pnl", 0.0))
            val pf = obj.optDouble("profit_factor", 0.0)
            val wr = obj.optDouble("win_rate_pct", 0.0)
            return (pnl * 0.4) + (pf * 20.0) + (wr * 0.5)
        }

        val mergedNow = mutableListOf<String>()
        for (rawSym in symbolsToPromote) {
            val norm = rawSym.trim().uppercase().let {
                if (!it.contains("/") && it.endsWith("USDT")) "${it.dropLast(4)}/USDT" else it
            }
            val compact = norm.replace("/", "")
            val coinObj = paperPort.optJSONObject(norm) ?: paperPort.optJSONObject(compact) ?: continue
            val existingLiveObj = livePort.optJSONObject(norm) ?: livePort.optJSONObject(compact)

            if (existingLiveObj == null) {
                // Brand new coin -> add to Live without touching existing coins
                livePort.remove(compact)
                livePort.put(norm, JSONObject(coinObj.toString()))
                mergedNow.add("$norm (New)")
            } else {
                // Already in Live -> replace config ONLY if new Paper model beats existing Live score
                val newScore = scoreCoinJson(coinObj)
                val oldScore = scoreCoinJson(existingLiveObj)
                if (newScore > oldScore) {
                    livePort.remove(compact)
                    livePort.put(norm, JSONObject(coinObj.toString()))
                    mergedNow.add("$norm (Upgraded)")
                }
            }
        }

        if (mergedNow.isNotEmpty()) {
            val allKeys = mutableListOf<String>()
            var sumPnl = 0.0
            var sumWr = 0.0
            val it = livePort.keys()
            while (it.hasNext()) {
                val k = it.next()
                allKeys.add(k)
                val obj = livePort.optJSONObject(k)
                if (obj != null) {
                    sumPnl += obj.optDouble("net_pnl_usdt", obj.optDouble("net_pnl", 0.0))
                    sumWr += obj.optDouble("win_rate_pct", 0.0)
                }
            }
            liveRoot.put("version", "LIVE_PORTFOLIO_${allKeys.size}C")
            liveRoot.put("features", paperRoot.optJSONArray("features") ?: JSONArray())
            liveRoot.put("total_net_pnl", Math.round(sumPnl * 100.0) / 100.0)
            liveRoot.put("model_accuracy_pct", if (allKeys.isNotEmpty()) Math.round((sumWr / allKeys.size) * 100.0) / 100.0 else 0.0)
            liveRoot.put("exported_at", System.currentTimeMillis() / 1000L)

            writeJsonAtomically(liveMaster, liveRoot.toString())
            writeJsonAtomically(rootMaster, liveRoot.toString())
            syncLiveModelPrefsFromDisk(allowFallbackFromPaper = false)
        }
        return mergedNow
    }

    suspend fun runAutonomousAiCopilot(mode: AccountMode, force: Boolean = false): String? = withContext(Dispatchers.IO) {
        if (!isAiAutomationEnabled()) {
            return@withContext null
        }

        syncLiveModelPrefsFromDisk(allowFallbackFromPaper = false)
        val nowMs = System.currentTimeMillis()
        val notes = mutableListOf<String>()

        try {
            if (!com.chaquo.python.Python.isStarted()) {
                com.chaquo.python.Python.start(com.chaquo.python.android.AndroidPlatform(appContext))
            }
            val py = com.chaquo.python.Python.getInstance()
            val copilotMod = PythonBotExecutor.getSyncedOrBundledModule(appContext, "ai_regime_copilot")

            // 1. Audit existing Live coins & auto-remove underperforming coins
            val currentLiveCoins = _liveModelCoinsFlow.value
            if (currentLiveCoins.isNotEmpty()) {
                val auditJson = JSONObject(copilotMod.callAttr("audit_live_coins", JSONArray(currentLiveCoins).toString()).toString())
                val removeArr = auditJson.optJSONArray("remove") ?: JSONArray()
                val removedReasons = mutableListOf<String>()
                for (i in 0 until removeArr.length()) {
                    val item = removeArr.optJSONObject(i) ?: continue
                    val sym = item.optString("symbol").takeIf { it.isNotBlank() } ?: continue
                    val rsn = item.optString("reason", "Weak market conditions")
                    removeCoinFromLiveMaster(sym)
                    removedReasons.add("$sym ($rsn)")
                }
                if (removedReasons.isNotEmpty()) {
                    notes.add("Removed weak Live coins: ${removedReasons.joinToString("; ")}")
                }
            }

            // 1B. Agentic AI Supervisor (Observe -> Reason -> Decide -> Act)
            try {
                val pDirStr = File(appContext.filesDir, "bot_data/${AccountMode.PAPER.name}").apply { mkdirs() }.absolutePath
                val lDirStr = File(appContext.filesDir, "bot_data/${AccountMode.LIVE.name}").apply { mkdirs() }.absolutePath
                val agentCfg = JSONObject().apply {
                    put("mtf_mode", prefs.getString("${AccountMode.LIVE.name}_mtf_mode", "STRICT") ?: "STRICT")
                    put("btc_macro_guard", prefs.getBoolean("${AccountMode.LIVE.name}_btc_guard", true))
                    put("max_open_positions", prefs.getInt("${AccountMode.LIVE.name}_max_pos", 1))
                    put("risk_per_trade_pct", prefs.getFloat("${AccountMode.LIVE.name}_risk_per_trade", 1.25f).toDouble())
                }
                val agentRaw = copilotMod.callAttr(
                    "run_agentic_ai_supervisor",
                    getGeminiApiKey(),
                    pDirStr,
                    lDirStr,
                    modelsDir.absolutePath,
                    agentCfg.toString(),
                    force
                ).toString()
                val agentObj = JSONObject(agentRaw)
                if (agentObj.optBoolean("ok", false) && !agentObj.optBoolean("skipped", false)) {
                    val agAction = agentObj.optString("action", "HOLD_AND_MONITOR")
                    val agReason = agentObj.optString("reasoning", "")
                    val agMtf = agentObj.optString("mtf_mode", "STRICT")
                    val agMaxPos = agentObj.optInt("max_open_positions", 1).coerceIn(1, 2)
                    val agRisk = agentObj.optDouble("risk_per_trade_pct", 1.25).coerceIn(0.75, 2.0)
                    prefs.edit()
                        .putString("${AccountMode.LIVE.name}_mtf_mode", agMtf)
                        .putInt("${AccountMode.LIVE.name}_max_pos", agMaxPos)
                        .putFloat("${AccountMode.LIVE.name}_risk_per_trade", agRisk.toFloat())
                        .apply()
                    val remArr = agentObj.optJSONArray("remove_coins") ?: JSONArray()
                    for (idx in 0 until remArr.length()) {
                        val remSym = remArr.optString(idx).trim()
                        if (remSym.isNotBlank()) removeCoinFromLiveMaster(remSym)
                    }
                    if (agReason.isNotBlank()) {
                        notes.add("Agentic AI ($agAction): $agReason")
                    }
                }
            } catch (_: Throwable) {}

            // 2. Evaluate BTC 4H regime & detect trend changes
            val curCfg = JSONObject().apply {
                put("mtf_mode", prefs.getString("${AccountMode.LIVE.name}_mtf_mode", "STRICT") ?: "STRICT")
                put("btc_macro_guard", prefs.getBoolean("${AccountMode.LIVE.name}_btc_guard", true))
                put("max_open_positions", prefs.getInt("${AccountMode.LIVE.name}_max_pos", 2))
                put("risk_per_trade_pct", prefs.getFloat("${AccountMode.LIVE.name}_risk_per_trade", 1.5f).toDouble())
            }
            val stateDir = File(appContext.filesDir, "bot_data/${AccountMode.LIVE.name}").apply { mkdirs() }.absolutePath
            val res = JSONObject(copilotMod.callAttr("evaluate_and_tune_parameters", AccountMode.LIVE.name, curCfg.toString(), stateDir).toString())
            val newFingerprint = res.optString("fingerprint", "UNKNOWN")
            val prevFingerprint = prefs.getString("ai_copilot_last_regime_fp", "") ?: ""
            val trendChanged = newFingerprint != "UNKNOWN" && prevFingerprint.isNotEmpty() && newFingerprint != prevFingerprint
            if (newFingerprint != "UNKNOWN") {
                prefs.edit().putString("ai_copilot_last_regime_fp", newFingerprint).apply()
            }

            if (res.optBoolean("changed", false)) {
                val newMtf = res.optString("mtf_mode", "STRICT")
                val newGuard = res.optBoolean("btc_macro_guard", true)
                val newMaxPos = res.optInt("max_open_positions", 2).coerceIn(1, 3)
                val newRisk = res.optDouble("risk_per_trade_pct", 1.5).coerceIn(0.5, 2.5)
                prefs.edit()
                    .putString("${AccountMode.LIVE.name}_mtf_mode", newMtf)
                    .putBoolean("${AccountMode.LIVE.name}_btc_guard", newGuard)
                    .putInt("${AccountMode.LIVE.name}_max_pos", newMaxPos)
                    .putFloat("${AccountMode.LIVE.name}_risk_per_trade", newRisk.toFloat())
                    .apply()
                notes.add(res.optString("summary", "Updated Live regime parameters."))
            }

            // 3. Auto-select coins & strategies, train Paper ML & merge best coins into Live when:
            //    (a) Live ML model has 0 coins, OR
            //    (b) 4 hours elapsed since last AI training cycle, OR
            //    (c) Market trend/regime flipped, OR
            //    (d) User manually tapped Run AI Copilot
            val liveEmpty = _liveModelCoinsFlow.value.isEmpty()
            val lastCycleMs = prefs.getLong("ai_copilot_4h_cycle_ms", 0L)
            val fourHoursElapsed = (nowMs - lastCycleMs) >= 4 * 60 * 60_000L

            if (force || liveEmpty || fourHoursElapsed || trendChanged) {
                prefs.edit().putLong("ai_copilot_4h_cycle_ms", nowMs).apply()
                val triggerLabel = when {
                    liveEmpty -> "Live ML model had 0 coins"
                    trendChanged -> "Market trend changed ($prevFingerprint -> $newFingerprint)"
                    fourHoursElapsed -> "Scheduled 4-hour AI optimization"
                    else -> "AI Copilot run triggered"
                }

                val curCoins = JSONArray(loadPaperCoins(emptyList())).toString()
                val cryptoOn = prefs.getBoolean("PAPER_crypto_enabled", true); val forexOn = prefs.getBoolean("PAPER_forex_enabled", false); val planJson = JSONObject(copilotMod.callAttr("plan_daily_ai_portfolio", curCoins, 7, cryptoOn, forexOn).toString())
                if (planJson.optBoolean("ok", false)) {
                    val coinsArr = planJson.optJSONArray("coins") ?: JSONArray()
                    val pickedCoins = (0 until coinsArr.length()).mapNotNull { coinsArr.optString(it).takeIf { s -> s.isNotBlank() } }
                    if (pickedCoins.isNotEmpty()) {
                        savePaperCoins(pickedCoins)
                    }
                    val stratsArr = planJson.optJSONArray("strategies") ?: JSONArray()
                    val pickedStratIds = (0 until stratsArr.length()).mapNotNull { stratsArr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
                    val currentCatalog = loadPaperStrategies(emptyList())
                    if (currentCatalog.isNotEmpty()) {
                        val rankMap = pickedStratIds.withIndex().associate { (idx, sid) -> sid to idx }
                        val updatedStrats = currentCatalog
                            .sortedBy { rankMap[it.id] ?: (rankMap.size + 100) }
                            .map { st ->
                                st.copy(enabledInPaper = true, usedInMlTraining = true)
                            }
                        savePaperStrategies(updatedStrats)
                    }

                    val reasonText = planJson.optString("reason", "AI selected coins & strategies.")
                    val coinReasonsObj = planJson.optJSONObject("coin_reasons") ?: JSONObject()
                    val perCoinDetail = pickedCoins.joinToString("; ") { sym ->
                        "$sym (${coinReasonsObj.optString(sym, "Regime aligned")})"
                    }
                    updateAiCopilotUiState(
                        "AI training Paper ML ($triggerLabel)...",
                        "$reasonText Selected: $perCoinDetail"
                    )

                    val savedStratsMap = loadPaperStrategies(emptyList()).associateBy { it.id }
                    val allIds = (pickedStratIds + savedStratsMap.keys).ifEmpty { setOf("xgb_mtf_v2", "xrp_donchian_breakout") }
                    val stratObjs = allIds.map { sid ->
                        savedStratsMap[sid]?.copy(enabledInPaper = true, usedInMlTraining = true)
                            ?: com.autonomous.aitrading.model.StrategyItemUi(
                                id = sid,
                                name = sid.replace("_", " ").uppercase(),
                                timeframe = "1H",
                                description = "AI Copilot evaluated strategy",
                                winRatePct = 60.0,
                                enabledInPaper = true,
                                activeInLiveTrading = false,
                                usedInMlTraining = true
                            )
                    }

                    val comps = trainPaperModelAndCompare(
                        pickedCoins.ifEmpty { listOf("BTC/USDT", "ETH/USDT", "SOL/USDT") },
                        stratObjs,
                        loadPersistedComparisons(),
                        onProgress = { step ->
                            updateAiCopilotUiState("AI Copilot: $step", reasonText)
                        }
                    )

                    // Trigger the results popup automatically with trained Paper comparisons
                    completedTrainingResultsFlow.value = null; kotlinx.coroutines.delay(50L); completedTrainingResultsFlow.value = comps

                    val compArr = JSONArray().apply {
                        comps.forEach { c ->
                            put(JSONObject().apply {
                                put("symbol", c.symbol)
                                put("paper_win_rate_pct", c.paperWinRatePct)
                                put("paper_profit_factor", c.paperProfitFactor)
                                put("paper_net_pnl", c.paperNetPnlUsdt)
                                put("paper_trades", c.paperTrades)
                            })
                        }
                    }
                    val rankJson = JSONObject(copilotMod.callAttr("rank_coins_for_live_promotion", compArr.toString(), 5).toString())
                    val promoArr = rankJson.optJSONArray("promote_coins") ?: JSONArray()
                    val recommended = (0 until promoArr.length()).mapNotNull { promoArr.optString(it).takeIf { s -> s.isNotBlank() } }

                    val outcomeNote = if (recommended.isNotEmpty()) {
                        "[$triggerLabel] $reasonText Paper vs Live ready \u2022 recommended for your approval: ${recommended.joinToString(", ")}."
                    } else {
                        "[$triggerLabel] $reasonText Trained Paper ML model \u2022 review Paper vs Live comparison."
                    }
                    notes.add(outcomeNote)
                    updateAiCopilotUiState(
                        "AI synced Live ML (${_liveModelCoinsFlow.value.size} active coins)",
                        "$outcomeNote Coin reasons: $perCoinDetail"
                    )
                } else {
                    updateAiCopilotUiState(
                        "AI Copilot active — ready (${_liveModelCoinsFlow.value.size} active coins)",
                        planJson.optString("reason", "Portfolio scan completed; no retraining needed.")
                    )
                }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            updateAiCopilotUiState(
                "AI Copilot error: ${t.message ?: "Retry pending"}",
                "Check network connectivity."
            )
        }

        if (notes.isNotEmpty()) {
            val combined = notes.joinToString(" | ")
            appendDiagnosticLog(AccountMode.LIVE, "AI Copilot Auto-Pilot", combined)
            return@withContext combined
        }
        return@withContext null
    }

    private fun appendDiagnosticLog(mode: AccountMode, source: String, message: String) {
        try {
            val logFile = File(appContext.filesDir, "bot_data/${mode.name}/ai_copilot_history.json")
            logFile.parentFile?.mkdirs()
            val arr = if (logFile.exists()) JSONArray(logFile.readText()) else JSONArray()
            arr.put(JSONObject().apply {
                put("ts", System.currentTimeMillis())
                put("source", source)
                put("message", message)
            })
            while (arr.length() > 30) arr.remove(0)
            logFile.writeText(arr.toString())
        } catch (_: Throwable) {}
    }

    private fun writeJsonAtomically(targetFile: java.io.File, rawJson: String) {
        val parsed = org.json.JSONObject(rawJson)
        targetFile.parentFile?.mkdirs()
        val tmpFile = java.io.File(targetFile.parentFile, "${targetFile.name}.tmp.${Thread.currentThread().id}_${java.util.UUID.randomUUID().toString().take(8)}")
        tmpFile.writeText(parsed.toString(), Charsets.UTF_8)
        if (targetFile.exists()) targetFile.delete()
        tmpFile.renameTo(targetFile)
    }

    fun savePaperCoins(coins: List<String>) {
        prefs.edit().putString("PAPER_persisted_coins", JSONArray(coins).toString()).apply()
    }

    fun loadPaperCoins(defaultCoins: List<String>): List<String> {
        val raw = prefs.getString("PAPER_persisted_coins", null) ?: return defaultCoins
        return try {
            val arr = JSONArray(raw)
            val list = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            list.ifEmpty { defaultCoins }
        } catch (_: Exception) {
            defaultCoins
        }
    }



    fun savePaperStrategies(strategies: List<com.autonomous.aitrading.model.StrategyItemUi>) {
        val arr = JSONArray()
        strategies.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("timeframe", s.timeframe)
                    .put("description", s.description)
                    .put("winRatePct", s.winRatePct)
                    .put("enabledInPaper", s.enabledInPaper)
                    .put("activeInLiveTrading", s.activeInLiveTrading)
                    .put("usedInMlTraining", s.usedInMlTraining)
                    .put("isGeminiAdded", s.isGeminiAdded)
            )
        }
        prefs.edit().putString("PAPER_persisted_strategies", arr.toString()).apply()
        _paperStrategiesFlow.value = strategies
    }


    private fun loadGeminiDiscoveredStrategyItems(): List<com.autonomous.aitrading.model.StrategyItemUi> {
        val out = mutableListOf<com.autonomous.aitrading.model.StrategyItemUi>()
        val seen = mutableSetOf<String>()
        listOf("ai_adopted_strategies.json", "ai_discovered_strategies.json").forEach { fname ->
            try {
                val f = File(appContext.filesDir, "bot_data/PAPER/$fname")
                if (f.exists()) {
                    val root = JSONObject(f.readText(Charsets.UTF_8))
                    val strats = root.optJSONObject("strategies") ?: JSONObject()
                    val keys = strats.keys()
                    while (keys.hasNext()) {
                        val sid = keys.next()
                        if (seen.add(sid)) {
                            val obj = strats.optJSONObject(sid) ?: JSONObject()
                            val rawName = obj.optString("name", sid).removePrefix("[Gemini AI] ").trim()
                            val tfArr = obj.optJSONArray("timeframes")
                            val tfFromArr = if (tfArr != null && tfArr.length() > 0) {
                                (0 until tfArr.length()).mapNotNull { idx ->
                                    tfArr.optString(idx).takeIf { it.isNotBlank() }?.uppercase()
                                }.joinToString(" + ")
                            } else ""
                            val tf = tfFromArr.ifBlank { obj.optString("timeframe", "1H").uppercase() }
                            val desc = obj.optString("description", "Gemini web-researched regime strategy auto-wired for Paper testing.")
                            out.add(
                                com.autonomous.aitrading.model.StrategyItemUi(
                                    id = sid,
                                    name = rawName.ifBlank { sid },
                                    timeframe = tf,
                                    description = desc,
                                    enabledInPaper = true,
                                    activeInLiveTrading = true,
                                    usedInMlTraining = true,
                                    winRatePct = 0.0,
                                    isGeminiAdded = true
                                )
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        return out
    }

    private fun parseStrategiesFromSyncedPaperBot(): List<Triple<String, String, String>> {
        return try {
            val f = File(appContext.filesDir, "bot_data/PAPER/paper_bot.py")
            if (!f.exists()) return emptyList()
            val text = f.readText(Charsets.UTF_8)
            val blockMatch = Regex("STRATEGY_CATALOG_META\\s*=\\s*\\{(.*?)\\n\\}", RegexOption.DOT_MATCHES_ALL).find(text)
                ?: return emptyList()
            val entryRegex = Regex("\"([a-z0-9_]+)\"\\s*:\\s*\\{\\s*\"name\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"timeframes\"\\s*:\\s*\\[([^\\]]+)\\]")
            entryRegex.findAll(blockMatch.groupValues[1]).map { m ->
                val sid = m.groupValues[1]
                val sname = m.groupValues[2]
                val tfList = Regex("\"([^\"]+)\"").findAll(m.groupValues[3])
                    .map { it.groupValues[1].uppercase() }
                    .toList()
                val tfLabel = if (tfList.isNotEmpty()) tfList.joinToString(" + ") else "1H"
                Triple(sid, sname, tfLabel)
            }.toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun fallbackCodeStrategyCatalog(): List<Triple<String, String, String>> =
        listOf(
            Triple("xgb_mtf_v2", "XGBoost 1H/4H Momentum Classifier", "1H"),
            Triple("trendline_retest_pro", "Swing-Pivot Trendline Retest & Rejection", "1H"),
            Triple("xrp_donchian_breakout", "Donchian Breakout + Supertrend", "1H"),
            Triple("donchian_turtle_v2", "Donchian Channel Trend Breakout", "4H"),
            Triple("btc_vol_surge_adx", "Volume Surge & ADX Momentum", "1H"),
            Triple("supertrend_adx_filter", "Supertrend + ADX Regime Filter", "1H"),
            Triple("bnb_ob_imbalance", "Orderbook Imbalance & Spread Gate", "1H"),
            Triple("link_bb_expansion", "Bollinger Band Width Expansion", "1H"),
            Triple("bb_keltner_squeeze", "TTM Volatility Squeeze Release", "1H"),
            Triple("eth_rsi_stoch_reversal", "Stoch-RSI Mean Reversion", "1H"),
            Triple("stoch_rsi_trend_dip", "Stochastic RSI Oversold Trend Dip", "30M"),
            Triple("sol_ema_ribbon_atr", "Triple EMA Ribbon & ATR Trail", "1H"),
            Triple("ema_ribbon_pullback", "EMA 21/55 Dynamic Trend Pullback", "1H"),
            Triple("ada_macd_hist_accel", "MACD Histogram Acceleration", "1H"),
            Triple("macd_hist_zero_cross", "MACD Histogram Impulse + Zero Cross", "1H"),
            Triple("doge_supertrend_scalp", "Supertrend Volatility Scalp", "15M"),
            Triple("avax_fib_ml_confluence", "Fibonacci ML Confluence", "1H"),
            Triple("near_vwap_profile", "Session VWAP Deviation Bounce", "1H"),
            Triple("vwap_reclaim_pro", "Anchored VWAP Session Reclaim", "15M"),
            Triple("cvd_orderflow_div", "CVD Orderflow & Delta Absorption", "15M"),
            Triple("funding_arb_mom", "Funding Rate Squeeze & OI Surge", "1H"),
            Triple("ict_fvg_retest", "Smart Money FVG + Orderblock Retest", "1H"),
            Triple("liq_sweep_reversal", "Swing High/Low Liquidity Sweep", "30M"),
            Triple("volume_profile_poc", "Volume Profile POC & VAH/VAL Bounce", "1H"),
            Triple("ichimoku_cloud_mtf", "Ichimoku Kumo Twist + TK Cross", "1H"),
            Triple("london_ny_orb", "London / NY Session Opening Range Breakout", "15M"),
            Triple("parabolic_sar_trail", "Parabolic SAR + Chaikin Money Flow", "1H"),
            Triple("anchored_vwap_reclaim_v3", "Anchored VWAP Session Reclaim Pro", "1H"),
            Triple("ict_liquidity_sweep_ob", "ICT Liquidity Sweep & Orderblock Retest", "1H"),
            Triple("connors_rsi2_trend_pullback", "RSI-2 Trend Pullback & EMA200 Filter", "1H"),
            Triple("keltner_ttm_squeeze_pro", "TTM Bollinger-Keltner Volatility Squeeze", "1H"),
            Triple("cvd_orderflow_absorption", "CVD Orderflow & Volume Surge Absorption", "15M"),
            Triple("g2_range_box_rejection", "Range Box Boundary Rejection (5m/15m Chop)", "5M"),
            Triple("g2_keltner_snapback", "Keltner Channel Mean Reversion (5m/15m Chop)", "5M"),
            Triple("g2_bb_rsi_exhaustion", "BB Extreme + RSI Exhaustion Fade (5m/15m Chop)", "5M")
        )

    fun loadPaperStrategies(defaultStrategies: List<com.autonomous.aitrading.model.StrategyItemUi>): List<com.autonomous.aitrading.model.StrategyItemUi> {
        val codeSpecs = parseStrategiesFromSyncedPaperBot().ifEmpty { fallbackCodeStrategyCatalog() }
        val codeIds = codeSpecs.map { it.first }.toSet()
        val gemItems = loadGeminiDiscoveredStrategyItems()
        val gemById = gemItems.associateBy { it.id }
        val persistedById = loadBasePaperStrategies(defaultStrategies).associateBy { it.id }
        val defaultById = defaultStrategies.associateBy { it.id }

        val aiAuto = isAiAutomationEnabled()
        val codeItems = codeSpecs.map { (sid, codeName, codeTf) ->
            val saved = persistedById[sid]
            val def = defaultById[sid]
            val isGem = gemById.containsKey(sid) || (saved?.isGeminiAdded == true)
            com.autonomous.aitrading.model.StrategyItemUi(
                id = sid,
                name = saved?.name?.removePrefix("[Gemini AI] ")?.trim()?.ifBlank { codeName } ?: codeName,
                timeframe = codeTf.ifBlank { saved?.timeframe ?: "1H" },
                description = saved?.description?.ifBlank { def?.description ?: "Strategy defined in synced bot engine." }
                    ?: (def?.description ?: "Strategy defined in synced bot engine."),
                enabledInPaper = if (aiAuto) true else (saved?.enabledInPaper ?: true),
                activeInLiveTrading = saved?.activeInLiveTrading ?: (def?.activeInLiveTrading ?: false),
                usedInMlTraining = if (aiAuto) true else (saved?.usedInMlTraining ?: true),
                winRatePct = saved?.winRatePct ?: (def?.winRatePct ?: 60.0),
                underperformingReason = saved?.underperformingReason,
                isGeminiAdded = isGem
            )
        }

        val extraGeminiItems = gemItems.filter { it.id !in codeIds }.map { g ->
            val saved = persistedById[g.id]
            g.copy(
                enabledInPaper = if (aiAuto) true else (saved?.enabledInPaper ?: g.enabledInPaper),
                activeInLiveTrading = saved?.activeInLiveTrading ?: g.activeInLiveTrading,
                usedInMlTraining = if (aiAuto) true else (saved?.usedInMlTraining ?: g.usedInMlTraining),
                winRatePct = saved?.winRatePct ?: g.winRatePct,
                underperformingReason = saved?.underperformingReason,
                isGeminiAdded = true
            )
        }

        val knownIds = codeIds + gemById.keys
        val extraManualItems = persistedById.values.filter { it.id !in knownIds }.map { saved ->
            saved.copy(
                enabledInPaper = if (aiAuto) true else saved.enabledInPaper,
                usedInMlTraining = if (aiAuto) true else saved.usedInMlTraining
            )
        }

        return codeItems + extraGeminiItems + extraManualItems
    }

    private fun loadBasePaperStrategies(defaultStrategies: List<com.autonomous.aitrading.model.StrategyItemUi>): List<com.autonomous.aitrading.model.StrategyItemUi> {
        val raw = prefs.getString("PAPER_persisted_strategies", null) ?: return defaultStrategies
        return try {
            val arr = JSONArray(raw)
            if (arr.length() == 0) return defaultStrategies
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                com.autonomous.aitrading.model.StrategyItemUi(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    timeframe = o.optString("timeframe", "1H"),
                    description = o.optString("description", ""),
                    winRatePct = o.optDouble("winRatePct", 60.0),
                    enabledInPaper = o.optBoolean("enabledInPaper", true),
                    activeInLiveTrading = o.optBoolean("activeInLiveTrading", false),
                    usedInMlTraining = o.optBoolean("usedInMlTraining", true),
                    isGeminiAdded = o.optBoolean("isGeminiAdded", false)
                )
            }
        } catch (_: Exception) {
            defaultStrategies
        }
    }

    companion object {
        const val FIXED_GITHUB_REPO_URL = "https://github.com/rebelpavan8941-ctrl/App.git"
        @Volatile
        private var INSTANCE: BotRuntimeBridge? = null

        fun getInstance(context: Context): BotRuntimeBridge {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BotRuntimeBridge(context).also { INSTANCE = it }
            }
        }
    }

    fun getExpectedModelFileName(mode: AccountMode): String = "UNIFIED_PORTFOLIO_MASTER.json"

    suspend fun syncModelFromGithub(
        mode: AccountMode,
        repoUrl: String,
        branch: String,
        secretKey: String
    ): JSONObject = withContext(Dispatchers.IO) {
        val fileName = getExpectedModelFileName(mode)
        val targetModelDir = File(modelsDir, mode.name).apply { mkdirs() }; PythonBotExecutor.syncGithubFile(appContext, targetModelDir, FIXED_GITHUB_REPO_URL, branch, secretKey, fileName)
    }

    fun saveRiskOverride(mode: AccountMode, manualRiskPct: Double, isAiManaged: Boolean) {
        prefs.edit()
            .putBoolean("${mode.name}_risk_ai_managed", isAiManaged)
            .putFloat("${mode.name}_manual_risk_pct", manualRiskPct.toFloat())
            .apply()
    }

    fun getManualRiskPct(mode: AccountMode): Double =
        prefs.getFloat("${mode.name}_manual_risk_pct", 1.5f).toDouble()

    fun isRiskAiManaged(mode: AccountMode): Boolean =
        prefs.getBoolean("${mode.name}_risk_ai_managed", false)

    fun markModelSyncedLatest(mode: AccountMode) {
        val latestSha = prefs.getString("${mode.name}_latest_detected_model_sha", "") ?: ""
        if (latestSha.isNotBlank()) {
            prefs.edit().putString("${mode.name}_synced_model_sha", latestSha).apply()
        }
    }

    suspend fun checkForFixedModelUpdates(): List<AccountMode> = withContext(Dispatchers.IO) {
        val outdatedModes = mutableListOf<AccountMode>()
        val token = (prefs.getString("LIVE_gh_secret", "") ?: "")
            .ifBlank { prefs.getString("PAPER_gh_secret", "") ?: "" }

        for (mode in AccountMode.entries) {
            try {
                val fileName = getExpectedModelFileName(mode)
                val branch = prefs.getString("${mode.name}_gh_branch", "main")?.ifBlank { "main" } ?: "main"
                val url = java.net.URL("https://api.github.com/repos/rebelpavan8941-ctrl/App/commits?path=$fileName&sha=$branch&per_page=1")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github.v3+json")
                    setRequestProperty("User-Agent", "AutonomousAITrading")
                    if (token.isNotBlank() && !token.contains("??")) {
                        val authScheme = if (token.startsWith("github_pat_")) "Bearer" else "token"
                        setRequestProperty("Authorization", "$authScheme $token")
                    }
                }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val arr = JSONArray(body)
                    if (arr.length() > 0) {
                        val sha = arr.getJSONObject(0).optString("sha", "")
                        if (sha.isNotBlank()) {
                            prefs.edit().putString("${mode.name}_latest_detected_model_sha", sha).apply()
                            val syncedSha = prefs.getString("${mode.name}_synced_model_sha", "") ?: ""
                            if (syncedSha != sha) {
                                outdatedModes.add(mode)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        outdatedModes
    }

    private fun closeSimulatedPositionsInternal(targetSymbol: String?): Boolean {
        val ledger = loadSimulatedLiveLedger()
        val openArr = ledger.optJSONArray("open_positions") ?: return false
        if (openArr.length() == 0) return false
        val closedArr = ledger.optJSONArray("closed_trades") ?: JSONArray()
        val remaining = JSONArray()
        val normTarget = targetSymbol?.replace("/", "")?.uppercase()?.trim().orEmpty()
        val nowMs = System.currentTimeMillis()
        var closedAny = false

        for (i in 0 until openArr.length()) {
            val p = openArr.optJSONObject(i) ?: continue
            val dispSym = p.optString("symbol", "")
            val normSym = dispSym.replace("/", "").uppercase().trim()
            if (normTarget.isEmpty() || normSym == normTarget) {
                val side = p.optString("side", "LONG").uppercase()
                val entry = p.optDouble("entry_price", 0.0)
                val mark = p.optDouble("mark_price", entry).let { if (it > 0.0) it else entry }
                val qty = p.optDouble("qty", 0.0)
                val pnl = if (side == "SHORT") (entry - mark) * qty else (mark - entry) * qty
                closedArr.put(
                    JSONObject()
                        .put("symbol", dispSym)
                        .put("side", side)
                        .put("entry_price", entry)
                        .put("exit_price", mark)
                        .put("net_pnl", Math.round(pnl * 10000.0) / 10000.0)
                        .put("close_reason", "SIMULATED_MANUAL_CLOSE")
                        .put("closed_at_ms", nowMs)
                        .put("is_simulated", true)
                )
                closedAny = true
            } else {
                remaining.put(p)
            }
        }
        if (closedAny) {
            ledger.put("open_positions", remaining)
            ledger.put("closed_trades", closedArr)
            saveSimulatedLiveLedger(ledger)
        }
        return closedAny
    }

    suspend fun emergencyCloseAllLive(): JSONObject = withContext(Dispatchers.IO) {
        val closedSim = closeSimulatedPositionsInternal(null)
        val liveArmed = prefs.getBoolean("${AccountMode.LIVE.name}_live_orders_armed", false)
        if (!liveArmed && closedSim) {
            return@withContext JSONObject().put("ok", true).put("simulated", true)
        }
        val cfg = JSONObject()
            .put("api_key", getApiKey(AccountMode.LIVE))
            .put("api_secret", getApiSecret(AccountMode.LIVE))
            .put("endpoint", getEndpoint(AccountMode.LIVE))
        PythonBotExecutor.triggerSyncedLiveKillSwitch(appContext, liveDir, modelsDir, cfg)
    }

    suspend fun closeSingleLivePosition(symbol: String): JSONObject = withContext(Dispatchers.IO) {
        val closedSim = closeSimulatedPositionsInternal(symbol)
        val liveArmed = prefs.getBoolean("${AccountMode.LIVE.name}_live_orders_armed", false)
        if (!liveArmed && closedSim) {
            return@withContext JSONObject().put("ok", true).put("simulated", true).put("symbol", symbol)
        }
        val cfg = JSONObject()
            .put("api_key", getApiKey(AccountMode.LIVE))
            .put("api_secret", getApiSecret(AccountMode.LIVE))
            .put("endpoint", getEndpoint(AccountMode.LIVE))
        PythonBotExecutor.closeSingleLivePosition(appContext, liveDir, modelsDir, cfg, symbol)
    }

    suspend fun trainPaperModelAndCompare(
        paperCoins: List<String>,
        strategies: List<com.autonomous.aitrading.model.StrategyItemUi>,
        liveComparisons: List<com.autonomous.aitrading.model.CoinModelComparisonUi>,
        onProgress: (String) -> Unit = {}
    ): List<com.autonomous.aitrading.model.CoinModelComparisonUi> = withContext(Dispatchers.IO) {
        if (!isBotCodeActiveAndLoaded(AccountMode.PAPER)) {
            throw IllegalStateException("Synced paper_bot.py not found. Please sync from GitHub in Settings first.")
        }
        val activeStrategies = strategies.filter { it.enabledInPaper }.ifEmpty { strategies }
        val strategyIds = activeStrategies.map { it.id }
        val leverage = getSavedLeverage(AccountMode.PAPER)
        val cryptoEn = prefs.getBoolean("${AccountMode.PAPER.name}_crypto_enabled", true)
        val forexEn = prefs.getBoolean("${AccountMode.PAPER.name}_forex_enabled", true)

        withContext(Dispatchers.Main) {
            onProgress("Executing synced GitHub paper_bot.py across ${paperCoins.size} coins (135d history, 18 features, XGBoost)...")
        }

        val paperDirFile = paperDir
        val modelsDirFile = modelsDir
        backupOrDeletePaperArtifacts(paperDirFile, modelsDirFile, "BACKUP")

        val allCompArr = JSONArray()
        for ((idx, coinSym) in paperCoins.withIndex()) {
            if (cancelPaperTrainingRequested.get()) {
                backupOrDeletePaperArtifacts(paperDirFile, modelsDirFile, "ROLLBACK")
                throw kotlinx.coroutines.CancellationException("Training cancelled by user")
            }
            val stepMsg = "[${idx + 1}/${paperCoins.size}] Scanning & training $coinSym (135d • XGBoost)..."
            withContext(Dispatchers.Main) {
                onProgress(stepMsg)
            }
            val singleCfg = JSONObject().apply {
                put("symbol", coinSym)
                put("is_first", idx == 0)
                put("all_coins", JSONArray(paperCoins))
                put("strategies", JSONArray(strategyIds))
                put("timeframes", JSONArray(listOf("5m", "15m", "30m", "1h", "4h")))
                put("leverage", leverage)
                put("crypto_enabled", cryptoEn)
                put("forex_enabled", forexEn)
            }
            val singleRes = PythonBotExecutor.runSinglePaperCoinTraining(
                context = appContext,
                paperDir = paperDir,
                modelsDir = modelsDir,
                config = singleCfg
            )
            val cArr = singleRes.optJSONArray("comparisons") ?: JSONArray()
            for (j in 0 until cArr.length()) {
                allCompArr.put(cArr.getJSONObject(j))
            }
        }
        val pyRes = JSONObject().put("comparisons", allCompArr)

        val paperFile = File(File(modelsDir, AccountMode.PAPER.name), "UNIFIED_PORTFOLIO_MASTER.json")
        if (paperFile.exists()) {
            importMasterModelFromJson(AccountMode.PAPER, paperFile.readText(Charsets.UTF_8), "UNIFIED_PORTFOLIO_MASTER.json")
        }
        val paperPortObj = if (paperFile.exists()) {
            try { JSONObject(paperFile.readText(Charsets.UTF_8)).optJSONObject("portfolio") ?: JSONObject() } catch (_: Exception) { JSONObject() }
        } else JSONObject()

        val liveFile = File(File(modelsDir, AccountMode.LIVE.name), "UNIFIED_PORTFOLIO_MASTER.json")
        val livePortObj = if (liveFile.exists() && liveFile.length() > 0L) {
            try { JSONObject(liveFile.readText(Charsets.UTF_8)).optJSONObject("portfolio") } catch (_: Exception) { null }
        } else null

        val comparisons = mutableListOf<com.autonomous.aitrading.model.CoinModelComparisonUi>()
        val compArr = pyRes.optJSONArray("comparisons") ?: JSONArray()
        for (i in 0 until compArr.length()) {
            val cObj = compArr.getJSONObject(i)
            val sym = cObj.optString("symbol")
            val pCoin = paperPortObj.optJSONObject(sym) ?: paperPortObj.optJSONObject(sym.replace("/", ""))
            val lCoin = livePortObj?.optJSONObject(sym) ?: livePortObj?.optJSONObject(sym.replace("/", ""))

            val g1PaperTrades = pCoin?.optInt("trades", 0) ?: 0
            val g1PaperWr = cObj.optDouble("paper_win_rate_pct", 0.0)
            val g1PaperPf = cObj.optDouble("paper_profit_factor", 0.0)
            val g1PaperPnl = cObj.optDouble("paper_net_pnl", 0.0)
            val g2Paper = if (pCoin?.optBoolean("is_chop_gear", false) == true) null else pCoin?.optJSONObject("gear2_model")
            val g2PaperTrades = g2Paper?.optInt("trades", 0) ?: 0
            val combinedPaperTrades = g1PaperTrades + g2PaperTrades
            val combinedPaperPnl = g1PaperPnl + (g2Paper?.optDouble("net_pnl_usdt", 0.0) ?: 0.0)
            val combinedPaperWr = if (combinedPaperTrades > 0 && g2PaperTrades > 0) {
                ((g1PaperWr * g1PaperTrades) + (g2Paper!!.optDouble("win_rate_pct", 0.0) * g2PaperTrades)) / combinedPaperTrades
            } else g1PaperWr
            val combinedPaperPf = if (combinedPaperTrades > 0 && g2PaperTrades > 0) {
                ((g1PaperPf * g1PaperTrades) + (g2Paper!!.optDouble("profit_factor", 0.0) * g2PaperTrades)) / combinedPaperTrades
            } else g1PaperPf

            val g1LiveTrades = lCoin?.optInt("trades", 0) ?: 0
            val g2Live = if (lCoin?.optBoolean("is_chop_gear", false) == true) null else lCoin?.optJSONObject("gear2_model")
            val combinedLiveTrades = g1LiveTrades + (g2Live?.optInt("trades", 0) ?: 0)
            val combinedLivePnl = cObj.optDouble("live_net_pnl", 0.0) + (g2Live?.optDouble("net_pnl_usdt", 0.0) ?: 0.0)

            comparisons.add(
                com.autonomous.aitrading.model.CoinModelComparisonUi(
                    symbol = sym,
                    paperWinRatePct = combinedPaperWr,
                    liveWinRatePct = cObj.optDouble("live_win_rate_pct", 0.0),
                    paperProfitFactor = combinedPaperPf,
                    liveProfitFactor = cObj.optDouble("live_profit_factor", 0.0),
                    paperModelTag = "UNIFIED_PAPER_${paperCoins.size}C_135D",
                    liveModelTag = if (lCoin != null) (getImportedModelTag(AccountMode.LIVE) ?: "LIVE_MODEL") else "NOT_IN_LIVE",
                    paperTrades = combinedPaperTrades,
                    paperNetPnlUsdt = combinedPaperPnl,
                    liveTrades = combinedLiveTrades,
                    liveNetPnlUsdt = combinedLivePnl
                )
            )
        }
        comparisons
    }
}