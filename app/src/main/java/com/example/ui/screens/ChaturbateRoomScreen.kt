package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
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
import coil.compose.AsyncImage
import com.example.R
import com.example.network.ChaturbateClient
import com.example.network.ChaturbateRoom
import com.example.network.ChaturbateRoomDetails
import com.example.ui.components.ChaturbateFollowStore
import com.example.ui.components.GoPlayer
import com.example.ui.components.InlineCardPlayer
import com.example.ui.components.PlayerFactory
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsTokens
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSharedShimmerPhaseProvider
import com.example.ui.theme.LocalFloridColors
import com.example.ui.theme.LocalGoonyPalette
import com.example.ui.theme.appHeaderBackground
import com.example.ui.theme.appInnerSurfaceBackground
import com.example.ui.theme.appScaffoldContainerColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private const val MORE_ROOMS_COVER_REFRESH_MS = 12_000L

/**
 * Live room view for a Chaturbate Women creator:
 * - Clean header without any LIVE pill next to the username.
 * - Reuses the project's [InlineCardPlayer] & [GoPlayer] with `showAllQualities = true` so
 *   every single HLS quality variant is selectable directly inside the video player.
 * - Comments panel completely removed (and no background chat WebSocket opened).
 * - Creator Follow row sits naturally on the page surface (NO GroupedCard / stage card box!),
 *   with normal avatar (never a live broadcast cover) and no description text.
 * - Elastic overscroll, press springs, and matching shimmer skeletons for player, creator row,
 *   and **More Rooms**.
 */
@Composable
fun ChaturbateRoomScreen(
    room: ChaturbateRoom,
    onOpenRoom: (ChaturbateRoom) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = LocalGoonyPalette.current
    val florid = LocalFloridColors.current
    val settingsColors = rememberSettingsColors()
    val statusBarTopPadding = with(density) {
        WindowInsets.statusBars.getTop(this).toDp()
    }
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val creatorTitleSlotHeight = remember(density) { maxOf(21.dp, with(density) { 21.sp.toDp() }) }
    val creatorMetaSlotHeight = remember(density) { maxOf(16.dp, with(density) { 16.sp.toDp() }) }
    val moreRoomsHeaderSlotHeight = remember(density) { maxOf(24.dp, with(density) { 24.sp.toDp() }) }

    LaunchedEffect(context) {
        ChaturbateFollowStore.hydrate(context)
    }

    val followedMap by ChaturbateFollowStore.followed.collectAsState()
    val followedCreator = followedMap[room.username.lowercase(Locale.US)]
    val isFollowed = followedCreator != null

    val sharedPlayer = remember(context) { PlayerFactory.createPlayer(context, isLive = true) }
    DisposableEffect(sharedPlayer) {
        onDispose {
            runCatching { sharedPlayer.release() }
        }
    }

    var streamReloadNonce by remember { mutableIntStateOf(0) }
    var resolvedStreamGeneration by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<ChaturbateRoomDetails?>(null) }
    var isFullscreen by remember { mutableStateOf(false) }
    var playerVisible by remember { mutableStateOf(true) }
    var showEditProfileSheet by remember { mutableStateOf(false) }

    var moreRooms by remember { mutableStateOf<List<ChaturbateRoom>>(emptyList()) }
    var moreRoomsError by remember { mutableStateOf(false) }
    var moreRoomsReloadNonce by remember { mutableIntStateOf(0) }
    var isLoadingMoreRooms by remember { mutableStateOf(true) }
    var coverRefreshTick by remember { mutableLongStateOf(System.currentTimeMillis() / MORE_ROOMS_COVER_REFRESH_MS) }

    val listState = rememberLazyListState()
    val shimmerPhaseProvider = rememberSharedShimmerPhaseProvider(active = isLoading || isLoadingMoreRooms)
    val (shimmerBase, shimmerHighlight) = rememberHomeShimmerColors()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // Periodically refresh live covers for More Rooms only when visible
    LaunchedEffect(moreRooms.isNotEmpty()) {
        if (moreRooms.isEmpty()) return@LaunchedEffect
        while (isActive) {
            delay(MORE_ROOMS_COVER_REFRESH_MS)
            coverRefreshTick++
        }
    }

    // Load room details and ALL HLS qualities
    LaunchedEffect(room.username, streamReloadNonce) {
        if (loadError != null || details?.room?.username?.equals(room.username, ignoreCase = true) != true) {
            details = null
        }
        isLoading = true
        loadError = null
        val result = ChaturbateClient.fetchRoomDetails(room, context = context)
        result.fold(
            onSuccess = { loaded ->
                details = loaded
                resolvedStreamGeneration++
                playerVisible = loaded.isOnline && loaded.variants.isNotEmpty()
                if (!loaded.isOnline || loaded.variants.isEmpty()) {
                    runCatching {
                        sharedPlayer.stop()
                        sharedPlayer.clearMediaItems()
                    }
                }
            },
            onFailure = { err ->
                loadError = err.message ?: context.getString(R.string.chaturbate_room_load_error)
                if (details == null || details?.variants.isNullOrEmpty()) {
                    runCatching {
                        sharedPlayer.stop()
                        sharedPlayer.clearMediaItems()
                    }
                }
            }
        )
        isLoading = false
    }

    // Load More Rooms (Women only, excluding current room)
    LaunchedEffect(room.username, moreRoomsReloadNonce) {
        isLoadingMoreRooms = true
        moreRoomsError = false
        val currentKey = room.username.lowercase(Locale.US)
        if (moreRooms.any { it.username.equals(currentKey, ignoreCase = true) }) {
            moreRooms = emptyList()
        }
        val res = ChaturbateClient.fetchFemaleRooms(offset = 0, limit = 24)
        res.fold(
            onSuccess = { page ->
                moreRooms = page.rooms.filter {
                    it.gender.equals("f", ignoreCase = true) &&
                        !it.username.equals(currentKey, ignoreCase = true)
                }.take(16)
                moreRoomsError = false
            },
            onFailure = {
                moreRoomsError = true
            }
        )
        isLoadingMoreRooms = false
    }

    val currentDetails = details
    val activeRoom = currentDetails?.room ?: room
    val showRoomSkeleton = isLoading && (currentDetails == null || loadError != null || !currentDetails.isOnline)
    val resolvedDisplayName = followedCreator?.displayName?.takeIf { it.isNotBlank() }
        ?: activeRoom.displayName
    val resolvedAvatarUrl = followedCreator?.customProfileUrl.orEmpty()
    val resolvedViewerCount = currentDetails?.viewerCount ?: room.viewerCount

    val streamQualities = remember(currentDetails) {
        currentDetails?.toStreamQualities().orEmpty()
    }

    val currentRoomKey = room.username.lowercase(Locale.US)
    val moreRoomPairs = remember(moreRooms, currentRoomKey) {
        moreRooms
            .filterNot { it.username.equals(currentRoomKey, ignoreCase = true) }
            .chunked(2)
    }

    BackHandler {
        when {
            showEditProfileSheet -> showEditProfileSheet = false
            isFullscreen -> isFullscreen = false
            else -> onBack()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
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
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SettingsCircleIconButton(
                        icon = appIcon(AppIconRole.BACK),
                        contentDescription = stringResource(R.string.chaturbate_back_cd),
                        onClick = onBack,
                        colors = settingsColors,
                        modifier = Modifier.testTag("chaturbate_room_back")
                    )

                    Text(
                        text = resolvedDisplayName,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            lineHeight = 24.sp
                        ),
                        color = settingsColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .appInnerSurfaceBackground(settingsColors.background)
                    .padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Default full-bleed 16:9 Video Player (YouTube style: 0dp side margin, 0dp corner radius, NO stage card)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(if (showRoomSkeleton) palette.cardBg else Color.Black)
                        .testTag("chaturbate_room_player_container"),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        showRoomSkeleton -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .homeShimmerBackground(
                                        phaseProvider = shimmerPhaseProvider,
                                        staggerIndex = 0,
                                        baseColor = shimmerBase,
                                        highlightColor = shimmerHighlight,
                                        isRtl = isRtl
                                    )
                            )
                        }
                        loadError != null -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(20.dp)
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.NO_SIGNAL),
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = loadError.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.88f),
                                    textAlign = TextAlign.Center
                                )
                                Button(
                                    onClick = { streamReloadNonce++ },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White.copy(alpha = 0.16f),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text(stringResource(R.string.chaturbate_retry_label))
                                }
                            }
                        }
                        currentDetails != null && !currentDetails.isOnline -> {
                            AsyncImage(
                                model = activeRoom.imageUrl,
                                contentDescription = resolvedDisplayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.58f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.chaturbate_offline_title),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White
                                    )
                                    Text(
                                        text = currentDetails.currentShow.replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White.copy(alpha = 0.78f)
                                    )
                                    Button(
                                        onClick = { streamReloadNonce++ },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color.White.copy(alpha = 0.18f),
                                            contentColor = Color.White
                                        )
                                    ) {
                                        Text(stringResource(R.string.chaturbate_retry_label))
                                    }
                                }
                            }
                        }
                        streamQualities.isNotEmpty() && playerVisible && !isFullscreen -> {
                            InlineCardPlayer(
                                title = resolvedDisplayName,
                                qualities = streamQualities,
                                defaultHeaders = currentDetails?.headers.orEmpty(),
                                exoPlayer = sharedPlayer,
                                showAllQualities = true,
                                streamReloadToken = resolvedStreamGeneration,
                                onClose = {
                                    runCatching { sharedPlayer.pause() }
                                    playerVisible = false
                                },
                                onFullscreen = { isFullscreen = true },
                                onRefreshStream = { streamReloadNonce++ },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        !playerVisible && streamQualities.isNotEmpty() -> {
                            AsyncImage(
                                model = activeRoom.imageUrl,
                                contentDescription = resolvedDisplayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .clickable(role = Role.Button) {
                                        playerVisible = true
                                        runCatching {
                                            sharedPlayer.seekToDefaultPosition()
                                            sharedPlayer.playWhenReady = true
                                            sharedPlayer.play()
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.68f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.PLAY, isActive = true),
                                        contentDescription = stringResource(R.string.chaturbate_resume_stream_cd),
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }
                        (currentDetails != null || loadError != null) && !isFullscreen -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(20.dp)
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.NO_SIGNAL),
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = loadError ?: stringResource(R.string.chaturbate_room_load_error),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.88f),
                                    textAlign = TextAlign.Center
                                )
                                Button(
                                    onClick = { streamReloadNonce++ },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White.copy(alpha = 0.16f),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text(stringResource(R.string.chaturbate_retry_label))
                                }
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .widthIn(max = 840.dp)
                        .elasticOverscroll(listState),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 8.dp,
                        bottom = navBarBottomPadding + 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 2. Natural inline Creator Row (single username, tap avatar/name -> Edit Profile, no divider)
                    item(key = "creator_row") {
                        val hasMeta = resolvedViewerCount > 0
                        if (showRoomSkeleton) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(palette.cardBg)
                                        .homeShimmerBackground(shimmerPhaseProvider, 1, shimmerBase, shimmerHighlight, isRtl)
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(creatorTitleSlotHeight),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.52f)
                                                .height(15.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .homeShimmerBackground(shimmerPhaseProvider, 2, shimmerBase, shimmerHighlight, isRtl)
                                        )
                                    }
                                    if (hasMeta) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(creatorMetaSlotHeight),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(0.32f)
                                                    .height(11.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .homeShimmerBackground(shimmerPhaseProvider, 2, shimmerBase, shimmerHighlight, isRtl)
                                            )
                                        }
                                    }
                                }
                                Box(
                                    modifier = Modifier.height(48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(if (isFollowed) 108.dp else 94.dp)
                                            .height(36.dp)
                                            .clip(CircleShape)
                                            .homeShimmerBackground(shimmerPhaseProvider, 3, shimmerBase, shimmerHighlight, isRtl)
                                    )
                                }
                            }
                        } else {
                            val followInteraction = remember { MutableInteractionSource() }
                            val profileInteraction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .pressSpring(profileInteraction, pressedScale = 0.97f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = profileInteraction,
                                            indication = androidx.compose.material3.ripple(),
                                            role = Role.Button
                                        ) { showEditProfileSheet = true }
                                        .padding(vertical = 2.dp)
                                        .testTag("chaturbate_room_edit_profile_trigger"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ChaturbateCreatorAvatar(
                                        customProfileUrl = resolvedAvatarUrl,
                                        displayName = resolvedDisplayName,
                                        size = 46.dp,
                                        colors = settingsColors
                                    )

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(creatorTitleSlotHeight),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            Text(
                                                text = resolvedDisplayName,
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 16.sp,
                                                    lineHeight = 21.sp
                                                ),
                                                color = settingsColors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (hasMeta) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(creatorMetaSlotHeight),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        R.string.chaturbate_watching_format,
                                                        formatViewerCount(resolvedViewerCount)
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.Medium,
                                                        fontSize = 11.5.sp,
                                                        lineHeight = 16.sp
                                                    ),
                                                    color = settingsColors.textSecondary,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                val followActiveBg = florid.danger.base
                                val followActiveFg = florid.danger.onBase
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .pressSpring(followInteraction, pressedScale = 0.92f)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = followInteraction,
                                            indication = androidx.compose.material3.ripple(bounded = false, radius = 28.dp),
                                            role = Role.Button
                                        ) {
                                            ChaturbateFollowStore.toggleFollow(context, activeRoom)
                                        }
                                        .testTag("chaturbate_room_follow_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .height(36.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isFollowed) followActiveBg else settingsColors.primaryButtonBg
                                            )
                                            .padding(horizontal = 15.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.HEART, isActive = isFollowed),
                                            contentDescription = null,
                                            tint = if (isFollowed) followActiveFg else settingsColors.primaryButtonText,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (isFollowed) {
                                                stringResource(R.string.chaturbate_following_label)
                                            } else {
                                                stringResource(R.string.chaturbate_follow_label)
                                            },
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp
                                            ),
                                            color = if (isFollowed) followActiveFg else settingsColors.primaryButtonText,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 3. More Rooms section (default Studio.kt-style cards with exact skeletons & error retry)
                    if (isLoadingMoreRooms || moreRoomPairs.isNotEmpty() || moreRoomsError) {
                        item(key = "more_rooms_header") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(moreRoomsHeaderSlotHeight),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (isLoadingMoreRooms && moreRoomPairs.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .width(104.dp)
                                            .height(16.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .homeShimmerBackground(
                                                shimmerPhaseProvider,
                                                0,
                                                shimmerBase,
                                                shimmerHighlight,
                                                isRtl
                                            )
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.chaturbate_more_rooms),
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 17.sp,
                                            lineHeight = 24.sp
                                        ),
                                        color = settingsColors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (isLoadingMoreRooms && moreRoomPairs.isEmpty()) {
                        items(3, key = { "more_skel_pair_$it" }) { pairIdx ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                StudioStyleChaturbateCardSkeleton(
                                    phaseProvider = shimmerPhaseProvider,
                                    staggerIndex = pairIdx * 2,
                                    modifier = Modifier.weight(1f)
                                )
                                StudioStyleChaturbateCardSkeleton(
                                    phaseProvider = shimmerPhaseProvider,
                                    staggerIndex = pairIdx * 2 + 1,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    } else if (moreRoomPairs.isNotEmpty()) {
                        items(
                            items = moreRoomPairs,
                            key = { pair -> "more_pair_${pair.first().username}" }
                        ) { pair ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                pair.forEach { otherRoom ->
                                    val otherCustomName = followedMap[otherRoom.username.lowercase(Locale.US)]
                                        ?.displayName
                                        ?.takeIf { it.isNotBlank() }
                                    val resolvedOtherRoom = if (otherCustomName != null) {
                                        otherRoom.copy(displayName = otherCustomName)
                                    } else {
                                        otherRoom
                                    }
                                    StudioStyleChaturbateRoomCard(
                                        room = resolvedOtherRoom,
                                        coverRefreshTick = coverRefreshTick,
                                        onClick = { onOpenRoom(resolvedOtherRoom) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    } else if (moreRoomsError) {
                        item(key = "more_rooms_error") {
                            ChaturbateInlineErrorBanner(
                                message = stringResource(R.string.chaturbate_more_rooms_error),
                                actionLabel = stringResource(R.string.chaturbate_retry_label),
                                onAction = { moreRoomsReloadNonce++ },
                                colors = settingsColors
                            )
                        }
                    }
                }
            }
        }

        // Edit Profile sheet opened directly by tapping the creator avatar or username
        if (showEditProfileSheet) {
            val editableCreator = followedCreator ?: com.example.ui.components.ChaturbateFollowedCreator(
                username = activeRoom.username,
                displayName = resolvedDisplayName,
                customProfileUrl = resolvedAvatarUrl,
                lastThumbUrl = activeRoom.imageUrl,
                lastSubject = activeRoom.subject
            )
            EditFollowedCreatorSheet(
                creator = editableCreator,
                colors = settingsColors,
                isAlreadyFollowed = isFollowed,
                onDismiss = { showEditProfileSheet = false },
                onSave = { newName, newProfileUrl ->
                    ChaturbateFollowStore.updateProfileOrFollow(
                        context = context,
                        room = activeRoom,
                        newDisplayName = newName,
                        newProfileUrl = newProfileUrl
                    )
                    showEditProfileSheet = false
                }
            )
        }

        // Fullscreen overlay reusing GoPlayer with ALL qualities selectable inside the player
        if (isFullscreen && streamQualities.isNotEmpty()) {
            GoPlayer(
                title = resolvedDisplayName,
                qualities = streamQualities,
                defaultHeaders = currentDetails?.headers.orEmpty(),
                exoPlayer = sharedPlayer,
                showAllQualities = true,
                streamReloadToken = resolvedStreamGeneration,
                onClose = { isFullscreen = false },
                onRefreshStream = { streamReloadNonce++ }
            )
        }
    }
}
