package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.components.glass.LiquidGlassAppearancePreferences
import com.example.ui.components.glass.LiquidGlassButtonStyle
import com.example.ui.components.glass.LiquidGlassTokens
import com.example.ui.components.glass.liquidGlassCircleSurface
import com.example.ui.components.glass.liquidGlassRimBorder
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalGoonyPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlin.math.roundToInt

/**
 * Dedicated Settings sub-page consolidating all Liquid Glass controls:
 * Navigation Bar optics, Header Circles, and Card Edges with a live 16:9 card preview.
 */
@Composable
fun SettingsDisplayLiquidGlassPage(
    navBarDiffusion: Float,
    onNavBarDiffusionChange: (Float) -> Unit,
    navBarReducedTransparency: Boolean,
    onNavBarReducedTransparencyChange: (Boolean) -> Unit,
    showHeaderIconCircles: Boolean,
    onPreferenceChanged: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val context = LocalContext.current

    remember(context) {
        LiquidGlassAppearancePreferences.hydrate(context)
        true
    }
    val liquidGlassHeaderCircles by LiquidGlassAppearancePreferences.headerCirclesEnabled.collectAsStateWithLifecycle()
    val liquidGlassButtonStyle by LiquidGlassAppearancePreferences.buttonStyle.collectAsStateWithLifecycle()
    val liquidGlassDiffusion by LiquidGlassAppearancePreferences.headerCirclesDiffusion.collectAsStateWithLifecycle()
    val liquidGlassCardEdge by LiquidGlassAppearancePreferences.cardEdgeEnabled.collectAsStateWithLifecycle()
    val persistedCardEdgeIntensity by LiquidGlassAppearancePreferences.cardEdgeIntensity.collectAsStateWithLifecycle()

    val clampedDiffusion = navBarDiffusion.coerceIn(0f, 1f)
    var draftDiffusion by remember(clampedDiffusion) { mutableStateOf(clampedDiffusion) }

    val clampedCardEdgeIntensity = persistedCardEdgeIntensity.coerceIn(0f, 1f)
    var draftCardEdgeIntensity by remember(clampedCardEdgeIntensity) { mutableStateOf(clampedCardEdgeIntensity) }

    Column(modifier = modifier) {
        // 1. Navigation Bar
        Column {
            SettingsSectionHeader(text = "Navigation Bar")
            GroupedCard(colors = settingsColors) {
                val diffusionPercent = (draftDiffusion * 100f).roundToInt().coerceIn(0, 100)
                val isDefaultDiffusion = diffusionPercent == 50
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PercentageSliderHeader(
                        label = "Diffusion",
                        percent = diffusionPercent,
                        isDefault = isDefaultDiffusion,
                        accent = accent,
                        settingsColors = settingsColors,
                        resetTestTag = "nav_bar_diffusion_reset_button",
                        valueTestTag = "nav_bar_diffusion_value",
                        onReset = {
                            draftDiffusion = LiquidGlassTokens.DefaultDiffusion
                            onNavBarDiffusionChange(LiquidGlassTokens.DefaultDiffusion)
                        }
                    )

                    SmoothFluidSlider(
                        value = draftDiffusion,
                        onValueChange = { raw -> draftDiffusion = raw.coerceIn(0f, 1f) },
                        onValueChangeFinished = { onNavBarDiffusionChange(draftDiffusion) },
                        valueRange = 0f..1f,
                        activeColor = accent,
                        inactiveTrackColor = settingsColors.divider.copy(alpha = 0.25f),
                        trackHeight = 6.dp,
                        thumbDiameter = 16.dp,
                        expandedThumbDiameter = 20.dp,
                        testTag = "nav_bar_diffusion_slider",
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                SettingsDivider(colors = settingsColors)

                SettingsRow(
                    title = "Reduced Transparency",
                    trailing = {
                        AppSwitch(
                            checked = navBarReducedTransparency,
                            onCheckedChange = onNavBarReducedTransparencyChange,
                            modifier = Modifier.testTag("nav_bar_reduced_transparency_switch")
                        )
                    },
                    onClick = { onNavBarReducedTransparencyChange(!navBarReducedTransparency) },
                    modifier = Modifier.testTag("settings_nav_bar_reduced_transparency_row")
                )
            }
        }

        Spacer(modifier = Modifier.height(SettingsTokens.GroupSpacing))

        // 2. Glass Buttons (Header Circles & Bottom Sheets)
        Column {
            SettingsSectionHeader(text = "Buttons")
            GroupedCard(colors = settingsColors) {
                SettingsRow(
                    title = stringResource(id = R.string.settings_liquid_glass_header_circles_title),
                    subtitle = if (!showHeaderIconCircles) {
                        stringResource(id = R.string.settings_liquid_glass_header_circles_off_hint)
                    } else {
                        null
                    },
                    trailing = {
                        AppSwitch(
                            checked = liquidGlassHeaderCircles,
                            onCheckedChange = { next ->
                                LiquidGlassAppearancePreferences.setHeaderCirclesEnabled(context, next)
                                onPreferenceChanged()
                            },
                            modifier = Modifier.testTag("liquid_glass_header_circles_switch")
                        )
                    },
                    onClick = {
                        LiquidGlassAppearancePreferences.setHeaderCirclesEnabled(context, !liquidGlassHeaderCircles)
                        onPreferenceChanged()
                    },
                    modifier = Modifier.testTag("settings_liquid_glass_header_circles_row")
                )

                SettingsExpandableVisibility(
                    visible = liquidGlassHeaderCircles,
                    label = "liquid_glass_button_style_visibility"
                ) {
                    val styleOptions = LiquidGlassButtonStyle.entries
                    val selectedIndex = styleOptions.indexOf(liquidGlassButtonStyle).coerceAtLeast(0)
                    val isDark = !settingsColors.isLight

                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider(colors = settingsColors)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Live side-by-side circular button preview reflecting the active style
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isDark) Color.Black
                                        else Color(0xFFE7EBF2)
                                    )
                                    .padding(horizontal = 24.dp, vertical = 18.dp)
                                    .testTag("liquid_glass_button_style_preview")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    GlassButtonPreviewCircle(
                                        iconRole = AppIconRole.BACK,
                                        isDark = isDark,
                                        diffusion = liquidGlassDiffusion,
                                        style = liquidGlassButtonStyle
                                    )
                                    GlassButtonPreviewCircle(
                                        iconRole = AppIconRole.SEARCH,
                                        isDark = isDark,
                                        diffusion = liquidGlassDiffusion,
                                        style = liquidGlassButtonStyle
                                    )
                                    GlassButtonPreviewCircle(
                                        iconRole = AppIconRole.CLOSE,
                                        isDark = isDark,
                                        diffusion = liquidGlassDiffusion,
                                        style = liquidGlassButtonStyle
                                    )
                                }
                            }

                            Text(
                                text = stringResource(id = R.string.settings_liquid_glass_button_style_title),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 15.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = settingsColors.textPrimary
                            )

                            SlidingCapsuleTextBar(
                                labels = remember(styleOptions) { styleOptions.map { it.label } },
                                selectedIndex = selectedIndex,
                                onSelectIndex = { index ->
                                    styleOptions.getOrNull(index)?.let { selected ->
                                        if (selected != liquidGlassButtonStyle) {
                                            LiquidGlassAppearancePreferences.setButtonStyle(context, selected)
                                            onPreferenceChanged()
                                        }
                                    }
                                },
                                colors = settingsColors,
                                testTagPrefix = "liquid_glass_button_style"
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(SettingsTokens.GroupSpacing))

        // 3. Card Edges + Live Preview Card + Edge Prominence Slider
        Column {
            SettingsSectionHeader(text = "Card Edges")
            GroupedCard(colors = settingsColors) {
                SettingsRow(
                    title = stringResource(id = R.string.settings_liquid_glass_card_edges_title),
                    trailing = {
                        AppSwitch(
                            checked = liquidGlassCardEdge,
                            onCheckedChange = { next ->
                                LiquidGlassAppearancePreferences.setCardEdgeEnabled(context, next)
                                onPreferenceChanged()
                            },
                            modifier = Modifier.testTag("liquid_glass_card_edges_switch")
                        )
                    },
                    onClick = {
                        LiquidGlassAppearancePreferences.setCardEdgeEnabled(context, !liquidGlassCardEdge)
                        onPreferenceChanged()
                    },
                    modifier = Modifier.testTag("settings_liquid_glass_card_edges_row")
                )

                SettingsExpandableVisibility(
                    visible = liquidGlassCardEdge,
                    label = "liquid_glass_card_edge_preview_visibility"
                ) {
                    val intensityPercent = (draftCardEdgeIntensity * 100f).roundToInt().coerceIn(0, 100)
                    val isDefaultIntensity = intensityPercent == 50

                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider(colors = settingsColors)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LiquidGlassCardEdgePreview(
                                intensity = draftCardEdgeIntensity,
                                isDark = !settingsColors.isLight,
                                accent = accent,
                                settingsColors = settingsColors
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                PercentageSliderHeader(
                                    label = stringResource(id = R.string.settings_liquid_glass_edge_intensity_title),
                                    percent = intensityPercent,
                                    isDefault = isDefaultIntensity,
                                    accent = accent,
                                    settingsColors = settingsColors,
                                    resetTestTag = "card_edge_intensity_reset_button",
                                    valueTestTag = "card_edge_intensity_value",
                                    onReset = {
                                        val defaultVal = LiquidGlassTokens.DefaultCardEdgeIntensity
                                        draftCardEdgeIntensity = defaultVal
                                        LiquidGlassAppearancePreferences.setCardEdgeIntensity(context, defaultVal)
                                        onPreferenceChanged()
                                    }
                                )

                                SmoothFluidSlider(
                                    value = draftCardEdgeIntensity,
                                    onValueChange = { raw ->
                                        draftCardEdgeIntensity = raw.coerceIn(0f, 1f)
                                    },
                                    onValueChangeFinished = {
                                        LiquidGlassAppearancePreferences.setCardEdgeIntensity(context, draftCardEdgeIntensity)
                                        onPreferenceChanged()
                                    },
                                    valueRange = 0f..1f,
                                    activeColor = accent,
                                    inactiveTrackColor = settingsColors.divider.copy(alpha = 0.25f),
                                    trackHeight = 6.dp,
                                    thumbDiameter = 16.dp,
                                    expandedThumbDiameter = 20.dp,
                                    testTag = "card_edge_intensity_slider",
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "0%",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = settingsColors.textSecondary
                                    )
                                    Text(
                                        text = "50%",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 11.sp,
                                            fontWeight = if (isDefaultIntensity) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = if (isDefaultIntensity) accent else settingsColors.textSecondary
                                    )
                                    Text(
                                        text = "100%",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = settingsColors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PercentageSliderHeader(
    label: String,
    percent: Int,
    isDefault: Boolean,
    accent: Color,
    settingsColors: SettingsColors,
    resetTestTag: String,
    valueTestTag: String,
    onReset: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = settingsColors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AnimatedVisibility(
                visible = !isDefault,
                enter = AppMotion.DefaultFadeIn + expandHorizontally(
                    animationSpec = AppMotion.DefaultIntSizeSpec,
                    expandFrom = Alignment.End
                ),
                exit = AppMotion.DefaultFadeOut + shrinkHorizontally(
                    animationSpec = AppMotion.DefaultIntSizeSpec,
                    shrinkTowards = Alignment.End
                ),
                label = "${resetTestTag}_visibility"
            ) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onReset)
                        .testTag(resetTestTag),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Reset",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp
                            ),
                            color = settingsColors.textPrimary
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accent.copy(alpha = if (settingsColors.isLight) 0.12f else 0.18f))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$percent%",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    ),
                    color = accent,
                    modifier = Modifier.testTag(valueTestTag)
                )
            }
        }
    }
}

/**
 * Real 16:9 catalogue card preview using the exact same [liquidGlassRimBorder] modifier
 * and 10.dp rounded shape as `CompactCatalogLinkCard` so changes respond immediately.
 */
@Composable
private fun LiquidGlassCardEdgePreview(
    intensity: Float,
    isDark: Boolean,
    accent: Color,
    settingsColors: SettingsColors,
    modifier: Modifier = Modifier
) {
    val palette = LocalGoonyPalette.current
    val cardShape = RoundedCornerShape(10.dp)
    val backdropBase = if (isDark) Color(0xFF101216) else Color(0xFFE7EBF2)
    val backdropAccentTop = accent.copy(alpha = if (isDark) 0.28f else 0.22f)
    val backdropSecondary = if (isDark) Color(0xFF283044) else Color(0xFFCFD8E6)
    val overlayTextColor = if (isDark) Color.White else Color(0xFF181A1F)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("liquid_glass_card_edge_preview")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(cardShape)
                .background(palette.cardBg)
                .background(
                    Brush.linearGradient(
                        colors = listOf(backdropBase, backdropSecondary, backdropBase)
                    )
                )
                .liquidGlassRimBorder(
                    shape = cardShape,
                    isDark = isDark,
                    intensity = intensity
                )
        ) {
            // Soft atmospheric highlight simulating real cover art contrast behind the glass rim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(backdropAccentTop, Color.Transparent),
                            center = Offset(240f, 60f),
                            radius = 520f
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = if (isDark) 0.36f else 0.08f)
                            )
                        )
                    )
            )

            // Top-left NEW badge matching catalog card layout
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        if (isDark) Color.Black.copy(alpha = 0.56f)
                        else Color.White.copy(alpha = 0.82f)
                    )
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = stringResource(id = R.string.catalog_card_new_badge),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    ),
                    color = overlayTextColor
                )
            }

            // Center media glyph
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (isDark) Color.White.copy(alpha = 0.14f)
                        else Color.Black.copy(alpha = 0.08f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.PLAY),
                    contentDescription = null,
                    tint = overlayTextColor.copy(alpha = 0.9f),
                    modifier = Modifier.size(18.dp)
                )
            }

            // Bottom-right duration chip matching catalog card layout
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        if (isDark) Color.Black.copy(alpha = 0.62f)
                        else Color.White.copy(alpha = 0.85f)
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "42:18",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = overlayTextColor
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Compact metadata skeleton lines matching CompactCatalogLinkCard
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 24.dp)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(settingsColors.textPrimary.copy(alpha = if (isDark) 0.22f else 0.16f))
            )
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(settingsColors.textSecondary.copy(alpha = if (isDark) 0.20f else 0.14f))
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .fillMaxWidth(0.48f)
                .height(8.dp)
                .clip(CircleShape)
                .background(settingsColors.textSecondary.copy(alpha = if (isDark) 0.16f else 0.11f))
        )
    }
}

@Composable
private fun GlassButtonPreviewCircle(
    iconRole: AppIconRole,
    isDark: Boolean,
    diffusion: Float,
    style: LiquidGlassButtonStyle
) {
    Box(
        modifier = Modifier
            .size(SettingsTokens.TopBarButtonSize)
            .liquidGlassCircleSurface(
                hazeState = null,
                isDark = isDark,
                diffusion = diffusion,
                shape = CircleShape,
                style = style
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = appIcon(iconRole),
            contentDescription = null,
            tint = if (isDark) Color.White else Color(0xFF181A1F),
            modifier = Modifier.size(SettingsTokens.TopBarOpenIconSize)
        )
    }
}
