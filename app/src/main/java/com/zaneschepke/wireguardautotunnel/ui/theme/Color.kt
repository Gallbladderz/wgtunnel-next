package com.zaneschepke.wireguardautotunnel.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

val OffWhite = Color(0xFFF2F2F4)
val CoolGray = Color(0xFF8D9D9F)

// Status colors
val SilverTree = Color(0xFF6DB58B)
val AlertRed = Color(0xFFCF6679)
val Straw = Color(0xFFD4C483)

val Disabled = CoolGray.copy(alpha = 0.4f)

// Other colors
val ConfigHeaderColor = Color(0xFFBB86FC)
val ConfigKeyColor = Color(0xFF03DAC5)
val Heart = Color(0xFFDB61A2)

internal val DarkColorScheme =
    darkColorScheme(
        primary = Color(0xFFF48FB1),
        onPrimary = Color(0xFF3B071E),
        primaryContainer = Color(0xFF5E1F3B),
        onPrimaryContainer = Color(0xFFFFD9E6),
        inversePrimary = Color(0xFFA82058),
        secondary = Color(0xFFE7ADC4),
        onSecondary = Color(0xFF3D192B),
        secondaryContainer = Color(0xFF502A3F),
        onSecondaryContainer = Color(0xFFFFDAE8),
        tertiary = Color(0xFFF3AEBA),
        onTertiary = Color(0xFF4A1723),
        tertiaryContainer = Color(0xFF602633),
        onTertiaryContainer = Color(0xFFFFD9DF),
        background = Color(0xFF0F0D13),
        onBackground = Color(0xFFF2ECF4),
        surface = Color(0xFF0F0D13),
        onSurface = Color(0xFFF2ECF4),
        surfaceVariant = Color(0xFF241F2E),
        onSurfaceVariant = Color(0xFFC4B9CA),
        surfaceTint = Color(0xFFF48FB1),
        inverseSurface = Color(0xFFECE4EF),
        inverseOnSurface = Color(0xFF302A35),
        outline = Color(0xFF897D94),
        outlineVariant = Color(0xFF332D3D),
        surfaceDim = Color(0xFF0F0D13),
        surfaceBright = Color(0xFF373140),
        surfaceContainerLowest = Color(0xFF0B090E),
        surfaceContainerLow = Color(0xFF16131C),
        surfaceContainer = Color(0xFF1B1723),
        surfaceContainerHigh = Color(0xFF241F2E),
        surfaceContainerHighest = Color(0xFF2D2738),
    )

internal val LightColorScheme =
    lightColorScheme(
        primary = Color(0xFFB82962),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFFFD9E6),
        onPrimaryContainer = Color(0xFF3E001D),
        inversePrimary = Color(0xFFF48FB1),
        secondary = Color(0xFF8A4466),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF9D8E6),
        onSecondaryContainer = Color(0xFF341323),
        tertiary = Color(0xFF9A4050),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFFD9DF),
        onTertiaryContainer = Color(0xFF3F101A),
        background = Color(0xFFFFF8FA),
        onBackground = Color(0xFF211A22),
        surface = Color(0xFFFFF8FA),
        onSurface = Color(0xFF211A22),
        surfaceVariant = Color(0xFFEDE0EA),
        onSurfaceVariant = Color(0xFF514653),
        surfaceTint = Color(0xFFB82962),
        inverseSurface = Color(0xFF362E37),
        inverseOnSurface = Color(0xFFF9EDF5),
        outline = Color(0xFF776779),
        outlineVariant = Color(0xFFCFC0CF),
        surfaceDim = Color(0xFFE7D9E4),
        surfaceBright = Color(0xFFFFF8FA),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFFCF1F7),
        surfaceContainer = Color(0xFFF8ECF4),
        surfaceContainerHigh = Color(0xFFF3E7EF),
        surfaceContainerHighest = Color(0xFFEDE0EA),
    )
