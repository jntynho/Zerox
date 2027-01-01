package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.R
import com.example.ui.components.glass.LocalLiquidGlassButtonStyle
import com.example.ui.components.glass.LocalLiquidGlassHeaderCircles
import com.example.ui.components.glass.LocalLiquidGlassHeaderCirclesDiffusion
import com.example.ui.components.glass.liquidGlassCircleSurface
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalFloridColors
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur

enum class FollowTargetKind {
    ACTOR,
    STUDIO
}

/**
 * Standardized bottom sheet shown when following a StashDB or JAVStash performer or studio.
 * Styled identically to the app's unified Settings bottom sheets:
 * [SettingsBottomSheetHeader] + prompt [GroupedCard] + options [GroupedCard] with tonal
 * icon containers and [SettingsDivider] + standardized rounded pill cancel button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowTargetChoiceSheet(
    name: String,
    kind: FollowTargetKind,
    isJavStash: Boolean,
    imageUrl: String? = null,
    logoBgColor: Color? = null,
    onFollowAndAddCatalog: () -> Unit,
    onFollowOnly: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    colors: SettingsColors = rememberSettingsColors()
) {
    val florid = LocalFloridColors.current
    val haptic = LocalHapticFeedback.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val context = LocalContext.current

    val sourceLabel = stringResource(
        if (isJavStash) R.string.follow_choice_source_javstash
        else R.string.follow_choice_source_stashdb
    )
    val kindLabel = stringResource(
        if (kind == FollowTargetKind.ACTOR) R.string.follow_choice_kind_actor
        else R.string.follow_choice_kind_studio
    )
    val headerTitle = name.ifBlank { kindLabel }
    val subtitle = stringResource(R.string.follow_choice_subtitle_fmt, sourceLabel, kindLabel)
    val promptText = stringResource(R.string.follow_choice_prompt, kindLabel.lowercase())

    SettingsModalBottomSheet(
        title = headerTitle,
        subtitle = subtitle,
        onDismissRequest = onDismissRequest,
        colors = colors,
        showHeader = false,
        modifier = modifier.testTag("follow_target_choice_sheet")
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismissRequest
        val useLiquidGlassButtons = LocalLiquidGlassHeaderCircles.current
        val liquidGlassDiffusion = LocalLiquidGlassHeaderCirclesDiffusion.current
        val liquidGlassButtonStyle = LocalLiquidGlassButtonStyle.current

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsBottomSheetHeader(
                title = headerTitle,
                subtitle = subtitle,
                leadingAction = {
                    FollowTargetSheetAvatar(
                        name = headerTitle,
                        kind = kind,
                        imageUrl = imageUrl,
                        logoBgColor = logoBgColor,
                        isBetaTest = isBetaTest,
                        colors = colors,
                        context = context
                    )
                },
                onClose = animatedDismiss,
                colors = colors
            )

            // Prompt card matching SettingsConfirmBottomSheet message card language
            GroupedCard(
                colors = colors,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Text(
                    text = promptText,
                    color = colors.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Options card using unified SettingsRow rhythm, tonal icon containers & SettingsDivider
            GroupedCard(
                colors = colors,
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                FollowChoiceOptionRow(
                    title = stringResource(R.string.follow_choice_add_catalog_title),
                    subtitle = stringResource(R.string.follow_choice_add_catalog_subtitle),
                    iconRole = AppIconRole.SETTINGS_CATALOGUES,
                    iconContainerColor = florid.primary.soft,
                    iconTint = florid.primary.onSoft,
                    badgeText = stringResource(R.string.follow_choice_recommended_badge),
                    badgeBackground = florid.primary.soft,
                    badgeContentColor = florid.primary.onSoft,
                    colors = colors,
                    testTag = "follow_choice_follow_and_catalog",
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onFollowAndAddCatalog()
                        animatedDismiss()
                    }
                )

                SettingsDivider(colors = colors)

                FollowChoiceOptionRow(
                    title = stringResource(R.string.follow_choice_only_title),
                    subtitle = stringResource(R.string.follow_choice_only_subtitle),
                    iconRole = AppIconRole.HEART,
                    iconContainerColor = colors.sheetButtonContainer,
                    iconTint = colors.textPrimary,
                    badgeText = null,
                    badgeBackground = Color.Transparent,
                    badgeContentColor = colors.textSecondary,
                    colors = colors,
                    testTag = "follow_choice_follow_only",
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onFollowOnly()
                        animatedDismiss()
                    }
                )
            }

            // Standardized rounded pill Cancel button matching SettingsBottomSheetActionRow
            Button(
                onClick = animatedDismiss,
                shape = CircleShape,
                elevation = if (useLiquidGlassButtons) null else ButtonDefaults.buttonElevation(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (useLiquidGlassButtons) Color.Transparent else colors.sheetButtonContainer,
                    contentColor = colors.textPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .height(48.dp)
                    .then(
                        if (useLiquidGlassButtons) {
                            Modifier.liquidGlassCircleSurface(
                                hazeState = null,
                                isDark = !colors.isLight,
                                diffusion = liquidGlassDiffusion,
                                shape = CircleShape,
                                style = liquidGlassButtonStyle
                            )
                        } else {
                            Modifier
                        }
                    )
                    .testTag("follow_choice_cancel_button")
            ) {
                Text(
                    text = stringResource(R.string.follow_choice_cancel),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun FollowTargetSheetAvatar(
    name: String,
    kind: FollowTargetKind,
    imageUrl: String?,
    logoBgColor: Color?,
    isBetaTest: Boolean,
    colors: SettingsColors,
    context: android.content.Context
) {
    val cleanUrl = remember(imageUrl) {
        imageUrl?.trim()?.replace("http://", "https://")?.takeIf { it.isNotEmpty() }
    }
    var isImageError by remember(cleanUrl) { mutableStateOf(false) }
    val showImage = cleanUrl != null && !isImageError

    val containerBg = when {
        kind == FollowTargetKind.STUDIO && logoBgColor != null && showImage -> logoBgColor
        else -> colors.sheetButtonContainer
    }
    val borderColor = if (showImage) {
        colors.textPrimary.copy(alpha = 0.14f)
    } else {
        colors.divider.copy(alpha = 0.7f)
    }

    Box(
        modifier = Modifier
            .size(SettingsTokens.TopBarButtonSize)
            .clip(CircleShape)
            .background(containerBg)
            .border(1.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (showImage) {
            val request = remember(cleanUrl, context) {
                ImageRequest.Builder(context)
                    .data(cleanUrl)
                    .size(168, 168)
                    .precision(Precision.INEXACT)
                    .allowHardware(true)
                    .memoryCacheKey(cleanUrl)
                    .diskCacheKey(cleanUrl)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = name,
                contentScale = if (kind == FollowTargetKind.STUDIO) ContentScale.Fit else ContentScale.Crop,
                onError = { isImageError = true },
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (kind == FollowTargetKind.STUDIO) Modifier.padding(6.dp) else Modifier)
                    .privacyImageBlur(isBetaTest)
            )
        } else {
            Icon(
                imageVector = appIcon(
                    if (kind == FollowTargetKind.ACTOR) AppIconRole.ACTOR else AppIconRole.STUDIO
                ),
                contentDescription = name,
                tint = colors.textSecondary,
                modifier = Modifier.size(SettingsTokens.TopBarButtonIconSize)
            )
        }
    }
}

@Composable
private fun FollowChoiceOptionRow(
    title: String,
    subtitle: String,
    iconRole: AppIconRole,
    iconContainerColor: Color,
    iconTint: Color,
    badgeText: String?,
    badgeBackground: Color,
    badgeContentColor: Color,
    colors: SettingsColors,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconContainerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(iconRole),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!badgeText.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(badgeBackground)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = badgeText,
                            color = badgeContentColor,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            Text(
                text = subtitle,
                color = colors.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        SettingsNavigationChevron()
    }
}
