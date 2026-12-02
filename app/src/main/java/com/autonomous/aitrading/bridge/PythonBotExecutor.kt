package com.autonomous.aitrading.bridge

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object PythonBotExecutor {
    @Synchronized
    fun ensureStarted(context: Context): Python {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        return Python.getInstance()
    }

    private val loadedModuleMtimes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val moduleReloadLock = Any()

    fun clearModuleCache(context: Context) {
        synchronized(moduleReloadLock) {
            loadedModuleMtimes.clear()
        }
    }

    fun computeGitBlobSha1(bytes: ByteArray): String {
        val lf = String(bytes, Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8)
        return gitBlobSha1Hex(lf)
    }

    private fun gitBlobSha1Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
        md.update(bytes)
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private val bundledModuleBlobShas: Map<String, Set<String>> = emptyMap()

    fun getActiveModuleBlobShas(context: Context, fileName: String): Set<String> {
        val appCtx = context.applicationContext
        val diskFile = when (fileName) {
            "live_bot.py" -> File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_bot.py")
            "paper_bot.py" -> File(appCtx.filesDir, "bot_data/PAPER/paper_bot.py")
            else -> File(appCtx.filesDir, "bot_data/synced_modules/$fileName")
        }
        if (diskFile.exists() && diskFile.length() > 0L) {
            return try {
                val raw = diskFile.readBytes()
                val lf = String(raw, Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8)
                setOf(gitBlobSha1Hex(raw), gitBlobSha1Hex(lf))
            } catch (_: Throwable) {
                emptySet()
            }
        }
        if (fileName == "live_bot.py" || fileName == "paper_bot.py") {
            return emptySet()
        }
        return try {
            val py = ensureStarted(appCtx)
            val modName = fileName.removeSuffix(".py")
            val impUtil = py.getModule("importlib.util")
            val spec = impUtil.callAttr("find_spec", modName)
            val origin = spec?.get("origin")?.toString() ?: ""
            val bundledFile = if (origin.isNotBlank() && origin != "None") File(origin) else null
            if (bundledFile != null && bundledFile.exists() && bundledFile.length() > 0L) {
                val raw = bundledFile.readBytes()
                val lf = String(raw, Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8)
                setOf(gitBlobSha1Hex(raw), gitBlobSha1Hex(lf))
            } else {
                bundledModuleBlobShas[fileName] ?: emptySet()
            }
        } catch (_: Throwable) {
            bundledModuleBlobShas[fileName] ?: emptySet()
        }
    }

    fun getSyncedOrBundledModule(context: Context, moduleName: String): com.chaquo.python.PyObject {
        synchronized(moduleReloadLock) {
            val py = ensureStarted(context)
            try {
                val appCtx = context.applicationContext
                val sharedDir = File(appCtx.filesDir, "bot_data/synced_modules")
                val syncedFile = when (moduleName) {
                    "paper_bot" -> File(appCtx.filesDir, "bot_data/PAPER/paper_bot.py")
                    "live_bot" -> File(appCtx.filesDir, "bot_data/LIVE_ACCOUNT/live_bot.py")
                    else -> File(sharedDir, "$moduleName.py")
                }
                if (syncedFile.exists() && syncedFile.length() > 0L) {
                    val sysMod = py.getModule("sys")
                    val pathList = sysMod["path"]
                    listOf(sharedDir.absolutePath, syncedFile.parentFile?.absolutePath ?: "").forEach { dirPath ->
                        if (dirPath.isNotBlank() && pathList != null && !pathList.callAttr("__contains__", dirPath).toBoolean()) {
                            pathList.callAttr("insert", 0, dirPath)
                        }
                    }
                    val mtime = syncedFile.lastModified()
                    val sysModules = sysMod["modules"]
                    val alreadyInSys = sysModules != null && sysModules.callAttr("__contains__", moduleName).toBoolean()
                    if (loadedModuleMtimes[moduleName] == mtime && alreadyInSys) {
                        return py.getModule(moduleName)
                    }
                    val impUtil = py.getModule("importlib.util")
                    val spec = impUtil.callAttr("spec_from_file_location", moduleName, syncedFile.absolutePath)
                    if (spec != null) {
                        val mod = impUtil.callAttr("module_from_spec", spec)
                        spec["loader"]?.callAttr("exec_module", mod)
                        sysModules?.callAttr("__setitem__", moduleName, mod)
                        loadedModuleMtimes[moduleName] = mtime
                        return mod
                    }
                }
            } catch (_: Throwable) {}
            return py.getModule(moduleName)
        }
    }

    fun runSinglePaperCoinTraining(
        context: Context,
        paperDir: File,
        modelsDir: File,
        config: JSONObject
    ): JSONObject {
        val py = ensureStarted(context)
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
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
        val runner = getSyncedOrBundledModule(context, "dynamic_bot_runner")
        val raw = runner.callAttr("analyze_market_symbols", JSONArray(symbols).toString()).toString()
        return JSONObject(raw)
    }
}