package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ComplianceTheme

/**
 * Sleek, responsive 8-digit segmented OTP input box (`[0][1][2][3] · [4][5][6][7]`).
 * Uses a single underlying numeric [BasicTextField] for flawless paste, backspace,
 * and autofill support across Android devices.
 */
@Composable
fun EightDigitOtpInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    length: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true
) {
    val ext = ComplianceTheme.extended
    val digits = value.filter { it.isDigit() }.take(length)
    val focusRequester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { focusRequester.requestFocus() },
        contentAlignment = Alignment.Center
    ) {
        val gap = 5.dp
        val midSepW = 14.dp
        val totalSpacing = gap * 6 + midSepW
        val cellW = ((maxWidth - totalSpacing) / length).coerceIn(28.dp, 44.dp)
        val cellH = (cellW * 1.24f).coerceIn(42.dp, 52.dp)
        val fontSize = (cellW.value * 0.50f).coerceIn(16f, 21f).sp

        // Hidden BasicTextField captures numeric input, paste & autofill seamlessly
        BasicTextField(
            value = digits,
            onValueChange = { raw ->
                val cleaned = raw.filter { it.isDigit() }.take(length)
                if (cleaned != digits) onValueChange(cleaned)
            },
            enabled = enabled,
            singleLine = true,
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier
                .size(1.dp)
                .alpha(0f)
                .focusRequester(focusRequester)
                .onFocusChanged { isFocused = it.isFocused }
        )

        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until length) {
                if (i == 4) {
                    Box(
                        modifier = Modifier.width(midSepW),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .height(2.2.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
                        )
                    }
                } else if (i > 0) {
                    Spacer(Modifier.width(gap))
                }

                val isFilled = i < digits.length
                val isActive = isFocused &&
                    (i == digits.length || (digits.length == length && i == length - 1))

                val bg by animateColorAsState(
                    targetValue = when {
                        isFilled -> accentColor.copy(alpha = if (ext.isDark) 0.16f else 0.10f)
                        ext.isDark -> Color.White.copy(alpha = 0.055f)
                        else -> Color(0xFFF8FAFC)
                    },
                    animationSpec = tween(140),
                    label = "otp_bg_$i"
                )
                val borderColor by animateColorAsState(
                    targetValue = when {
                        isActive -> accentColor
                        isFilled -> accentColor.copy(alpha = 0.58f)
                        else -> ext.glassRimEnd
                    },
                    animationSpec = tween(140),
                    label = "otp_border_$i"
                )

                Box(
                    modifier = Modifier
                        .width(cellW)
                        .height(cellH)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .border(
                            width = if (isActive) 1.8.dp else 1.15.dp,
                            color = borderColor,
                            shape = RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isFilled -> Text(
                            text = digits[i].toString(),
                            fontSize = fontSize,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        isActive -> Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height((fontSize.value * 0.95f).dp)
                                .clip(CircleShape)
                                .background(accentColor)
                        )
                        else -> Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f))
                        )
                    }
                }
            }
        }
    }
}
