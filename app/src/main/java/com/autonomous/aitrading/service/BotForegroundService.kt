package com.autonomous.aitrading.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.autonomous.aitrading.MainActivity
import com.autonomous.aitrading.bridge.BotRuntimeBridge
import com.autonomous.aitrading.model.AccountMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

class BotForegroundService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private var loopJob: Job? = null
    private var activeMode: AccountMode = AccountMode.LIVE
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var wakeSignal: CompletableDeferred<Unit>? = null

    companion object {
        @Volatile
        var lastNetworkSwitchMs: Long = 0L
        private const val CHANNEL_ID = "autonomous_ai_trading_channel"
        private const val NOTIFICATION_ID = 9991

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning

        private val _isNetworkConnected = MutableStateFlow(true)
        val isNetworkConnected: StateFlow<Boolean> = _isNetworkConnected

        private val _lastScanTimestamp = MutableStateFlow("Not scanned yet")
        val lastScanTimestamp: StateFlow<String> = _lastScanTimestamp

        fun markScannedNow() {
            _lastScanTimestamp.value = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        }

        private val _latestTickResult = MutableStateFlow<JSONObject?>(null)
        val latestTickResult: StateFlow<JSONObject?> = _latestTickResult

        private val _latestError = MutableStateFlow<String?>(null)
        val latestError: StateFlow<String?> = _latestError

        const val ACTION_TRAIN_PAPER = "com.autonomous.aitrading.ACTION_TRAIN_PAPER"

        fun sendAlertNotification(context: Context, notifId: Int, title: String, body: String) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val alertChannelId = "autonomous_ai_trading_alerts"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    alertChannelId,
                    "Trading & ML Training Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifies when trades open/close or ML training completes"
                }
                nm.createNotificationChannel(ch)
            }
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context, notifId, openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notif = NotificationCompat.Builder(context, alertChannelId)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(notifId, notif)
        }

        fun startPaperTrainingService(context: Context) {
            val intent = Intent(context, BotForegroundService::class.java).apply {
                action = ACTION_TRAIN_PAPER
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun start(context: Context, mode: AccountMode) {
            BotRuntimeBridge.getInstance(context).saveServiceRunningState(true, mode)
            val intent = Intent(context, BotForegroundService::class.java).apply {
                putExtra("account_mode", mode.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            BotRuntimeBridge.getInstance(context).saveServiceRunningState(false, AccountMode.LIVE)
            val intent = Intent(context, BotForegroundService::class.java)
            context.stopService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkMonitor()
    }

    private fun hasActiveInternet(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        _isNetworkConnected.value = hasActiveInternet()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                lastNetworkSwitchMs = System.currentTimeMillis()
                try {
                    com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(applicationContext).onNetworkInterfaceChanged()
                } catch (_: Throwable) {}
                val wasDisconnected = !_isNetworkConnected.value
                _isNetworkConnected.value = true
                if (wasDisconnected) {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification("Internet Connected • Auto-resuming trading bot (${activeMode.label})..."))
                    // Immediately wake scan loop so it reconnects to Bybit without waiting 60s
                    wakeSignal?.complete(Unit)
                    if (loopJob == null || loopJob?.isActive != true) {
                        startEngineLoop(activeMode)
                    }
                }
            }

            override fun onLost(network: Network) {
                lastNetworkSwitchMs = System.currentTimeMillis()
                try {
                    com.autonomous.aitrading.bridge.BotRuntimeBridge.getInstance(applicationContext).onNetworkInterfaceChanged()
                } catch (_: Throwable) {}
                serviceScope.launch {
                    delay(1200L) // Brief debounce for Wi-Fi <-> Mobile Data handover
                    if (!hasActiveInternet()) {
                        _isNetworkConnected.value = false
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIFICATION_ID, buildNotification("Internet is disconnected • Bot stopped (will auto-resume when online)"))
                    }
                }
            }
        }
        networkCallback = callback
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            cm.registerNetworkCallback(req, callback)
        } catch (_: Exception) {}
    }

    private fun acquireLowLatencyWifiLock() {
        try {
            if (wifiLock?.isHeld == true) return
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "AutonomousAITrading::LowLatencyWifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {}
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {}
        wakeLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {}
        wifiLock = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val bridge = BotRuntimeBridge.getInstance(applicationContext)
        if (intent?.action == ACTION_TRAIN_PAPER) {
            val trainNotif = buildNotification("Training Paper ML Model (4.5 Mo) in background...")
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, trainNotif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIFICATION_ID, trainNotif)
                }
            } catch (_: Exception) {}

            serviceScope.launch {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val trainLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutonomousAITrading::TrainLock").apply {
                    acquire(15 * 60_000L)
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                try {
                    bridge.runBackgroundPaperTrainingJob(
                        onProgress = { msg ->
                            nm.notify(NOTIFICATION_ID, buildNotification(msg))
                        },
                        onFinished = { _ ->
                            sendAlertNotification(
                                context = applicationContext,
                                notifId = 9995,
                                title = "ML Model Training Is Complete",
                                body = "ML model training is complete. Open the app to check the results."
                            )
                            if (!bridge.isServiceMarkedRunning()) {
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                stopSelf()
                            } else {
                                nm.notify(NOTIFICATION_ID, buildNotification("Autonomous Engine RUNNING (${activeMode.label})"))
                            }
                        }
                    )
                } finally {
                    try { if (trainLock.isHeld) trainLock.release() } catch (_: Exception) {}
                }
            }
            return START_STICKY
        }

        val modeName = intent?.getStringExtra("account_mode") ?: bridge.getSavedServiceMode().name
        val mode = try {
            AccountMode.valueOf(modeName)
        } catch (_: Exception) {
            bridge.getSavedServiceMode()
        }
        activeMode = mode
        bridge.saveServiceRunningState(true, mode)

        val online = hasActiveInternet()
        _isNetworkConnected.value = online
        val initialText = if (online) {
            "Autonomous Engine RUNNING (${mode.label})"
        } else {
            "DISCONNECTED (${mode.label}) • Waiting for internet..."
        }
        val notification = buildNotification(initialText)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            _latestError.value = "Service start error: ${e.message}"
        }

        startEngineLoop(mode)
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Autonomous Trading 24/7 Service"
            val descriptionText = "Keeps the trading engine running continuously in the background"
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Autonomous AI Trading 24/7")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startEngineLoop(mode: AccountMode) {
        loopJob?.cancel()
        _isRunning.value = true
        val bridge = BotRuntimeBridge.getInstance(applicationContext)

        loopJob = serviceScope.launch {
            while (isActive) {
                var tickWakeLock: PowerManager.WakeLock? = null
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                try {
                    if (!hasActiveInternet()) {
                        _isNetworkConnected.value = false
                        nm.notify(NOTIFICATION_ID, buildNotification("Internet is disconnected • Bot stopped (will auto-resume when online)"))
                        val sleeper = CompletableDeferred<Unit>()
                        wakeSignal = sleeper
                        withTimeoutOrNull(15_000L) { sleeper.await() }
                        continue
                    }

                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                                        val aiChangeMsg = bridge.runAutonomousAiCopilot(mode)
                    if (!aiChangeMsg.isNullOrBlank()) {
                        sendAlertNotification(
                            context = applicationContext,
                            notifId = 9996,
                            title = "AI Copilot Updated ${mode.label} Settings",
                            body = aiChangeMsg
                        )
                    }
                    acquireLowLatencyWifiLock()
                    tickWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutonomousAITrading::TickLock").apply {
                        acquire(12_000L)
                    }

                    val leverage = bridge.getSavedLeverage(mode)
                    val maxPos = bridge.getSavedMaxPositions(mode)
                    val activeCoins = if (mode == AccountMode.LIVE) {
                        val liveCoins = bridge.getImportedModelCoins(AccountMode.LIVE)
                        if (liveCoins.isEmpty()) {
                            throw IllegalStateException("No coins found in Live ML Model. Promote trained coins from Paper to Live first.")
                        }
                        liveCoins
                    } else {
                        bridge.loadPaperCoins(listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT"))
                    }

                    if (activeCoins.isNotEmpty()) {
                        val result = bridge.executeEngineCycle(
                            mode = mode,
                            coins = activeCoins,
                            leverage = leverage,
                            maxOpenPositions = maxPos,
                            riskPerTradePct = bridge.getModelRiskPerTradePct(mode)
                        )
                        val netOk = result.optBoolean("network_ok", true)
                        _isNetworkConnected.value = netOk
                        _latestTickResult.value = result
                        val scanClock = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                        _lastScanTimestamp.value = scanClock

                        if (!netOk) {
                            nm.notify(NOTIFICATION_ID, buildNotification("DISCONNECTED (${mode.label}) • Retrying Bybit..."))
                        } else {
                            val mlOk = result.optBoolean("ml_connected", false)
                            bridge.updateLiveRadarFromSignals(result.optJSONArray("signals"))
                            val activeCoinCount = maxOf(
                                result.optInt("coins_scanned", 0),
                                bridge.liveModelCoinsFlow.value.size,
                                result.optJSONArray("signals")?.length() ?: 0
                            )
                            val notifText = if (mlOk || activeCoinCount > 0) {
                                "Running (${mode.label}) • Scanning $activeCoinCount coins • Checked $scanClock"
                            } else {
                                "Running (${mode.label}) • Waiting for ML Model"
                            }
                            nm.notify(NOTIFICATION_ID, buildNotification(notifText))

                            // Notify user immediately if Bybit rejected an order or a guardrail blocked a trade
                            try {
                                val stateFile = java.io.File(filesDir, "bot_data/LIVE_ACCOUNT/live_engine_state.json")
                                if (stateFile.exists()) {
                                    val stJson = org.json.JSONObject(stateFile.readText(Charsets.UTF_8))
                                    val nowEpoch = System.currentTimeMillis()
                                    val alertPrefs = getSharedPreferences("trade_block_notif_cache", Context.MODE_PRIVATE)

                                    val rejections = stJson.optJSONArray("last_order_rejections")
                                    if (rejections != null && rejections.length() > 0) {
                                        val latestRej = rejections.optString(rejections.length() - 1, "")
                                        val lastSent = alertPrefs.getLong("rej_${latestRej.hashCode()}", 0L)
                                        if (latestRej.isNotBlank() && (nowEpoch - lastSent) > 15 * 60_000L) {
                                            alertPrefs.edit().putLong("rej_${latestRej.hashCode()}", nowEpoch).apply()
                                            bridge.queueDeferredError(mode, "Live Execution / Scan", latestRej)
                                            sendAlertNotification(
                                                context = applicationContext,
                                                notifId = ("REJ_$latestRej".hashCode() and 0x7FFFFFFF),
                                                title = "Bybit Order / Scan Notice",
                                                body = latestRej
                                            )
                                        }
                                    }

                                    val botPrefs = getSharedPreferences("autonomous_bot_prefs", Context.MODE_PRIVATE)
                                    val blockedNotifsEnabled = botPrefs.getBoolean("blocked_trade_notifs_enabled", true)
                                    val blocks = stJson.optJSONArray("last_trade_blocks")
                                    if (blockedNotifsEnabled && blocks != null && blocks.length() > 0) {
                                        val latestBlk = blocks.optString(blocks.length() - 1, "")
                                        val lastSent = alertPrefs.getLong("blk_${latestBlk.hashCode()}", 0L)
                                        if (latestBlk.isNotBlank() && (nowEpoch - lastSent) > 30 * 60_000L) {
                                            alertPrefs.edit().putLong("blk_${latestBlk.hashCode()}", nowEpoch).apply()
                                            // Normal scan waits go to Settings -> Bot Logs only
                                            sendAlertNotification(
                                                context = applicationContext,
                                                notifId = ("BLK_$latestBlk".hashCode() and 0x7FFFFFFF),
                                                title = "Trade Signal Blocked by Guardrail",
                                                body = latestBlk
                                            )
                                        }
                                    }
                                }
                            } catch (_: Throwable) {}
                        }
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    val isNetErr = e is java.io.IOException
                    if (isNetErr) {
                        _isNetworkConnected.value = false
                        nm.notify(NOTIFICATION_ID, buildNotification("DISCONNECTED (${mode.label}) • Reconnecting..."))
                    }
                    val errMsg = e.message ?: "Network error / reconnecting..."
                    _latestError.value = errMsg
                    _lastScanTimestamp.value = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " (Err)"
                    bridge.queueDeferredError(mode, "Bot Engine", errMsg)
                } finally {
                    try {
                        if (tickWakeLock?.isHeld == true) tickWakeLock.release()
                    } catch (_: Exception) {}
                    try {
                        wifiLock?.let { if (it.isHeld) it.release() }
                    } catch (_: Exception) {}
                }

                val pmThermal = getSystemService(Context.POWER_SERVICE) as PowerManager
                val thermalLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pmThermal.currentThermalStatus else 0
                val thermalMultiplier = when {
                    thermalLevel >= PowerManager.THERMAL_STATUS_SEVERE -> 2.5
                    thermalLevel >= PowerManager.THERMAL_STATUS_MODERATE -> 1.6
                    else -> 1.0
                }
                val hasOpenPos = (_latestTickResult.value?.optJSONArray("positions")?.length() ?: 0) > 0
                val nowEpochMs = System.currentTimeMillis()
                val msToCandleCloseBurst = (300_000L - (nowEpochMs % 300_000L)) + 3_000L
                val baseIntervalMs = ((if (hasOpenPos) 45_000L else 120_000L) * thermalMultiplier).toLong()
                val sleepIntervalMs = if (thermalLevel >= PowerManager.THERMAL_STATUS_MODERATE) {
                    baseIntervalMs
                } else {
                    minOf(baseIntervalMs, msToCandleCloseBurst).coerceAtLeast(5_000L)
                }
                val sleeper = CompletableDeferred<Unit>()
                wakeSignal = sleeper
                withTimeoutOrNull(sleepIntervalMs) { sleeper.await() }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        BotBackgroundWorker.schedulePeriodicFallback(applicationContext)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            networkCallback?.let {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            }
        } catch (_: Exception) {}
        loopJob?.cancel()
        serviceJob.cancel()
        _isRunning.value = false
        releaseWakeLock()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val bridge = BotRuntimeBridge.getInstance(applicationContext)
        if (!bridge.isServiceMarkedRunning()) return
        val savedMode = bridge.getSavedServiceMode()

        val restartIntent = Intent(applicationContext, BotForegroundService::class.java).apply {
            putExtra("account_mode", savedMode.name)
        }
        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                applicationContext, 1001, restartIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                applicationContext, 1001, restartIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val alarmManager = applicationContext.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        alarmManager.setAndAllowWhileIdle(
            android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
            android.os.SystemClock.elapsedRealtime() + 800L,
            pendingIntent
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
