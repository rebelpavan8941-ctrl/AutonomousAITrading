package com.autonomous.aitrading.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonomous.aitrading.security.DeviceAccessManager
import com.autonomous.aitrading.sync.ReinstallVaultManager
import com.autonomous.aitrading.ui.components.TradingCard
import com.autonomous.aitrading.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun UserLoginScreen(
    onLoggedIn: (name: String, email: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val deviceId = remember { DeviceAccessManager.getDeviceId(context) }

    // 0 = Login (Existing / New Phone / Reinstall), 1 = Create Account (First-Time), 2 = Forgot Password
    var authMode by remember {
        mutableIntStateOf(
            if (DeviceAccessManager.getSavedUserEmail(context).isBlank()) 1 else 0
        )
    }

    var fullName by remember { mutableStateOf(DeviceAccessManager.getSavedUserName(context)) }
    var email by remember { mutableStateOf(DeviceAccessManager.getSavedUserEmail(context)) }
    var password by remember { mutableStateOf("") }

    // Create Account states
    var agreementAccepted by remember { mutableStateOf(false) }
    var showFullAgreementDialog by remember { mutableStateOf(false) }
    var signupCodeSent by remember { mutableStateOf(false) }
    var signupOtpInput by remember { mutableStateOf("") }

    // Forgot Password states
    var resetCodeSent by remember { mutableStateOf(false) }
    var sameDeviceVerified by remember { mutableStateOf(false) }
    var resetOtpInput by remember { mutableStateOf("") }
    var newPasswordInput by remember { mutableStateOf("") }

    var infoMsg by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }

    val loginServerDownMsg by DeviceAccessManager.serverDownPopupMessage.collectAsState()
    if (loginServerDownMsg != null) {
        AlertDialog(
            onDismissRequest = { DeviceAccessManager.dismissServerDownPopup() },
            containerColor = CardSurface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.WifiOff, contentDescription = null, tint = AlertRed, modifier = Modifier.size(20.dp))
                    Text("Server Not Connected", color = AlertRed, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                }
            },
            text = {
                Text(
                    text = loginServerDownMsg!!,
                    color = TextPrimary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        DeviceAccessManager.dismissServerDownPopup()
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            DeviceAccessManager.discoverSelfHostedAdminServer(context, forceRescan = true)
                            DeviceAccessManager.refreshSubscriptionAndPaymentState(context)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                ) {
                    Text("RETRY CONNECTION", fontWeight = FontWeight.ExtraBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { DeviceAccessManager.dismissServerDownPopup() }) {
                    Text("Close", color = TextSecondary)
                }
            }
        )
    }

    if (showFullAgreementDialog) {
        AlertDialog(
            onDismissRequest = { showFullAgreementDialog = false },
            containerColor = CardSurface,
            title = {
                Text(
                    text = "User Agreement & Financial Risk Disclosure",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "1. Autonomous AI Trading Software License",
                        color = EmeraldAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Autonomous AI Trading provides algorithmic market analysis, Paper ML training, and automated execution tools connected to your personal exchange account. Subscription access is licensed per verified user account.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                    Text(
                        text = "2. Financial & Leverage Risk Disclosure",
                        color = WarningAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Trading cryptocurrency futures and leveraged derivatives carries a high level of financial risk and may result in partial or total loss of capital. Historical backtests, Paper ML win rates, and AI Copilot signals do not guarantee future profits. You are solely responsible for your leverage, position sizing, and stop-loss configuration.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                    Text(
                        text = "3. Non-Custodial Security & Local Key Encryption",
                        color = EmeraldAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "We never hold custody of your funds and never upload your exchange API keys or secrets to our servers. All exchange API credentials remain encrypted locally on your device using Android Keystore AES-256-GCM.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        agreementAccepted = true
                        showFullAgreementDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                ) {
                    Text("I AGREE & ACCEPT", fontWeight = FontWeight.ExtraBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showFullAgreementDialog = false }) {
                    Text("Close", color = TextSecondary)
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PrimaryCanvas)
            .padding(18.dp),
        contentAlignment = Alignment.Center
    ) {
        TradingCard(borderColor = EmeraldAccent.copy(alpha = 0.55f)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(26.dp))
                    Column {
                        Text("Autonomous AI Trading", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        Text(
                            text = when (authMode) {
                                1 -> "Create Account \u2022 Gmail Verification & Risk Agreement"
                                2 -> "Reset Password \u2022 Auto-Syncs with Admin Server"
                                else -> "Sign In \u2022 Cross-Device Cloud Account Access"
                            },
                            color = EmeraldAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Mode Switcher: Login vs Create Account
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ElevatedSubSurface)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Login" to 0, "Create Account" to 1).forEach { (label, modeIdx) ->
                        val active = authMode == modeIdx
                        Surface(
                            onClick = {
                                authMode = modeIdx
                                errorMsg = null
                                infoMsg = null
                            },
                            color = if (active) EmeraldAccent else androidx.compose.ui.graphics.Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) PrimaryCanvas else TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "Device ID: $deviceId \u2022 Auto-logout after 6 days idle",
                    color = WarningAmber,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )

                if (authMode == 0) {
                    // =============================================================
                    // LOGIN MODE (Existing users, reinstalls, or new phone login)
                    // =============================================================
                    Text(
                        text = "Sign in with your Gmail & Password. Changing phones or reinstalling automatically restores your account and subscription from the Admin Server.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )

                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Gmail / Email Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    var showPassword by remember { mutableStateOf(false) }
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("App Password") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "Hide password" else "Show password",
                                    tint = TextSecondary
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                authMode = 1
                                errorMsg = null
                                infoMsg = null
                            }
                        ) {
                            Text("New user? Create Account", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                authMode = 2
                                resetCodeSent = false
                                sameDeviceVerified = false
                                resetOtpInput = ""
                                newPasswordInput = ""
                                errorMsg = null
                                infoMsg = null
                            }
                        ) {
                            Text("Forgot Password?", color = WarningAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (errorMsg != null) {
                        Text(text = errorMsg!!, color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        onClick = {
                            scope.launch {
                                isLoading = true
                                errorMsg = null
                                val res = DeviceAccessManager.loginOrRegisterUserAccount(
                                    context = context,
                                    fullName = fullName,
                                    email = email,
                                    rawPassword = password,
                                    isExplicitLogin = true
                                )
                                res.onSuccess {
                                    val resolved = DeviceAccessManager.getSavedUserName(context).ifBlank { "Trader" }
                                    ReinstallVaultManager.scheduleAutoSave(context)
                                    onLoggedIn(resolved, email.trim().lowercase())
                                }.onFailure { err ->
                                    errorMsg = err.message
                                }
                                isLoading = false
                            }
                        },
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                    ) {
                        Text(if (isLoading) "SIGNING IN..." else "LOGIN TO ACCOUNT", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                } else if (authMode == 1) {
                    // =============================================================
                    // CREATE ACCOUNT MODE (Gmail Confirmation Code + User Agreement)
                    // =============================================================
                    OutlinedTextField(
                        value = fullName,
                        onValueChange = { fullName = it },
                        label = { Text("Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Gmail / Email Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    var showSignupPassword by remember { mutableStateOf(false) }
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Create App Password (Min 4 chars)") },
                        visualTransformation = if (showSignupPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSignupPassword = !showSignupPassword }) {
                                Icon(
                                    imageVector = if (showSignupPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showSignupPassword) "Hide password" else "Show password",
                                    tint = TextSecondary
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            DeviceAccessManager.discoverSelfHostedAdminServer(context)
                            DeviceAccessManager.refreshSubscriptionAndPaymentState(context)
                        }
                    }

                    // User Agreement & Financial Risk Summary Box + Checkbox
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedSubSurface)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("USER AGREEMENT & FINANCIAL RISK", color = WarningAmber, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                            TextButton(
                                onClick = { showFullAgreementDialog = true },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                            ) {
                                Text("Read Full Terms", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            text = "Crypto & leveraged trading involve substantial risk of loss. Your exchange API keys stay encrypted locally on your device and are never stored on our server.",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = agreementAccepted,
                                onCheckedChange = { agreementAccepted = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = EmeraldAccent,
                                    uncheckedColor = TextSecondary,
                                    checkmarkColor = PrimaryCanvas
                                )
                            )
                            Text(
                                text = "I accept the User Agreement & Financial Risk Disclosure",
                                color = TextPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (!signupCodeSent) {
                        Button(
                            onClick = {
                                scope.launch {
                                    isLoading = true
                                    errorMsg = null
                                    infoMsg = null
                                    val res = DeviceAccessManager.requestSignupEmailCode(
                                        context = context,
                                        fullName = fullName,
                                        email = email,
                                        rawPassword = password,
                                        agreementAccepted = agreementAccepted
                                    )
                                    res.onSuccess { okRes ->
                                        signupCodeSent = true
                                        infoMsg = okRes.message
                                    }.onFailure { err ->
                                        errorMsg = err.message
                                    }
                                    isLoading = false
                                }
                            },
                            enabled = !isLoading,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = WarningAmber, contentColor = PrimaryCanvas)
                        ) {
                            Text(if (isLoading) "SENDING GMAIL CODE..." else "SEND GMAIL CONFIRMATION CODE", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    } else {
                        OutlinedTextField(
                            value = signupOtpInput,
                            onValueChange = { if (it.length <= 6) signupOtpInput = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Enter 6-Digit Gmail Confirmation Code") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            onClick = {
                                scope.launch {
                                    isLoading = true
                                    errorMsg = null
                                    val res = DeviceAccessManager.verifySignupCodeAndCreateAccount(
                                        context = context,
                                        fullName = fullName,
                                        email = email,
                                        rawPassword = password,
                                        codeInput = signupOtpInput,
                                        agreementAccepted = agreementAccepted
                                    )
                                    res.onSuccess {
                                        ReinstallVaultManager.scheduleAutoSave(context)
                                        onLoggedIn(fullName.trim(), email.trim().lowercase())
                                    }.onFailure { err ->
                                        errorMsg = err.message
                                    }
                                    isLoading = false
                                }
                            },
                            enabled = !isLoading && signupOtpInput.length == 6 && agreementAccepted,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                        ) {
                            Text(if (isLoading) "CREATING ACCOUNT..." else "VERIFY CODE & CREATE ACCOUNT", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }

                    if (infoMsg != null) {
                        Text(text = infoMsg!!, color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (errorMsg != null) {
                        Text(text = errorMsg!!, color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    // =============================================================
                    // FORGOT PASSWORD MODE (Auto-replaces password in Admin Server)
                    // =============================================================
                    Text(
                        text = "Enter your registered Gmail. Your new password will automatically replace your old password on the Admin Server.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )

                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Registered Gmail / Email Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (!resetCodeSent) {
                        Button(
                            onClick = {
                                scope.launch {
                                    isLoading = true
                                    errorMsg = null
                                    infoMsg = null
                                    val res = DeviceAccessManager.requestPasswordReset(context, email)
                                    res.onSuccess { ch ->
                                        resetCodeSent = true
                                        sameDeviceVerified = ch.sameDeviceVerified
                                        if (ch.autoFilledOtp.isNotBlank()) resetOtpInput = ch.autoFilledOtp
                                        infoMsg = ch.message
                                    }.onFailure { err ->
                                        errorMsg = err.message
                                    }
                                    isLoading = false
                                }
                            },
                            enabled = !isLoading,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = WarningAmber, contentColor = PrimaryCanvas)
                        ) {
                            Text(if (isLoading) "VERIFYING EMAIL..." else "VERIFY EMAIL & CONTINUE", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    } else {
                        if (!sameDeviceVerified) {
                            OutlinedTextField(
                                value = resetOtpInput,
                                onValueChange = { if (it.length <= 6) resetOtpInput = it.filter { ch -> ch.isDigit() } },
                                label = { Text("6-Digit Reset Code from Admin") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        var showResetPassword by remember { mutableStateOf(false) }
                        OutlinedTextField(
                            value = newPasswordInput,
                            onValueChange = { newPasswordInput = it },
                            label = { Text("New Password (Min 4 chars)") },
                            visualTransformation = if (showResetPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showResetPassword = !showResetPassword }) {
                                    Icon(
                                        imageVector = if (showResetPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showResetPassword) "Hide password" else "Show password",
                                        tint = TextSecondary
                                    )
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            onClick = {
                                scope.launch {
                                    isLoading = true
                                    errorMsg = null
                                    val res = DeviceAccessManager.confirmPasswordReset(context, email, resetOtpInput, newPasswordInput)
                                    res.onSuccess {
                                        val resolvedName = DeviceAccessManager.getSavedUserName(context).ifBlank { fullName.ifBlank { "Trader" } }
                                        ReinstallVaultManager.scheduleAutoSave(context)
                                        onLoggedIn(resolvedName, email.trim().lowercase())
                                    }.onFailure { err ->
                                        errorMsg = err.message
                                    }
                                    isLoading = false
                                }
                            },
                            enabled = !isLoading,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                        ) {
                            Text(if (isLoading) "UPDATING PASSWORD..." else "RESET PASSWORD & LOGIN", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }

                    if (infoMsg != null) {
                        Text(text = infoMsg!!, color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (errorMsg != null) {
                        Text(text = errorMsg!!, color = AlertRed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }

                    TextButton(
                        onClick = {
                            authMode = 0
                            errorMsg = null
                            infoMsg = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Back to Login", color = TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun GitHubActivationDialog(
    onDismiss: () -> Unit,
    onActivatedAndSyncNow: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val deviceId = remember { DeviceAccessManager.getDeviceId(context) }
    val userName = remember { DeviceAccessManager.getSavedUserName(context).ifBlank { "Trader" } }
    val userEmail = remember { DeviceAccessManager.getSavedUserEmail(context) }

    var payConfig by remember { mutableStateOf(DeviceAccessManager.getPaymentConfig(context)) }
    var subState by remember { mutableStateOf(DeviceAccessManager.getUserSubscriptionState(context)) }
    var utrInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }

    val effectiveUpiId = subState.upiId.ifBlank { payConfig.upiId }
    val effectivePayee = subState.payeeName.ifBlank { payConfig.payeeName }
    val effectiveQrB64 = subState.upiQrBase64.ifBlank { payConfig.upiQrBase64 }

    val amountLockedUpiUri = remember(effectiveUpiId, effectivePayee, subState.currentPriceInr, deviceId, subState.cycle) {
        com.autonomous.aitrading.security.UpiQrGenerator.buildAmountLockedUpiUri(
            upiId = effectiveUpiId,
            payeeName = effectivePayee,
            amountInr = subState.currentPriceInr,
            deviceId = deviceId,
            cycle = subState.cycle
        )
    }

    val qrBitmap = remember(amountLockedUpiUri, effectiveQrB64) {
        val dynamicBmp = com.autonomous.aitrading.security.UpiQrGenerator.generateQrBitmap(amountLockedUpiUri, 420)
        if (dynamicBmp != null) {
            dynamicBmp.asImageBitmap()
        } else {
            try {
                if (effectiveQrB64.isNotBlank()) {
                    val bytes = Base64.decode(effectiveQrB64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                } else null
            } catch (_: Throwable) {
                null
            }
        }
    }

    val upiPaymentLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val rawResp = activityResult.data?.getStringExtra("response").orEmpty()
        val extraStatus = activityResult.data?.getStringExtra("Status").orEmpty()
        var parsedStatus = extraStatus
        var parsedTxnRef = activityResult.data?.getStringExtra("txnRef")
            ?: activityResult.data?.getStringExtra("txnId")
            ?: activityResult.data?.getStringExtra("ApprovalRefNo")
            ?: ""

        if (rawResp.isNotBlank()) {
            rawResp.split("&").forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = pair.substring(0, eq).trim().lowercase()
                    val v = pair.substring(eq + 1).trim()
                    if (k == "status" && v.isNotBlank()) parsedStatus = v
                    if ((k == "txnref" || k == "txnid" || k == "approvalrefno") && v.isNotBlank()) parsedTxnRef = v
                }
            }
        }

        if (parsedTxnRef.isNotBlank() && utrInput.isBlank()) {
            utrInput = parsedTxnRef
        }
        if (parsedStatus.equals("FAILURE", ignoreCase = true) || parsedStatus.equals("FAILED", ignoreCase = true)) {
            isError = true
            feedbackMsg = "UPI payment was cancelled or failed. Please try again."
        } else {
            isError = false
            feedbackMsg = "Returned from UPI app. Please upload your payment screenshot below ? within 24 hrs (or sometimes within 48 hrs, mostly within 24 hrs) your account will get activated."
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val latest = DeviceAccessManager.refreshSubscriptionAndPaymentState(context)
            subState = latest
            payConfig = DeviceAccessManager.getPaymentConfig(context)
            if (DeviceAccessManager.isGithubActivated(context) || latest.status == "ACTIVE") {
                try { focusManager.clearFocus(force = true) } catch (_: Throwable) {}
                ReinstallVaultManager.scheduleAutoSave(context)
                onActivatedAndSyncNow()
                break
            }
            kotlinx.coroutines.delay(4_000L)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(22.dp))
                Column {
                    Text(
                        text = if (subState.cycle <= 1) "1st Month Pro Activation (INR ${subState.currentPriceInr})" else "Month #${subState.cycle} Renewal (INR ${subState.currentPriceInr})",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "31-Day AI Engine Access \u2022 ID: $deviceId",
                        color = EmeraldAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(ElevatedSubSurface)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("User: $userName ($userEmail)", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Amount Set by Admin: INR ${subState.currentPriceInr} for 31 days. Scan QR or tap Pay \u2014 amount auto-fills & activates immediately upon UPI PIN payment.",
                        color = WarningAmber,
                        fontSize = 10.sp
                    )
                }

                if (subState.isOtpValidNow) {
                    val minsLeft = ((subState.otpExpiresAtMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L)
                    val hrsLeft = minsLeft / 60L
                    val remMins = minsLeft % 60L
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(EmeraldAccent.copy(alpha = 0.16f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("ADMIN APPROVED \u2022 YOUR 48H ACTIVATION PASSWORD:", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(subState.inAppOtpCode, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                            TextButton(onClick = { pinInput = subState.inAppOtpCode }) {
                                Text("AUTO-FILL", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                        Text("Valid for ${hrsLeft}h ${remMins}m \u2022 Auto-locks after 31 days of activation.", color = TextSecondary, fontSize = 10.sp)
                    }
                }

                if (effectiveUpiId.isNotBlank() || qrBitmap != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSubSurface)
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("SCAN AMOUNT-LOCKED UPI QR (INR ${subState.currentPriceInr})", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(androidx.compose.ui.graphics.Color.White)
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = qrBitmap,
                                    contentDescription = "Amount-Locked UPI QR Code",
                                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 160.dp, max = 260.dp)
                                )
                            }
                            Text(
                                text = "Scanning in GPay / PhonePe / Paytm auto-locks INR ${subState.currentPriceInr}",
                                color = TextSecondary,
                                fontSize = 9.sp
                            )
                        }
                        if (effectiveUpiId.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("UPI: $effectiveUpiId", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("UPI ID", effectiveUpiId))
                                    isError = false
                                    feedbackMsg = "Copied UPI ID: $effectiveUpiId"
                                }) {
                                    Text("Copy", color = EmeraldAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            fun launchSpecificUpiApp(pkgName: String?) {
                                try {
                                    val uri = Uri.parse(amountLockedUpiUri)
                                    if (!pkgName.isNullOrBlank()) {
                                        val direct = Intent(Intent.ACTION_VIEW, uri).apply { setPackage(pkgName) }
                                        if (direct.resolveActivity(context.packageManager) != null) {
                                            upiPaymentLauncher.launch(direct)
                                            return
                                        }
                                    }
                                    val fallback = Intent(Intent.ACTION_VIEW, uri)
                                    upiPaymentLauncher.launch(Intent.createChooser(fallback, "Pay INR ${subState.currentPriceInr} via UPI"))
                                } catch (_: Throwable) {
                                    isError = true
                                    feedbackMsg = "No UPI app found on this device. Scan the QR code above with any UPI app."
                                }
                            }

                            Text("PAY INR ${subState.currentPriceInr} DIRECTLY VIA UPI APP", color = EmeraldAccent, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = { launchSpecificUpiApp("com.phonepe.app") },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                                ) {
                                    Text("PhonePe", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                Button(
                                    onClick = { launchSpecificUpiApp("com.google.android.apps.nbu.paisa.user") },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                                ) {
                                    Text("Google Pay", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = { launchSpecificUpiApp("net.one97.paytm") },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
                                ) {
                                    Text("Paytm", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                OutlinedButton(
                                    onClick = { launchSpecificUpiApp(null) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Other UPI", color = EmeraldAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }

                        var sizeLimitAlertMsg by remember { mutableStateOf<String?>(null) }
                        if (sizeLimitAlertMsg != null) {
                            AlertDialog(
                                onDismissRequest = { sizeLimitAlertMsg = null },
                                containerColor = CardSurface,
                                title = { Text("Screenshot Too Large", color = AlertRed, fontWeight = FontWeight.ExtraBold) },
                                text = { Text(sizeLimitAlertMsg!!, color = TextPrimary, fontSize = 12.sp) },
                                confirmButton = {
                                    TextButton(onClick = { sizeLimitAlertMsg = null }) {
                                        Text("OK", color = EmeraldAccent, fontWeight = FontWeight.Bold)
                                    }
                                }
                            )
                        }
                        val screenshotPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            androidx.activity.result.contract.ActivityResultContracts.GetContent()
                        ) { uri ->
                            if (uri != null) {
                                scope.launch {
                                    isBusy = true
                                    val upRes = DeviceAccessManager.submitPaymentScreenshot(context, uri, utrInput)
                                    upRes.onSuccess { msg ->
                                        isError = false
                                        feedbackMsg = msg
                                    }.onFailure { err ->
                                        val m = err.message ?: "Upload failed"
                                        isError = true
                                        feedbackMsg = m
                                        if (m.contains("15 MB")) sizeLimitAlertMsg = m
                                    }
                                    isBusy = false
                                }
                            }
                        }

                        OutlinedTextField(
                            value = utrInput,
                            onValueChange = { utrInput = it },
                            label = { Text("Optional: 12-Digit UTR Number (Auto-read from screenshot)", fontSize = 10.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { screenshotPickerLauncher.launch("image/*") },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = WarningAmber, contentColor = PrimaryCanvas)
                            ) {
                                Text(if (isBusy) "UPLOADING..." else "UPLOAD PAYMENT SCREENSHOT", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        subState = DeviceAccessManager.refreshSubscriptionAndPaymentState(context)
                                        payConfig = DeviceAccessManager.getPaymentConfig(context)
                                        if (DeviceAccessManager.isGithubActivated(context) || subState.status == "ACTIVE") {
                                            onActivatedAndSyncNow()
                                        } else {
                                            isError = false
                                            feedbackMsg = "Synced latest subscription & amount (INR ${subState.currentPriceInr})."
                                        }
                                        isBusy = false
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = EmeraldAccent)
                            }
                        }
                        Text(
                            text = "Note: After payment screenshot submission, within 24 hrs (or sometimes within 48 hrs, mostly within 24 hrs) your account will get activated. You can upload a photo under 15 MB (max 20 MB limit).",
                            color = WarningAmber,
                            fontSize = 9.sp,
                            lineHeight = 13.sp
                        )
                    }
                }

                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { if (it.length <= 6) pinInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Or Enter 6-Digit Activation Password (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (feedbackMsg != null) {
                    Text(
                        text = feedbackMsg!!,
                        color = if (isError) AlertRed else EmeraldAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    scope.launch {
                        isBusy = true
                        val res = DeviceAccessManager.verifyPasswordAndActivateSubscription(context, pinInput)
                        res.onSuccess {
                            isError = false
                            try { focusManager.clearFocus(force = true) } catch (_: Throwable) {}
                            ReinstallVaultManager.scheduleAutoSave(context)
                            onActivatedAndSyncNow()
                        }.onFailure { err ->
                            isError = true
                            feedbackMsg = err.message
                        }
                        isBusy = false
                    }
                },
                enabled = !isBusy && pinInput.length == 6,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent, contentColor = PrimaryCanvas)
            ) {
                Text("ACTIVATE WITH PIN", fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = TextSecondary)
            }
        }
    )
}
