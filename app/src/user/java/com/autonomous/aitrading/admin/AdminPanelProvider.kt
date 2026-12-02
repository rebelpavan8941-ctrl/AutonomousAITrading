package com.autonomous.aitrading.admin

import androidx.compose.runtime.Composable
import com.autonomous.aitrading.model.AppUiState

/**
 * Zero-code User flavor stub: Admin Panel UI, endpoints & governance controls are NOT compiled into User APK.
 */
object AdminPanelProvider {
    const val isAdminEdition: Boolean = false

    @Composable
    fun AdminPanelMenuCard(onOpenAdminPanel: () -> Unit) {
        // Intentionally empty in User APK
    }

    @Composable
    fun AdminPanelScreenContent(uiState: AppUiState) {
        // Intentionally empty in User APK
    }
}
