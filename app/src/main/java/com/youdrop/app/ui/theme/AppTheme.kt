package com.youdrop.app.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.youdrop.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppThemePalette(
    val id: String,
    val name: String,
    val modeLabel: String,
    val isDark: Boolean,
    val outerBg: Color,
    val phoneBg: Color,
    val cardBg: Color,
    val cardAltBg: Color,
    val sheetBg: Color,
    val pillBg: Color,
    val pillTrackBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val ctaBg: Color,
    val ctaText: Color,
    val swatchBg: Color,
    val swatchCard: Color,
    val dividerColor: Color,
    val successGreen: Color = Color(0xFF2C6954),
    val errorRed: Color = Color(0xFFE54D2E)
)

data class AccentSwatch(
    val id: String,
    val label: String,
    val color: Color,
    val text: Color
)

object AppThemes {
    val Obsidian = AppThemePalette(
        id = "obsidian",
        name = "Obsidian",
        modeLabel = "Dark",
        isDark = true,
        outerBg = Color(0xFF070709),
        phoneBg = Color(0xFF0E0E11),
        cardBg = Color(0xFF18181E),
        cardAltBg = Color(0xFF16161B),
        sheetBg = Color(0xFF141419),
        pillBg = Color(0xFF22222A),
        pillTrackBg = Color(0xFF101014),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFA1A1AA),
        textMuted = Color(0xFF71717A),
        ctaBg = Color(0xFFFFFFFF),
        ctaText = Color(0xFF0E0E11),
        swatchBg = Color(0xFF0E0E11),
        swatchCard = Color(0xFF24242E),
        dividerColor = Color(0xFF27272F),
        successGreen = Color(0xFF5FD3A6),
        errorRed = Color(0xFFFF7A66)
    )

    val Daylight = AppThemePalette(
        id = "daylight",
        name = "Daylight",
        modeLabel = "Light",
        isDark = false,
        outerBg = Color(0xFFDDE2EB),
        phoneBg = Color(0xFFF4F6F9),
        cardBg = Color(0xFFFFFFFF),
        cardAltBg = Color(0xFFFFFFFF),
        sheetBg = Color(0xFFFFFFFF),
        pillBg = Color(0xFFEAEEF4),
        pillTrackBg = Color(0xFFE3E7EF),
        textPrimary = Color(0xFF111216),
        textSecondary = Color(0xFF636875),
        textMuted = Color(0xFF8F95A3),
        ctaBg = Color(0xFF111216),
        ctaText = Color(0xFFFFFFFF),
        swatchBg = Color(0xFFF4F6F9),
        swatchCard = Color(0xFFFFFFFF),
        dividerColor = Color(0xFFE6EBF2),
        successGreen = Color(0xFF1C7A5A),
        errorRed = Color(0xFFB3261E)
    )

    val Botanical = AppThemePalette(
        id = "botanical",
        name = "Botanical",
        modeLabel = "Forest",
        isDark = true,
        outerBg = Color(0xFF060A08),
        phoneBg = Color(0xFF0C1310),
        cardBg = Color(0xFF14201B),
        cardAltBg = Color(0xFF121C17),
        sheetBg = Color(0xFF111B16),
        pillBg = Color(0xFF1E2E27),
        pillTrackBg = Color(0xFF080D0B),
        textPrimary = Color(0xFFF2F9F5),
        textSecondary = Color(0xFF8FA89B),
        textMuted = Color(0xFF60786B),
        ctaBg = Color(0xFFC8F169),
        ctaText = Color(0xFF141C04),
        swatchBg = Color(0xFF0C1310),
        swatchCard = Color(0xFF20332A),
        dividerColor = Color(0xFF1B2A23),
        successGreen = Color(0xFF9BE8B8),
        errorRed = Color(0xFFFF8A80)
    )

    val WarmSand = AppThemePalette(
        id = "sand",
        name = "Warm Sand",
        modeLabel = "Cream",
        isDark = false,
        outerBg = Color(0xFFE5DFD7),
        phoneBg = Color(0xFFF5F2EC),
        cardBg = Color(0xFFFFFFFF),
        cardAltBg = Color(0xFFFFFFFF),
        sheetBg = Color(0xFFFAF8F5),
        pillBg = Color(0xFFEAE4DC),
        pillTrackBg = Color(0xFFE2DBD1),
        textPrimary = Color(0xFF1C1917),
        textSecondary = Color(0xFF78716C),
        textMuted = Color(0xFFA8A29E),
        ctaBg = Color(0xFF1C1917),
        ctaText = Color(0xFFFFFFFF),
        swatchBg = Color(0xFFF5F2EC),
        swatchCard = Color(0xFFFFFFFF),
        dividerColor = Color(0xFFEDE6DD),
        successGreen = Color(0xFF1C7A5A),
        errorRed = Color(0xFFB3261E)
    )

    /** Formerly "Futuristic"; renamed after its signature cyan colour while keeping its old id. */
    val Cyan = AppThemePalette(
        id = "futuristic",
        name = "Cyan",
        modeLabel = "HUD",
        isDark = true,
        outerBg = Color(0xFF03050A),
        phoneBg = Color(0xFF03050A),
        cardBg = Color(0xFF0E1422),
        cardAltBg = Color(0xFF090D17),
        sheetBg = Color(0xFF090D17),
        pillBg = Color(0xFF0D2A33),
        pillTrackBg = Color(0xFF101727),
        textPrimary = Color(0xFFEAF2FF),
        textSecondary = Color(0xFFB9C6DE),
        textMuted = Color(0xFF8FA0BD),
        ctaBg = Color(0xFF5CF2E3),
        ctaText = Color(0xFF060A12),
        swatchBg = Color(0xFF090D17),
        swatchCard = Color(0xFF0E1422),
        dividerColor = Color(0xFF1F2A40),
        successGreen = Color(0xFF5CF2E3),
        errorRed = Color(0xFFFF6B7A)
    )

    val Midnight = AppThemePalette(
        id = "midnight",
        name = "Midnight",
        modeLabel = "Dark",
        isDark = true,
        outerBg = Color(0xFF05070D),
        phoneBg = Color(0xFF0A0F1C),
        cardBg = Color(0xFF111A2E),
        cardAltBg = Color(0xFF0E1627),
        sheetBg = Color(0xFF0D1526),
        pillBg = Color(0xFF1A2742),
        pillTrackBg = Color(0xFF080D18),
        textPrimary = Color(0xFFF1F5FF),
        textSecondary = Color(0xFF9FB0CC),
        textMuted = Color(0xFF6E80A0),
        ctaBg = Color(0xFF6EA8FF),
        ctaText = Color(0xFF061224),
        swatchBg = Color(0xFF0A0F1C),
        swatchCard = Color(0xFF1A2742),
        dividerColor = Color(0xFF1C2B48),
        successGreen = Color(0xFF6EE7B7),
        errorRed = Color(0xFFFF7A8A)
    )

    val Lavender = AppThemePalette(
        id = "lavender",
        name = "Lavender",
        modeLabel = "Dark",
        isDark = true,
        outerBg = Color(0xFF09060F),
        phoneBg = Color(0xFF110C1D),
        cardBg = Color(0xFF1B1430),
        cardAltBg = Color(0xFF171025),
        sheetBg = Color(0xFF160F27),
        pillBg = Color(0xFF291E45),
        pillTrackBg = Color(0xFF0D0916),
        textPrimary = Color(0xFFF5F0FF),
        textSecondary = Color(0xFFB9A8D9),
        textMuted = Color(0xFF8B7AAE),
        ctaBg = Color(0xFFC4B5FD),
        ctaText = Color(0xFF1B1035),
        swatchBg = Color(0xFF110C1D),
        swatchCard = Color(0xFF2D2149),
        dividerColor = Color(0xFF2A1F47),
        successGreen = Color(0xFF86EFAC),
        errorRed = Color(0xFFFF8FA3)
    )

    val Ember = AppThemePalette(
        id = "ember",
        name = "Ember",
        modeLabel = "Dark",
        isDark = true,
        outerBg = Color(0xFF0B0604),
        phoneBg = Color(0xFF140D09),
        cardBg = Color(0xFF21150F),
        cardAltBg = Color(0xFF1B110C),
        sheetBg = Color(0xFF1A100B),
        pillBg = Color(0xFF332016),
        pillTrackBg = Color(0xFF100906),
        textPrimary = Color(0xFFFFF4EC),
        textSecondary = Color(0xFFD3B39E),
        textMuted = Color(0xFF9C7C66),
        ctaBg = Color(0xFFFF9A62),
        ctaText = Color(0xFF2A1002),
        swatchBg = Color(0xFF140D09),
        swatchCard = Color(0xFF38231A),
        dividerColor = Color(0xFF35231A),
        successGreen = Color(0xFF7FE0B0),
        errorRed = Color(0xFFFF7B6E)
    )

    val Blush = AppThemePalette(
        id = "blush",
        name = "Blush",
        modeLabel = "Light",
        isDark = false,
        outerBg = Color(0xFFEADFE2),
        phoneBg = Color(0xFFFAF4F5),
        cardBg = Color(0xFFFFFFFF),
        cardAltBg = Color(0xFFFFFFFF),
        sheetBg = Color(0xFFFFF8F9),
        pillBg = Color(0xFFF3E4E8),
        pillTrackBg = Color(0xFFECDCE1),
        textPrimary = Color(0xFF26171C),
        textSecondary = Color(0xFF7A5C66),
        textMuted = Color(0xFFA88C95),
        ctaBg = Color(0xFFB83D63),
        ctaText = Color(0xFFFFFFFF),
        swatchBg = Color(0xFFFAF4F5),
        swatchCard = Color(0xFFFFFFFF),
        dividerColor = Color(0xFFF0E0E5),
        successGreen = Color(0xFF1C7A5A),
        errorRed = Color(0xFFB3261E)
    )

    val Ocean = AppThemePalette(
        id = "ocean",
        name = "Ocean",
        modeLabel = "Light",
        isDark = false,
        outerBg = Color(0xFFD7E5E8),
        phoneBg = Color(0xFFF0F7F8),
        cardBg = Color(0xFFFFFFFF),
        cardAltBg = Color(0xFFFFFFFF),
        sheetBg = Color(0xFFF7FBFC),
        pillBg = Color(0xFFE0EEF1),
        pillTrackBg = Color(0xFFD6E5E9),
        textPrimary = Color(0xFF0E2226),
        textSecondary = Color(0xFF4F6B72),
        textMuted = Color(0xFF7E9AA1),
        ctaBg = Color(0xFF0F5D69),
        ctaText = Color(0xFFFFFFFF),
        swatchBg = Color(0xFFF0F7F8),
        swatchCard = Color(0xFFFFFFFF),
        dividerColor = Color(0xFFDCECEF),
        successGreen = Color(0xFF1C7A5A),
        errorRed = Color(0xFFB3261E)
    )

    val ALL = listOf(
        Obsidian,
        Daylight,
        Botanical,
        WarmSand,
        Cyan,
        Midnight,
        Lavender,
        Ember,
        Blush,
        Ocean
    )

    fun fromId(id: String): AppThemePalette {
        return ALL.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Obsidian
    }
}

object AccentSwatches {
    val Cyan = AccentSwatch("cyan", "Cyan", Color(0xFF5CF2E3), Color(0xFF060A12))
    val Sky = AccentSwatch("sky", "Sky", Color(0xFF9BE4F8), Color(0xFF0B1920))
    val Lime = AccentSwatch("lime", "Lime", Color(0xFFC8F169), Color(0xFF141C04))
    val Mint = AccentSwatch("mint", "Mint", Color(0xFF80F5C9), Color(0xFF072117))
    val Coral = AccentSwatch("coral", "Coral", Color(0xFFF26849), Color(0xFFFFFFFF))
    val Rose = AccentSwatch("rose", "Rose", Color(0xFFF6A6C1), Color(0xFF260B15))
    val Gold = AccentSwatch("gold", "Gold", Color(0xFFE5A93C), Color(0xFF1F1410))
    val Teal = AccentSwatch("teal", "Teal", Color(0xFF2DD4BF), Color(0xFF04201C))
    val Blue = AccentSwatch("blue", "Blue", Color(0xFF60A5FA), Color(0xFF081A33))
    val Indigo = AccentSwatch("indigo", "Indigo", Color(0xFF818CF8), Color(0xFF0D0F2E))
    val Violet = AccentSwatch("violet", "Violet", Color(0xFFC084FC), Color(0xFF200A33))
    val Magenta = AccentSwatch("magenta", "Magenta", Color(0xFFF472B6), Color(0xFF2B0A1B))
    val Amber = AccentSwatch("amber", "Amber", Color(0xFFFBBF24), Color(0xFF2B1B02))
    val Slate = AccentSwatch("slate", "Slate", Color(0xFFCBD5E1), Color(0xFF111827))

    val ALL = listOf(
        Cyan, Sky, Lime, Mint, Coral, Rose, Gold,
        Teal, Blue, Indigo, Violet, Magenta, Amber, Slate
    )

    fun fromId(id: String): AccentSwatch {
        return ALL.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Sky
    }
}

val OxaniumFontFamily = FontFamily(
    Font(R.font.oxanium_regular, FontWeight.Normal),
    Font(R.font.oxanium_medium, FontWeight.Medium),
    Font(R.font.oxanium_bold, FontWeight.Bold)
)

class ThemeManager private constructor(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("youdrop_theme_prefs", Context.MODE_PRIVATE)

    private val _themeState = MutableStateFlow(AppThemes.fromId(prefs.getString(KEY_THEME, AppThemes.Obsidian.id) ?: AppThemes.Obsidian.id))
    val themeState: StateFlow<AppThemePalette> = _themeState.asStateFlow()

    private val _accentState = MutableStateFlow(AccentSwatches.fromId(prefs.getString(KEY_ACCENT, AccentSwatches.Sky.id) ?: AccentSwatches.Sky.id))
    val accentState: StateFlow<AccentSwatch> = _accentState.asStateFlow()

    fun setTheme(themeId: String) {
        val palette = AppThemes.fromId(themeId)
        _themeState.value = palette
        val editor = prefs.edit().putString(KEY_THEME, palette.id)
        // Restore the exact cyan HUD palette in one tap when the Cyan theme is chosen.
        if (palette.id == AppThemes.Cyan.id) {
            _accentState.value = AccentSwatches.Cyan
            editor.putString(KEY_ACCENT, AccentSwatches.Cyan.id)
        }
        editor.apply()
    }

    fun setAccent(accentId: String) {
        val swatch = AccentSwatches.fromId(accentId)
        _accentState.value = swatch
        prefs.edit().putString(KEY_ACCENT, swatch.id).apply()
    }

    companion object {
        private const val KEY_THEME = "selected_theme_id"
        private const val KEY_ACCENT = "selected_accent_id"

        @Volatile
        private var instance: ThemeManager? = null

        fun getInstance(context: Context): ThemeManager {
            return instance ?: synchronized(this) {
                instance ?: ThemeManager(context).also { instance = it }
            }
        }
    }
}

val LocalAppPalette = staticCompositionLocalOf { AppThemes.Obsidian }
val LocalAccentSwatch = staticCompositionLocalOf { AccentSwatches.Sky }

object AppTheme {
    val colors: AppThemePalette
        @Composable
        get() = LocalAppPalette.current

    val accent: AccentSwatch
        @Composable
        get() = LocalAccentSwatch.current
}

@Composable
fun YouDropTheme(
    context: Context,
    content: @Composable () -> Unit
) {
    val themeManager = ThemeManager.getInstance(context)
    val currentTheme by themeManager.themeState.collectAsState()
    val currentAccent by themeManager.accentState.collectAsState()

    // Keep Material3 defaults in sync with the selected palette. Without this, any component
    // that relies on LocalContentColor would render black-on-black in the dark themes.
    val scheme = if (currentTheme.isDark) {
        darkColorScheme(
            primary = currentAccent.color,
            onPrimary = currentAccent.text,
            primaryContainer = currentAccent.color,
            onPrimaryContainer = currentAccent.text,
            secondary = currentAccent.color,
            onSecondary = currentAccent.text,
            background = currentTheme.phoneBg,
            onBackground = currentTheme.textPrimary,
            surface = currentTheme.cardBg,
            onSurface = currentTheme.textPrimary,
            surfaceVariant = currentTheme.pillBg,
            onSurfaceVariant = currentTheme.textSecondary,
            outline = currentTheme.dividerColor,
            error = currentTheme.errorRed,
            onError = currentTheme.ctaText
        )
    } else {
        lightColorScheme(
            primary = currentAccent.color,
            onPrimary = currentAccent.text,
            primaryContainer = currentAccent.color,
            onPrimaryContainer = currentAccent.text,
            secondary = currentAccent.color,
            onSecondary = currentAccent.text,
            background = currentTheme.phoneBg,
            onBackground = currentTheme.textPrimary,
            surface = currentTheme.cardBg,
            onSurface = currentTheme.textPrimary,
            surfaceVariant = currentTheme.pillBg,
            onSurfaceVariant = currentTheme.textSecondary,
            outline = currentTheme.dividerColor,
            error = currentTheme.errorRed,
            onError = currentTheme.ctaText
        )
    }

    CompositionLocalProvider(
        LocalAppPalette provides currentTheme,
        LocalAccentSwatch provides currentAccent,
        LocalContentColor provides currentTheme.textPrimary,
        LocalTextStyle provides TextStyle(color = currentTheme.textPrimary)
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
