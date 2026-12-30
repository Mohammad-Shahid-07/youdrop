package com.youdrop.app.ui.modal

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.ui.theme.AppTheme

/**
 * Shared range input used by the standard playlist picker and the channel downloader panel.
 * Wraps the original Material3 OutlinedTextField setup so both panels keep the same
 * floating label, placeholder, and styling without duplicating it.
 */
@Composable
internal fun RangeInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    supportingText: String? = null,
    supportingColor: Color? = null
) {
    val theme = AppTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        label = { Text(label, fontSize = 11.sp) },
        placeholder = {
            Text(
                placeholder,
                fontSize = 12.sp,
                color = theme.textMuted
            )
        },
        isError = isError,
        supportingText = supportingText?.let { text ->
            {
                Text(
                    text,
                    fontSize = 10.sp,
                    color = supportingColor ?: theme.errorRed
                )
            }
        },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = accentColor,
            unfocusedBorderColor = theme.dividerColor.copy(alpha = 0.7f),
            focusedLabelColor = accentColor,
            unfocusedLabelColor = theme.textSecondary,
            focusedTextColor = theme.textPrimary,
            unfocusedTextColor = theme.textPrimary,
            cursorColor = accentColor
        ),
        modifier = modifier
    )
}
