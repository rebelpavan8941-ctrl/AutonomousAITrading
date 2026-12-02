package com.autonomous.aitrading.service

import android.content.Context
import androidx.work.*
import com.autonomous.aitrading.bridge.BotRuntimeBridge
import com.autonomous.aitrading.model.AccountMode
import java.util.concurrent.TimeUnit

class BotBackgroundWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val bridge = BotRuntimeBridge.getInstance(applicationContext)
        if (!bridge.isServiceMarkedRunning()) {
            return Result.success()
        }
        val mode = bridge.getSavedServiceMode()
        try {
            bridge.runAutonomousAiCopilot(mode)
        } catch (_: Throwable) {}

        try {
            val leverage = bridge.getSavedLeverage(mode)
            val maxPos = bridge.getSavedMaxPositions(mode)
            val activeCoins = if (mode == AccountMode.LIVE) {
                bridge.getImportedModelCoins(AccountMode.LIVE)
            } else {
                bridge.loadPaperCoins(listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT"))
            }
            if (activeCoins.isNotEmpty()) {
                val res = bridge.executeEngineCycle(
                    mode = mode,
                    coins = activeCoins,
                    leverage = leverage,
                    maxOpenPositions = maxPos,
                    riskPerTradePct = bridge.getModelRiskPerTradePct(mode)
                )
                bridge.updateLiveRadarFromSignals(res.optJSONArray("signals"))
                BotForegroundService.markScannedNow()
            }
        } catch (_: Throwable) {}

        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "AutonomousAITradingPeriodicMonitor"

        fun schedulePeriodicFallback(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<BotBackgroundWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun cancelPeriodicFallback(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
