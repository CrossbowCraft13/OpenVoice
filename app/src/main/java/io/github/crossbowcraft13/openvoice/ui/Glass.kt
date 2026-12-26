package io.github.crossbowcraft13.openvoice.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toIntSize
import kotlin.math.min

/** What lies behind the glass, or null when the user has glass turned off. */
val LocalGlass = staticCompositionLocalOf<GraphicsLayer?> { null }

/** Draws [backdrop] on the whole screen and lets every [glass] surface in [content] see through to it. */
@Composable
fun GlassScene(backdrop: @Composable () -> Unit, content: @Composable () -> Unit) {
    val layer = rememberGraphicsLayer()
    Box(
        Modifier.drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        },
    ) { backdrop() }
    CompositionLocalProvider(LocalGlass provides layer, content = content)
}

/**
 * Liquid glass: blurs the background, bends it along the edge like a thick lens, and catches light on the rim.
 * Android 13 can do all of it, Android 12 leaves out the bending, and older versions are only see-through.
 * With glass turned off this is a plain surface in the colour [solid].
 */
@Composable
fun Modifier.glass(shape: Shape, solid: Color, tint: Color = Color.White): Modifier {
    val backdrop = LocalGlass.current ?: return background(solid, shape)
    val lens = rememberGraphicsLayer()
    var place by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { place = it.positionInRoot() }.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val edge = Path().apply { addOutline(outline) }
        val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
        if (Build.VERSION.SDK_INT >= 31 && size.minDimension >= 1f) lens.renderEffect = lensEffect(size, radius, density).asComposeRenderEffect()

        val body = Brush.verticalGradient(listOf(tint.copy(alpha = 0.17f), tint.copy(alpha = 0.07f)))
        val rim = Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.60f), 0.35f to Color.White.copy(alpha = 0.10f),
            0.65f to Color.White.copy(alpha = 0.06f), 1f to Color.White.copy(alpha = 0.38f),
            start = Offset.Zero, end = Offset(size.width, size.height),
        )
        val shine = Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), endY = min(size.height, 22 * density),
        )
        val line = Stroke(1.2f * density)
        onDrawBehind {
            clipPath(edge) {
                if (Build.VERSION.SDK_INT >= 31) {
                    lens.record(size = size.toIntSize()) { translate(-place.x, -place.y) { drawLayer(backdrop) } }
                    drawLayer(lens)
                }
                drawPath(edge, body)
                drawPath(edge, shine)
            }
            drawPath(edge, rim, style = line)
        }
    }
}

@RequiresApi(31)
private fun lensEffect(size: Size, radius: Float, density: Float): RenderEffect {
    val blur = RenderEffect.createBlurEffect(3f * density, 3f * density, Shader.TileMode.CLAMP)
    if (Build.VERSION.SDK_INT < 33) return blur
    val shader = RuntimeShader(LENS)
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("radius", radius.coerceAtMost(size.minDimension / 2))
    shader.setFloatUniform("depth", min(22f * density, size.minDimension / 2))
    return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"), blur)
}

/** Near the edge, each point shows the background from further inside. Red bends a little less than blue. */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float depth;

float inside(float2 p) {
    float2 q = abs(p) - size * 0.5 + radius;
    return radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
}

half4 main(float2 at) {
    float2 p = at - size * 0.5;
    float x = clamp(1.0 - inside(p) / depth, 0.0, 1.0);
    if (x <= 0.0) return content.eval(at);
    float bend = (1.0 - sqrt(1.0 - x * x * 0.98)) * depth * 1.8;
    float2 slope = float2(inside(p + float2(1.0, 0.0)) - inside(p - float2(1.0, 0.0)), inside(p + float2(0.0, 1.0)) - inside(p - float2(0.0, 1.0)));
    float2 inward = slope / max(length(slope), 0.001);
    half4 middle = content.eval(at + inward * bend);
    half red = content.eval(at + inward * bend * 0.90).r;
    half blue = content.eval(at + inward * bend * 1.10).b;
    return half4(red, middle.g, blue, middle.a);
}
"""
