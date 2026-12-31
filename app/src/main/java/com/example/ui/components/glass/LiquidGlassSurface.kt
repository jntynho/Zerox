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

    val CardRimBorderWidth: Dp = RimBorderWidth
    const val DefaultCardEdgeIntensity: Float = 0.5f
    const val DefaultHeaderCirclesDiffusion: Float = 1f

    fun rimBrushForDiffusion(isDark: Boolean, diffusion: Float = DefaultDiffusion): Brush =
        rimBrush(isDark = isDark, rimAlpha = rimAlpha(isDark, diffusion))

    /**
     * Maps [intensity] (0f..1f) to card rim border width.
     * Anchored so default [DefaultCardEdgeIntensity] (0.5f) matches the original pre-boost 0.75.dp.
     */
    fun cardRimBorderWidth(intensity: Float = DefaultCardEdgeIntensity): Dp {
        val clamped = intensity.coerceIn(0f, 1f)
        return if (clamped <= 0.5f) {
            val t = clamped / 0.5f
            (0.5f + 0.25f * t).dp
        } else {
            val t = (clamped - 0.5f) / 0.5f
            (0.75f + 0.75f * t).dp
        }
    }

    /**
     * Maps [intensity] (0f..1f) to the card rim vertical gradient brush.
     * Anchored so default [DefaultCardEdgeIntensity] (0.5f) produces the exact original pre-boost
     * [rimBrush] (dark alpha 0.29f, light alpha 0.55f, stops 1.0 / 0.25 / 0.45).
     */
    fun cardRimBrush(
        isDark: Boolean,
        intensity: Float = DefaultCardEdgeIntensity,
        diffusion: Float = DefaultDiffusion
    ): Brush {
        val clamped = intensity.coerceIn(0f, 1f)
        val base = rimAlpha(isDark, diffusion)
        val alphaMultiplier: Float
        val midStop: Float
        val bottomStop: Float
        if (clamped <= 0.5f) {
            val t = clamped / 0.5f
            alphaMultiplier = 0.45f + 0.55f * t
            midStop = 0.25f
            bottomStop = 0.45f
        } else {
            val t = (clamped - 0.5f) / 0.5f
            alphaMultiplier = 1.0f + 1.15f * t
            midStop = 0.25f + 0.10f * t
            bottomStop = 0.45f + 0.13f * t
        }
        val effectiveAlpha = (base * alphaMultiplier).coerceIn(0.05f, 0.95f)
        return Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = effectiveAlpha),
                Color.White.copy(alpha = (effectiveAlpha * midStop).coerceIn(0f, 0.95f)),
                (if (isDark) Color.White else Color.Black).copy(alpha = (effectiveAlpha * bottomStop).coerceIn(0f, 0.95f)),
            )
        )
    }
}

/**
 * Applies a Liquid Glass vertical gradient rim border for cards,
 * matching the lighting direction of [LiquidDroidNavigationBar].
 */
fun Modifier.liquidGlassRimBorder(
    shape: Shape,
    isDark: Boolean,
    intensity: Float = LiquidGlassTokens.DefaultCardEdgeIntensity,
    diffusion: Float = LiquidGlassTokens.DefaultDiffusion,
    borderWidth: Dp = LiquidGlassTokens.cardRimBorderWidth(intensity)
): Modifier = this.border(
    width = borderWidth,
    brush = LiquidGlassTokens.cardRimBrush(
        isDark = isDark,
        intensity = intensity,
        diffusion = diffusion
    ),
    shape = shape
)

/**
 * Visual optics style for Liquid Glass circular and pill buttons across headers and bottom sheets.
 * - [CLASSIC]: Existing LiquidDroid translucent glass optics (default).
 * - [LENS]: Smoked dual-pole lens button matching the reference screenshot (symmetric top & bottom
 *   specular rim + soft inner bevel + meniscus glow fading to flat sides).
 */
enum class LiquidGlassButtonStyle(val id: String, val label: String) {
    CLASSIC("classic", "Classic"),
    LENS("lens", "Lens");

    companion object {
        val DEFAULT: LiquidGlassButtonStyle = CLASSIC

        fun fromId(raw: String?): LiquidGlassButtonStyle =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}

private fun lensBaseFill(isDark: Boolean): Color =
    if (isDark) Color(0xFF222222).copy(alpha = 0.94f)
    else Color(0xFFF2F3F6).copy(alpha = 0.92f)

private fun lensInnerGlowBrush(isDark: Boolean): Brush = Brush.verticalGradient(
    0.00f to Color.White.copy(alpha = if (isDark) 0.055f else 0.72f),
    0.04f to Color.White.copy(alpha = if (isDark) 0.040f else 0.48f),
    0.09f to Color.White.copy(alpha = if (isDark) 0.018f else 0.22f),
    0.16f to Color.White.copy(alpha = if (isDark) 0.006f else 0.06f),
    0.24f to Color.Transparent,
    0.76f to Color.Transparent,
    0.84f to Color.White.copy(alpha = if (isDark) 0.007f else 0.05f),
    0.91f to Color.White.copy(alpha = if (isDark) 0.020f else 0.16f),
    0.96f to Color.White.copy(alpha = if (isDark) 0.044f else 0.36f),
    1.00f to Color.White.copy(alpha = if (isDark) 0.062f else 0.56f),
)

private fun lensInnerBevelBrush(isDark: Boolean): Brush {
    val top = Color.White
    val bottom = if (isDark) Color.White else Color.Black
    val topAlpha = if (isDark) 0.068f else 0.36f
    val bottomAlpha = if (isDark) 0.075f else 0.06f
    return Brush.verticalGradient(
        0.00f to top.copy(alpha = topAlpha),
        0.07f to top.copy(alpha = topAlpha * 0.60f),
        0.16f to top.copy(alpha = topAlpha * 0.28f),
        0.26f to Color.Transparent,
        0.74f to Color.Transparent,
        0.84f to bottom.copy(alpha = bottomAlpha * 0.28f),
        0.93f to bottom.copy(alpha = bottomAlpha * 0.62f),
        1.00f to bottom.copy(alpha = bottomAlpha),
    )
}

private fun lensOuterRimBrush(isDark: Boolean): Brush {
    val topColor = Color.White
    val bottomColor = if (isDark) Color.White else Color.Black
    val topAlpha = if (isDark) 0.160f else 0.85f
    val bottomAlpha = if (isDark) 0.175f else 0.16f
    return Brush.verticalGradient(
        0.00f to topColor.copy(alpha = topAlpha),
        0.07f to topColor.copy(alpha = topAlpha * 0.64f),
        0.15f to topColor.copy(alpha = topAlpha * 0.36f),
        0.25f to topColor.copy(alpha = topAlpha * 0.14f),
        0.36f to Color.Transparent,
        0.64f to Color.Transparent,
        0.75f to bottomColor.copy(alpha = bottomAlpha * 0.14f),
        0.85f to bottomColor.copy(alpha = bottomAlpha * 0.36f),
        0.93f to bottomColor.copy(alpha = bottomAlpha * 0.64f),
        1.00f to bottomColor.copy(alpha = bottomAlpha),
    )
}

/**
 * Applies Liquid Glass circular/pill button optics.
 * - [LiquidGlassButtonStyle.CLASSIC]: matches the collapsed active-tab button in [LiquidDroidNavigationBar].
 * - [LiquidGlassButtonStyle.LENS]: smoked dual-pole glass lens with symmetric top/bottom specular rims
 *   and soft inner meniscus glow fading cleanly to flat sides.
 */
fun Modifier.liquidGlassCircleSurface(
    hazeState: HazeState?,
    isDark: Boolean,
    diffusion: Float = LiquidGlassTokens.DefaultDiffusion,
    reducedTransparency: Boolean = false,
    shape: Shape = CircleShape,
    style: LiquidGlassButtonStyle = LiquidGlassButtonStyle.DEFAULT
): Modifier {
    if (style == LiquidGlassButtonStyle.LENS) {
        return this
            .shadow(
                elevation = if (isDark) 2.dp else 4.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.10f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.10f),
            )
            .clip(shape)
            .background(
                if (reducedTransparency) {
                    if (isDark) Color(0xFF202020) else Color(0xFFF2F3F6)
                } else {
                    lensBaseFill(isDark)
                }
            )
            .background(lensInnerGlowBrush(isDark))
            .border(width = 2.dp, brush = lensInnerBevelBrush(isDark), shape = shape)
            .border(width = 0.85.dp, brush = lensOuterRimBrush(isDark), shape = shape)
    }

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
    val cardEdgeIntensity: Float = LiquidGlassTokens.DefaultCardEdgeIntensity,
    val headerCirclesEnabled: Boolean = false,
    val headerCirclesDiffusion: Float = LiquidGlassTokens.DefaultHeaderCirclesDiffusion,
    val buttonStyle: LiquidGlassButtonStyle = LiquidGlassButtonStyle.DEFAULT
)

val LocalLiquidGlassCardEdge = compositionLocalOf { false }
val LocalLiquidGlassCardEdgeIntensity = compositionLocalOf { LiquidGlassTokens.DefaultCardEdgeIntensity }
val LocalLiquidGlassHeaderCircles = compositionLocalOf { false }
val LocalLiquidGlassHeaderCirclesDiffusion = compositionLocalOf { LiquidGlassTokens.DefaultHeaderCirclesDiffusion }
val LocalLiquidGlassButtonStyle = compositionLocalOf { LiquidGlassButtonStyle.DEFAULT }

/**
 * Zero-migration preference holder backed by `startup_prefs_v1` for Liquid Glass card rim edges
 * and Header Circular button glass optics (matching [com.example.ui.components.CardBadgeAccentPreferences]).
 */
object LiquidGlassAppearancePreferences {
    private const val PREFS_NAME = "startup_prefs_v1"
    private const val KEY_CARD_EDGE = "liquid_glass_card_edge"
    private const val KEY_CARD_EDGE_INTENSITY = "liquid_glass_card_edge_intensity"
    private const val KEY_HEADER_CIRCLES = "liquid_glass_header_circles"
    private const val KEY_HEADER_CIRCLES_DIFFUSION = "liquid_glass_header_circles_diffusion"
    private const val KEY_BUTTON_STYLE = "liquid_glass_button_style"

    private val _cardEdgeEnabled = MutableStateFlow(false)
    val cardEdgeEnabled: StateFlow<Boolean> = _cardEdgeEnabled

    private val _cardEdgeIntensity = MutableStateFlow(LiquidGlassTokens.DefaultCardEdgeIntensity)
    val cardEdgeIntensity: StateFlow<Float> = _cardEdgeIntensity

    private val _headerCirclesEnabled = MutableStateFlow(false)
    val headerCirclesEnabled: StateFlow<Boolean> = _headerCirclesEnabled

    private val _headerCirclesDiffusion = MutableStateFlow(LiquidGlassTokens.DefaultHeaderCirclesDiffusion)
    val headerCirclesDiffusion: StateFlow<Float> = _headerCirclesDiffusion

    private val _buttonStyle = MutableStateFlow(LiquidGlassButtonStyle.DEFAULT)
    val buttonStyle: StateFlow<LiquidGlassButtonStyle> = _buttonStyle

    @Volatile
    private var hydrated = false

    fun hydrate(context: Context) {
        if (hydrated) return
        synchronized(this) {
            if (hydrated) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                _cardEdgeEnabled.value = prefs.getBoolean(KEY_CARD_EDGE, false)
                _cardEdgeIntensity.value = prefs
                    .getFloat(KEY_CARD_EDGE_INTENSITY, LiquidGlassTokens.DefaultCardEdgeIntensity)
                    .coerceIn(0f, 1f)
                _headerCirclesEnabled.value = prefs.getBoolean(KEY_HEADER_CIRCLES, false)
                _headerCirclesDiffusion.value = LiquidGlassTokens.DefaultHeaderCirclesDiffusion
                _buttonStyle.value = LiquidGlassButtonStyle.fromId(
                    prefs.getString(KEY_BUTTON_STYLE, LiquidGlassButtonStyle.DEFAULT.id)
                )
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

    fun setCardEdgeIntensity(context: Context, intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        _cardEdgeIntensity.value = clamped
        hydrated = true
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_CARD_EDGE_INTENSITY, clamped)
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

    fun setButtonStyle(context: Context, style: LiquidGlassButtonStyle) {
        _buttonStyle.value = style
        hydrated = true
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BUTTON_STYLE, style.id)
                .apply()
        }
    }
}
