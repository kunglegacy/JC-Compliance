package com.example.ui.screens.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ui.components.AtmosphericGlassBackground
import com.example.ui.components.EightDigitOtpInput
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconHalo
import com.example.ui.components.GlowingPrimaryButton
import com.example.ui.components.MicroLabel
import com.example.ui.components.SubScreenTopRow
import com.example.ui.components.glassFieldColors
import com.example.ui.theme.ComplianceTheme
import kotlinx.coroutines.delay

@Composable
fun ChangePasswordScreen(
    isLoading: Boolean,
    userEmail: String = "",
    mySecretQuestion: String = "",
    hasSecretQuestion: Boolean = false,
    onChangePasswordWithSecret: (secretAnswer: String, newPass: String, confirm: String, onSuccess: () -> Unit) -> Unit,
    onChangePassword: (current: String, newPass: String, confirm: String, onSuccess: () -> Unit) -> Unit,
    onSaveSecretQuestion: (question: String, answer: String, currentPassword: String, onSuccess: () -> Unit) -> Unit,
    onSendSecretResetOtp: (onResult: (Boolean, String?) -> Unit) -> Unit,
    onVerifyOtpAndResetSecretQuestion: (code: String, question: String, answer: String, onSuccess: () -> Unit) -> Unit,
    onForgotPassword: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val ext = ComplianceTheme.extended
    val violet = androidx.compose.ui.graphics.Color(0xFF7C3AED)
    var useSecretMode by remember { mutableStateOf(true) }
    var secretAnswer by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showCurrent by remember { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }

    var sqQuestion by remember(mySecretQuestion) { mutableStateOf(mySecretQuestion) }
    var sqAnswer by remember { mutableStateOf("") }
    var sqOtpSent by remember { mutableStateOf(false) }
    var sqOtpCode by remember { mutableStateOf("") }
    var sqResendLeft by remember { mutableIntStateOf(0) }
    var sqOtpError by remember { mutableStateOf<String?>(null) }
    var sqOtpInfo by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(sqResendLeft) {
        if (sqResendLeft > 0) {
            delay(1000L)
            sqResendLeft -= 1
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
                title = "Password & Secret Key",
                subtitle = "Shared with JC-BEST Appraisal",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 560.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    GlassIconHalo(icon = Icons.Default.Key, tint = MaterialTheme.colorScheme.primary)

                    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 26.dp, contentPadding = 18.dp) {
                        MicroLabel("Reset / Change Password")
                        Spacer(Modifier.height(10.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(true to "Secret Key", false to "Current Password").forEach { (isSecret, label) ->
                                val selected = useSecretMode == isSecret
                                Surface(
                                    onClick = { useSecretMode = isSecret },
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.primary else ext.glassBottom,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else ext.glassRimEnd
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        if (useSecretMode) {
                            Surface(
                                color = ext.glassBottom,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, ext.glassRimEnd),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    MicroLabel(if (hasSecretQuestion) "Appraisal Secret Question" else "Not Configured")
                                    Text(
                                        text = if (hasSecretQuestion) mySecretQuestion else "Configure your Secret Key in the card below first.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            if (hasSecretQuestion) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = secretAnswer,
                                    onValueChange = { secretAnswer = it },
                                    label = { Text("Secret Answer") },
                                    singleLine = true,
                                    colors = glassFieldColors(),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            OutlinedTextField(
                                value = currentPassword,
                                onValueChange = { currentPassword = it },
                                label = { Text("Current / Old Password") },
                                trailingIcon = {
                                    IconButton(onClick = { showCurrent = !showCurrent }) {
                                        Icon(
                                            if (showCurrent) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Toggle visibility"
                                        )
                                    }
                                },
                                visualTransformation = if (showCurrent) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                colors = glassFieldColors(),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("change_pw_current_input")
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = { newPassword = it },
                            label = { Text("New Password") },
                            trailingIcon = {
                                IconButton(onClick = { showNew = !showNew }) {
                                    Icon(
                                        if (showNew) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle visibility"
                                    )
                                }
                            },
                            visualTransformation = if (showNew) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            colors = glassFieldColors(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("change_pw_new_input")
                        )

                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            label = { Text("Confirm New Password") },
                            visualTransformation = if (showNew) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            colors = glassFieldColors(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("change_pw_confirm_input")
                        )

                        Spacer(Modifier.height(18.dp))

                        GlowingPrimaryButton(
                            onClick = {
                                if (useSecretMode) {
                                    onChangePasswordWithSecret(secretAnswer, newPassword, confirmPassword) {
                                        secretAnswer = ""
                                        newPassword = ""
                                        confirmPassword = ""
                                    }
                                } else {
                                    onChangePassword(currentPassword, newPassword, confirmPassword) {
                                        currentPassword = ""
                                        newPassword = ""
                                        confirmPassword = ""
                                    }
                                }
                            },
                            enabled = !isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("change_pw_submit_button")
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Updating...")
                            } else {
                                Icon(Icons.Default.Key, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Update Password", fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }

                    // Set / Email-OTP-Gated Reset for Shared Secret Question & Code
                    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 26.dp, contentPadding = 18.dp) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            MicroLabel(if (hasSecretQuestion) "Reset Secret Question & Code" else "Set Secret Question & Code")
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (hasSecretQuestion)
                                "Changing an existing Secret Key requires an 8-digit Email Code or an Administrator reset."
                            else
                                "Synced across Appraisal & Compliance for instant password resets.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (hasSecretQuestion) {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                color = ext.glassBottom,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ext.glassRimEnd),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                text = userEmail.ifBlank { "Signed-in email" },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1
                                            )
                                        }
                                        val mins = sqResendLeft / 60
                                        val secs = (sqResendLeft % 60).toString().padStart(2, '0')
                                        OutlinedButton(
                                            enabled = !isLoading && sqResendLeft == 0,
                                            shape = CircleShape,
                                            onClick = {
                                                sqOtpError = null
                                                sqOtpInfo = null
                                                onSendSecretResetOtp { ok, err ->
                                                    if (ok) {
                                                        sqOtpSent = true
                                                        sqResendLeft = 120
                                                        sqOtpInfo = "8-digit verification code sent to $userEmail."
                                                    } else {
                                                        sqOtpError = err ?: "Could not send verification code."
                                                    }
                                                }
                                            }
                                        ) {
                                            if (sqResendLeft > 0) {
                                                Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("$mins:$secs", fontWeight = FontWeight.Bold)
                                            } else {
                                                Text(if (sqOtpSent) "Resend Code" else "Send 8-Digit Code", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }

                                    if (sqOtpSent) {
                                        EightDigitOtpInput(
                                            value = sqOtpCode,
                                            onValueChange = { sqOtpCode = it; sqOtpError = null },
                                            accentColor = violet,
                                            enabled = !isLoading
                                        )
                                    }
                                    if (!sqOtpError.isNullOrBlank()) {
                                        Text(sqOtpError.orEmpty(), color = ext.rose, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    } else if (!sqOtpInfo.isNullOrBlank()) {
                                        Text(sqOtpInfo.orEmpty(), color = ext.emerald, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = sqQuestion,
                            onValueChange = { sqQuestion = it },
                            label = { Text(if (hasSecretQuestion) "New Secret Question" else "Secret Question") },
                            singleLine = true,
                            colors = glassFieldColors(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = sqAnswer,
                            onValueChange = { sqAnswer = it },
                            label = { Text(if (hasSecretQuestion) "New Secret Answer" else "Secret Answer") },
                            singleLine = true,
                            colors = glassFieldColors(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = {
                                if (hasSecretQuestion) {
                                    onVerifyOtpAndResetSecretQuestion(sqOtpCode, sqQuestion, sqAnswer) {
                                        sqAnswer = ""
                                        sqOtpCode = ""
                                        sqOtpSent = false
                                        sqResendLeft = 0
                                        sqOtpInfo = "Secret Question & Code updated!"
                                    }
                                } else {
                                    onSaveSecretQuestion(sqQuestion, sqAnswer, "") {
                                        sqAnswer = ""
                                    }
                                }
                            },
                            enabled = !isLoading && (!hasSecretQuestion || (sqOtpSent && sqOtpCode.count { it.isDigit() } >= 6)),
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text(
                                if (hasSecretQuestion) "Verify Code & Reset Secret Key" else "Save Secret Key",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 26.dp, contentPadding = 18.dp) {
                        MicroLabel("Account Recovery")
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Forgot your password?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Reset with your Secret Code or an 8-digit Email Code.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onForgotPassword,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("change_pw_forgot_button")
                        ) {
                            Text("Reset via Secret / Email Code", fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
