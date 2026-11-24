package com.autonomous.aitrading.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.model.AccountMode
import com.autonomous.aitrading.model.AppUiState
import com.autonomous.aitrading.ui.components.EdgeToEdgePillRow
import com.autonomous.aitrading.ui.components.StatusBadge
import com.autonomous.aitrading.ui.components.TradingCard
import com.autonomous.aitrading.ui.theme.*

@Composable
fun ErrorLogScreen(
    uiState: AppUiState,
    onSelectAccount: (AccountMode) -> Unit,
    onClearLogs: (AccountMode) -> Unit
) {
    val isLive = uiState.activeAccount == AccountMode.LIVE
    val activeLogs = if (isLive) uiState.liveErrorLogs else uiState.paperErrorLogs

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
                        Text("Error Log", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (isLive) {
                                "Isolated Live Account Diagnostics & Exchange Faults"
                            } else {
                                "Isolated Paper Account Diagnostics & Simulation Logs"
                            },
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(
                        text = if (isLive) "LIVE LOGS" else "PAPER LOGS",
                        color = if (isLive) AlertRed else EmeraldAccent
                    )
                }

                EdgeToEdgePillRow(
                    options = listOf(AccountMode.PAPER.label, AccountMode.LIVE.label),
                    selectedIndex = if (isLive) 1 else 0,
                    onSelect = { idx ->
                        onSelectAccount(if (idx == 0) AccountMode.PAPER else AccountMode.LIVE)
                    },
                    activeColor = if (isLive) AlertRed else EmeraldAccent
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
                        text = "${uiState.activeAccount.label} ERROR LOG (${activeLogs.size})",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { onClearLogs(uiState.activeAccount) }) {
                        Text("Clear Log", color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                if (activeLogs.isEmpty()) {
                    Text(
                        text = "No actionable runtime exceptions recorded for ${uiState.activeAccount.label}.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                } else {
                    activeLogs.forEach { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedSubSurface)
                                .border(1.dp, AlertRed.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(entry.source, color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(entry.timestamp, color = TextMuted, fontSize = 10.sp)
                            }
                            Text(
                                text = entry.message,
                                color = TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
