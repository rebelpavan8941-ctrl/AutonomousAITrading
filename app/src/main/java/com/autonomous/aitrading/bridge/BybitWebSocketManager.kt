package com.autonomous.aitrading.bridge

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object BybitWebSocketManager {
    private val wsClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var publicSocket: WebSocket? = null
    private var currentUrl: String = ""
    private var subscribedSymbols: Set<String> = emptySet()

    val liveTickers = ConcurrentHashMap<String, Double>()
    @Volatile var isConnected: Boolean = false
        private set
    @Volatile var lastTickEpochMs: Long = 0L
        private set

    fun ensurePublicStream(endpoint: String, symbols: List<String>) {
        val cleanSyms = symbols.map { it.replace("/", "").uppercase() }
            .filter { it.endsWith("USDT") }
            .toSet()
        if (cleanSyms.isEmpty()) {
            disconnect()
            return
        }
        val targetUrl = if (endpoint.equals("Testnet", ignoreCase = true) || endpoint.equals("Demo", ignoreCase = true)) {
            "wss://stream-demo.bybit.com/v5/public/linear"
        } else {
            "wss://stream.bybit.com/v5/public/linear"
        }

        if (publicSocket != null && isConnected && currentUrl == targetUrl && subscribedSymbols == cleanSyms) {
            return
        }

        disconnect()
        currentUrl = targetUrl
        subscribedSymbols = cleanSyms

        val req = Request.Builder().url(targetUrl).build()
        publicSocket = wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                val args = JSONArray()
                cleanSyms.forEach { args.put("tickers.$it") }
                val subMsg = JSONObject()
                    .put("op", "subscribe")
                    .put("args", args)
                    .toString()
                webSocket.send(subMsg)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    val topic = msg.optString("topic", "")
                    if (topic.startsWith("tickers.")) {
                        val data = msg.optJSONObject("data") ?: return
                        val sym = data.optString("symbol", topic.removePrefix("tickers.")).uppercase()
                        val lastPx = data.optString("lastPrice", "").toDoubleOrNull()
                            ?: data.optString("markPrice", "").toDoubleOrNull()
                        if (sym.isNotBlank() && lastPx != null && lastPx > 0.0) {
                            liveTickers[sym] = lastPx
                            lastTickEpochMs = System.currentTimeMillis()
                        }
                    }
                } catch (_: Exception) {}
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
            }
        })
    }

    fun disconnect() {
        try {
            publicSocket?.close(1000, "Reset stream")
        } catch (_: Exception) {}
        publicSocket = null
        isConnected = false
        subscribedSymbols = emptySet()
    }
}