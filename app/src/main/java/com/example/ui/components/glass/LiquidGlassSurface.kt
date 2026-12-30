package com.example.ui.components.glass

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared Liquid Glass visual tokens & modifiers matching [LiquidDroidNavigationBar] verbatim.
 * Keeping these formulas centralized ensures the Navigation Bar, Catalogue Cards, Scene Details
 * Stage Cards, and Header Circular Buttons render with identical rim highlights and glass optics.
 */
object LiquidGlassTokens {
    val RimBorderWidth: Dp = 0.75.dp
    const val DefaultDiffusion: Float = 0.5f

    private fun lowerDiffusion(d: Float): Float = (2f * d).coerceIn(0f, 1f)
    private fun upperDiffusion(d: Float): Float = ((d - 0.5f) * 2f).coerceIn(0f, 1f)

    fun faceFill(isDark: Boolean, diffusion: Float): Color {
        val d = diffusion.coerceIn(0f, 1f)
        return if (isDark) {
            if (d <= 0.5f) {
                Color(0xFF141416).copy(alpha = 0.08f + 0.22f * lowerDiffusion(d))
            } else {
                Color(red = 0.125f, green = 0.125f, blue = 0.125f, alpha = 0.30f + 0.42f * upperDiffusion(d))
            }
        } else {
            if (d < 0.5f) {
                Color.White.copy(alpha = 0.08f + 0.22f * lowerDiffusion(d))
            } else {
                Color.White.copy(alpha = 0.30f + 0.40f * upperDiffusion(d))
            }
        }
    }

    fun blurDp(diffusion: Float): Float {
        val d = diffusion.coerceIn(0f, 1f)
        return if (d < 0.5f) 4f + 16f * lowerDiffusion(d) else 20f + 16f * upperDiffusion(d)
    }

    fun rimAlpha(isDark: Boolean, diffusion: Float): Float {
        val d = diffusion.coerceIn(0f, 1f)
        val base = if (isDark) 0.22f else 0.48f
        return (base + 0.14f * (1f - d)).coerceIn(0.14f, 0.72f)
    }

    fun rimBrush(isDark: Boolean, rimAlpha: Float): Brush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = rimAlpha),
            Color.White.copy(alpha = rimAlpha * 0.25f),
            (if (isDark) Color.White else Color.Black).copy(alpha = rimAlpha * 0.45f),
        )
    )

    fun rimBrushForDiffusion(isDark: Boolean, diffusion: Float = DefaultDiffusion): Brush =
        rimBrush(isDark = isDark, rimAlpha = rimAlpha(isDark, diffusion))
}

/**
 * Applies the exact 0.75dp vertical gradient rim border used on [LiquidDroidNavigationBar].
 */
fun Modifier.liquidGlassRimBorder(
    shape: Shape,
    isDark: Boolean,
    diffusion: Float = LiquidGlassTokens.DefaultDiffusion,
    borderWidth: Dp = LiquidGlassTokens.RimBorderWidth
): Modifier = this.border(
    width = borderWidth,
    brush = LiquidGlassTokens.rimBrushForDiffusion(isDark = isDark, diffusion = diffusion),
    shape = shape
)

/**
 * Applies the exact Liquid Glass circular button optics used by the collapsed active-tab button
 * in [LiquidDroidNavigationBar] (shadow + CircleShape + Haze blur on API 31+ / translucent fallback
 * + tinted faceFill + 0.75dp vertical gradient rim border).
 */
fun Modifier.liquidGlassCircleSurface(
    hazeState: HazeState?,
    isDark: Boolean,
    diffusion: Float = LiquidGlassTokens.DefaultDiffusion,
    reducedTransparency: Boolean = false,
    shape: Shape = CircleShape
): Modifier {
    val clampedDiffusion = diffusion.coerceIn(0f, 1f)
    val faceFill = LiquidGlassTokens.faceFill(isDark, clampedDiffusion)
    val rimBrush = LiquidGlassTokens.rimBrushForDiffusion(isDark = isDark, diffusion = clampedDiffusion)
    val blurDp = LiquidGlassTokens.blurDp(clampedDiffusion).dp

    return this
        .shadow(
            elevation = if (isDark) 10.dp else 7.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f),
            spotColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f),
        )
        .clip(shape)
        .then(
            when {
                reducedTransparency -> {
                    Modifier.background(
                        (if (isDark) Color(0xFF1C1C1E) else Color(0xFFF7F7F9)).copy(alpha = 1f)
                    )
                }
                hazeState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    Modifier.hazeChild(
                        state = hazeState,
                        shape = shape,
                        style = HazeStyle(
                            backgroundColor = if (isDark) Color(0xFF141416) else Color.White,
                            tint = HazeTint(faceFill),
                            blurRadius = blurDp,
                            noiseFactor = 0.03f * clampedDiffusion,
                        ),
                    )
                }
                else -> {
                    val baseAlpha = if (isDark) {
                        (0.26f + 0.56f * clampedDiffusion).coerceIn(0.20f, 0.86f)
                    } else {
                        (0.34f + 0.52f * clampedDiffusion).coerceIn(0.28f, 0.88f)
                    }
                    val sheenTopAlpha = if (isDark) {
                        (0.16f + 0.08f * (1f - clampedDiffusion)).coerceIn(0.08f, 0.28f)
                    } else {
                        (0.55f + 0.20f * (1f - clampedDiffusion)).coerceIn(0.35f, 0.78f)
                    }
                    Modifier
                        .background(
                            if (isDark) Color(0xFF1A1A1E).copy(alpha = baseAlpha)
                            else Color.White.copy(alpha = baseAlpha)
                        )
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = sheenTopAlpha),
                                    Color.Transparent,
                                    (if (isDark) Color.White else Color.Black).copy(alpha = sheenTopAlpha * 0.18f),
                                )
                            )
                        )
                }
            }
        )
        .then(
            if (reducedTransparency) Modifier
            else Modifier.background(faceFill.copy(alpha = faceFill.alpha * 0.65f))
        )
        .border(width = LiquidGlassTokens.RimBorderWidth, brush = rimBrush, shape = shape)
}

@Immutable
data class LiquidGlassAppearanceState(
    val cardEdgeEnabled: Boolean = false,
    val headerCirclesEnabled: Boolean = false,
    val headerCirclesDiffusion: Float = LiquidGlassTokens.DefaultDiffusion
)

val LocalLiquidGlassCardEdge = compositionLocalOf { false }
val LocalLiquidGlassHeaderCircles = compositionLocalOf { false }
val LocalLiquidGlassHeaderCirclesDiffusion = compositionLocalOf { LiquidGlassTokens.DefaultDiffusion }

/**
 * Zero-migration preference holder backed by `startup_prefs_v1` for Liquid Glass card rim edges
 * and Header Circular button glass optics (matching [com.example.ui.components.CardBadgeAccentPreferences]).
 */
object LiquidGlassAppearancePreferences {
    private const val PREFS_NAME = "startup_prefs_v1"
    private const val KEY_CARD_EDGE = "liquid_glass_card_edge"
    private const val KEY_HEADER_CIRCLES = "liquid_glass_header_circles"
    private const val KEY_HEADER_CIRCLES_DIFFUSION = "liquid_glass_header_circles_diffusion"

    private val _cardEdgeEnabled = MutableStateFlow(false)
    val cardEdgeEnabled: StateFlow<Boolean> = _cardEdgeEnabled

    private val _headerCirclesEnabled = MutableStateFlow(false)
    val headerCirclesEnabled: StateFlow<Boolean> = _headerCirclesEnabled

    private val _headerCirclesDiffusion = MutableStateFlow(LiquidGlassTokens.DefaultDiffusion)
    val headerCirclesDiffusion: StateFlow<Float> = _headerCirclesDiffusion

    @Volatile
    private var hydrated = false

    fun hydrate(context: Context) {
        if (hydrated) return
        synchronized(this) {
            if (hydrated) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                _cardEdgeEnabled.value = prefs.getBoolean(KEY_CARD_EDGE, false)
                _headerCirclesEnabled.value = prefs.getBoolean(KEY_HEADER_CIRCLES, false)
                _headerCirclesDiffusion.value = prefs.getFloat(
                    KEY_HEADER_CIRCLES_DIFFUSION,
                    LiquidGlassTokens.DefaultDiffusion
                ).coerceIn(0f, 1f)
                hydrated = true
            }
        }
    }

    fun setCardEdgeEnabled(context: Context, enabled: Boolean) {
        _cardEdgeEnabled.value = enabled
        hydrated = true
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CARD_EDGE, enabled)
                .apply()
        }
    }

    fun setHeaderCirclesEnabled(context: Context, enabled: Boolean) {
        _headerCirclesEnabled.value = enabled
        hydrated = true
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HEADER_CIRCLES, enabled)
                .apply()
        }
    }

    fun setHeaderCirclesDiffusion(context: Context, diffusion: Float) {
        val clamped = diffusion.coerceIn(0f, 1f)
        _headerCirclesDiffusion.value = clamped
        hydrated = true
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_HEADER_CIRCLES_DIFFUSION, clamped)
                .apply()
        }
    }
}
