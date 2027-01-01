package com.example.ui.components

import android.content.Context
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.Coil
import com.example.AppMemoryGuard
import com.example.R
import com.example.data.local.entity.SettingsEntity
import com.example.network.NetworkClient
import com.example.ui.components.glass.liquidGlassCircleSurface
import com.example.ui.components.glass.liquidGlassRimBorder
import com.example.ui.screens.homeShimmerBackground
import com.example.ui.theme.LexendFontFamily
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.AppIconStyle
import com.example.ui.theme.icons.AppIcons
import com.example.ui.theme.icons.LocalAppIconStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val STARTUP_CORE_ICON_ROLES = listOf(
    AppIconRole.HOME,
    AppIconRole.DIRECTORY,
    AppIconRole.ONLYHAVEN,
    AppIconRole.BOOK_OPEN,
    AppIconRole.SETTINGS,
    AppIconRole.SEARCH,
    AppIconRole.SORT,
    AppIconRole.NOTIFICATION,
    AppIconRole.BOOKMARK,
    AppIconRole.HISTORY,
    AppIconRole.IMAGE,
    AppIconRole.PLAY,
    AppIconRole.MORE_VERT,
    AppIconRole.BACK,
    AppIconRole.HEART,
    AppIconRole.ADD,
    AppIconRole.CLOSE,
    AppIconRole.CHECK,
    AppIconRole.ACTOR,
    AppIconRole.STUDIO,
    AppIconRole.REFRESH,
    AppIconRole.DOWNLOAD_LIST,
    AppIconRole.FIRE
)

private val STARTUP_VECTOR_GPU_WARM_ROLES = listOf(
    AppIconRole.HOME,
    AppIconRole.DIRECTORY,
    AppIconRole.ONLYHAVEN,
    AppIconRole.BOOK_OPEN,
    AppIconRole.SETTINGS,
    AppIconRole.SEARCH,
    AppIconRole.SORT,
    AppIconRole.BACK,
    AppIconRole.CLOSE,
    AppIconRole.PLAY,
    AppIconRole.HEART,
    AppIconRole.MORE_VERT
)

private val STARTUP_FONT_WEIGHTS = listOf(
    FontWeight.Light,
    FontWeight.Normal,
    FontWeight.Medium,
    FontWeight.SemiBold,
    FontWeight.Bold
)

private const val STARTUP_WARMUP_GLYPH_SAMPLE = "Goony الرئيسية 0123456789 • :/"

/**
 * Startup UI, animation, and shader warmup bridge executed behind the opaque cold-start splash curtain.
 *
 * Pre-warms real runtime rendering paths used across the app without fake stubs or visual leaks:
 * 1. Yields 1 VSYNC frame so the cached splash icon paints immediately on Frame 0.
 * 2. Warms [AppMotion] specs & duration, icon descriptors, OkHttp/GraphQL, and Coil ImageLoader.
 * 3. If Room emits a different [AppIconStyle] or animation duration once backend finishes, re-syncs cleanly.
 * 4. Shapes ALL 5 [LexendFontFamily] weights (`Light`..`Bold`) with Latin, digits, punctuation, and Arabic glyphs.
 * 5. Runs a 2-frame under-curtain GPU pass exercising real Liquid Glass Lens buttons, card rim borders,
 *    dialog top glow, Home/Shared shimmer shaders (`LinearGradient` + `Matrix`), core vector icon paths,
 *    and an active Compose animation clock (`Animatable` + `rememberInfiniteTransition`).
 * 6. Populates [HeroWipeBlurCache] with the actual blur radii used by the navigation bar & hero transitions.
 */
@Composable
fun UiEngineWarmupSandbox(
    settings: SettingsEntity,
    isDark: Boolean = true,
    isBackendReady: Boolean = false,
    isReducedMotion: Boolean = false,
    onProgressUpdate: (Float, String) -> Unit = { _, _ -> },
    onWarmupComplete: () -> Unit
) {
    val context = LocalContext.current
    val activeIconStyle = LocalAppIconStyle.current
    val accent = LocalAccentColor.current
    val textMeasurer = rememberTextMeasurer()
    val latestOnProgress by rememberUpdatedState(onProgressUpdate)
    val latestOnComplete by rememberUpdatedState(onWarmupComplete)
    val latestSettings by rememberUpdatedState(settings)
    val latestIconStyle by rememberUpdatedState(activeIconStyle)
    val latestIsBackendReady by rememberUpdatedState(isBackendReady)
    val isMemoryConstrained by AppMemoryGuard.isMemoryConstrained.collectAsStateWithLifecycle()
    val shouldRunGpuWarmup = !isReducedMotion && !isMemoryConstrained
    var renderGpuWarmup by remember { mutableStateOf(false) }

    if (renderGpuWarmup) {
        UnderCurtainRealPipelineWarmupNode(
            accentColor = accent,
            isDark = isDark,
            iconStyle = activeIconStyle
        )
    }

    LaunchedEffect(Unit) {
        // Yield 1 VSYNC frame so the splash emblem paints immediately before warmup allocates work
        withFrameNanos { }

        val initialSettings = latestSettings
        val initialIconStyle = latestIconStyle
        val stageUiLabel = context.getString(R.string.loading_stage_ui)
        val stageAssetsLabel = context.getString(R.string.loading_stage_assets)
        val stageShadersLabel = context.getString(R.string.loading_stage_shaders)

        AppMotion.updateDurationMs(initialSettings.animationDurationMs)
        prewarmMotionSpecs()

        // Stage 1: Build icon descriptors + lightweight singletons off the main thread
        var warmedStyle = initialIconStyle
        withContext(Dispatchers.Default) {
            if (AppMemoryGuard.isMemoryConstrained.value) {
                prewarmCoreAppIcons(warmedStyle)
            } else {
                prewarmAllAppIcons(warmedStyle)
            }
            prewarmLightweightLibraries(
                context = context,
                allowShaderPrebuild = false
            )
        }
        latestOnProgress(0.56f, stageUiLabel)

        // Stage 2: Complete Lexend font shaping across ALL 5 weights including RTL/Arabic & digits
        runCatching {
            for (weight in STARTUP_FONT_WEIGHTS) {
                textMeasurer.measure(
                    text = STARTUP_WARMUP_GLYPH_SAMPLE,
                    style = TextStyle(
                        fontFamily = LexendFontFamily,
                        fontWeight = weight,
                        fontSize = 14.sp
                    )
                )
            }
        }
        latestOnProgress(0.70f, stageAssetsLabel)

        // Stage 3: Re-sync motion & icons if Room returned different authoritative settings than cache
        if (latestIsBackendReady) {
            val freshSettings = latestSettings
            AppMotion.updateDurationMs(freshSettings.animationDurationMs)
            val freshStyle = latestIconStyle
            if (freshStyle != warmedStyle) {
                warmedStyle = freshStyle
                withContext(Dispatchers.Default) {
                    if (AppMemoryGuard.isMemoryConstrained.value) {
                        prewarmCoreAppIcons(warmedStyle)
                    } else {
                        prewarmAllAppIcons(warmedStyle)
                    }
                }
            }
        }

        // Stage 4: Real 2-frame GPU shader, Liquid Glass, Shimmer, Vector, and Animation Clock warmup
        if (shouldRunGpuWarmup && !AppMemoryGuard.isMemoryConstrained.value) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val activeSettings = latestSettings
                val radiiToWarm = buildSet {
                    add(16f)
                    add(18f)
                    add(24f)
                    if (activeSettings.navBarBlurDp > 0) add(activeSettings.navBarBlurDp.toFloat())
                    if (activeSettings.navBarActiveTabBlurDp > 0) add(activeSettings.navBarActiveTabBlurDp.toFloat())
                }
                for (radius in radiiToWarm) {
                    runCatching { HeroWipeBlurCache.get(radius) }
                }
            }
            latestOnProgress(0.84f, stageShadersLabel)
            renderGpuWarmup = true
            val animTick = Animatable(0f)
            withFrameNanos { }
            animTick.snapTo(0.45f)
            withFrameNanos { }
            animTick.snapTo(1f)
            renderGpuWarmup = false
        }

        // Allow 1 final VSYNC frame for layout settlement before marking warmup complete
        withFrameNanos { }
        latestOnProgress(0.92f, stageShadersLabel)
        latestOnComplete()
    }
}

/**
 * Forces eager initialization of centralized [AppMotion] specs and transitions so the first
 * tab switch, sheet open, or screen push does not allocate transition bundles mid-animation.
 */
private fun prewarmMotionSpecs() {
    runCatching {
        AppMotion.DefaultFloatSpec
        AppMotion.DefaultDpSpec
        AppMotion.DefaultColorSpec
        AppMotion.DefaultIntOffsetSpec
        AppMotion.DefaultIntSizeSpec
        AppMotion.DefaultIntSpec
        AppMotion.DefaultFadeIn
        AppMotion.DefaultFadeOut
        AppMotion.DefaultExpandVertically
        AppMotion.DefaultShrinkVertically
        AppMotion.secondaryOverlaySlideIn()
        AppMotion.secondaryOverlaySlideOut()
        AppMotion.horizontalOverlayControlEnter()
        AppMotion.horizontalOverlayControlExit()
    }
}

/**
 * Under-curtain warmup node mounted BEHIND the opaque splash background (`alpha = 0.01f`)
 * so HWUI/Skia compiles and flushes the real shaders, gradients, glass optics, shimmer matrices,
 * vector paths, and infinite animation clock without any visible artifact on the splash screen.
 */
@Composable
private fun UnderCurtainRealPipelineWarmupNode(
    accentColor: Color,
    isDark: Boolean,
    iconStyle: AppIconStyle
) {
    val shimmerTransition = rememberInfiniteTransition(label = "startup_shimmer_warm")
    val shimmerPhase = shimmerTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "startup_shimmer_warm_phase"
    )
    val radialBrush = remember(accentColor) {
        Brush.radialGradient(
            colors = listOf(Color.White, accentColor, Color.Transparent)
        )
    }
    val cardShape = remember { RoundedCornerShape(16.dp) }
    val shimmerBase = if (isDark) Color(0xFF1F1F1F) else Color(0xFFE5E5E5)
    val shimmerHighlight = if (isDark) Color(0xFF333333) else Color(0xFFFFFFFF)

    Box(
        modifier = Modifier
            .size(96.dp)
            .graphicsLayer { alpha = 0.01f }
    ) {
        // Real Liquid Glass Lens circular optics + card rim border + dialog top glow
        Box(
            modifier = Modifier
                .size(40.dp)
                .liquidGlassCircleSurface(
                    hazeState = null,
                    isDark = isDark,
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(cardShape)
                .liquidGlassRimBorder(
                    shape = cardShape,
                    isDark = isDark
                )
                .vaultDialogTopGlow(
                    baseColor = if (isDark) Color.White else Color.Black,
                    cornerRadius = 16.dp
                )
        )
        // Real Home shimmer LinearGradient + Matrix.setLocalMatrix draw-phase shader
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(cardShape)
                .homeShimmerBackground(
                    phaseProvider = { shimmerPhase.value },
                    staggerIndex = 0,
                    baseColor = shimmerBase,
                    highlightColor = shimmerHighlight
                )
        )
        // Real Shared shimmer draw-phase shader & shared clock controller warmup
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(cardShape)
                .sharedShimmerBackground(
                    active = true,
                    staggerIndex = 0
                )
        )
        // Accent radial gradient warmup
        Canvas(modifier = Modifier.size(32.dp)) {
            drawRoundRect(
                brush = radialBrush,
                size = Size(size.width, size.height),
                cornerRadius = CornerRadius(12f, 12f)
            )
        }
        // Core navigation & header vector path tessellation warmup
        Row {
            STARTUP_VECTOR_GPU_WARM_ROLES.forEach { role ->
                val vector = remember(role, iconStyle) {
                    AppIcons.resolve(role = role, style = iconStyle, isActive = false)
                }
                val painter = rememberVectorPainter(image = vector)
                Image(
                    painter = painter,
                    contentDescription = null,
                    modifier = Modifier.size(6.dp)
                )
            }
        }
    }
}

internal fun prewarmCoreAppIcons(style: AppIconStyle): Int {
    var count = 0
    for (role in STARTUP_CORE_ICON_ROLES) {
        AppIcons.resolve(role = role, style = style, isActive = false)
        AppIcons.resolve(role = role, style = style, isActive = true)
        count += 2
    }
    return count
}

/**
 * Pre-builds all [AppIconRole] lazy vector descriptors (both inactive and active variants)
 * for the active icon style off the main thread so no tab, dialog, or menu stutters on first open.
 */
internal fun prewarmAllAppIcons(style: AppIconStyle): Int {
    var count = 0
    for (role in AppIconRole.entries) {
        AppIcons.resolve(role = role, style = style, isActive = false)
        AppIcons.resolve(role = role, style = style, isActive = true)
        count += 2
    }
    return count
}

/**
 * Initializes strictly lightweight in-memory singletons needed right away without firing
 * network calls, spawning WebView processes, or eagerly initializing unused libraries.
 */
internal fun prewarmLightweightLibraries(
    context: Context,
    allowShaderPrebuild: Boolean
) {
    runCatching {
        NetworkClient.okHttpClient
        NetworkClient.graphqlClient
    }
    runCatching {
        Coil.imageLoader(context.applicationContext)
    }
    if (allowShaderPrebuild) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { HeroWipeBlurCache.get(18f) }
        }
    }
}
