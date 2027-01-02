package com.example.ui.screens.instagram

import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.network.InstagramClient
import com.example.network.InstagramFeedVariant
import com.example.network.InstagramPost
import com.example.network.InstagramStoryReel
import com.example.network.InstagramUser
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.HeaderActionIconButton
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsTokens
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.appElasticOverscroll
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.appHeaderBackground
import com.example.ui.theme.appInnerSurfaceBackground
import com.example.ui.theme.appScaffoldContainerColor
import com.example.ui.theme.appScreenBackground
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlin.math.abs

@Composable
internal fun rememberInstagramViewModel(): InstagramViewModel {
    val context = LocalContext.current
    val owner = remember(context) { context.findComponentActivity() }
    return if (owner != null) {
        viewModel(viewModelStoreOwner = owner)
    } else {
        viewModel()
    }
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstagramScreen(
    mainViewModel: MainViewModel,
    onOpenProfile: (String) -> Unit,
    onOpenSaved: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val igViewModel = rememberInstagramViewModel()
    val state by igViewModel.hubState.collectAsStateWithLifecycle()
    val appSettings by mainViewModel.settings.collectAsStateWithLifecycle()
    val supabaseState by mainViewModel.supabaseSyncState.collectAsStateWithLifecycle()
    val colors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val context = LocalContext.current

    var showLoginSheet by rememberSaveable { mutableStateOf(false) }
    var loginInitialUrl by rememberSaveable { mutableStateOf(InstagramClient.LOGIN_URL) }
    var loginClearCookies by rememberSaveable { mutableStateOf(false) }
    var showAccountSheet by rememberSaveable { mutableStateOf(false) }
    var attemptedAutoCloudRestore by rememberSaveable { mutableStateOf(false) }
    var skipAutoCloudRestore by rememberSaveable { mutableStateOf(false) }
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activePostViewerId by rememberSaveable { mutableStateOf<String?>(null) }
    var showFeedMenu by remember { mutableStateOf(false) }

    val searchFocusRequester = remember { FocusRequester() }
    TopheadInlineSearchFocusEffect(
        isSearchActive = isSearchActive,
        focusRequester = searchFocusRequester
    )

    val activePostViewer: InstagramPost? = remember(activePostViewerId, state.feedPosts, state.savedPosts) {
        val targetId = activePostViewerId ?: return@remember null
        state.feedPosts.firstOrNull { it.id == targetId }
            ?: state.savedPosts.firstOrNull { it.id == targetId }
    }

    val openProfileWithHistory: (String) -> Unit = { targetUsername ->
        val clean = targetUsername.trim().removePrefix("@")
        if (clean.isNotBlank()) {
            igViewModel.recordRecentSearch(clean)
            isSearchActive = false
            searchQuery = ""
            onOpenProfile(clean)
        }
    }

    val submitHeaderSearch: () -> Unit = {
        val (cleanUsername, validation) = InstagramClient.validateProfileInput(searchQuery)
        when (validation) {
            InstagramClient.ProfileInputValidation.VALID -> {
                openProfileWithHistory(cleanUsername)
            }
            InstagramClient.ProfileInputValidation.MEDIA_URL -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.instagram_lookup_invalid_media),
                    Toast.LENGTH_SHORT
                ).show()
            }
            InstagramClient.ProfileInputValidation.INVALID_CHARS -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.instagram_lookup_invalid_chars),
                    Toast.LENGTH_SHORT
                ).show()
            }
            InstagramClient.ProfileInputValidation.EMPTY -> Unit
        }
    }

    SafeScreenBackHandler(
        enabled = isSearchActive && activePostViewer == null && state.activeStoryReel == null && !showLoginSheet,
        onBack = {
            isSearchActive = false
            searchQuery = ""
        }
    )

    SafeScreenBackHandler(
        enabled = !isSearchActive && activePostViewer == null && state.activeStoryReel == null && !showLoginSheet,
        onBack = onBack
    )

    LaunchedEffect(
        state.session.isLoggedIn,
        state.session.sessionId,
        state.session.dsUserId,
        state.session.username,
        state.savedAccounts,
        supabaseState.isAuthenticated
    ) {
        if (state.session.isLoggedIn) {
            skipAutoCloudRestore = false
            igViewModel.ensureInitialLoad()
            if (supabaseState.isAuthenticated) {
                mainViewModel.autoBackupInstagramSessionToSupabase()
            }
        } else if (supabaseState.isAuthenticated && !attemptedAutoCloudRestore && !skipAutoCloudRestore) {
            attemptedAutoCloudRestore = true
            val res = mainViewModel.autoRestoreInstagramSessionFromSupabase()
            res.onSuccess { restored ->
                igViewModel.onWebSessionCaptured(restored, refreshFeed = true)
            }
        }
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val subtitleText: String? = if (!state.session.isLoggedIn) {
        stringResource(R.string.instagram_sign_in_web_short)
    } else {
        null
    }

    val allowInlineVideo = activePostViewer == null &&
        state.activeStoryReel == null &&
        !showLoginSheet &&
        !showAccountSheet

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize().appScreenBackground(colors.background),
            containerColor = appScaffoldContainerColor(colors.background),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .appInnerSurfaceBackground(colors.background)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .appHeaderBackground(colors.background)
                            .padding(top = statusTop)
                    ) {
                        val isRadialNavEnabled = com.example.ui.screens.LocalIsRadialNavEnabled.current
                        AnimatedContent(
                            targetState = isSearchActive,
                            transitionSpec = topheadInlineSearchTransitionSpec(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp)
                                .height(SettingsTokens.TopBarHeight)
                                .align(Alignment.Center),
                            label = "instagram_header_search"
                        ) { searching ->
                            if (searching) {
                                TopheadInlineSearchRow(
                                    searchQuery = searchQuery,
                                    onSearchQueryChange = { searchQuery = it },
                                    onCloseSearch = {
                                        isSearchActive = false
                                        searchQuery = ""
                                    },
                                    placeholder = stringResource(R.string.instagram_lookup_placeholder),
                                    focusRequester = searchFocusRequester,
                                    searchInputTestTag = "instagram_header_search_input",
                                    closeSearchTestTag = "instagram_header_search_close",
                                    clearSearchTestTag = "instagram_header_search_clear",
                                    onSearchSubmit = submitHeaderSearch,
                                    colors = colors
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 10.dp)
                                ) {
                                    if (!isRadialNavEnabled) {
                                        SettingsCircleIconButton(
                                            icon = appIcon(AppIconRole.BACK),
                                            contentDescription = stringResource(R.string.instagram_common_back),
                                            onClick = onBack,
                                            colors = colors,
                                            modifier = Modifier.testTag("instagram_back_button")
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(
                                                start = if (isRadialNavEnabled) 8.dp else 10.dp,
                                                end = 6.dp
                                            )
                                    ) {
                                        val feedVariantLabel = when (state.feedVariant) {
                                            InstagramFeedVariant.HOME -> stringResource(R.string.instagram_title)
                                            InstagramFeedVariant.FOLLOWING -> stringResource(R.string.instagram_feed_variant_following)
                                            InstagramFeedVariant.FAVORITES -> stringResource(R.string.instagram_feed_variant_favorites)
                                        }
                                        Column(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .minimumInteractiveComponentSize()
                                                .then(
                                                    if (state.session.isLoggedIn) {
                                                        Modifier
                                                            .clickable { showFeedMenu = true }
                                                            .testTag("instagram_feed_switcher_button")
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    text = if (state.session.isLoggedIn) feedVariantLabel else stringResource(R.string.instagram_title),
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 18.sp
                                                    ),
                                                    color = colors.textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (state.session.isLoggedIn) {
                                                    Icon(
                                                        imageVector = appIcon(AppIconRole.CHEVRON_DOWN),
                                                        contentDescription = stringResource(R.string.instagram_feed_switcher_cd),
                                                        tint = colors.textPrimary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            if (subtitleText != null) {
                                                Text(
                                                    text = subtitleText,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Medium
                                                    ),
                                                    color = colors.textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = showFeedMenu && state.session.isLoggedIn,
                                            onDismissRequest = { showFeedMenu = false },
                                            containerColor = colors.cardContainer
                                        ) {
                                            InstagramFeedVariant.entries.forEach { variant ->
                                                val selected = state.feedVariant == variant
                                                val labelRes = when (variant) {
                                                    InstagramFeedVariant.HOME -> R.string.instagram_feed_variant_home
                                                    InstagramFeedVariant.FOLLOWING -> R.string.instagram_feed_variant_following
                                                    InstagramFeedVariant.FAVORITES -> R.string.instagram_feed_variant_favorites
                                                }
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = stringResource(labelRes),
                                                            color = if (selected) accent else colors.textPrimary,
                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                        )
                                                    },
                                                    trailingIcon = if (selected) {
                                                        {
                                                            Icon(
                                                                imageVector = appIcon(AppIconRole.CHECK),
                                                                contentDescription = null,
                                                                tint = accent,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    } else null,
                                                    onClick = {
                                                        showFeedMenu = false
                                                        igViewModel.selectFeedVariant(variant)
                                                    },
                                                    modifier = Modifier.testTag("instagram_feed_variant_${variant.name.lowercase()}")
                                                )
                                            }
                                            HorizontalDivider(
                                                color = colors.divider,
                                                modifier = Modifier.padding(vertical = 4.dp)
                                            )
                                            DropdownMenuItem(
                                                text = {
                                                    Column(modifier = Modifier.padding(end = 8.dp)) {
                                                        Text(
                                                            text = stringResource(R.string.instagram_autoplay_videos),
                                                            color = colors.textPrimary,
                                                            fontSize = 13.5.sp,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                        Text(
                                                            text = stringResource(R.string.instagram_autoplay_videos_desc),
                                                            color = colors.textSecondary,
                                                            fontSize = 11.sp,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                },
                                                trailingIcon = {
                                                    Switch(
                                                        checked = state.autoplayVideos,
                                                        onCheckedChange = { igViewModel.setAutoplayVideos(it) },
                                                        modifier = Modifier.testTag("instagram_autoplay_switch")
                                                    )
                                                },
                                                onClick = {
                                                    igViewModel.setAutoplayVideos(!state.autoplayVideos)
                                                },
                                                modifier = Modifier.testTag("instagram_autoplay_menu_item")
                                            )
                                        }
                                    }
                                    HeaderActionIconButton(
                                        onClick = onOpenSaved,
                                        containerColor = colors.buttonContainer,
                                        colors = colors,
                                        modifier = Modifier.testTag("instagram_header_saved_button")
                                    ) { iconSize, _ ->
                                        Icon(
                                            imageVector = appIcon(AppIconRole.BOOKMARK),
                                            contentDescription = stringResource(R.string.instagram_open_saved_cd),
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(iconSize)
                                        )
                                    }
                                    HeaderActionIconButton(
                                        onClick = { isSearchActive = true },
                                        containerColor = colors.buttonContainer,
                                        colors = colors,
                                        modifier = Modifier.testTag("instagram_lookup_profile_button")
                                    ) { iconSize, _ ->
                                        Icon(
                                            imageVector = appIcon(AppIconRole.SEARCH),
                                            contentDescription = stringResource(R.string.instagram_search_profile_cd),
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(iconSize)
                                        )
                                    }
                                    HeaderActionIconButton(
                                        onClick = { showAccountSheet = true },
                                        containerColor = colors.buttonContainer,
                                        colors = colors,
                                        modifier = Modifier.testTag("instagram_account_button")
                                    ) { iconSize, _ ->
                                        Icon(
                                            imageVector = appIcon(AppIconRole.ACTOR),
                                            contentDescription = stringResource(R.string.instagram_account_cd),
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(iconSize)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = paddingValues.calculateTopPadding())
                    .navigationBarsPadding()
                    .clipToBounds()
            ) {
                AnimatedContent(
                    targetState = state.session.isLoggedIn,
                    transitionSpec = AppMotion.horizontalBoolStateTransitionSpec(),
                    modifier = Modifier.fillMaxSize(),
                    label = "instagram_auth_feed_transition"
                ) { loggedIn ->
                    if (!loggedIn) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = SettingsTokens.PageGutter, vertical = 28.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            InstagramNoticeCard(
                                title = stringResource(R.string.instagram_connect_title),
                                subtitle = stringResource(R.string.instagram_connect_subtitle),
                                actionLabel = stringResource(R.string.instagram_sign_in_web),
                                onAction = {
                                    loginInitialUrl = InstagramClient.LOGIN_URL
                                    loginClearCookies = false
                                    showLoginSheet = true
                                },
                                colors = colors,
                                useInstagramIcon = true,
                                modifier = Modifier.widthIn(max = 520.dp)
                            )
                        }
                    } else {
                        InstagramFeedTabContent(
                            state = state,
                            colors = colors,
                            accent = accent,
                            blurCovers = appSettings.blurCovers,
                            allowInlineVideo = allowInlineVideo && !isSearchActive,
                            onPostVisible = { igViewModel.markPostSeen(it) },
                            onRefresh = { igViewModel.refreshFeedAndStories(force = true, isPullToRefresh = true) },
                            onRetryStories = { igViewModel.refreshStoriesOnly() },
                            onLoadMore = { igViewModel.loadMoreFeed() },
                            onOpenStory = { reel -> igViewModel.openStoryForUser(reel.user, reel) },
                            onOpenUserStory = { user, reel -> igViewModel.openStoryForUser(user, reel) },
                            onOpenProfile = onOpenProfile,
                            onOpenPost = { activePostViewerId = it.id },
                            onToggleBookmark = { igViewModel.toggleBookmark(it) },
                            onUpgradeMedia = { igViewModel.upgradePostMediaIfNeeded(it) },
                            onReAuth = {
                                loginInitialUrl = state.feedIssue.challengeUrl.ifBlank { InstagramClient.LOGIN_URL }
                                loginClearCookies = false
                                showLoginSheet = true
                            }
                        )
                    }
                }

                // In-app search panel: persisted recent searches + quick suggestions from current feed/stories
                AnimatedVisibility(
                    visible = isSearchActive,
                    enter = fadeIn(AppMotion.DefaultFloatSpec),
                    exit = fadeOut(AppMotion.DefaultFloatSpec),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val isBetaPrivacy = LocalBetaTestPrivacy.current
                    val trimmedQuery = searchQuery.trim().removePrefix("@").lowercase()
                    val filteredRecents = remember(state.recentSearches, trimmedQuery) {
                        if (trimmedQuery.isBlank()) {
                            state.recentSearches
                        } else {
                            state.recentSearches.filter { it.lowercase().contains(trimmedQuery) }
                        }
                    }
                    val feedSuggestions = remember(state.storyReels, state.feedPosts, trimmedQuery, filteredRecents) {
                        val seen = LinkedHashSet<String>()
                        val result = ArrayList<InstagramUser>()
                        fun offer(user: InstagramUser) {
                            val uname = user.username.trim()
                            if (uname.isBlank()) return
                            val key = uname.lowercase()
                            if (!seen.add(key)) return
                            if (trimmedQuery.isNotBlank() &&
                                !key.contains(trimmedQuery) &&
                                !user.fullName.lowercase().contains(trimmedQuery)
                            ) return
                            result.add(user)
                        }
                        state.storyReels.forEach { offer(it.user) }
                        state.feedPosts.forEach { offer(it.owner) }
                        val recentSet = filteredRecents.map { it.lowercase() }.toSet()
                        result.filterNot { it.username.lowercase() in recentSet }.take(10)
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.background)
                            .testTag("instagram_search_suggestions_panel"),
                        contentPadding = PaddingValues(
                            horizontal = SettingsTokens.PageGutter,
                            vertical = 10.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (filteredRecents.isNotEmpty()) {
                            item(key = "recent_header") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.instagram_recent_searches),
                                        color = colors.textSecondary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { igViewModel.clearRecentSearches() },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("instagram_recent_clear_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.instagram_clear_all),
                                            color = accent,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            items(
                                items = filteredRecents,
                                key = { "recent_$it" }
                            ) { recentName ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .minimumInteractiveComponentSize()
                                        .clickable { openProfileWithHistory(recentName) }
                                        .padding(start = 4.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
                                        .testTag("instagram_recent_item_$recentName"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(colors.buttonContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.HISTORY),
                                            contentDescription = null,
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Text(
                                        text = "@$recentName",
                                        color = colors.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { igViewModel.removeRecentSearch(recentName) },
                                        modifier = Modifier.testTag("instagram_recent_remove_$recentName")
                                    ) {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.CLOSE),
                                            contentDescription = stringResource(R.string.instagram_remove_search_cd),
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (feedSuggestions.isNotEmpty()) {
                            item(key = "suggested_header") {
                                Text(
                                    text = stringResource(R.string.instagram_suggested_accounts),
                                    color = colors.textSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                            items(
                                items = feedSuggestions,
                                key = { "suggest_${it.id}_${it.username}" }
                            ) { suggested ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .minimumInteractiveComponentSize()
                                        .clickable { openProfileWithHistory(suggested.username) }
                                        .padding(horizontal = 4.dp, vertical = 6.dp)
                                        .testTag("instagram_suggest_item_${suggested.username}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    InstagramAvatarWithRing(
                                        imageUrl = suggested.profilePicUrl,
                                        fallbackText = suggested.username,
                                        size = 40.dp,
                                        hasActiveStory = suggested.hasActiveStory,
                                        hasUnseenStory = state.storyReels.firstOrNull { it.user.id == suggested.id }?.hasUnseen
                                            ?: suggested.hasActiveStory,
                                        colors = colors,
                                        blurImages = appSettings.blurCovers || isBetaPrivacy
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = suggested.username,
                                                color = colors.textPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (suggested.isVerified) {
                                                Icon(
                                                    imageVector = appIcon(AppIconRole.VERIFIED),
                                                    contentDescription = stringResource(R.string.instagram_verified_cd),
                                                    tint = accent,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                        if (suggested.fullName.isNotBlank()) {
                                            Text(
                                                text = suggested.fullName,
                                                color = colors.textSecondary,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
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

        // Retain last non-null post during exit transition for smooth fade/scale out
        var retainedPostViewer by remember { mutableStateOf<InstagramPost?>(null) }
        LaunchedEffect(activePostViewer) {
            if (activePostViewer != null) retainedPostViewer = activePostViewer
        }
        AnimatedVisibility(
            visible = activePostViewer != null,
            enter = AppMotion.secondaryOverlaySlideIn(),
            exit = AppMotion.secondaryOverlaySlideOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            val viewerPost = activePostViewer ?: retainedPostViewer
            if (viewerPost != null) {
                LaunchedEffect(viewerPost.id) {
                    igViewModel.upgradePostMediaIfNeeded(viewerPost)
                }
                InstagramPostDetailViewer(
                    post = viewerPost,
                    session = state.session,
                    colors = colors,
                    accent = accent,
                    blurCovers = appSettings.blurCovers,
                    isTogglingBookmark = viewerPost.id in state.togglingSaveIds,
                    onOpenProfile = { username ->
                        activePostViewerId = null
                        onOpenProfile(username)
                    },
                    onToggleBookmark = { igViewModel.toggleBookmark(it) },
                    onUpgradeMedia = { igViewModel.upgradePostMediaIfNeeded(it) },
                    onDismiss = { activePostViewerId = null }
                )
            }
        }

        // Retain last non-null story reel & items during exit transition for smooth scale/fade out
        var retainedStoryReel by remember { mutableStateOf<com.example.network.InstagramStoryReel?>(null) }
        var retainedStoryItems by remember { mutableStateOf<List<com.example.network.InstagramStoryItem>>(emptyList()) }
        LaunchedEffect(state.activeStoryReel, state.activeStoryItems) {
            val liveReel = state.activeStoryReel
            if (liveReel != null) {
                retainedStoryReel = liveReel
                retainedStoryItems = state.activeStoryItems
            }
        }
        AnimatedVisibility(
            visible = state.activeStoryReel != null,
            enter = AppMotion.secondaryOverlaySlideIn(),
            exit = AppMotion.secondaryOverlaySlideOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            val viewerReel = state.activeStoryReel ?: retainedStoryReel
            val viewerItems = if (state.activeStoryReel != null) state.activeStoryItems else retainedStoryItems
            if (viewerReel != null) {
                InstagramStoryViewer(
                    reel = viewerReel,
                    items = viewerItems,
                    isLoading = state.isLoadingStoryItems,
                    errorMessage = state.storyError,
                    session = state.session,
                    colors = colors,
                    blurCovers = appSettings.blurCovers,
                    onRetry = { igViewModel.retryActiveStory() },
                    onPreviousReel = { igViewModel.openPreviousStoryReel() },
                    onNextReel = { igViewModel.openNextStoryReel() },
                    onUpgradeStoryMedia = { userId, item -> igViewModel.upgradeStoryMediaIfNeeded(userId, item) },
                    onOpenProfile = { username ->
                        igViewModel.dismissStoryViewer()
                        onOpenProfile(username)
                    },
                    onDismiss = { igViewModel.dismissStoryViewer() }
                )
            }
        }

        AnimatedVisibility(
            visible = showLoginSheet,
            enter = AppMotion.secondaryOverlaySlideIn(),
            exit = AppMotion.secondaryOverlaySlideOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            InstagramLoginSheet(
                colors = colors,
                initialUrl = loginInitialUrl,
                clearCookiesBeforeLogin = loginClearCookies,
                onSessionCaptured = { captured ->
                    showLoginSheet = false
                    loginInitialUrl = InstagramClient.LOGIN_URL
                    loginClearCookies = false
                    skipAutoCloudRestore = false
                    igViewModel.onWebSessionCaptured(captured)
                },
                onDismiss = {
                    showLoginSheet = false
                    loginInitialUrl = InstagramClient.LOGIN_URL
                    loginClearCookies = false
                }
            )
        }
    }

    if (showAccountSheet) {
        InstagramAccountSheet(
            session = state.session,
            accounts = state.savedAccounts,
            colors = colors,
            onSwitchAccount = { dsUserId ->
                igViewModel.switchAccount(dsUserId)
                if (supabaseState.isAuthenticated) {
                    mainViewModel.autoBackupInstagramSessionToSupabase(force = true)
                }
            },
            onAddAccount = {
                loginInitialUrl = InstagramClient.LOGIN_URL
                loginClearCookies = true
                showLoginSheet = true
            },
            onRefreshSession = {
                loginInitialUrl = InstagramClient.LOGIN_URL
                loginClearCookies = false
                showLoginSheet = true
            },
            onOpenOwnProfile = onOpenProfile,
            onRemoveAccount = { dsUserId ->
                val wasLast = state.savedAccounts.size <= 1
                if (wasLast) skipAutoCloudRestore = true
                igViewModel.removeAccount(dsUserId)
                if (supabaseState.isAuthenticated) {
                    mainViewModel.autoBackupInstagramSessionToSupabase(
                        force = true,
                        allowClearWhenEmpty = true
                    )
                }
            },
            onSignOut = {
                val wasLast = state.savedAccounts.size <= 1
                if (wasLast) skipAutoCloudRestore = true
                igViewModel.signOut()
                if (supabaseState.isAuthenticated) {
                    mainViewModel.autoBackupInstagramSessionToSupabase(
                        force = true,
                        allowClearWhenEmpty = true
                    )
                }
            },
            onDismiss = { showAccountSheet = false },
            blurCovers = appSettings.blurCovers
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstagramSavedScreen(
    mainViewModel: MainViewModel,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val igViewModel = rememberInstagramViewModel()
    val state by igViewModel.hubState.collectAsStateWithLifecycle()
    val appSettings by mainViewModel.settings.collectAsStateWithLifecycle()
    val colors = rememberSettingsColors()
    val accent = LocalAccentColor.current

    var showLoginSheet by rememberSaveable { mutableStateOf(false) }
    var loginInitialUrl by rememberSaveable { mutableStateOf(InstagramClient.LOGIN_URL) }
    var activePostViewerId by rememberSaveable { mutableStateOf<String?>(null) }

    SafeScreenBackHandler(
        enabled = activePostViewerId == null && !showLoginSheet,
        onBack = onBack
    )

    LaunchedEffect(state.session.isLoggedIn, state.session.sessionId, state.session.dsUserId) {
        if (state.session.isLoggedIn) {
            igViewModel.ensureSavedLoaded()
        }
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val subtitleText = stringResource(R.string.instagram_saved_subtitle)

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize().appScreenBackground(colors.background),
            containerColor = appScaffoldContainerColor(colors.background),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appHeaderBackground(colors.background)
                        .padding(top = statusTop)
                ) {
                    val isRadialNavEnabled = com.example.ui.screens.LocalIsRadialNavEnabled.current
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .height(SettingsTokens.TopBarHeight)
                            .align(Alignment.Center)
                            .padding(horizontal = 10.dp)
                    ) {
                        if (!isRadialNavEnabled) {
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.BACK),
                                contentDescription = stringResource(R.string.instagram_common_back),
                                onClick = onBack,
                                colors = colors,
                                modifier = Modifier.testTag("instagram_saved_back_button")
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(
                                    start = if (isRadialNavEnabled) 8.dp else 10.dp,
                                    end = 6.dp
                                )
                        ) {
                            Text(
                                text = stringResource(R.string.instagram_saved_title),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = paddingValues.calculateTopPadding())
                    .navigationBarsPadding()
                    .clipToBounds()
            ) {
                AnimatedContent(
                    targetState = state.session.isLoggedIn,
                    transitionSpec = AppMotion.horizontalBoolStateTransitionSpec(),
                    modifier = Modifier.fillMaxSize(),
                    label = "instagram_saved_auth_transition"
                ) { loggedIn ->
                    if (!loggedIn) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = SettingsTokens.PageGutter, vertical = 28.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            InstagramNoticeCard(
                                title = stringResource(R.string.instagram_connect_title),
                                subtitle = stringResource(R.string.instagram_saved_connect_subtitle),
                                actionLabel = stringResource(R.string.instagram_sign_in_web),
                                onAction = {
                                    loginInitialUrl = InstagramClient.LOGIN_URL
                                    showLoginSheet = true
                                },
                                colors = colors,
                                useInstagramIcon = true,
                                modifier = Modifier.widthIn(max = 520.dp)
                            )
                        }
                    } else {
                        InstagramSavedTabContent(
                            state = state,
                            colors = colors,
                            accent = accent,
                            blurCovers = appSettings.blurCovers,
                            onRefresh = { igViewModel.refreshSaved(force = true) },
                            onLoadMore = { igViewModel.loadMoreSaved() },
                            onOpenPost = { activePostViewerId = it.id },
                            onReAuth = {
                                loginInitialUrl = state.savedIssue.challengeUrl.ifBlank { InstagramClient.LOGIN_URL }
                                showLoginSheet = true
                            }
                        )
                    }
                }
            }
        }

        val viewerId = activePostViewerId
        var retainedSavedViewerId by remember { mutableStateOf<String?>(null) }
        var browserSnapshotPosts by remember { mutableStateOf<List<InstagramPost>>(emptyList()) }
        LaunchedEffect(viewerId) {
            if (viewerId != null) {
                retainedSavedViewerId = viewerId
                browserSnapshotPosts = state.savedPosts
            }
        }
        val liveSavedById = remember(state.savedPosts) { state.savedPosts.associateBy { it.id } }
        val activeBrowserPosts = remember(browserSnapshotPosts, liveSavedById) {
            browserSnapshotPosts.map { snap ->
                val live = liveSavedById[snap.id]
                if (live != null) live else snap.copy(hasSaved = false)
            }
        }
        AnimatedVisibility(
            visible = viewerId != null && activeBrowserPosts.isNotEmpty(),
            enter = AppMotion.secondaryOverlaySlideIn(),
            exit = AppMotion.secondaryOverlaySlideOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            val activeId = viewerId ?: retainedSavedViewerId
            val storyReelByUserId = remember(state.storyReels) {
                state.storyReels.associateBy { it.user.id }
            }
            if (activeId != null && activeBrowserPosts.isNotEmpty()) {
                InstagramFeedPostBrowser(
                    posts = activeBrowserPosts,
                    initialPostId = activeId,
                    title = stringResource(R.string.instagram_saved_title),
                    session = state.session,
                    colors = colors,
                    accent = accent,
                    blurCovers = appSettings.blurCovers,
                    togglingSaveIds = state.togglingSaveIds,
                    storyReelByUserId = storyReelByUserId,
                    onOpenProfile = { username ->
                        activePostViewerId = null
                        onOpenProfile(username)
                    },
                    onToggleBookmark = { igViewModel.toggleBookmark(it) },
                    onUpgradeMedia = { igViewModel.upgradePostMediaIfNeeded(it) },
                    onDismiss = { activePostViewerId = null }
                )
            }
        }

        AnimatedVisibility(
            visible = showLoginSheet,
            enter = AppMotion.secondaryOverlaySlideIn(),
            exit = AppMotion.secondaryOverlaySlideOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            InstagramLoginSheet(
                colors = colors,
                initialUrl = loginInitialUrl,
                onSessionCaptured = { captured ->
                    showLoginSheet = false
                    loginInitialUrl = InstagramClient.LOGIN_URL
                    igViewModel.onWebSessionCaptured(captured, refreshFeed = false)
                    igViewModel.refreshSaved(force = true)
                },
                onDismiss = {
                    showLoginSheet = false
                    loginInitialUrl = InstagramClient.LOGIN_URL
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstagramFeedTabContent(
    state: InstagramHubUiState,
    colors: SettingsColors,
    accent: Color,
    blurCovers: Boolean,
    allowInlineVideo: Boolean,
    onPostVisible: (String) -> Unit,
    onRefresh: () -> Unit,
    onRetryStories: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenStory: (InstagramStoryReel) -> Unit,
    onOpenUserStory: (InstagramUser, InstagramStoryReel?) -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenPost: (InstagramPost) -> Unit,
    onToggleBookmark: (InstagramPost) -> Unit,
    onUpgradeMedia: (InstagramPost) -> Unit,
    onReAuth: () -> Unit
) {
    val listState = rememberLazyListState()
    val pullState = rememberPullToRefreshState()
    var isFeedMuted by rememberSaveable { mutableStateOf(true) }
    val isBetaPrivacy = LocalBetaTestPrivacy.current

    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
    }
    LaunchedEffect(
        shouldLoadMore,
        state.feedMoreAvailable,
        state.isFeedLoadingMore,
        state.isFeedLoading,
        state.feedPosts.size,
        state.feedNextMaxId,
        state.feedIssue.kind
    ) {
        if (shouldLoadMore &&
            state.feedMoreAvailable &&
            !state.isFeedLoadingMore &&
            !state.isFeedLoading &&
            state.feedIssue.kind == InstagramIssueKind.NONE
        ) {
            onLoadMore()
        }
    }

    val videoPostIds = remember(state.feedPosts) {
        state.feedPosts.filter { post -> post.mediaItems.any { it.isVideo } }.mapTo(HashSet()) { it.id }
    }
    val activeAutoplayPostId by remember(videoPostIds) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            var bestId: String? = null
            var bestDistance = Int.MAX_VALUE
            layout.visibleItemsInfo.forEach { info ->
                val keyStr = info.key as? String ?: return@forEach
                if (keyStr !in videoPostIds) return@forEach
                val itemCenter = info.offset + info.size / 2
                val distance = abs(itemCenter - viewportCenter)
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestId = keyStr
                }
            }
            bestId
        }
    }

    PullToRefreshBox(
        state = pullState,
        isRefreshing = state.isFeedLoading && state.feedPosts.isNotEmpty(),
        onRefresh = onRefresh,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = state.isFeedLoading && state.feedPosts.isNotEmpty(),
                containerColor = colors.cardContainer,
                color = colors.textPrimary,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        },
        modifier = Modifier.fillMaxSize()
    ) {
        val isRadialNavEnabled = com.example.ui.screens.LocalIsRadialNavEnabled.current
        val storyReelByUserId = remember(state.storyReels) {
            state.storyReels.associateBy { it.user.id }
        }
        val ownReel = remember(state.storyReels, state.session.dsUserId) {
            if (state.session.dsUserId.isBlank()) null
            else state.storyReels.firstOrNull { it.user.id == state.session.dsUserId }
        }
        val otherStoryReels = remember(state.storyReels, state.session.dsUserId) {
            if (state.session.dsUserId.isBlank()) state.storyReels
            else state.storyReels.filterNot { it.user.id == state.session.dsUserId }
        }
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                top = 2.dp,
                bottom = if (isRadialNavEnabled) 84.dp else 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp),
            modifier = Modifier
                .fillMaxSize()
                .appElasticOverscroll(
                    scrollableState = listState,
                    allowStartStretch = false,
                    allowEndStretch = true
                )
                .testTag("instagram_feed_list")
        ) {
            val storiesSlotState = if (state.feedVariant != InstagramFeedVariant.HOME) {
                0
            } else when {
                state.storyReels.isNotEmpty() || state.session.username.isNotBlank() -> 1
                state.isStoriesLoading -> 2
                !state.storiesError.isNullOrBlank() -> 3
                else -> 0
            }
            if (storiesSlotState != 0) {
                item(key = "stories_section", contentType = "stories_tray") {
                    AnimatedContent(
                        targetState = storiesSlotState,
                        transitionSpec = {
                            (fadeIn(AppMotion.DefaultFloatSpec) +
                                slideInVertically(AppMotion.DefaultIntOffsetSpec) { 16 }) togetherWith
                                fadeOut(AppMotion.DefaultFloatSpec)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(animationSpec = AppMotion.DefaultIntSizeSpec),
                        label = "instagram_stories_state"
                    ) { slot ->
                        when (slot) {
                            1 -> {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (ownReel != null || state.session.username.isNotBlank()) {
                                            item(key = "your_story_shortcut", contentType = "story_item") {
                                                val hasOwnStory = ownReel != null
                                                val ownAvatarUrl = ownReel?.user?.profilePicUrl
                                                    ?.ifBlank { state.session.profilePicUrl }
                                                    ?: state.session.profilePicUrl
                                                Column(
                                                    modifier = Modifier
                                                        .width(74.dp)
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .clickable {
                                                            if (ownReel != null) {
                                                                onOpenStory(ownReel)
                                                            } else if (state.session.username.isNotBlank()) {
                                                                onOpenProfile(state.session.username)
                                                            }
                                                        }
                                                        .padding(vertical = 4.dp, horizontal = 2.dp)
                                                        .testTag("instagram_your_story_item"),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    InstagramAvatarWithRing(
                                                        imageUrl = ownAvatarUrl,
                                                        fallbackText = state.session.username.ifBlank { "me" },
                                                        size = 62.dp,
                                                        hasActiveStory = hasOwnStory,
                                                        hasUnseenStory = ownReel?.hasUnseen ?: false,
                                                        colors = colors,
                                                        blurImages = blurCovers || isBetaPrivacy
                                                    )
                                                    Text(
                                                        text = stringResource(R.string.instagram_your_story),
                                                        color = if (ownReel?.hasUnseen == true) colors.textPrimary else colors.textSecondary,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = if (ownReel?.hasUnseen == true) FontWeight.SemiBold else FontWeight.Normal,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        textAlign = TextAlign.Center
                                                    )
                                                }
                                            }
                                        }
                                        items(
                                            items = otherStoryReels,
                                            key = { it.user.id },
                                            contentType = { "story_item" }
                                        ) { reel ->
                                            InstagramStoryTrayItem(
                                                reel = reel,
                                                colors = colors,
                                                blurImages = blurCovers,
                                                onClick = { onOpenStory(reel) },
                                                modifier = Modifier.animateItem(
                                                    fadeInSpec = AppMotion.DefaultFloatSpec,
                                                    placementSpec = AppMotion.DefaultIntOffsetSpec,
                                                    fadeOutSpec = AppMotion.DefaultFloatSpec
                                                )
                                            )
                                        }
                                    }
                                    HorizontalDivider(thickness = 0.5.dp, color = colors.divider.copy(alpha = 0.6f))
                                }
                            }
                            2 -> {
                                InstagramStoriesTraySkeleton(count = 6)
                            }
                            3 -> {
                                val hidingRedundantAuthGate =
                                    state.feedIssue.kind == InstagramIssueKind.AUTH_REQUIRED ||
                                        state.feedIssue.kind == InstagramIssueKind.CHALLENGE_REQUIRED
                                if (!hidingRedundantAuthGate) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = SettingsTokens.PageGutter, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.WARNING),
                                            contentDescription = null,
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.instagram_stories_unavailable_title),
                                                color = colors.textPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = state.storiesError.orEmpty(),
                                                color = colors.textSecondary,
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Button(
                                            onClick = onRetryStories,
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = colors.buttonContainer,
                                                contentColor = colors.textPrimary
                                            ),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("instagram_stories_retry_button")
                                        ) {
                                            Text(
                                                text = stringResource(R.string.instagram_retry),
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val feedBodyState = when {
                state.feedIssue.kind != InstagramIssueKind.NONE && state.feedPosts.isEmpty() -> 0
                state.isFeedLoading && state.feedPosts.isEmpty() -> 1
                state.feedPosts.isEmpty() -> 2
                else -> 3
            }
            item(key = "feed_body_slot", contentType = "feed_body") {
                AnimatedContent(
                    targetState = feedBodyState,
                    transitionSpec = {
                        (fadeIn(AppMotion.DefaultFloatSpec) +
                            slideInVertically(AppMotion.DefaultIntOffsetSpec) { 24 }) togetherWith
                            fadeOut(AppMotion.DefaultFloatSpec)
                    },
                    label = "instagram_feed_body_state",
                    modifier = Modifier.fillMaxWidth()
                ) { slot ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (slot) {
                            0 -> {
                                val needsAuth = state.feedIssue.kind == InstagramIssueKind.AUTH_REQUIRED ||
                                    state.feedIssue.kind == InstagramIssueKind.CHALLENGE_REQUIRED
                                Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter, vertical = 8.dp)) {
                                    InstagramNoticeCard(
                                        title = when (state.feedIssue.kind) {
                                            InstagramIssueKind.AUTH_REQUIRED -> stringResource(R.string.instagram_session_expired_title)
                                            InstagramIssueKind.CHALLENGE_REQUIRED -> stringResource(R.string.instagram_verification_required_title)
                                            InstagramIssueKind.RATE_LIMITED -> stringResource(R.string.instagram_rate_limited_title)
                                            else -> stringResource(R.string.instagram_feed_load_error_title)
                                        },
                                        subtitle = state.feedIssue.message,
                                        actionLabel = if (needsAuth) stringResource(R.string.instagram_sign_in_web) else stringResource(R.string.instagram_retry),
                                        onAction = if (needsAuth) onReAuth else onRefresh,
                                        colors = colors
                                    )
                                }
                            }
                            1 -> {
                                InstagramFeedSkeleton(cardCount = 2)
                            }
                            2 -> {
                                val emptyHint = when (state.feedVariant) {
                                    InstagramFeedVariant.FOLLOWING -> stringResource(R.string.instagram_feed_following_empty_hint)
                                    InstagramFeedVariant.FAVORITES -> stringResource(R.string.instagram_feed_favorites_empty_hint)
                                    InstagramFeedVariant.HOME -> stringResource(R.string.instagram_feed_empty_hint)
                                }
                                Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter, vertical = 8.dp)) {
                                    InstagramNoticeCard(
                                        title = stringResource(R.string.instagram_feed_empty_title),
                                        subtitle = emptyHint,
                                        actionLabel = stringResource(R.string.instagram_common_refresh),
                                        onAction = onRefresh,
                                        colors = colors,
                                        useInstagramIcon = true
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }

            if (feedBodyState == 3) {
                items(
                    items = state.feedPosts,
                    key = { it.id },
                    contentType = { "feed_post" }
                ) { post ->
                    LaunchedEffect(post.id) {
                        onPostVisible(post.id)
                    }
                    InstagramPostCard(
                        post = post,
                        userAgent = state.session.userAgent,
                        colors = colors,
                        accent = accent,
                        blurCovers = blurCovers,
                        isTogglingBookmark = post.id in state.togglingSaveIds,
                        isInlineVideoActive = allowInlineVideo,
                        isMuted = isFeedMuted,
                        onToggleMute = { isFeedMuted = !isFeedMuted },
                        onOpenProfile = onOpenProfile,
                        onOpenMedia = onOpenPost,
                        onToggleBookmark = onToggleBookmark,
                        onUpgradeMedia = onUpgradeMedia,
                        hasUnseenStory = storyReelByUserId[post.owner.id]?.hasUnseen ?: post.owner.hasActiveStory,
                        autoPlayVideo = state.autoplayVideos && allowInlineVideo && post.id == activeAutoplayPostId,
                        onOpenStory = { p ->
                            onOpenUserStory(p.owner, storyReelByUserId[p.owner.id])
                        },
                        modifier = Modifier.animateItem(
                            fadeInSpec = AppMotion.DefaultFloatSpec,
                            placementSpec = AppMotion.DefaultIntOffsetSpec,
                            fadeOutSpec = AppMotion.DefaultFloatSpec
                        )
                    )
                }
            }

            if (state.isFeedLoadingMore) {
                item(key = "feed_loading_more", contentType = "footer") {
                    InstagramFeedSkeleton(cardCount = 1)
                }
            } else if (state.feedPosts.isNotEmpty() && state.feedIssue.kind != InstagramIssueKind.NONE) {
                item(key = "feed_pagination_error", contentType = "footer") {
                    val needsAuth = state.feedIssue.kind == InstagramIssueKind.AUTH_REQUIRED ||
                        state.feedIssue.kind == InstagramIssueKind.CHALLENGE_REQUIRED
                    Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter)) {
                        GroupedCard(
                            colors = colors,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = state.feedIssue.message.ifBlank { stringResource(R.string.instagram_load_more_error) },
                                    color = colors.textSecondary,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = if (needsAuth) onReAuth else onLoadMore,
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.buttonContainer,
                                        contentColor = colors.textPrimary
                                    ),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text(
                                        text = if (needsAuth) stringResource(R.string.instagram_sign_in_web) else stringResource(R.string.instagram_retry),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (state.feedPosts.isNotEmpty() && state.feedMoreAvailable) {
                item(key = "feed_load_more_footer", contentType = "footer") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Button(
                            onClick = onLoadMore,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.buttonContainer,
                                contentColor = colors.textPrimary
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("instagram_feed_load_more_button")
                        ) {
                            Text(
                                text = stringResource(R.string.instagram_load_more),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class InstagramSavedFilter(val labelRes: Int) {
    ALL(R.string.instagram_saved_filter_all),
    VIDEOS(R.string.instagram_saved_filter_videos),
    PHOTOS(R.string.instagram_saved_filter_photos),
    CAROUSELS(R.string.instagram_saved_filter_carousels)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstagramSavedTabContent(
    state: InstagramHubUiState,
    colors: SettingsColors,
    accent: Color,
    blurCovers: Boolean,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenPost: (InstagramPost) -> Unit,
    onReAuth: () -> Unit
) {
    val gridState = rememberLazyGridState()
    val pullState = rememberPullToRefreshState()
    var activeFilter by rememberSaveable { mutableStateOf(InstagramSavedFilter.ALL) }
    val selectedChipTextColor = remember(accent) {
        if (accent.luminance() > 0.55f) Color.Black else Color.White
    }

    val filteredSavedPosts = remember(state.savedPosts, activeFilter) {
        when (activeFilter) {
            InstagramSavedFilter.ALL -> state.savedPosts
            InstagramSavedFilter.VIDEOS -> state.savedPosts.filter { it.isVideo || it.isReel }
            InstagramSavedFilter.PHOTOS -> state.savedPosts.filter { !it.isCarousel && !it.isVideo && !it.isReel }
            InstagramSavedFilter.CAROUSELS -> state.savedPosts.filter { it.isCarousel }
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val total = gridState.layoutInfo.totalItemsCount
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 6
        }
    }
    LaunchedEffect(
        shouldLoadMore,
        state.savedMoreAvailable,
        state.isSavedLoadingMore,
        state.isSavedLoading,
        state.savedPosts.size,
        state.savedNextMaxId,
        state.savedIssue.kind
    ) {
        if (shouldLoadMore &&
            state.savedMoreAvailable &&
            !state.isSavedLoadingMore &&
            !state.isSavedLoading &&
            state.savedIssue.kind == InstagramIssueKind.NONE
        ) {
            onLoadMore()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (state.savedPosts.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = SettingsTokens.PageGutter, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                InstagramSavedFilter.entries.forEach { filter ->
                    val selected = activeFilter == filter
                    val pillBg by animateColorAsState(
                        targetValue = if (selected) accent else colors.cardContainer,
                        animationSpec = AppMotion.DefaultColorSpec,
                        label = "ig_saved_filter_bg_${filter.name}"
                    )
                    val pillFg by animateColorAsState(
                        targetValue = if (selected) selectedChipTextColor else colors.textPrimary,
                        animationSpec = AppMotion.DefaultColorSpec,
                        label = "ig_saved_filter_fg_${filter.name}"
                    )
                    Surface(
                        onClick = { activeFilter = filter },
                        shape = CircleShape,
                        color = pillBg,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("instagram_saved_filter_${filter.name.lowercase()}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Text(
                                text = stringResource(filter.labelRes),
                                color = pillFg,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        PullToRefreshBox(
            state = pullState,
            isRefreshing = state.isSavedLoading && state.savedPosts.isNotEmpty(),
            onRefresh = onRefresh,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = state.isSavedLoading && state.savedPosts.isNotEmpty(),
                    containerColor = colors.cardContainer,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val isRadialNavEnabled = com.example.ui.screens.LocalIsRadialNavEnabled.current
            val savedContentState = when {
                state.savedIssue.kind != InstagramIssueKind.NONE && state.savedPosts.isEmpty() -> 0
                state.isSavedLoading && state.savedPosts.isEmpty() -> 1
                state.savedPosts.isEmpty() -> 2
                else -> 3
            }
            val placeholderGridState = rememberLazyGridState()
            AnimatedContent(
                targetState = savedContentState,
                transitionSpec = {
                    (fadeIn(AppMotion.DefaultFloatSpec) +
                        slideInVertically(AppMotion.DefaultIntOffsetSpec) { 24 }) togetherWith
                        fadeOut(AppMotion.DefaultFloatSpec)
                },
                label = "instagram_saved_content_state",
                modifier = Modifier.fillMaxSize()
            ) { stateSlot ->
                LazyVerticalGrid(
                    state = if (stateSlot == 3) gridState else placeholderGridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(
                        start = 2.dp,
                        end = 2.dp,
                        top = 0.dp,
                        bottom = if (isRadialNavEnabled) 84.dp else 28.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (stateSlot == 3) {
                                Modifier.appElasticOverscroll(
                                    scrollableState = gridState,
                                    allowStartStretch = false,
                                    allowEndStretch = true
                                )
                            } else {
                                Modifier
                            }
                        )
                        .testTag("instagram_saved_list")
                ) {
                    when (stateSlot) {
                        0 -> {
                            item(key = "saved_issue", span = { GridItemSpan(maxLineSpan) }) {
                                val needsAuth = state.savedIssue.kind == InstagramIssueKind.AUTH_REQUIRED ||
                                    state.savedIssue.kind == InstagramIssueKind.CHALLENGE_REQUIRED
                                Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter, vertical = 14.dp)) {
                                    InstagramNoticeCard(
                                        title = when (state.savedIssue.kind) {
                                            InstagramIssueKind.AUTH_REQUIRED -> stringResource(R.string.instagram_session_expired_title)
                                            InstagramIssueKind.CHALLENGE_REQUIRED -> stringResource(R.string.instagram_verification_required_title)
                                            InstagramIssueKind.RATE_LIMITED -> stringResource(R.string.instagram_rate_limited_title)
                                            else -> stringResource(R.string.instagram_bookmarks_load_error_title)
                                        },
                                        subtitle = state.savedIssue.message,
                                        actionLabel = if (needsAuth) stringResource(R.string.instagram_sign_in_web) else stringResource(R.string.instagram_retry),
                                        onAction = if (needsAuth) onReAuth else onRefresh,
                                        colors = colors
                                    )
                                }
                            }
                        }
                        1 -> {
                            item(key = "saved_skeleton", span = { GridItemSpan(maxLineSpan) }) {
                                InstagramGridSkeleton(tileCount = 15)
                            }
                        }
                        2 -> {
                            item(key = "saved_empty", span = { GridItemSpan(maxLineSpan) }) {
                                Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter, vertical = 14.dp)) {
                                    InstagramNoticeCard(
                                        title = stringResource(R.string.instagram_saved_empty_title),
                                        subtitle = stringResource(R.string.instagram_saved_empty_hint),
                                        actionLabel = stringResource(R.string.instagram_common_refresh),
                                        onAction = onRefresh,
                                        colors = colors,
                                        useInstagramIcon = true
                                    )
                                }
                            }
                        }
                        else -> {
                            if (filteredSavedPosts.isEmpty()) {
                                item(key = "saved_filter_empty", span = { GridItemSpan(maxLineSpan) }) {
                                    Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter, vertical = 18.dp)) {
                                        InstagramNoticeCard(
                                            title = stringResource(R.string.instagram_saved_filter_empty_title),
                                            subtitle = stringResource(R.string.instagram_saved_filter_empty_hint),
                                            actionLabel = stringResource(R.string.instagram_saved_filter_all),
                                            onAction = { activeFilter = InstagramSavedFilter.ALL },
                                            colors = colors,
                                            useInstagramIcon = true
                                        )
                                    }
                                }
                            } else {
                                items(
                                    items = filteredSavedPosts,
                                    key = { it.id },
                                    contentType = { "saved_tile" }
                                ) { post ->
                                    InstagramGridTile(
                                        post = post,
                                        colors = colors,
                                        blurCovers = blurCovers,
                                        onClick = { onOpenPost(post) },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = AppMotion.DefaultFloatSpec,
                                            placementSpec = AppMotion.DefaultIntOffsetSpec,
                                            fadeOutSpec = AppMotion.DefaultFloatSpec
                                        )
                                    )
                                }
                            }

                        if (state.isSavedLoadingMore) {
                            item(key = "saved_loading_more", span = { GridItemSpan(maxLineSpan) }) {
                                InstagramGridLoadMoreSkeleton(tileCount = 3)
                            }
                        } else if (state.savedPosts.isNotEmpty() && state.savedIssue.kind != InstagramIssueKind.NONE) {
                            item(key = "saved_pagination_error", span = { GridItemSpan(maxLineSpan) }) {
                                val needsAuth = state.savedIssue.kind == InstagramIssueKind.AUTH_REQUIRED ||
                                    state.savedIssue.kind == InstagramIssueKind.CHALLENGE_REQUIRED
                                Box(modifier = Modifier.padding(horizontal = SettingsTokens.PageGutter, vertical = 8.dp)) {
                                    GroupedCard(
                                        colors = colors,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                text = state.savedIssue.message.ifBlank { stringResource(R.string.instagram_load_more_error) },
                                                color = colors.textSecondary,
                                                fontSize = 12.5.sp,
                                                lineHeight = 16.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Button(
                                                onClick = if (needsAuth) onReAuth else onLoadMore,
                                                shape = CircleShape,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = colors.buttonContainer,
                                                    contentColor = colors.textPrimary
                                                ),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("instagram_saved_retry_more_button")
                                            ) {
                                                Text(
                                                    text = if (needsAuth) stringResource(R.string.instagram_sign_in_web) else stringResource(R.string.instagram_retry),
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (state.savedPosts.isNotEmpty() && state.savedMoreAvailable) {
                            item(key = "saved_load_more_footer", span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Button(
                                        onClick = onLoadMore,
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.buttonContainer,
                                            contentColor = colors.textPrimary
                                        ),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("instagram_saved_load_more_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.instagram_load_more),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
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
}
}
