package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import io.github.crossbowcraft13.openvoice.AppTheme

/** A round patch of light. Its place and size are fractions of the screen. */
class Glow(val x: Float, val y: Float, val size: Float, val color: Color)

/** Everything that makes one theme look different from another. */
class Palette(
    val accent: Color,
    /** Used where something is live or went well. */
    val signal: Color,
    /** The background from the top left to the bottom right. */
    val sky: List<Color>,
    val glows: List<Glow> = emptyList(),
    /** The assistant on the JARVIS dashboard: its brightest, main and darkest colour. */
    val core: Color,
    val glow: Color = accent,
    val deep: Color,
    val text: Color = Color(0xFFEAF0F6),
)

private val Ink = Color(0xFF121212)

fun paletteOf(theme: AppTheme): Palette = when (theme) {
    AppTheme.CLASSIC -> Palette(
        accent = Color(0xFFFF6D00), signal = Color(0xFFFFB74D), sky = listOf(Ink, Ink), text = Color(0xFFEDE6E2),
        core = Color(0xFFFFF3E0), glow = Color(0xFFFF7A1A), deep = Color(0xFF7A1E00),
    )
    AppTheme.ARC -> Palette(
        accent = Color(0xFF38C6FF), signal = Color(0xFF35E6A5),
        sky = listOf(Color(0xFF020711), Color(0xFF051527), Color(0xFF030A16)),
        glows = listOf(Glow(0.5f, 0.42f, 0.9f, Color(0xFF0B4F8F)), Glow(1.0f, 0.95f, 0.6f, Color(0xFF07564F)), Glow(0f, 0.05f, 0.5f, Color(0xFF0A3A78))),
        core = Color(0xFFE8F6FF), glow = Color(0xFF2E8BFF), deep = Color(0xFF0A2A8C),
    )
    AppTheme.EMBER -> Palette(
        accent = Color(0xFFFF8A3D), signal = Color(0xFFFFD166),
        sky = listOf(Color(0xFF1C0B08), Color(0xFF3A1208), Color(0xFF120608)),
        glows = listOf(Glow(0.9f, 0.08f, 0.8f, Color(0xFFB23A0A)), Glow(0.05f, 0.6f, 0.7f, Color(0xFF7C1630)), Glow(0.8f, 1f, 0.6f, Color(0xFF8A4A00))),
        core = Color(0xFFFFF3E0), glow = Color(0xFFFF7A1A), deep = Color(0xFF7A1E00),
    )
    AppTheme.AURORA -> Palette(
        accent = Color(0xFF4FE3B0), signal = Color(0xFFB6F36B),
        sky = listOf(Color(0xFF03131C), Color(0xFF07302F), Color(0xFF0B1030)),
        glows = listOf(Glow(0.15f, 0.15f, 0.8f, Color(0xFF0B7259)), Glow(0.95f, 0.45f, 0.75f, Color(0xFF1C5FA8)), Glow(0.3f, 1f, 0.7f, Color(0xFF4B2A9A))),
        core = Color(0xFFEBFFF6), glow = Color(0xFF22D39A), deep = Color(0xFF06505E),
    )
    AppTheme.NEBULA -> Palette(
        accent = Color(0xFFC39BFF), signal = Color(0xFF7FE0FF),
        sky = listOf(Color(0xFF0D0720), Color(0xFF231046), Color(0xFF090A24)),
        glows = listOf(Glow(0.85f, 0.12f, 0.75f, Color(0xFF7A2BC4)), Glow(0.05f, 0.45f, 0.75f, Color(0xFF2A3FC0)), Glow(0.9f, 0.95f, 0.7f, Color(0xFFA3237F))),
        core = Color(0xFFF6EEFF), glow = Color(0xFF9A5BFF), deep = Color(0xFF3A1390),
    )
    AppTheme.SUNSET -> Palette(
        accent = Color(0xFFFF9E80), signal = Color(0xFFFFD27A),
        sky = listOf(Color(0xFF1F0F3A), Color(0xFF5A1A48), Color(0xFF2A0D1E)),
        glows = listOf(Glow(0.1f, 0.05f, 0.7f, Color(0xFF4A32A8)), Glow(0.95f, 0.4f, 0.75f, Color(0xFFC03A5E)), Glow(0.2f, 0.95f, 0.8f, Color(0xFFB8561E))),
        core = Color(0xFFFFF0E8), glow = Color(0xFFFF6B6B), deep = Color(0xFF7A1650),
    )
}

/** Material's colours, worked out from the few in the palette. With [glass], filled controls let the background through. */
fun Palette.scheme(glass: Boolean): ColorScheme {
    val base = sky.first()
    fun mixed(amount: Float) = lerp(base, lerp(accent, text, 0.55f), amount)
    val container = lerp(base, accent, 0.28f)
    return darkColorScheme(
        primary = accent,
        onPrimary = lerp(accent, Color.Black, 0.88f),
        primaryContainer = container,
        onPrimaryContainer = lerp(accent, Color.White, 0.8f),
        secondary = signal,
        onSecondary = lerp(signal, Color.Black, 0.88f),
        secondaryContainer = if (glass) lerp(accent, Color.White, 0.4f).copy(alpha = 0.18f) else lerp(base, accent, 0.22f),
        onSecondaryContainer = lerp(accent, Color.White, 0.8f),
        tertiary = signal,
        background = base,
        onBackground = text,
        surface = base,
        onSurface = text,
        surfaceVariant = mixed(0.14f),
        onSurfaceVariant = lerp(text, sky[1], 0.12f),
        surfaceContainerLow = mixed(0.05f),
        surfaceContainer = mixed(0.08f),
        surfaceContainerHigh = mixed(0.12f),
        surfaceContainerHighest = mixed(0.17f),
        outline = mixed(0.6f),
        outlineVariant = mixed(0.26f),
    )
}

val LocalPalette = staticCompositionLocalOf { paletteOf(AppTheme.CLASSIC) }

/** The colours of [theme], with its background behind [content]. */
@Composable
fun OpenVoiceTheme(theme: AppTheme = AppTheme.CLASSIC, glass: Boolean = false, content: @Composable () -> Unit) {
    val palette = remember(theme) { paletteOf(theme) }
    val colors = remember(palette, glass) { palette.scheme(glass) }
    MaterialTheme(colors) {
        CompositionLocalProvider(LocalPalette provides palette, LocalContentColor provides colors.onSurface) {
            Box(Modifier.fillMaxSize()) {
                if (glass) GlassScene({ Spacer(Modifier.fillMaxSize().themeBackground(palette)) }, content)
                else {
                    Spacer(Modifier.fillMaxSize().themeBackground(palette))
                    content()
                }
            }
        }
    }
}

fun Modifier.themeBackground(palette: Palette): Modifier = drawWithCache { background(palette) }

private fun CacheDrawScope.background(palette: Palette): DrawResult {
    val sky = Brush.linearGradient(palette.sky, Offset.Zero, Offset(size.width, size.height))
    val reach = maxOf(size.width, size.height)
    val glows = palette.glows.map { glow ->
        val color = glow.color
        Brush.radialGradient(
            0f to color.copy(alpha = 0.60f), 0.45f to color.copy(alpha = 0.26f), 1f to color.copy(alpha = 0f),
            center = Offset(glow.x * size.width, glow.y * size.height), radius = glow.size * reach * 0.75f,
        )
    }
    // Long fine curves. They give the glass something to bend.
    val ribbons = if (palette.glows.isEmpty()) emptyList() else List(9) { i ->
        val shift = i * 0.022f
        Path().apply {
            moveTo(-0.1f * size.width, (0.30f + shift) * size.height)
            cubicTo(
                0.35f * size.width, (0.02f + shift * 2.4f) * size.height,
                0.55f * size.width, (0.95f - shift * 1.6f) * size.height,
                1.1f * size.width, (0.55f + shift) * size.height,
            )
        }
    }
    val line = Brush.linearGradient(
        listOf(palette.accent.copy(alpha = 0f), palette.accent.copy(alpha = 0.22f), palette.signal.copy(alpha = 0.16f), palette.signal.copy(alpha = 0f)),
        Offset(0f, 0.2f * size.height), Offset(size.width, 0.7f * size.height),
    )
    val stroke = Stroke(1.2f * density)
    return onDrawBehind {
        drawRect(sky)
        glows.forEach { drawRect(it) }
        ribbons.forEach { drawPath(it, line, style = stroke) }
    }
}
