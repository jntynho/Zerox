package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.network.ChaturbateClient
import com.example.network.ChaturbateCreatorSearchResult
import com.example.network.ChaturbateRoom
import com.example.network.ChaturbateSortMode
import com.example.ui.components.ChaturbateFollowStore
import com.example.ui.components.GroupedCard
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsTokens
import com.example.ui.components.SlidingCapsuleTabBar
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.glass.LocalLiquidGlassCardEdge
import com.example.ui.components.glass.LocalLiquidGlassCardEdgeIntensity
import com.example.ui.components.glass.liquidGlassRimBorder
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSharedShimmerPhaseProvider
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalFloridColors
import com.example.ui.theme.LocalGoonyPalette
import com.example.ui.theme.appHeaderBackground
import com.example.ui.theme.appInnerSurfaceBackground
import com.example.ui.theme.appScaffoldContainerColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import java.util.Locale

private val StudioStyleCardShape = RoundedCornerShape(10.dp)
private const val LIVE_COVER_REFRESH_INTERVAL_MS = 12_000L

/**
 * Clean Women-only live broadcast client screen for `https://chaturbate.com/female-cams/`.
 * - Header: Back, title ("Chaturbate"), Search, Following, Refresh.
 * - Sort bar: Popular, Viewers, Randomized.
 * - Search displays **Creators** only (live & offline, with 1-tap Follow).
 * - Cards match Studio.kt / CompactCatalogLinkCard: 16:9 cover with Liquid Glass edge,
 *   model name, live duration, viewers, and continuous cover refresh without memory growth.
 */
@Composable
fun ChaturbateScreen(
    onOpenRoom: (ChaturbateRoom) -> Unit,
    onOpenFollowing: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settingsColors = rememberSettingsColors()
    val useLiquidGlassCardEdge = LocalLiquidGlassCardEdge.current
    val liquidGlassCardEdgeIntensity = LocalLiquidGlassCardEdgeIntensity.current
    val statusBarTopPadding = with(LocalDensity.current) {
        WindowInsets.statusBars.getTop(this).toDp()
    }

    LaunchedEffect(context) {
        ChaturbateFollowStore.hydrate(context)
    }

    val followedMap by ChaturbateFollowStore.followed.collectAsState()

    var selectedSort by remember { mutableStateOf(ChaturbateSortMode.POPULAR) }
    var isSearchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var appliedQuery by remember { mutableStateOf("") }

    var rooms by remember { mutableStateOf<List<ChaturbateRoom>>(emptyList()) }
    var creatorResults by remember { mutableStateOf<List<ChaturbateCreatorSearchResult>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var isSearchingCreators by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var nextOffset by remember { mutableIntStateOf(0) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var coverRefreshTick by remember { mutableLongStateOf(System.currentTimeMillis() / LIVE_COVER_REFRESH_INTERVAL_MS) }

    val gridState = rememberLazyGridState()
    val searchListState = rememberLazyListState()
    val isSearchActive = appliedQuery.isNotBlank()
    val showInitialSkeletons = !isSearchActive && isLoading && rooms.isEmpty()
    val shimmerPhaseProvider = rememberSharedShimmerPhaseProvider(
        active = showInitialSkeletons || isSearchingCreators || isLoadingMore
    )

    val shouldRefreshCovers = !isSearchActive && rooms.isNotEmpty() && loadError == null

    // Refresh live broadcast cover thumbnails only while the live grid is actively visible
    LaunchedEffect(shouldRefreshCovers) {
        if (!shouldRefreshCovers) return@LaunchedEffect
        while (isActive) {
            delay(LIVE_COVER_REFRESH_INTERVAL_MS)
            coverRefreshTick++
        }
    }

    // Debounce inline search queries before hitting the network
    LaunchedEffect(searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed == appliedQuery) return@LaunchedEffect
        delay(320L)
        appliedQuery = trimmed
    }

    // Primary loader: browsing Women live rooms, OR single-pass parallel Creator lookup during search
    LaunchedEffect(selectedSort, appliedQuery, reloadNonce) {
        val activeQuery = appliedQuery.trim()
        isLoading = true
        loadError = null

        if (activeQuery.isNotBlank()) {
            isSearchingCreators = true
            val followedNames = followedMap.values.map { it.username }.toSet()
            coroutineScope {
                val liveDeferred = async {
                    ChaturbateClient.fetchFemaleRooms(
                        offset = 0,
                        limit = ChaturbateClient.DEFAULT_PAGE_SIZE,
                        sortMode = selectedSort,
                        query = activeQuery
                    )
                }
                val directCreatorDeferred = async {
                    ChaturbateClient.lookupCreatorByHandle(activeQuery)
                }

                val liveResult = liveDeferred.await()
                val directCreator = directCreatorDeferred.await()

                val fetchedRooms = liveResult.getOrNull()?.rooms
                    ?.filter { it.gender.equals("f", ignoreCase = true) }
                    .orEmpty()

                liveResult.onFailure { err ->
                    if (directCreator == null) {
                        loadError = err.message ?: context.getString(R.string.chaturbate_load_error)
                    }
                }

                creatorResults = ChaturbateClient.mergeCreatorResults(
                    query = activeQuery,
                    directResult = directCreator,
                    matchingLiveRooms = fetchedRooms,
                    localFollowedUsernames = followedNames
                )
            }
            isSearchingCreators = false
        } else {
            creatorResults = emptyList()
            isSearchingCreators = false
            val initialLimit = if (selectedSort == ChaturbateSortMode.VIEWERS) {
                ChaturbateClient.VIEWERS_INITIAL_PAGE_SIZE
            } else {
                ChaturbateClient.DEFAULT_PAGE_SIZE
            }
            val result = ChaturbateClient.fetchFemaleRooms(
                offset = 0,
                limit = initialLimit,
                sortMode = selectedSort,
                query = ""
            )
            result.fold(
                onSuccess = { page ->
                    rooms = page.rooms.filter { it.gender.equals("f", ignoreCase = true) }
                    hasMore = page.hasMore
                    nextOffset = page.nextOffset
                    loadError = null
                    coverRefreshTick++
                },
                onFailure = { err ->
                    loadError = err.message ?: context.getString(R.string.chaturbate_load_error)
                }
            )
            if (rooms.isNotEmpty()) {
                gridState.scrollToItem(0)
            }
        }

        isLoading = false
    }

    // Infinite scroll pagination
    val shouldLoadMore by remember {
        derivedStateOf {
            if (isSearchActive || !hasMore || isLoading || isLoadingMore) return@derivedStateOf false
            val layoutInfo = gridState.layoutInfo
            val total = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 8
        }
    }

    LaunchedEffect(gridState) {
        snapshotFlow { shouldLoadMore }
            .distinctUntilChanged()
            .collect { trigger ->
                if (!trigger) return@collect
                isLoadingMore = true
                val res = ChaturbateClient.fetchFemaleRooms(
                    offset = nextOffset,
                    limit = ChaturbateClient.DEFAULT_PAGE_SIZE,
                    sortMode = selectedSort,
                    query = appliedQuery
                )
                res.onSuccess { page ->
                    val existing = rooms.map { it.username.lowercase(Locale.US) }.toHashSet()
                    val fresh = page.rooms.filter {
                        it.gender.equals("f", ignoreCase = true) &&
                            existing.add(it.username.lowercase(Locale.US))
                    }
                    rooms = rooms + fresh
                    hasMore = page.hasMore && fresh.isNotEmpty()
                    nextOffset = page.nextOffset
                }
                isLoadingMore = false
            }
    }

    BackHandler {
        if (isSearchExpanded) {
            isSearchExpanded = false
            searchQuery = ""
        } else {
            onBack()
        }
    }

    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = appScaffoldContainerColor(settingsColors.background),
        topBar = {
            ChaturbateTopBar(
                statusBarTopPadding = statusBarTopPadding,
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onToggleSearch = {
                    if (isSearchExpanded) {
                        searchQuery = ""
                        isSearchExpanded = false
                    } else {
                        isSearchExpanded = true
                    }
                },
                onOpenFollowing = onOpenFollowing,
                onRefresh = { reloadNonce++ },
                onBack = onBack,
                colors = settingsColors
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .appInnerSurfaceBackground(settingsColors.background)
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!isSearchActive) {
                val popularLabel = stringResource(R.string.chaturbate_sort_popular)
                val viewersLabel = stringResource(R.string.chaturbate_sort_viewers)
                val randomizedLabel = stringResource(R.string.chaturbate_sort_randomized)
                SlidingCapsuleTabBar(
                    tabs = remember(popularLabel, viewersLabel, randomizedLabel) {
                        listOf(
                            popularLabel to AppIconRole.FIRE,
                            viewersLabel to AppIconRole.VISIBILITY,
                            randomizedLabel to AppIconRole.DICE
                        )
                    },
                    selectedIndex = selectedSort.ordinal,
                    onSelectTab = { index ->
                        val mode = ChaturbateSortMode.entries.getOrNull(index) ?: ChaturbateSortMode.POPULAR
                        if (selectedSort != mode) {
                            selectedSort = mode
                        }
                    },
                    colors = settingsColors,
                    testTagPrefix = "chaturbate_sort",
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                    testTagForIndex = { idx, _ ->
                        val id = ChaturbateSortMode.entries.getOrNull(idx)?.id ?: "popular"
                        "chaturbate_sort_$id"
                    }
                )
            }

            when {
                isSearchActive -> {
                    // Search shows Creators ONLY (live & offline with 1-tap Follow) with smooth spring stretch/compress
                    val searchCardState = when {
                        isSearchingCreators && creatorResults.isEmpty() -> "loading"
                        creatorResults.isEmpty() -> "empty"
                        else -> "results"
                    }
                    LazyColumn(
                        state = searchListState,
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = navBarBottomPadding + 28.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                            .elasticOverscroll(searchListState)
                            .testTag("chaturbate_search_creators_list")
                    ) {
                        item(key = "creators_header") {
                            Text(
                                text = stringResource(R.string.chaturbate_search_creators_header),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                ),
                                color = settingsColors.textPrimary,
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                            )
                        }

                        item(key = "creators_card_container") {
                            val groupShape = RoundedCornerShape(SettingsTokens.CardRadius)
                            GroupedCard(
                                colors = settingsColors,
                                modifier = Modifier
                                    .animateContentSize(
                                        animationSpec = spring(
                                            dampingRatio = 0.78f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                    .then(
                                        if (useLiquidGlassCardEdge) {
                                            Modifier.liquidGlassRimBorder(
                                                shape = groupShape,
                                                isDark = !settingsColors.isLight,
                                                intensity = liquidGlassCardEdgeIntensity
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                            ) {
                                AnimatedContent(
                                    targetState = searchCardState,
                                    transitionSpec = {
                                        (fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                animationSpec = spring(
                                                    dampingRatio = 0.80f,
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            )) togetherWith (
                                            fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                                                scaleOut(
                                                    targetScale = 0.97f,
                                                    animationSpec = spring(stiffness = Spring.StiffnessMedium)
                                                )
                                            )
                                    },
                                    label = "chaturbate_search_creators_transition"
                                ) { state ->
                                    when (state) {
                                        "loading" -> Column(modifier = Modifier.fillMaxWidth()) {
                                            CreatorSearchRowSkeleton(phaseProvider = shimmerPhaseProvider, staggerIndex = 0)
                                            SettingsDivider(colors = settingsColors)
                                            CreatorSearchRowSkeleton(phaseProvider = shimmerPhaseProvider, staggerIndex = 1)
                                            SettingsDivider(colors = settingsColors)
                                            CreatorSearchRowSkeleton(phaseProvider = shimmerPhaseProvider, staggerIndex = 2)
                                        }
                                        "empty" -> Text(
                                            text = stringResource(R.string.chaturbate_no_creators_found),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = settingsColors.textSecondary,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 18.dp)
                                        )
                                        else -> Column(modifier = Modifier.fillMaxWidth()) {
                                            creatorResults.forEachIndexed { idx, creator ->
                                                val saved = followedMap[creator.username.lowercase(Locale.US)]
                                                val isFollowed = saved != null
                                                val resolvedName = saved?.displayName?.takeIf { it.isNotBlank() }
                                                    ?: creator.displayName
                                                val resolvedAvatar = saved?.customProfileUrl.orEmpty()
                                                CreatorSearchResultRow(
                                                    creator = creator,
                                                    displayName = resolvedName,
                                                    customAvatarUrl = resolvedAvatar,
                                                    isFollowed = isFollowed,
                                                    colors = settingsColors,
                                                    onOpen = {
                                                        onOpenRoom(creator.toRoom().copy(displayName = resolvedName))
                                                    },
                                                    onToggleFollow = {
                                                        ChaturbateFollowStore.toggleFollow(
                                                            context = context,
                                                            room = creator.toRoom().copy(displayName = resolvedName)
                                                        )
                                                    }
                                                )
                                                if (idx < creatorResults.lastIndex) {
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
                showInitialSkeletons -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        userScrollEnabled = false,
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = navBarBottomPadding + 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("chaturbate_skeleton_grid")
                    ) {
                        items(8, key = { "skel_$it" }) { idx ->
                            StudioStyleChaturbateCardSkeleton(
                                phaseProvider = shimmerPhaseProvider,
                                staggerIndex = idx,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                loadError != null && rooms.isEmpty() -> {
                    ChaturbateEmptyState(
                        iconRole = AppIconRole.NO_SIGNAL,
                        title = stringResource(R.string.chaturbate_load_error),
                        subtitle = loadError.orEmpty(),
                        actionLabel = stringResource(R.string.chaturbate_retry_label),
                        onAction = { reloadNonce++ },
                        colors = settingsColors
                    )
                }
                rooms.isEmpty() -> {
                    ChaturbateEmptyState(
                        iconRole = AppIconRole.RADAR_WAVES,
                        title = stringResource(R.string.chaturbate_empty_title),
                        subtitle = stringResource(R.string.chaturbate_empty_subtitle),
                        actionLabel = stringResource(R.string.chaturbate_retry_label),
                        onAction = { reloadNonce++ },
                        colors = settingsColors
                    )
                }
                else -> {
                    if (loadError != null) {
                        ChaturbateInlineErrorBanner(
                            message = loadError.orEmpty(),
                            actionLabel = stringResource(R.string.chaturbate_retry_label),
                            onAction = { reloadNonce++ },
                            colors = settingsColors
                        )
                    }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = navBarBottomPadding + 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .elasticOverscroll(gridState)
                            .testTag("chaturbate_live_grid")
                    ) {
                        items(
                            items = rooms,
                            key = { it.username.lowercase(Locale.US) }
                        ) { room ->
                            val customName = followedMap[room.username.lowercase(Locale.US)]
                                ?.displayName
                                ?.takeIf { it.isNotBlank() }
                            val resolvedRoom = if (customName != null) room.copy(displayName = customName) else room
                            StudioStyleChaturbateRoomCard(
                                room = resolvedRoom,
                                coverRefreshTick = coverRefreshTick,
                                onClick = { onOpenRoom(resolvedRoom) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isLoadingMore) {
                            items(2, key = { "more_skel_$it" }) { idx ->
                                StudioStyleChaturbateCardSkeleton(
                                    phaseProvider = shimmerPhaseProvider,
                                    staggerIndex = idx,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreatorSearchResultRow(
    creator: ChaturbateCreatorSearchResult,
    displayName: String,
    customAvatarUrl: String,
    isFollowed: Boolean,
    colors: SettingsColors,
    onOpen: () -> Unit,
    onToggleFollow: () -> Unit
) {
    val florid = LocalFloridColors.current
    val rowInteraction = remember { MutableInteractionSource() }
    val followInteraction = remember { MutableInteractionSource() }
    val liveGreen = florid.success.base
    val followActiveBg = florid.danger.base
    val followActiveFg = florid.danger.onBase

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressSpring(rowInteraction, pressedScale = 0.985f)
            .clickable(
                interactionSource = rowInteraction,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = onOpen
            )
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("chaturbate_creator_result_${creator.username}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ChaturbateCreatorAvatar(
            customProfileUrl = customAvatarUrl,
            displayName = displayName,
            size = 44.dp,
            colors = colors
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (creator.isOnline) liveGreen else colors.textSecondary.copy(alpha = 0.45f)
                        )
                )
                val statusLabel = if (creator.isOnline) {
                    val v = if (creator.viewerCount > 0) " • ${formatViewerCount(creator.viewerCount)}" else ""
                    "${stringResource(R.string.chaturbate_status_live)}$v"
                } else {
                    stringResource(R.string.chaturbate_status_offline)
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .pressSpring(followInteraction, pressedScale = 0.92f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = followInteraction,
                    indication = androidx.compose.material3.ripple(bounded = false, radius = 26.dp),
                    role = Role.Button,
                    onClick = onToggleFollow
                )
                .testTag("chaturbate_search_follow_${creator.username}"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(if (isFollowed) followActiveBg else colors.primaryButtonBg)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.HEART, isActive = isFollowed),
                    contentDescription = null,
                    tint = if (isFollowed) followActiveFg else colors.primaryButtonText,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (isFollowed) {
                        stringResource(R.string.chaturbate_following_label)
                    } else {
                        stringResource(R.string.chaturbate_follow_label)
                    },
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    ),
                    color = if (isFollowed) followActiveFg else colors.primaryButtonText
                )
            }
        }
    }
}

@Composable
private fun CreatorSearchRowSkeleton(
    phaseProvider: (() -> Float)?,
    staggerIndex: Int
) {
    val (base, highlight) = rememberHomeShimmerColors()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .homeShimmerBackground(phaseProvider, staggerIndex, base, highlight, isRtl)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.50f)
                    .height(13.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 1, base, highlight, isRtl)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.36f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 2, base, highlight, isRtl)
            )
        }
        Box(
            modifier = Modifier
                .width(78.dp)
                .height(34.dp)
                .clip(CircleShape)
                .homeShimmerBackground(phaseProvider, staggerIndex + 2, base, highlight, isRtl)
        )
    }
}

@Composable
private fun ChaturbateTopBar(
    statusBarTopPadding: Dp,
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onOpenFollowing: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    colors: SettingsColors
) {
    val totalHeight = statusBarTopPadding + SettingsTokens.TopBarHeight
    val focusRequester = remember { FocusRequester() }

    TopheadInlineSearchFocusEffect(
        isSearchActive = isSearchExpanded,
        focusRequester = focusRequester
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalHeight)
            .appHeaderBackground(colors.background)
            .clipToBounds()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTopPadding)
                .height(SettingsTokens.TopBarHeight),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = topheadInlineSearchTransitionSpec(),
                label = "chaturbate_topbar_search_switch",
                modifier = Modifier.fillMaxSize()
            ) { searchOpen ->
                if (searchOpen) {
                    TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = stringResource(R.string.chaturbate_search_placeholder),
                        focusRequester = focusRequester,
                        searchInputTestTag = "chaturbate_search_input",
                        closeSearchTestTag = "chaturbate_search_close",
                        clearSearchTestTag = "chaturbate_search_clear",
                        colors = colors
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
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
                                colors = colors,
                                modifier = Modifier.testTag("chaturbate_back_button")
                            )

                            Text(
                                text = stringResource(R.string.nav_chaturbate),
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    lineHeight = 24.sp
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.SEARCH),
                                contentDescription = stringResource(R.string.chaturbate_search_cd),
                                onClick = onToggleSearch,
                                colors = colors,
                                modifier = Modifier.testTag("chaturbate_search_toggle")
                            )
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.HEART),
                                contentDescription = stringResource(R.string.chaturbate_following_title),
                                onClick = onOpenFollowing,
                                colors = colors,
                                modifier = Modifier.testTag("chaturbate_following_button")
                            )
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.REFRESH),
                                contentDescription = stringResource(R.string.chaturbate_refresh_cd),
                                onClick = onRefresh,
                                colors = colors,
                                modifier = Modifier.testTag("chaturbate_refresh_button")
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shared Studio.kt / CompactCatalogLinkCard style card for Chaturbate live rooms.
 * - 16:9 cover with RoundedCornerShape(10.dp), optional Liquid Glass rim border, and smooth shimmer placeholder.
 * - GPU pressSpring compression/rebound on press.
 * - No heart button, no LIVE badge, no room title/subject.
 * - Displays: Model Name, Live Duration, and Viewer Count.
 * - Smoothly updates live cover frame on every [coverRefreshTick] without flashing.
 */
@Composable
internal fun StudioStyleChaturbateRoomCard(
    room: ChaturbateRoom,
    coverRefreshTick: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = LocalGoonyPalette.current
    val useLiquidGlassCardEdge = LocalLiquidGlassCardEdge.current
    val liquidGlassCardEdgeIntensity = LocalLiquidGlassCardEdgeIntensity.current
    val isDarkCardSurface = !rememberSettingsColors().isLight
    val interactionSource = remember { MutableInteractionSource() }

    val refreshedUrl = remember(room.imageUrl, coverRefreshTick) {
        appendCoverCacheBust(room.imageUrl, coverRefreshTick)
    }
    var lastLoadedKey by remember(room.username) { mutableStateOf<MemoryCache.Key?>(null) }
    var isFirstFrameReady by remember(room.username) { mutableStateOf(false) }
    val cardShimmerPhase = rememberSharedShimmerPhaseProvider(active = !isFirstFrameReady)
    val (shimmerBase, shimmerHighlight) = rememberHomeShimmerColors()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val imageRequest = remember(refreshedUrl, lastLoadedKey) {
        ImageRequest.Builder(context)
            .data(refreshedUrl)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .placeholderMemoryCacheKey(lastLoadedKey)
            .crossfade(220)
            .build()
    }

    val titleRowHeightDp = remember(density) {
        maxOf(19.dp, with(density) { 19.sp.toDp() })
    }
    val metaRowHeightDp = remember(density) {
        maxOf(16.dp, with(density) { 16.sp.toDp() })
    }
    val durationLabel = remember(room.secondsOnline) {
        formatLiveDuration(room.secondsOnline)
    }
    val viewersLabel = stringResource(
        R.string.chaturbate_watching_format,
        remember(room.viewerCount) { formatViewerCount(room.viewerCount) }
    )

    Column(
        modifier = modifier
            .pressSpring(interactionSource, pressedScale = 0.96f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .testTag("chaturbate_room_card_${room.username}")
    ) {
        // 1. 16:9 Cover Box matching CompactCatalogLinkCard in Studio.kt
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(StudioStyleCardShape)
                .background(palette.cardBg)
                .then(
                    if (!isFirstFrameReady) {
                        Modifier.homeShimmerBackground(
                            phaseProvider = cardShimmerPhase,
                            staggerIndex = 0,
                            baseColor = shimmerBase,
                            highlightColor = shimmerHighlight,
                            isRtl = isRtl
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = room.displayName,
                contentScale = ContentScale.Crop,
                onSuccess = { state ->
                    isFirstFrameReady = true
                    val newKey = state.result.memoryCacheKey
                    val prevKey = lastLoadedKey
                    if (newKey != null && prevKey != null && prevKey != newKey) {
                        context.imageLoader.memoryCache?.remove(prevKey)
                    }
                    if (newKey != null) {
                        lastLoadedKey = newKey
                    }
                },
                onError = {
                    isFirstFrameReady = true
                },
                modifier = Modifier.fillMaxSize()
            )
            if (useLiquidGlassCardEdge) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .liquidGlassRimBorder(
                            shape = StudioStyleCardShape,
                            isDark = isDarkCardSurface,
                            intensity = liquidGlassCardEdgeIntensity
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        // Line 1: Model Name & Live Duration
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(titleRowHeightDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = room.displayName,
                color = palette.textPrimary,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            if (durationLabel.isNotBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = durationLabel,
                        color = palette.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(3.dp))

        // Line 2: Live Viewers Count & optional HD tag
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(metaRowHeightDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = viewersLabel,
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.weight(1f, fill = false)
            )

            if (room.isHd) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.chaturbate_hd_badge),
                    color = palette.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Exact matching shimmer skeleton for [StudioStyleChaturbateRoomCard].
 */
@Composable
internal fun StudioStyleChaturbateCardSkeleton(
    phaseProvider: (() -> Float)?,
    staggerIndex: Int,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val palette = LocalGoonyPalette.current
    val useLiquidGlassCardEdge = LocalLiquidGlassCardEdge.current
    val liquidGlassCardEdgeIntensity = LocalLiquidGlassCardEdgeIntensity.current
    val isDarkCardSurface = !rememberSettingsColors().isLight
    val (base, highlight) = rememberHomeShimmerColors()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val titleRowHeightDp = remember(density) { maxOf(19.dp, with(density) { 19.sp.toDp() }) }
    val metaRowHeightDp = remember(density) { maxOf(16.dp, with(density) { 16.sp.toDp() }) }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(StudioStyleCardShape)
                .background(palette.cardBg)
                .homeShimmerBackground(phaseProvider, staggerIndex, base, highlight, isRtl)
                .then(
                    if (useLiquidGlassCardEdge) {
                        Modifier.liquidGlassRimBorder(
                            shape = StudioStyleCardShape,
                            isDark = isDarkCardSurface,
                            intensity = liquidGlassCardEdgeIntensity
                        )
                    } else {
                        Modifier
                    }
                )
        )
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(titleRowHeightDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.62f)
                    .height(13.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 1, base, highlight, isRtl)
            )
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 2, base, highlight, isRtl)
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(metaRowHeightDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 2, base, highlight, isRtl)
            )
            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .homeShimmerBackground(phaseProvider, staggerIndex + 3, base, highlight, isRtl)
            )
        }
    }
}

/**
 * Clean circular creator profile avatar.
 * Never uses a live broadcast cover — displays a custom user-configured avatar URL
 * or a crisp neutral placeholder circle with [AppIconRole.ACTOR].
 */
@Composable
internal fun ChaturbateCreatorAvatar(
    customProfileUrl: String,
    displayName: String,
    size: Dp,
    colors: SettingsColors,
    modifier: Modifier = Modifier
) {
    val cleanUrl = customProfileUrl.trim()
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.buttonContainer)
            .border(0.75.dp, colors.divider, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = appIcon(AppIconRole.ACTOR),
            contentDescription = displayName,
            tint = colors.textSecondary,
            modifier = Modifier.size(size * 0.50f)
        )
        if (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            AsyncImage(
                model = cleanUrl,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
internal fun ChaturbateEmptyState(
    iconRole: AppIconRole,
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
    colors: SettingsColors
) {
    val btnInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.cardContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(iconRole),
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onAction,
                interactionSource = btnInteraction,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.buttonContainer,
                    contentColor = colors.textPrimary
                ),
                modifier = Modifier
                    .pressSpring(btnInteraction, pressedScale = 0.94f)
                    .testTag("chaturbate_empty_action")
            ) {
                Text(text = actionLabel)
            }
        }
    }
}

@Composable
internal fun ChaturbateInlineErrorBanner(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    colors: SettingsColors,
    modifier: Modifier = Modifier
) {
    val btnInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.cardContainer)
            .border(0.75.dp, colors.danger.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = appIcon(AppIconRole.NO_SIGNAL),
            contentDescription = null,
            tint = colors.danger,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .pressSpring(btnInteraction, pressedScale = 0.94f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = btnInteraction,
                    indication = androidx.compose.material3.ripple(bounded = false, radius = 24.dp),
                    role = Role.Button,
                    onClick = onAction
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1
            )
        }
    }
}

internal fun appendCoverCacheBust(rawUrl: String, tick: Long): String {
    val clean = rawUrl.trim()
    if (clean.isBlank()) return clean
    val separator = if ('?' in clean) '&' else '?'
    return "$clean${separator}cb=$tick"
}

internal fun formatViewerCount(count: Int): String = when {
    count >= 1000 -> String.format(Locale.US, "%.1fk", count / 1000f)
    else -> count.toString()
}

internal fun formatLiveDuration(secondsOnline: Long): String {
    if (secondsOnline <= 0L) return ""
    val totalMinutes = secondsOnline / 60L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    val secs = secondsOnline % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, secs)
    }
}
