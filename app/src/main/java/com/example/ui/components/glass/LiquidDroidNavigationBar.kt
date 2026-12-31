package com.example.ui.components.glass

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.example.ui.screens.LocalHazeState
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.appIcon
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

// Compact port of LiquidDroid/Glasmio's split-free LiquidDock (GlasmioNavigationBar),
// GlasmioNavigationScrollState (scroll-away collapse to the left active-tab circle),
// and GlassDiffusion material weights, wired directly to the app's own
// AppIconRole icons (Outline / Broken / active Solid) with zero extra dependencies.

private val LiquidSurfaceHeight = 58.dp
private val LiquidCompactSize = 44.dp
private val LiquidContentInset = 4.dp
private val LiquidSideMargin = 16.dp
private val LiquidMaxBarWidth = 620.dp
private val LiquidIconSize = 22.dp
private val LiquidCompactIconSize = 24.dp

// Smooth, stable collapse/expand springs paired with a soft liquid rebound on settle.
private const val CollapseResponseSec = 0.44
private const val ExpandResponseSec = 0.48
private val LiquidMorphCollapseSpring = spring<Float>(
    dampingRatio = 0.96f,
    stiffness = (4.0 * PI * PI / (CollapseResponseSec * CollapseResponseSec)).toFloat(),
    visibilityThreshold = 0.0005f,
)
private val LiquidMorphExpandSpring = spring<Float>(
    dampingRatio = 0.86f,
    stiffness = (4.0 * PI * PI / (ExpandResponseSec * ExpandResponseSec)).toFloat(),
    visibilityThreshold = 0.0005f,
)
// Velvety, low-jerk elastic springs for the smooth tuck -> soft rebound -> calm settle sequence.
private val LiquidReboundCompressSpec = androidx.compose.animation.core.tween<Float>(
    durationMillis = 115,
    easing = androidx.compose.animation.core.FastOutSlowInEasing,
)
private val LiquidReboundBloomSpring = spring<Float>(
    dampingRatio = 0.64f,
    stiffness = 240f,
    visibilityThreshold = 0.0005f,
)
private val LiquidReboundSettleSpring = spring<Float>(
    dampingRatio = 0.78f,
    stiffness = 190f,
    visibilityThreshold = 0.0005f,
)
private val LiquidReboundResetSpring = spring<Float>(
    dampingRatio = 0.80f,
    stiffness = 260f,
    visibilityThreshold = 0.0005f,
)

private val LiquidLensSpring = spring<Float>(dampingRatio = 0.90f, stiffness = 420f, visibilityThreshold = 0.001f)
private val LiquidPlatterSettleSpring = spring<Float>(dampingRatio = 1f, stiffness = 280f, visibilityThreshold = 0.5f)
private val LiquidPressSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 360f)
private val LiquidReleaseSpring = spring<Float>(dampingRatio = 0.92f, stiffness = 260f)

/**
 * Scroll-away driver mirroring Glasmio's `GlasmioNavigationScrollState`.
 * Scrolling down collapses the bar toward the start edge into a circle showing the active tab;
 * scrolling up or tapping the compact circle expands it again without changing the route.
 */
@Stable
class LiquidDroidScrollState {
    var isCompact by mutableStateOf(false)
        private set

    private var progress by mutableFloatStateOf(0f)
    private var accumulatedUpPx by mutableFloatStateOf(0f)
    private var activeDistancePx = 192f
    private var userSession = false
    private var decelerating = false

    fun bind(activeDistancePx: Float) {
        this.activeDistancePx = activeDistancePx.coerceAtLeast(48f)
    }

    fun expand() {
        progress = 0f
        accumulatedUpPx = 0f
        isCompact = false
    }

    private fun collapse() {
        progress = 1f
        accumulatedUpPx = 0f
        isCompact = true
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y == 0f) return Offset.Zero
            if (source == NestedScrollSource.UserInput) {
                userSession = true
                decelerating = false
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!userSession && source != NestedScrollSource.UserInput) return Offset.Zero
            val dy = consumed.y
            if (dy == 0f) {
                // Edge bounce at the top when already compact -> expand back.
                if (available.y > 0f && isCompact) expand()
                return Offset.Zero
            }
            if (dy < 0f) {
                // Scrolling down (content moves up): advance toward compact circle.
                accumulatedUpPx = 0f
                if (!isCompact) {
                    progress = (progress + (-dy) / activeDistancePx).coerceIn(0f, 1f)
                    if (progress >= 1f) collapse()
                }
            } else {
                // Scrolling up: reveal full capsule once a deliberate upward drag occurs.
                if (isCompact) {
                    accumulatedUpPx += dy
                    if (accumulatedUpPx >= activeDistancePx * 0.55f) {
                        expand()
                    }
                } else {
                    progress = (progress - dy / activeDistancePx).coerceIn(0f, 1f)
                }
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (userSession) {
                decelerating = available.y != 0f
                if (!decelerating) finishGesture()
            }
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            finishGesture()
            return Velocity.Zero
        }
    }

    private fun finishGesture() {
        if (!userSession) return
        userSession = false
        decelerating = false
        if (!isCompact && floor(progress) == 1f) collapse()
        else if (!isCompact) progress = 0f
    }
}

@Composable
fun rememberLiquidDroidScrollState(): LiquidDroidScrollState {
    val state = remember { LiquidDroidScrollState() }
    val activeDistancePx = with(LocalDensity.current) { 64.dp.toPx() }
    state.bind(activeDistancePx)
    return state
}

// --- GlassDiffusion formulas shared via LiquidGlassTokens ---
private fun liquidGlassFaceFill(isDark: Boolean, diffusion: Float): Color =
    LiquidGlassTokens.faceFill(isDark, diffusion)

private fun liquidGlassBlurDp(diffusion: Float): Float =
    LiquidGlassTokens.blurDp(diffusion)

private fun liquidGlassRimAlpha(isDark: Boolean, diffusion: Float): Float =
    LiquidGlassTokens.rimAlpha(isDark, diffusion)

private fun liquidPressScale(expandedWidth: Float, expandedHeight: Float, compactSize: Float, compactProgress: Float, press: Float): Float {
    fun liftPoints(shortDim: Float, longDim: Float): Float =
        if (longDim < 120f) 16f else 16f - 12f * ((shortDim - 44f) / 116f).coerceIn(0f, 1f)
    val expandedLen = maxOf(expandedWidth, expandedHeight)
    val p = compactProgress.coerceIn(0f, 1f)
    val liftP = p * p * (3f - 2f * p)
    val length = lerp(expandedLen, compactSize, compactProgress).coerceAtLeast(1f)
    val lift = lerp(liftPoints(minOf(expandedWidth, expandedHeight), expandedLen), liftPoints(compactSize, compactSize), liftP)
    return 1f + (lift / length).coerceAtMost(0.14f) * press
}

/**
 * LiquidDroid / Glasmio style floating liquid glass bottom bar with:
 * - 5 tabs (no trailing search button)
 * - App's native [appIcon] system (Outline / Broken / active Solid)
 * - Exact scroll-collapse morph to the left into a compact circle displaying the active tab
 * - Drag-to-scrub liquid lens + tap-to-expand when compact
 * - Configurable [diffusion] (0f..1f, default 0.5f) and [reducedTransparency]
 */
@Composable
fun LiquidDroidNavigationBar(
    items: List<LiquidGlassNavItem> = LiquidGlassNavItem.defaultNavItems,
    selectedId: String,
    scrollState: LiquidDroidScrollState,
    diffusion: Float = 0.5f,
    reducedTransparency: Boolean = false,
    onItemSelected: (LiquidGlassNavItem) -> Unit,
    onItemReselected: (LiquidGlassNavItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val clampedDiffusion = diffusion.coerceIn(0f, 1f)
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isDark = palette.bg.luminance() < 0.5f
    val hazeState = LocalHazeState.current
    val haptic = LocalHapticFeedback.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val selectedItem = items[selectedIndex]

    val compactProgressAnim = remember { Animatable(if (scrollState.isCompact) 1f else 0f) }
    val reboundProgressAnim = remember { Animatable(0f) }
    var previousCompact by remember { mutableStateOf(scrollState.isCompact) }

    LaunchedEffect(scrollState.isCompact) {
        val targetCompact = scrollState.isCompact
        val changed = targetCompact != previousCompact
        previousCompact = targetCompact
        if (targetCompact) {
            if (changed) {
                // Stage 1: smooth, stable shrink into the left circle.
                val morphJob = launch {
                    compactProgressAnim.animateTo(1f, animationSpec = LiquidMorphCollapseSpring)
                }
                // Stage 2: subtle momentum tuck followed by a smooth, velvety rebound bloom and calm settle.
                val reboundJob = launch {
                    kotlinx.coroutines.delay(230L)
                    reboundProgressAnim.animateTo(-0.065f, animationSpec = LiquidReboundCompressSpec)
                    reboundProgressAnim.animateTo(0.052f, animationSpec = LiquidReboundBloomSpring)
                    reboundProgressAnim.animateTo(0f, animationSpec = LiquidReboundSettleSpring)
                }
                morphJob.join()
                reboundJob.join()
            } else {
                compactProgressAnim.snapTo(1f)
                reboundProgressAnim.snapTo(0f)
            }
        } else {
            // Expanding back open: cancel any pending rebound smoothly and bloom out gently.
            val morphJob = launch {
                compactProgressAnim.animateTo(0f, animationSpec = LiquidMorphExpandSpring)
            }
            val settleJob = launch {
                reboundProgressAnim.animateTo(0f, animationSpec = LiquidReboundResetSpring)
            }
            morphJob.join()
            settleJob.join()
        }
    }

    val compactClamped by remember { derivedStateOf { compactProgressAnim.value.coerceIn(0f, 1f) } }
    val tabContentAlpha by remember { derivedStateOf { (1f - compactClamped * 2.1f).coerceIn(0f, 1f) } }
    val compactIconAlpha by remember { derivedStateOf { ((compactClamped - 0.42f) / 0.45f).coerceIn(0f, 1f) } }

    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    val platterOffset = remember { Animatable(0f) }
    val lensSlot = remember { Animatable(selectedIndex.toFloat()) }

    LaunchedEffect(selectedIndex, isDragging) {
        if (!isDragging) {
            lensSlot.animateTo(selectedIndex.toFloat(), LiquidLensSpring)
        }
    }

    val pressPuff by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = if (isPressed) LiquidPressSpring else LiquidReleaseSpring,
        label = "liquid_nav_press",
    )

    val onSelectedState = rememberUpdatedState(onItemSelected)
    val onReselectedState = rememberUpdatedState(onItemReselected)
    val itemsState = rememberUpdatedState(items)
    val selectedIndexState = rememberUpdatedState(selectedIndex)

    val insets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        .union(WindowInsets(bottom = LiquidSideMargin))

    val faceFill = liquidGlassFaceFill(isDark, clampedDiffusion)
    val rimAlpha = liquidGlassRimAlpha(isDark, clampedDiffusion)
    val blurDp = liquidGlassBlurDp(clampedDiffusion).dp
    val rimBrush = remember(isDark, rimAlpha) {
        LiquidGlassTokens.rimBrush(isDark = isDark, rimAlpha = rimAlpha)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(insets)
            .padding(horizontal = LiquidSideMargin)
            .testTag("liquid_droid_nav_bar"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = LiquidMaxBarWidth)
                .fillMaxWidth()
                .height(LiquidSurfaceHeight),
            contentAlignment = Alignment.CenterStart,
        ) {
            val fullWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val compactPx = with(density) { LiquidCompactSize.toPx() }
            val surfaceHeightPx = with(density) { LiquidSurfaceHeight.toPx() }
            val insetPx = with(density) { LiquidContentInset.toPx() }
            val compactVerticalInsetPx = (surfaceHeightPx - compactPx) / 2f

            val expandedWidthDp = fullWidthPx / density.density
            val surfacePressScale by remember(expandedWidthDp) {
                derivedStateOf {
                    liquidPressScale(
                        expandedWidth = expandedWidthDp,
                        expandedHeight = LiquidSurfaceHeight.value,
                        compactSize = LiquidCompactSize.value,
                        compactProgress = compactProgressAnim.value,
                        press = pressPuff,
                    )
                }
            }
            val reboundShiftUnitPx = with(density) { 28.dp.toPx() }

            // Capsule <-> Circle morph anchored on the left (LTR) / right (RTL).
            // Layout drives width/height smoothly (0f..1f) so CircleShape stays razor-crisp;
            // graphicsLayer applies the soft elastic rebound scale & horizontal cushion with zero relayout.
            val capsuleModifier = Modifier
                .layout { measurable, _ ->
                    val p = compactClamped
                    val w = lerp(fullWidthPx, compactPx, p).roundToInt().coerceAtLeast(1)
                    val h = lerpDp(LiquidSurfaceHeight, LiquidCompactSize, p).roundToPx().coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(w, h))
                    layout(w, h) { placeable.placeRelative(0, 0) }
                }
                .graphicsLayer {
                    val p = compactClamped
                    val rebound = reboundProgressAnim.value
                    val fraction = (platterOffset.value / fullWidthPx).fastCoerceIn(-1f, 1f)
                    val dragShift = insetPx * fraction.sign * EaseOut.transform(abs(fraction))
                    val reboundShift = rebound * reboundShiftUnitPx * if (isLtr) 1f else -1f
                    translationX = (compactVerticalInsetPx * p * if (isLtr) 1f else -1f) + dragShift + reboundShift
                    val finalScale = surfacePressScale * (1f + rebound)
                    scaleX = finalScale
                    scaleY = finalScale
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .shadow(
                    elevation = if (isDark) 14.dp else 10.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f),
                )
                .clip(CircleShape)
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
                                shape = CircleShape,
                                style = HazeStyle(
                                    backgroundColor = if (isDark) Color(0xFF141416) else Color.White,
                                    tint = HazeTint(faceFill),
                                    blurRadius = blurDp,
                                    noiseFactor = 0.03f * clampedDiffusion,
                                ),
                            )
                        }
                        else -> {
                            Modifier.background(
                                if (isDark) Color(0xFF1A1A1E).copy(alpha = (0.68f + 0.24f * clampedDiffusion).coerceIn(0f, 0.94f))
                                else Color.White.copy(alpha = (0.72f + 0.22f * clampedDiffusion).coerceIn(0f, 0.95f))
                            )
                        }
                    }
                )
                .then(
                    if (reducedTransparency) Modifier
                    else Modifier.background(faceFill.copy(alpha = faceFill.alpha * 0.65f))
                )
                .border(width = 0.75.dp, brush = rimBrush, shape = CircleShape)
                .pointerInput(items.size, isLtr, fullWidthPx) {
                    val slotWidth = ((fullWidthPx - insetPx * 2f).coerceAtLeast(1f)) / items.size
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        isPressed = true
                        val startX = down.position.x
                        var dragged = false
                        val wasCompact = compactClamped >= 0.74f
                        if (!wasCompact) {
                            isDragging = false
                        }

                        var releasedPosition = down.position
                        var dragSnapJob: kotlinx.coroutines.Job? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            releasedPosition = change.position
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            if (!wasCompact) {
                                val dx = change.position.x - startX
                                if (!dragged && abs(dx) > viewConfiguration.touchSlop) {
                                    dragged = true
                                    isDragging = true
                                }
                                if (dragged) {
                                    change.consume()
                                    val logicalX = (if (isLtr) change.position.x else fullWidthPx - change.position.x) - insetPx
                                    val slotFloat = ((logicalX / slotWidth) - 0.5f).coerceIn(0f, itemsState.value.lastIndex.toFloat())
                                    dragSnapJob?.cancel()
                                    dragSnapJob = scope.launch {
                                        lensSlot.snapTo(slotFloat)
                                        platterOffset.snapTo(dx)
                                    }
                                }
                            }
                        }
                        dragSnapJob?.cancel()

                        isPressed = false
                        isDragging = false
                        scope.launch { platterOffset.animateTo(0f, LiquidPlatterSettleSpring) }

                        if (wasCompact) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scrollState.expand()
                        } else {
                            val endLogical = (if (isLtr) releasedPosition.x else fullWidthPx - releasedPosition.x) - insetPx
                            val targetIndex = ((endLogical / slotWidth).toInt()).coerceIn(0, itemsState.value.lastIndex)
                            val targetItem = itemsState.value[targetIndex]
                            if (targetIndex != selectedIndexState.value) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectedState.value(targetItem)
                            } else if (!dragged) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onReselectedState.value(targetItem)
                            }
                            scope.launch { lensSlot.animateTo(targetIndex.toFloat(), LiquidLensSpring) }
                        }
                    }
                }

            Box(modifier = capsuleModifier) {
                // Active moving liquid lens indicator (hidden when settled compact).
                val activeLensColor = if (isDark) {
                    Color.White.copy(alpha = 0.14f + 0.08f * (1f - clampedDiffusion))
                } else {
                    Color.Black.copy(alpha = 0.08f + 0.05f * (1f - clampedDiffusion))
                }
                val lensBorderColor = Color.White.copy(alpha = if (isDark) 0.22f else 0.55f)

                val fixedRowWidthPx = fullWidthPx.roundToInt().coerceAtLeast(1)
                val fixedRowHeightPx = surfaceHeightPx.roundToInt().coerceAtLeast(1)
                Box(
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            // Keep the 5-tab row at its full expanded size during morphs to avoid
                            // per-frame relayout, text ellipsis churn, or icon squishing.
                            val placeable = measurable.measure(
                                Constraints.fixed(fixedRowWidthPx, fixedRowHeightPx)
                            )
                            val yOffset = ((constraints.maxHeight - placeable.height) / 2f).roundToInt()
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.placeRelative(0, yOffset)
                            }
                        }
                        .padding(LiquidContentInset)
                        .graphicsLayer {
                            alpha = tabContentAlpha
                            val scale = lerp(1f, 0.92f, compactClamped)
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(if (isLtr) 0f else 1f, 0.5f)
                        }
                        .drawBehind {
                            if (size.width <= 1f || items.isEmpty()) return@drawBehind
                            val slotW = size.width / items.size
                            val slotIdx = if (isLtr) lensSlot.value else (items.lastIndex - lensSlot.value)
                            val liftGrow = pressPuff * 2.dp.toPx()
                            val left = slotIdx * slotW - liftGrow
                            val w = slotW + liftGrow * 2f
                            val h = size.height + liftGrow * 2f
                            val corner = h / 2f
                            drawRoundRect(
                                color = activeLensColor,
                                topLeft = Offset(left, -liftGrow),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(corner, corner),
                            )
                            drawRoundRect(
                                color = lensBorderColor,
                                topLeft = Offset(left + 0.5f, -liftGrow + 0.5f),
                                size = Size((w - 1f).coerceAtLeast(0f), (h - 1f).coerceAtLeast(0f)),
                                cornerRadius = CornerRadius(corner, corner),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f),
                            )
                        }
                        .selectableGroup()
                ) {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items.forEachIndexed { index, item ->
                            val isSelected = index == selectedIndex
                            val label = if (item.titleRes != 0) stringResource(item.titleRes) else item.title
                            val tint = if (isSelected) accent else if (isDark) Color.White.copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.72f)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .semantics {
                                        role = Role.Tab
                                        selected = isSelected
                                        contentDescription = label
                                        onClick {
                                            if (compactClamped >= 0.74f) scrollState.expand()
                                            else if (isSelected) onReselectedState.value(item)
                                            else onSelectedState.value(item)
                                            true
                                        }
                                    }
                                    .testTag("liquid_nav_tab_${item.id}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                LiquidNavTabIcon(
                                    item = item,
                                    isSelected = isSelected,
                                    tint = tint,
                                    size = LiquidIconSize,
                                )
                                Text(
                                    text = label,
                                    color = tint,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Compact circular active-tab icon kept mounted to avoid mid-morph composition churn.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = compactIconAlpha
                            val iconScale = lerp(0.84f, 1f, compactIconAlpha)
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                        .then(
                            if (compactIconAlpha > 0.5f) {
                                Modifier.semantics {
                                    role = Role.Button
                                    contentDescription = selectedItem.title
                                    onClick {
                                        scrollState.expand()
                                        true
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                        .testTag("liquid_nav_compact_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    LiquidNavTabIcon(
                        item = selectedItem,
                        isSelected = true,
                        tint = accent,
                        size = LiquidCompactIconSize,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidNavTabIcon(
    item: LiquidGlassNavItem,
    isSelected: Boolean,
    tint: Color,
    size: androidx.compose.ui.unit.Dp,
) {
    val label = if (item.titleRes != 0) stringResource(item.titleRes) else item.title
    when {
        item.iconRole != null -> Icon(
            imageVector = appIcon(role = item.iconRole, isActive = isSelected),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(size),
        )
        item.brandIconRes != null -> Icon(
            painter = painterResource(item.brandIconRes),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(size),
        )
    }
}
