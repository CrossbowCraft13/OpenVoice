package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import io.github.crossbowcraft13.openvoice.AppTheme
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    /** Text sits right on the background, so it has to be readable on its brightest spot. */
    @Test fun textIsReadableOnEveryBackground() {
        for (theme in AppTheme.entries) {
            val palette = paletteOf(theme)
            val colors = palette.scheme(glass = false)
            val spots = palette.sky + palette.glows.flatMap { glow -> palette.sky.map { glow.color.copy(alpha = 0.6f).compositeOver(it) } }
            for (spot in spots) for ((name, color) in listOf("text" to colors.onSurface, "quiet text" to colors.onSurfaceVariant, "accent" to colors.primary)) {
                val found = contrast(color, spot)
                assertTrue("$name in $theme has a contrast of $found", found >= if (name == "accent") 3f else 4.5f)
            }
        }
    }

    @Test fun buttonsAreReadable() {
        for (theme in AppTheme.entries) {
            val colors = paletteOf(theme).scheme(glass = false)
            for ((back, front) in listOf(
                colors.primary to colors.onPrimary, colors.primaryContainer to colors.onPrimaryContainer,
                colors.secondaryContainer to colors.onSecondaryContainer, colors.surfaceContainerHigh to colors.onSurface,
            )) assertTrue("$theme: ${contrast(back, front)}", contrast(back, front) >= 4.5f)
        }
    }
}
