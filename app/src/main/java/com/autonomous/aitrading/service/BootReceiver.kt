package com.autonomous.aitrading.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.autonomous.aitrading.bridge.BotRuntimeBridge

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            val bridge = BotRuntimeBridge.getInstance(context)
            if (!bridge.isServiceMarkedRunning()) return
            BotBackgroundWorker.schedulePeriodicFallback(context)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                try {
                    BotForegroundService.start(context, bridge.getSavedServiceMode())
                } catch (_: Exception) {}
            }
        }
    }
}
