package com.autonomous.aitrading.bridge

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object PythonBotExecutor {
    @Synchronized
    fun ensureStarted(context: Context): Python {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        return Python.getInstance()
    }

    fun runSinglePaperCoinTraining(
        context: Context,
        paperDir: File,
        modelsDir: File,
        config: JSONObject
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "execute_single_paper_coin_training",
            paperDir.absolutePath,
            modelsDir.absolutePath,
            config.toString()
        ).toString()
        return JSONObject(raw)
    }

    fun runSyncedPaperBot(
        context: Context,
        paperDir: File,
        modelsDir: File,
        config: JSONObject
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "execute_paper_training",
            paperDir.absolutePath,
            modelsDir.absolutePath,
            config.toString()
        ).toString()
        return JSONObject(raw)
    }

    fun promoteCoinWithPaperBot(
        context: Context,
        paperDir: File,
        modelsDir: File,
        symbol: String
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "promote_coin_with_paper_bot",
            paperDir.absolutePath,
            modelsDir.absolutePath,
            symbol
        ).toString()
        return JSONObject(raw)
    }

    fun removeCoinWithPaperBot(
        context: Context,
        paperDir: File,
        modelsDir: File,
        symbol: String
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "remove_coin_with_paper_bot",
            paperDir.absolutePath,
            modelsDir.absolutePath,
            symbol
        ).toString()
        return JSONObject(raw)
    }

    fun runSyncedPaperSimulationTick(
        context: Context,
        paperDir: File,
        modelsDir: File,
        config: JSONObject
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "execute_paper_simulation_tick",
            paperDir.absolutePath,
            modelsDir.absolutePath,
            config.toString()
        ).toString()
        return JSONObject(raw)
    }

    fun runSyncedLiveBotCycle(
        context: Context,
        liveDir: File,
        modelsDir: File,
        config: JSONObject
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "execute_live_cycle",
            liveDir.absolutePath,
            modelsDir.absolutePath,
            config.toString()
        ).toString()
        return JSONObject(raw)
    }

    fun triggerSyncedLiveKillSwitch(
        context: Context,
        liveDir: File,
        modelsDir: File,
        config: JSONObject
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "execute_live_kill_switch",
            liveDir.absolutePath,
            modelsDir.absolutePath,
            config.toString()
        ).toString()
        return JSONObject(raw)
    }

    fun closeSingleLivePosition(
        context: Context,
        liveDir: File,
        modelsDir: File,
        config: JSONObject,
        symbol: String
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "close_single_live_position",
            liveDir.absolutePath,
            modelsDir.absolutePath,
            config.toString(),
            symbol
        ).toString()
        return JSONObject(raw)
    }

    fun testBybitWallet(
        context: Context,
        apiKey: String,
        apiSecret: String,
        endpoint: String
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr("test_bybit_wallet", apiKey, apiSecret, endpoint).toString()
        return JSONObject(raw)
    }

    fun fetchLiveSnapshot(
        context: Context,
        liveDir: File,
        modelsDir: File,
        apiKey: String,
        apiSecret: String,
        endpoint: String
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "fetch_live_snapshot",
            liveDir.absolutePath,
            modelsDir.absolutePath,
            apiKey,
            apiSecret,
            endpoint
        ).toString()
        return JSONObject(raw)
    }

    fun syncGithubFile(
        context: Context,
        targetDir: File,
        repoUrl: String,
        branch: String,
        secretKey: String,
        targetFilename: String
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr(
            "sync_github_file",
            targetDir.absolutePath,
            repoUrl,
            branch,
            secretKey,
            targetFilename
        ).toString()
        return JSONObject(raw)
    }

    fun analyzeMarketSymbols(context: Context, symbols: List<String>): JSONObject {
        val py = ensureStarted(context)
        val runner = py.getModule("dynamic_bot_runner")
        val raw = runner.callAttr("analyze_market_symbols", JSONArray(symbols).toString()).toString()
        return JSONObject(raw)
    }
}