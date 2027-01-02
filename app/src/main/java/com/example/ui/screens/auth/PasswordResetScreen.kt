package com.example.ui.screens.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.SecretQuestionInfo
import com.example.ui.components.AtmosphericGlassBackground
import com.example.ui.components.EightDigitOtpInput
import com.example.ui.components.GlassCard
import com.example.ui.components.GlowingPrimaryButton
import com.example.ui.components.MicroLabel
import com.example.ui.components.SubScreenTopRow
import com.example.ui.components.glassFieldColors
import com.example.ui.theme.ComplianceTheme
import kotlinx.coroutines.delay

private fun formatResendCountdown(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val m = safe / 60
    val s = (safe % 60).toString().padStart(2, '0')
    return "$m:$s"
}

@Composable
fun PasswordResetScreen(
    initialEmail: String = "",
    isEmailLocked: Boolean = false,
    isLoading: Boolean,
    onLookupSecretQuestion: (email: String, onResult: (SecretQuestionInfo?, String?) -> Unit) -> Unit,
    onResetWithSecret: (
        email: String,
        secretAnswer: String,
        newPassword: String,
        confirmPassword: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onSendResetOtp: (email: String, onResult: (Boolean, String?) -> Unit) -> Unit,
    onVerifyOtpAndReset: (
        email: String,
        code: String,
        newPassword: String,
        confirmPassword: String,
        onResult: (Boolean, String?) -> Unit
    ) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val ext = ComplianceTheme.extended
    val cyan = Color(0xFF0EA5E9)
    val violet = Color(0xFF7C3AED)
    val indigo = Color(0xFF4F46E5)

    // 0 = Secret Code | 1 = Email Code
    var method by remember { mutableIntStateOf(0) }
    var email by remember(initialEmail) { mutableStateOf(initialEmail) }
    var secretQuestion by remember { mutableStateOf<String?>(null) }
    var secretAnswer by remember { mutableStateOf("") }
    var otpSent by remember { mutableStateOf(false) }
    var otpCode by remember { mutableStateOf("") }
    var resendSecondsLeft by remember { mutableIntStateOf(0) }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showAnswer by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var successMsg by remember { mutableStateOf<String?>(null) }
    var resetCompleted by remember { mutableStateOf(false) }

    val effectiveEmail = if (isEmailLocked) initialEmail.trim() else email.trim()

    LaunchedEffect(resendSecondsLeft) {
        if (resendSecondsLeft > 0) {
            delay(1000L)
            resendSecondsLeft -= 1
        }
    }

    AtmosphericGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            SubScreenTopRow(
                title = "Reset Password",
                subtitle = if (isEmailLocked) "Account recovery" else "Sign-in recovery",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                GlassCard(
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                    cornerRadius = 28.dp,
                    contentPadding = 22.dp
                ) {
                    if (resetCompleted) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(ext.emerald, cyan))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                            Text(
                                text = "Password Updated",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Your new password is active across Compliance and Appraisal.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(4.dp))
                            GlowingPrimaryButton(
                                onClick = onBack,
                                containerColor = ext.emerald,
                                contentColor = Color.White,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isEmailLocked) "Done" else "Back to Sign In", fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    } else {
                        // Centered Hero Icon & Header
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(cyan, indigo, violet))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "Recover Password",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Verify with your Secret Code or an 8-digit Email Code.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        // Segmented Switcher (`Secret Code` | `Email Code`)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape)
                                .background(ext.glassBottom)
                                .border(1.dp, ext.glassRimEnd, CircleShape)
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                Triple(0, "Secret Code", Icons.Default.Key to cyan),
                                Triple(1, "Email Code", Icons.Default.MarkEmailRead to violet)
                            ).forEach { (idx, label, iconColor) ->
                                val selected = method == idx
                                val accent = iconColor.second
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(CircleShape)
                                        .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
                                        .border(
                                            1.dp,
                                            if (selected) accent.copy(alpha = 0.45f) else Color.Transparent,
                                            CircleShape
                                        )
                                        .clickable {
                                            method = idx
                                            errorMsg = null
                                            successMsg = null
                                        }
                                        .padding(vertical = 9.dp, horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = iconColor.first,
                                        contentDescription = null,
                                        tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        // Email Input (Locked when signed in)
                        OutlinedTextField(
                            value = if (isEmailLocked) initialEmail else email,
                            onValueChange = {
                                if (!isEmailLocked) {
                                    email = it
                                    secretQuestion = null
                                    errorMsg = null
                                    successMsg = null
                                }
                            },
                            readOnly = isEmailLocked,
                            label = { Text("Official School Email") },
                            leadingIcon = { Icon(Icons.Default.AlternateEmail, contentDescription = null) },
                            trailingIcon = if (isEmailLocked) {
                                { Icon(Icons.Default.Lock, contentDescription = "Email locked", modifier = Modifier.size(18.dp)) }
                            } else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            singleLine = true,
                            colors = glassFieldColors(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reset_email_input")
                        )
                        if (isEmailLocked) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Email is locked to your signed-in account.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        if (method == 0) {
                            // METHOD 1: SECRET CODE
                            if (secretQuestion == null) {
                                GlowingPrimaryButton(
                                    onClick = {
                                        errorMsg = null
                                        successMsg = null
                                        onLookupSecretQuestion(effectiveEmail) { info, err ->
                                            if (info != null && info.hasQuestion) {
                                                secretQuestion = info.secretQuestion
                                            } else {
                                                errorMsg = err ?: "No Secret Question set yet. Switch to Email Code to reset."
                                            }
                                        }
                                    },
                                    enabled = !isLoading && effectiveEmail.contains("@"),
                                    modifier = Modifier.fillMaxWidth().testTag("send_reset_link_button")
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Checking...")
                                    } else {
                                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Find Secret Question", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            } else {
                                Surface(
                                    color = cyan.copy(alpha = 0.11f),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, cyan.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        MicroLabel("Secret Question", color = cyan)
                                        Text(
                                            text = secretQuestion.orEmpty(),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = secretAnswer,
                                    onValueChange = { secretAnswer = it; errorMsg = null },
                                    label = { Text("Secret Code Answer") },
                                    trailingIcon = {
                                        IconButton(onClick = { showAnswer = !showAnswer }) {
                                            Icon(
                                                if (showAnswer) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = "Toggle answer"
                                            )
                                        }
                                    },
                                    visualTransformation = if (showAnswer) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    colors = glassFieldColors(),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = newPassword,
                                    onValueChange = { newPassword = it },
                                    label = { Text("New Password (min 6 chars)") },
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = "Toggle password"
                                            )
                                        }
                                    },
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    colors = glassFieldColors(),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = confirmPassword,
                                    onValueChange = { confirmPassword = it },
                                    label = { Text("Confirm New Password") },
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    colors = glassFieldColors(),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(14.dp))
                                GlowingPrimaryButton(
                                    onClick = {
                                        errorMsg = null
                                        onResetWithSecret(effectiveEmail, secretAnswer, newPassword, confirmPassword) {
                                            resetCompleted = true
                                        }
                                    },
                                    enabled = !isLoading && secretAnswer.isNotBlank() && newPassword.length >= 6,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    } else {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Update Password", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        } else {
                            // METHOD 2: 8-DIGIT EMAIL CODE
                            if (!otpSent) {
                                Text(
                                    text = "We will send an 8-digit verification code to your email.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(12.dp))
                                GlowingPrimaryButton(
                                    onClick = {
                                        if (resendSecondsLeft > 0) return@GlowingPrimaryButton
                                        errorMsg = null
                                        successMsg = null
                                        onSendResetOtp(effectiveEmail) { ok, err ->
                                            if (ok) {
                                                otpSent = true
                                                resendSecondsLeft = 120
                                                successMsg = "8-digit reset code sent to $effectiveEmail."
                                            } else {
                                                errorMsg = err ?: "Could not send reset code."
                                            }
                                        }
                                    },
                                    enabled = !isLoading && resendSecondsLeft == 0 && effectiveEmail.contains("@"),
                                    containerColor = violet,
                                    contentColor = Color.White,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Sending Code...")
                                    } else {
                                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Send 8-Digit Code", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    MicroLabel("Enter 8-Digit Email Code")
                                    Text(
                                        text = "${otpCode.count { it.isDigit() }}/8",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        color = violet
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                EightDigitOtpInput(
                                    value = otpCode,
                                    onValueChange = { otpCode = it; errorMsg = null },
                                    accentColor = violet,
                                    enabled = !isLoading
                                )
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = newPassword,
                                    onValueChange = { newPassword = it },
                                    label = { Text("New Password (min 6 chars)") },
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = "Toggle password"
                                            )
                                        }
                                    },
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    colors = glassFieldColors(),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = confirmPassword,
                                    onValueChange = { confirmPassword = it },
                                    label = { Text("Confirm New Password") },
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    colors = glassFieldColors(),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(14.dp))
                                GlowingPrimaryButton(
                                    onClick = {
                                        errorMsg = null
                                        successMsg = null
                                        onVerifyOtpAndReset(effectiveEmail, otpCode, newPassword, confirmPassword) { ok, err ->
                                            if (ok) {
                                                resetCompleted = true
                                            } else {
                                                errorMsg = err ?: "Invalid or expired verification code."
                                            }
                                        }
                                    },
                                    enabled = !isLoading && otpCode.count { it.isDigit() } >= 6,
                                    containerColor = violet,
                                    contentColor = Color.White,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                    } else {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Verify & Update Password", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(
                                        enabled = !isLoading && resendSecondsLeft == 0,
                                        onClick = {
                                            errorMsg = null
                                            successMsg = null
                                            onSendResetOtp(effectiveEmail) { ok, err ->
                                                if (ok) {
                                                    resendSecondsLeft = 120
                                                    successMsg = "8-digit reset code sent to $effectiveEmail."
                                                } else {
                                                    errorMsg = err ?: "Could not resend code."
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            if (resendSecondsLeft > 0) Icons.Default.Timer else Icons.Default.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (resendSecondsLeft > 0)
                                                "Resend Code in ${formatResendCountdown(resendSecondsLeft)}"
                                            else
                                                "Resend 8-Digit Code",
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        if (!errorMsg.isNullOrBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                color = ext.rose.copy(alpha = 0.13f),
                                shape = RoundedCornerShape(13.dp),
                                border = BorderStroke(1.dp, ext.rose.copy(alpha = 0.36f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = errorMsg.orEmpty(),
                                    color = ext.rose,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(11.dp)
                                )
                            }
                        }
                        if (!successMsg.isNullOrBlank() && errorMsg.isNullOrBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                color = ext.emerald.copy(alpha = 0.13f),
                                shape = RoundedCornerShape(13.dp),
                                border = BorderStroke(1.dp, ext.emerald.copy(alpha = 0.36f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = successMsg.orEmpty(),
                                    color = ext.emerald,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(11.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}
