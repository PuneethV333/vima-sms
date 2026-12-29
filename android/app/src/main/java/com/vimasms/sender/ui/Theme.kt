package com.vimasms.sender.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val VimaBackground = Color(0xFF0D0A18)
val VimaSurface = Color(0xFF17122A)
val VimaAccent = Color(0xFF8B5CF6)
val VimaText = Color(0xFFF4F2FB)
val VimaMuted = Color(0xFFA9A3C2)
val VimaGradientStart = Color(0xFF4F46E5)
val VimaGradientEnd = Color(0xFFA855F7)
val VimaBorder = Color(0xFF332B52)
val VimaSuccess = Color(0xFF4ADE80)
val VimaDanger = Color(0xFFF87171)
val VimaWarning = Color(0xFFFBBF24)

val VimaGradientBrush = Brush.horizontalGradient(
    listOf(VimaGradientStart, VimaGradientEnd),
)

private val VimaColorScheme = darkColorScheme(
    primary = VimaAccent,
    onPrimary = Color.White,
    secondary = VimaGradientEnd,
    onSecondary = Color.White,
    background = VimaBackground,
    onBackground = VimaText,
    surface = VimaSurface,
    onSurface = VimaText,
    surfaceVariant = VimaSurface,
    onSurfaceVariant = VimaMuted,
    outline = VimaBorder,
    error = VimaDanger,
    onError = Color.White,
)

@Composable
fun VimaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VimaColorScheme,
        typography = MaterialTheme.typography.copy(
            bodyLarge = TextStyle(fontSize = 16.sp, color = VimaText),
            bodyMedium = TextStyle(fontSize = 14.sp, color = VimaText),
            bodySmall = TextStyle(fontSize = 12.sp, color = VimaMuted),
        ),
        content = content,
    )
}

@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(shape)
            .then(
                if (enabled) Modifier.background(VimaGradientBrush)
                else Modifier.background(VimaBorder.copy(alpha = 0.55f)),
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) Color.White else VimaMuted,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun OutlinePillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .then(if (compact) Modifier.height(36.dp) else Modifier.height(52.dp))
            .clip(shape)
            .border(1.dp, VimaBorder, shape)
            .background(VimaBackground.copy(alpha = 0.35f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) VimaText else VimaMuted,
            fontSize = if (compact) 13.sp else 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(VimaSurface)
            .border(1.dp, VimaBorder.copy(alpha = 0.6f), shape),
    ) {
        content()
    }
}

@Composable
fun VimaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    isPassword: Boolean = false,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = singleLine,
        placeholder = { Text(placeholder, color = VimaMuted.copy(alpha = 0.7f)) },
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = VimaText,
            unfocusedTextColor = VimaText,
            disabledTextColor = VimaMuted,
            focusedContainerColor = VimaSurface,
            unfocusedContainerColor = VimaSurface,
            disabledContainerColor = VimaSurface,
            focusedBorderColor = VimaAccent,
            unfocusedBorderColor = VimaBorder,
            cursorColor = VimaAccent,
        ),
    )
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text = text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

fun statusLabel(status: String): String = when (status) {
    "queued" -> "Queued"
    "sending" -> "Sending"
    "sent" -> "Sent"
    "failed" -> "Failed"
    "unknown" -> "May already be sent"
    "to_call" -> "To call"
    "contacted" -> "Contacted"
    else -> status.replaceFirstChar { it.uppercase() }
}

fun statusColor(status: String): Color = when (status) {
    "sent" -> VimaSuccess
    "failed" -> VimaDanger
    "unknown", "to_call" -> VimaWarning
    "sending", "contacted" -> VimaAccent
    else -> VimaMuted
}

@Composable
fun RowScope.NavItem(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .weight(1f)
            .height(52.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(
                text = label,
                color = if (selected) VimaAccent else VimaMuted,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .height(2.dp)
                    .fillMaxWidth(0.55f)
                    .background(if (selected) VimaAccent else Color.Transparent),
            )
        }
    }
}

@Suppress("unused")
@Composable
private fun PreviewButtonRow() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = {}, colors = ButtonDefaults.buttonColors(containerColor = VimaAccent)) { Text("OK") }
        OutlinedButton(onClick = {}) { Text("Cancel") }
    }
}
