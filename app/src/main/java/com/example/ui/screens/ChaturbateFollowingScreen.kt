package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.network.ChaturbateClient
import com.example.network.ChaturbateRoom
import com.example.ui.components.ChaturbateFollowStore
import com.example.ui.components.ChaturbateFollowedCreator
import androidx.compose.foundation.background
import com.example.ui.components.GroupedCard
import com.example.ui.components.LocalBottomSheetDismiss
import com.example.ui.components.PasteTrailingIcon
import com.example.ui.components.SceneInputField
import com.example.ui.components.SettingsBottomSheetActionRow
import com.example.ui.components.SettingsBottomSheetHeader
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsConfirmBottomSheet
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsTokens
import com.example.ui.components.glass.LocalLiquidGlassCardEdge
import com.example.ui.components.glass.LocalLiquidGlassCardEdgeIntensity
import com.example.ui.components.glass.liquidGlassRimBorder
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSharedShimmerPhaseProvider
import com.example.ui.theme.LocalFloridColors
import com.example.ui.theme.appHeaderBackground
import com.example.ui.theme.appInnerSurfaceBackground
import com.example.ui.theme.appScaffoldContainerColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import java.util.Locale

/**
 * Dedicated Following screen for Chaturbate Women creators.
 * - Matches the project's Settings/ActorManagement bottom sheet design language (`GroupedCard` + `SceneInputField` + `PasteTrailingIcon`).
 * - Includes elastic overscroll stretch, spring press scale, and matching skeleton loading while checking live status.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChaturbateFollowingScreen(
    onOpenRoom: (ChaturbateRoom) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settingsColors = rememberSettingsColors()
    val useLiquidGlassCardEdge = LocalLiquidGlassCardEdge.current
    val liquidGlassCardEdgeIntensity = LocalLiquidGlassCardEdgeIntensity.current
    val cardShape = RoundedCornerShape(SettingsTokens.CardRadius)
    val glassCardModifier = if (useLiquidGlassCardEdge) {
        Modifier.liquidGlassRimBorder(
            shape = cardShape,
            isDark = !settingsColors.isLight,
            intensity = liquidGlassCardEdgeIntensity
        )
    } else {
        Modifier
    }
    val statusBarTopPadding = with(LocalDensity.current) {
        WindowInsets.statusBars.getTop(this).toDp()
    }

    LaunchedEffect(context) {
        ChaturbateFollowStore.hydrate(context)
    }

    val followedMap by ChaturbateFollowStore.followed.collectAsState()
    var liveStatusMap by remember { mutableStateOf<Map<String, ChaturbateRoom>>(emptyMap()) }
    var failedStatusCount by remember { mutableIntStateOf(0) }
    var isChecking by remember { mutableStateOf(false) }
    var hasCompletedFirstCheck by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var editingCreator by remember { mutableStateOf<ChaturbateFollowedCreator?>(null) }
    var pendingUnfollow by remember { mutableStateOf<ChaturbateFollowedCreator?>(null) }
    val listState = rememberLazyListState()

    val shimmerPhaseProvider = rememberSharedShimmerPhaseProvider(active = isChecking)

    LaunchedEffect(followedMap.keys.toList().sorted(), refreshNonce) {
        if (followedMap.isEmpty()) {
            liveStatusMap = emptyMap()
            failedStatusCount = 0
            hasCompletedFirstCheck = true
            return@LaunchedEffect
        }
        isChecking = true
        val statusResult = ChaturbateClient.fetchLiveStatus(
            followedMap.values.map { it.username }
        )
        // Preserve last known live status for creators whose check failed due to transient network issues
        val merged = LinkedHashMap(statusResult.liveRooms)
        for (failedKey in statusResult.failedUsernames) {
            liveStatusMap[failedKey]?.let { previousLive ->
                merged[failedKey] = previousLive
            }
        }
        liveStatusMap = merged
        failedStatusCount = statusResult.failedUsernames.size
        isChecking = false
        hasCompletedFirstCheck = true
    }

    val sortedCreators = remember(followedMap, liveStatusMap) {
        followedMap.values.sortedWith(
            compareByDescending<ChaturbateFollowedCreator> {
                liveStatusMap.containsKey(it.username.lowercase(Locale.US))
            }.thenByDescending { it.followedAtMs }
        )
    }

    val liveCreators = remember(sortedCreators, liveStatusMap) {
        sortedCreators.filter { liveStatusMap.containsKey(it.username.lowercase(Locale.US)) }
    }
    val offlineCreators = remember(sortedCreators, liveStatusMap) {
        sortedCreators.filter { !liveStatusMap.containsKey(it.username.lowercase(Locale.US)) }
    }

    BackHandler {
        when {
            pendingUnfollow != null -> pendingUnfollow = null
            editingCreator != null -> editingCreator = null
            else -> onBack()
        }
    }

    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = appScaffoldContainerColor(settingsColors.background),
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .appHeaderBackground(settingsColors.background)
                    .padding(top = statusBarTopPadding)
                    .height(SettingsTokens.TopBarHeight)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    SettingsCircleIconButton(
                        icon = appIcon(AppIconRole.BACK),
                        contentDescription = stringResource(R.string.chaturbate_back_cd),
                        onClick = onBack,
                        colors = settingsColors,
                        modifier = Modifier.testTag("chaturbate_following_back")
                    )
                    Text(
                        text = stringResource(R.string.chaturbate_following_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        ),
                        color = settingsColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                SettingsCircleIconButton(
                    icon = appIcon(AppIconRole.REFRESH),
                    contentDescription = stringResource(R.string.chaturbate_refresh_cd),
                    onClick = { refreshNonce++ },
                    colors = settingsColors,
                    modifier = Modifier.testTag("chaturbate_following_refresh")
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .appInnerSurfaceBackground(settingsColors.background)
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            if (followedMap.isEmpty()) {
                ChaturbateEmptyState(
                    iconRole = AppIconRole.ACTOR,
                    title = stringResource(R.string.chaturbate_following_empty_title),
                    subtitle = stringResource(R.string.chaturbate_following_empty_subtitle),
                    actionLabel = stringResource(R.string.chaturbate_browse_live),
                    onAction = onBack,
                    colors = settingsColors
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)
                        .elasticOverscroll(listState),
                    contentPadding = PaddingValues(
                        start = SettingsTokens.PageGutter,
                        end = SettingsTokens.PageGutter,
                        top = 10.dp,
                        bottom = navBarBottomPadding + 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (isChecking && !hasCompletedFirstCheck) {
                        item(key = "following_skeleton_header") {
                            val (sBase, sHighlight) = rememberHomeShimmerColors()
                            val sRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .width(108.dp)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .homeShimmerBackground(shimmerPhaseProvider, 0, sBase, sHighlight, sRtl)
                            )
                        }
                        item(key = "following_skeleton") {
                            GroupedCard(colors = settingsColors, modifier = glassCardModifier) {
                                val count = followedMap.size.coerceIn(1, 5)
                                repeat(count) { idx ->
                                    FollowedCreatorRowSkeleton(
                                        phaseProvider = shimmerPhaseProvider,
                                        staggerIndex = idx
                                    )
                                    if (idx < count - 1) {
                                        SettingsDivider(colors = settingsColors)
                                    }
                                }
                            }
                        }
                    } else {
                        if (failedStatusCount > 0) {
                            item(key = "following_partial_error") {
                                ChaturbateInlineErrorBanner(
                                    message = stringResource(R.string.chaturbate_following_partial_error, failedStatusCount),
                                    actionLabel = stringResource(R.string.chaturbate_retry_label),
                                    onAction = { refreshNonce++ },
                                    colors = settingsColors
                                )
                            }
                        }
                        if (liveCreators.isNotEmpty()) {
                            item(key = "live_header") {
                                Text(
                                    text = stringResource(R.string.chaturbate_following_live_header, liveCreators.size),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = settingsColors.textPrimary,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                            item(key = "live_group") {
                                GroupedCard(colors = settingsColors, modifier = glassCardModifier) {
                                    liveCreators.forEachIndexed { idx, creator ->
                                        val liveRoom = liveStatusMap[creator.username.lowercase(Locale.US)]
                                        val targetRoom = (liveRoom ?: creator.toRoom()).copy(
                                            displayName = creator.displayName.ifBlank { creator.username }
                                        )
                                        FollowedCreatorRow(
                                            creator = creator,
                                            isOnline = true,
                                            isChecking = isChecking,
                                            viewerCount = liveRoom?.viewerCount ?: 0,
                                            secondsOnline = liveRoom?.secondsOnline ?: 0L,
                                            shimmerPhaseProvider = shimmerPhaseProvider,
                                            colors = settingsColors,
                                            onClick = { onOpenRoom(targetRoom) },
                                            onEdit = { editingCreator = creator },
                                            onUnfollow = { pendingUnfollow = creator }
                                        )
                                        if (idx < liveCreators.lastIndex) {
                                            SettingsDivider(colors = settingsColors)
                                        }
                                    }
                                }
                            }
                        }

                        if (offlineCreators.isNotEmpty()) {
                            item(key = "offline_header") {
                                Text(
                                    text = stringResource(R.string.chaturbate_following_offline_header, offlineCreators.size),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = settingsColors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                            item(key = "offline_group") {
                                GroupedCard(colors = settingsColors, modifier = glassCardModifier) {
                                    offlineCreators.forEachIndexed { idx, creator ->
                                        FollowedCreatorRow(
                                            creator = creator,
                                            isOnline = false,
                                            isChecking = isChecking,
                                            viewerCount = 0,
                                            secondsOnline = 0L,
                                            shimmerPhaseProvider = shimmerPhaseProvider,
                                            colors = settingsColors,
                                            onClick = { onOpenRoom(creator.toRoom()) },
                                            onEdit = { editingCreator = creator },
                                            onUnfollow = { pendingUnfollow = creator }
                                        )
                                        if (idx < offlineCreators.lastIndex) {
                                            SettingsDivider(colors = settingsColors)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val target = editingCreator
    if (target != null) {
        EditFollowedCreatorSheet(
            creator = target,
            colors = settingsColors,
            isAlreadyFollowed = true,
            onDismiss = { editingCreator = null },
            onSave = { newName, newProfileUrl ->
                ChaturbateFollowStore.updateProfile(
                    context = context,
                    username = target.username,
                    newDisplayName = newName,
                    newProfileUrl = newProfileUrl
                )
                editingCreator = null
            }
        )
    }

    val unfollowTarget = pendingUnfollow
    if (unfollowTarget != null) {
        val displayName = unfollowTarget.displayName.ifBlank { unfollowTarget.username }
        SettingsConfirmBottomSheet(
            title = stringResource(R.string.chaturbate_unfollow_confirm_title),
            message = stringResource(R.string.chaturbate_unfollow_confirm_message, displayName),
            confirmLabel = stringResource(R.string.chaturbate_unfollow_confirm_action),
            cancelLabel = stringResource(R.string.chaturbate_cancel_label),
            isDanger = true,
            dismissOnConfirm = true,
            iconRole = AppIconRole.DELETE,
            cancelTestTag = "chaturbate_unfollow_cancel",
            confirmTestTag = "chaturbate_unfollow_confirm",
            colors = settingsColors,
            onConfirm = {
                ChaturbateFollowStore.unfollow(context, unfollowTarget.username)
                pendingUnfollow = null
            },
            onDismissRequest = { pendingUnfollow = null }
        )
    }
}

@Composable
private fun FollowedCreatorRow(
    creator: ChaturbateFollowedCreator,
    isOnline: Boolean,
    isChecking: Boolean,
    viewerCount: Int,
    secondsOnline: Long,
    shimmerPhaseProvider: (() -> Float)?,
    colors: SettingsColors,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onUnfollow: () -> Unit
) {
    val onlineGreen = LocalFloridColors.current.success.base
    val interactionSource = remember { MutableInteractionSource() }
    val (shimmerBase, shimmerHighlight) = rememberHomeShimmerColors()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressSpring(interactionSource, pressedScale = 0.985f)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = onClick
            )
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
            .testTag("chaturbate_followed_row_${creator.username}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val avatarInteraction = remember { MutableInteractionSource() }
        ChaturbateCreatorAvatar(
            customProfileUrl = creator.customProfileUrl,
            displayName = creator.displayName,
            size = 46.dp,
            colors = colors,
            modifier = Modifier
                .pressSpring(avatarInteraction, pressedScale = 0.90f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = avatarInteraction,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    role = Role.Button,
                    onClick = onEdit
                )
                .testTag("chaturbate_followed_avatar_${creator.username}")
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = creator.displayName.ifBlank { creator.username },
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (isChecking) {
                Box(
                    modifier = Modifier
                        .size(width = 110.dp, height = 11.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .homeShimmerBackground(
                            phaseProvider = shimmerPhaseProvider,
                            staggerIndex = 1,
                            baseColor = shimmerBase,
                            highlightColor = shimmerHighlight,
                            isRtl = isRtl
                        )
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isOnline) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(onlineGreen)
                        )
                    }
                    val meta = if (isOnline) {
                        buildList {
                            add(stringResource(R.string.chaturbate_status_live))
                            if (viewerCount > 0) add(formatViewerCount(viewerCount))
                            val dur = formatLiveDuration(secondsOnline)
                            if (dur.isNotBlank()) add(dur)
                        }.joinToString(" • ")
                    } else {
                        stringResource(R.string.chaturbate_status_offline)
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        val editInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(48.dp)
                .pressSpring(editInteraction, pressedScale = 0.88f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = editInteraction,
                    indication = androidx.compose.material3.ripple(bounded = false, radius = 22.dp),
                    role = Role.Button,
                    onClick = onEdit
                )
                .testTag("chaturbate_edit_${creator.username}"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(AppIconRole.EDIT),
                contentDescription = stringResource(R.string.chaturbate_edit_profile_title),
                tint = colors.textSecondary,
                modifier = Modifier.size(19.dp)
            )
        }

        val delInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(48.dp)
                .pressSpring(delInteraction, pressedScale = 0.88f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = delInteraction,
                    indication = androidx.compose.material3.ripple(bounded = false, radius = 22.dp),
                    role = Role.Button,
                    onClick = onUnfollow
                )
                .testTag("chaturbate_unfollow_${creator.username}"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(AppIconRole.DELETE),
                contentDescription = stringResource(
                    R.string.chaturbate_unfollow_cd,
                    creator.displayName.ifBlank { creator.username }
                ),
                tint = colors.danger.copy(alpha = 0.85f),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun FollowedCreatorRowSkeleton(
    phaseProvider: (() -> Float)?,
    staggerIndex: Int
) {
    val (base, highlight) = rememberHomeShimmerColors()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .homeShimmerBackground(phaseProvider, staggerIndex, base, highlight, isRtl)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 1, base, highlight, isRtl)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.36f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 2, base, highlight, isRtl)
            )
        }
        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(19.dp)
                    .clip(CircleShape)
                    .homeShimmerBackground(phaseProvider, staggerIndex + 2, base, highlight, isRtl)
            )
        }
        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(19.dp)
                    .clip(CircleShape)
                    .homeShimmerBackground(phaseProvider, staggerIndex + 3, base, highlight, isRtl)
            )
        }
    }
}

/**
 * Styled identically to the project's ActorManagement / Settings bottom sheets:
 * centered preview card + GroupedCard wrapping SceneInputField with PasteTrailingIcon
 * + SettingsBottomSheetActionRow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditFollowedCreatorSheet(
    creator: ChaturbateFollowedCreator,
    colors: SettingsColors,
    isAlreadyFollowed: Boolean = true,
    onDismiss: () -> Unit,
    onSave: (displayName: String, profileUrl: String) -> Unit
) {
    val isLight = colors.isLight
    val circleBorderColor = if (isLight) Color.Black else Color.White
    var nameInput by remember(creator.username) { mutableStateOf(creator.displayName) }
    var urlInput by remember(creator.username) { mutableStateOf(creator.customProfileUrl) }
    val trimmedName = nameInput.trim()
    val trimmedUrl = urlInput.trim()
    val hasInvalidImageUrl = remember(trimmedUrl) {
        trimmedUrl.isNotEmpty() &&
            com.example.util.CloudBackupCodec.sanitizeExternalUrl(trimmedUrl) == null
    }
    val titleText = stringResource(R.string.chaturbate_edit_profile_title)
    val subtitleText = "@${creator.username}"

    SettingsModalBottomSheet(
        title = titleText,
        subtitle = subtitleText,
        onDismissRequest = onDismiss,
        colors = colors,
        showHeader = false
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsBottomSheetHeader(
                title = titleText,
                subtitle = subtitleText,
                onClose = animatedDismiss,
                colors = colors
            )

            // Centered Preview Card matching AddActorDialog in ActorManagementScreen.kt
            GroupedCard(
                colors = colors,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .shadow(2.dp, CircleShape)
                            .clip(CircleShape)
                            .background(colors.fieldContainer)
                            .border(2.dp, circleBorderColor, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        ChaturbateCreatorAvatar(
                            customProfileUrl = trimmedUrl,
                            displayName = trimmedName.ifEmpty { creator.username },
                            size = 92.dp,
                            colors = colors
                        )
                    }
                    Text(
                        text = trimmedName.ifEmpty { stringResource(R.string.chaturbate_display_name_label) },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (trimmedName.isNotEmpty()) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(
                            if (trimmedUrl.isNotEmpty()) R.string.chaturbate_avatar_preview_ready
                            else R.string.chaturbate_avatar_preview_hint
                        ),
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    if (!isAlreadyFollowed) {
                        Text(
                            text = stringResource(R.string.chaturbate_edit_profile_follow_note),
                            fontSize = 11.5.sp,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // Input Card matching AddActorDialog (GroupedCard + SceneInputField + PasteTrailingIcon)
            GroupedCard(
                colors = colors,
                contentPadding = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SceneInputField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        placeholder = stringResource(R.string.chaturbate_display_name_label),
                        readOnly = false,
                        trailingIcon = { PasteTrailingIcon(onPaste = { nameInput = it }) },
                        backgroundColor = colors.fieldContainer,
                        testTag = "chaturbate_edit_name_input",
                        modifier = Modifier.fillMaxWidth()
                    )

                    SceneInputField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        placeholder = stringResource(R.string.chaturbate_profile_url_label),
                        readOnly = false,
                        trailingIcon = { PasteTrailingIcon(onPaste = { urlInput = it }) },
                        backgroundColor = colors.fieldContainer,
                        testTag = "chaturbate_edit_url_input",
                        modifier = Modifier.fillMaxWidth()
                    )

                    SettingsExpandableVisibility(
                        visible = hasInvalidImageUrl,
                        label = "chaturbate_edit_invalid_url_warning"
                    ) {
                        Text(
                            text = stringResource(
                                if (trimmedUrl.length > com.example.util.CloudBackupCodec.MAX_URL_LENGTH) {
                                    R.string.adjust_photo_url_too_long_warning
                                } else {
                                    R.string.adjust_photo_local_url_warning
                                }
                            ),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = colors.danger,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
            }

            SettingsBottomSheetActionRow(
                secondaryLabel = stringResource(R.string.chaturbate_cancel_label),
                onSecondaryClick = animatedDismiss,
                primaryLabel = stringResource(R.string.chaturbate_save_label),
                onPrimaryClick = {
                    if (!hasInvalidImageUrl) {
                        onSave(nameInput, urlInput)
                        animatedDismiss()
                    }
                },
                primaryEnabled = !hasInvalidImageUrl,
                useAccentPrimary = true,
                secondaryTestTag = "chaturbate_edit_cancel",
                primaryTestTag = "chaturbate_edit_save",
                colors = colors
            )
        }
    }
}
