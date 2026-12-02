package com.autonomous.aitrading.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.model.AccountMode
import com.autonomous.aitrading.model.AppUiState
import com.autonomous.aitrading.ui.components.EdgeToEdgePillRow
import com.autonomous.aitrading.ui.components.ScrollableFilterRow
import com.autonomous.aitrading.ui.components.StatusBadge
import com.autonomous.aitrading.ui.components.TradingCard
import com.autonomous.aitrading.ui.theme.*
import java.util.Locale

@Composable
fun ReportsScreen(
    uiState: AppUiState,
    onSelectAccount: (AccountMode) -> Unit,
    onSelectTimeframe: (String) -> Unit,
    onResetReport: (AccountMode, String) -> Unit
) {
    val isLive = true
    val isSimulatedMode = !uiState.liveState.liveOrdersArmed
    val accountCoins by remember(uiState.attributions, uiState.selectedTimeframe, isSimulatedMode) {
        derivedStateOf {
            uiState.attributions.filter {
                it.account == AccountMode.LIVE &&
                    it.isSimulated == isSimulatedMode &&
                    it.timeframe.equals(uiState.selectedTimeframe, ignoreCase = true) &&
                    it.trades > 0
            }
        }
    }
    var showResetDialog by remember { mutableStateOf(false) }

    val netPnl = accountCoins.sumOf { it.realizedPnl }
    val totalTrades = accountCoins.sumOf { it.trades }
    val avgWinRate = if (totalTrades > 0) {
        accountCoins.sumOf { it.winRatePct * it.trades } / totalTrades
    } else {
        0.0
    }
    val baseEquity = if (isLive) uiState.liveState.walletBalance else uiState.paperState.walletBalance
    val netPct = if (baseEquity > 0.0 && totalTrades > 0) (netPnl / baseEquity) * 100.0 else 0.0
    val grossProfit = accountCoins.filter { it.realizedPnl > 0 }.sumOf { it.realizedPnl }
    val grossLoss = accountCoins.filter { it.realizedPnl < 0 }.sumOf { kotlin.math.abs(it.realizedPnl) }
    val profitFactor = when {
        totalTrades == 0 -> 0.0
        grossLoss > 0.0 -> grossProfit / grossLoss
        grossProfit > 0.0 -> grossProfit
        else -> 0.0
    }
    val maxDdPct = if (baseEquity > 0.0 && grossLoss > 0.0) -(grossLoss / baseEquity) * 100.0 else 0.0
    val qualifiedCount = if (isLive) accountCoins.size else accountCoins.count { it.qualifiedForLive }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = CardSurface,
            title = {
                Text(
                    text = "Reset ${uiState.selectedTimeframe} Report?",
                    color = AlertRed,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "This will clear all ${uiState.selectedTimeframe} report metrics and per-coin attribution for ${AccountMode.LIVE.label}.",
                    color = TextPrimary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onResetReport(AccountMode.LIVE, uiState.selectedTimeframe)
                        showResetDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = TextPrimary)
                ) {
                    Text("Reset ${uiState.selectedTimeframe}", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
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
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Performance Reports", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (isSimulatedMode) "Simulated Mode Execution Attribution" else "Live Account Execution Attribution",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(
                        text = if (isSimulatedMode) "SIMULATED" else AccountMode.LIVE.label,
                        color = if (isSimulatedMode) WarningAmber else AlertRed
                    )
                }



                ScrollableFilterRow(
                    options = listOf("Weekly", "Monthly", "Yearly", "Overall"),
                    selectedOption = uiState.selectedTimeframe,
                    onSelect = onSelectTimeframe
                )
            }
        }

        item {
            TradingCard(borderColor = if (isLive) AlertRed.copy(alpha = 0.45f) else CardBorder) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${if (isSimulatedMode) "SIMULATED" else AccountMode.LIVE.label} SUMMARY (${uiState.selectedTimeframe.uppercase()})",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = AlertRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.6f)),
                        modifier = Modifier.clickable { showResetDialog = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = "Reset ${uiState.selectedTimeframe} Report",
                                tint = AlertRed,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Reset ${uiState.selectedTimeframe}",
                                color = AlertRed,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = if (isLive) {
                            String.format(Locale.US, "%+.4f USDT", netPnl)
                        } else {
                            String.format(Locale.US, "%+.2f USDT", netPnl)
                        },
                        color = if (netPnl >= 0) EmeraldAccent else AlertRed,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = String.format(Locale.US, "%+.2f%% Net", netPct),
                        color = if (netPnl >= 0) EmeraldAccent else AlertRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ElevatedSubSurface)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SummaryStat("Win Rate", String.format(Locale.US, "%.1f%%", avgWinRate))
                    SummaryStat("Profit Factor", String.format(Locale.US, "%.2f", profitFactor))
                    SummaryStat("Max DD", String.format(Locale.US, "%.1f%%", maxDdPct))
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ElevatedSubSurface)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SummaryStat("Closed Trades", "$totalTrades")
                    SummaryStat("Avg Win/Loss", if (totalTrades == 0) "0.00 R" else String.format(Locale.US, "%.2f R", profitFactor))
                    SummaryStat(
                        label = if (isLive) "Active Pairs" else "Live Qualified",
                        value = "$qualifiedCount Coins"
                    )
                }
            }
        }

        item {
            TradingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${if (isSimulatedMode) "SIMULATED" else AccountMode.LIVE.label} PER-COIN ATTRIBUTION",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    StatusBadge(
                        text = "${accountCoins.size} COINS",
                        color = if (isLive) AlertRed else EmeraldAccent
                    )
                }

                if (accountCoins.isEmpty()) {
                    Text(
                        text = "No ${uiState.selectedTimeframe.lowercase()} ${if (isSimulatedMode) "simulated" else "live"} trades recorded yet.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                } else {
                    accountCoins.forEach { coin ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(coin.symbol, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    StatusBadge(
                                        text = if (coin.isSimulated || isSimulatedMode) {
                                            "SIMULATED"
                                        } else if (isLive) {
                                            "LIVE ACTIVE"
                                        } else {
                                            "PAPER INCUBATION"
                                        },
                                        color = if (coin.isSimulated || isSimulatedMode) WarningAmber else EmeraldAccent
                                    )
                                }
                                Text(
                                    text = "${coin.trades} trades • Win Rate: ${coin.winRatePct}%",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = if (isLive) {
                                    String.format(Locale.US, "%+.4f", coin.realizedPnl)
                                } else {
                                    String.format(Locale.US, "%+.2f", coin.realizedPnl)
                                },
                                color = if (coin.realizedPnl >= 0) EmeraldAccent else AlertRed,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = TextMuted, fontSize = 10.sp)
        Text(text = value, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}
