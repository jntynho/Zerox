package com.example.network

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.Locale

/**
 * OkHttp + Jsoup client for Chaturbate Women live streams (`https://chaturbate.com/female-cams/`).
 * - Strictly filters to Women (`gender == "f"`).
 * - Fetches ALL available HLS stream variants directly from the server's `.m3u8` master playlist
 *   without skipping or capping any quality.
 * - Prefers standard MPEG-TS `/playlist.m3u8` first for reliable ExoPlayer startup and audio/video
 *   sync, falling back cleanly to `playlist_sfm4s.m3u8` and `llhls.m3u8`, plus headless WebView
 *   resolution when Cloudflare/JS challenges block direct HTTP calls.
 */
object ChaturbateClient {
    const val BASE_URL = "https://chaturbate.com"
    const val FEMALE_CAMS_URL = "$BASE_URL/female-cams/"
    private const val ROOM_LIST_API = "$BASE_URL/api/ts/roomlist/room-list/"
    private const val CHAT_CONTEXT_API = "$BASE_URL/api/chatvideocontext/"
    private const val EDGE_HLS_AJAX = "$BASE_URL/get_edge_hls_url_ajax/"
    const val DEFAULT_PAGE_SIZE = 60
    const val VIEWERS_INITIAL_PAGE_SIZE = 90
    private const val STATUS_CHECK_CONCURRENCY = 6

    private val NON_PUBLIC_STATUSES = setOf(
        "offline", "private", "group", "away", "hidden", "banned", "deleted", "nonexistent"
    )

    private val FEMALE_GENDER_VALUES = setOf("f", "female", "woman", "women")

    private val client: OkHttpClient
        get() = NetworkClient.okHttpClient

    fun defaultHeaders(
        referer: String = FEMALE_CAMS_URL,
        targetUrl: String? = null
    ): Map<String, String> {
        val ua = NetworkClient.DEFAULT_BROWSER_UA
        val chromeMajor = Regex("""Chrome/(\d+)""").find(ua)?.groupValues?.getOrNull(1) ?: "128"
        val isAndroid = ua.contains("Android", ignoreCase = true)
        val targetHost = targetUrl?.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
        val originHost = BASE_URL.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
        val secFetchSite = when {
            targetHost != null && originHost != null && targetHost == originHost -> "same-origin"
            targetHost != null && originHost != null &&
                (targetHost.endsWith(".$originHost") || originHost.endsWith(".$targetHost")) -> "same-site"
            else -> "cross-site"
        }
        return mapOf(
            "User-Agent" to ua,
            "Accept" to "*/*",
            "Referer" to referer,
            "Origin" to BASE_URL,
            "Accept-Language" to "en-US,en;q=0.9",
            "Sec-Ch-Ua" to "\"Chromium\";v=\"$chromeMajor\", \"Not;A=Brand\";v=\"24\", \"Google Chrome\";v=\"$chromeMajor\"",
            "Sec-Ch-Ua-Mobile" to if (isAndroid) "?1" else "?0",
            "Sec-Ch-Ua-Platform" to if (isAndroid) "\"Android\"" else "\"Windows\"",
            "Sec-Fetch-Dest" to "empty",
            "Sec-Fetch-Mode" to "cors",
            "Sec-Fetch-Site" to secFetchSite
        )
    }

    private fun minimalProbeHeaders(): Map<String, String> = mapOf(
        "User-Agent" to NetworkClient.DEFAULT_BROWSER_UA,
        "Accept" to "*/*",
        "Accept-Language" to "en-US,en;q=0.9"
    )

    private data class ChatContextOutcome(
        val json: JSONObject? = null,
        val statusCode: Int = 0,
        val errorMessage: String? = null
    )

    private data class EdgeAjaxOutcome(
        val url: String = "",
        val roomStatus: String = "",
        val success: Boolean = false,
        val statusCode: Int = 0
    )

    private data class PlaylistProbeResult(
        val statusCode: Int,
        val body: String,
        val finalUrl: String = "",
        val headers: Map<String, String> = emptyMap(),
        val contentType: String = "application/vnd.apple.mpegurl",
        val errorMessage: String? = null
    ) {
        val isValidM3u8: Boolean
            get() = statusCode in 200..299 &&
                body.trimStart { it == '\uFEFF' || it.isWhitespace() }.startsWith("#EXTM3U")
    }

    private fun isPubliclyWatchable(roomStatus: String, hasHlsSource: Boolean): Boolean {
        if (!hasHlsSource) return false
        val normalized = roomStatus.trim().lowercase(Locale.US)
        return normalized !in NON_PUBLIC_STATUSES
    }

    private fun isFemaleGender(raw: String): Boolean {
        val normalized = raw.trim().lowercase(Locale.US)
        return normalized.isBlank() || normalized in FEMALE_GENDER_VALUES
    }

    /**
     * Fetches paginated live Women rooms only (`genders=f`).
     */
    suspend fun fetchFemaleRooms(
        offset: Int = 0,
        limit: Int = DEFAULT_PAGE_SIZE,
        sortMode: ChaturbateSortMode = ChaturbateSortMode.POPULAR,
        query: String = ""
    ): Result<ChaturbateRoomPage> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            val effectiveLimit = limit.coerceIn(12, 90)
            val apiResult = fetchRoomsViaApi(
                offset = offset.coerceAtLeast(0),
                limit = effectiveLimit,
                sortMode = sortMode,
                query = cleanQuery
            )
            if (apiResult != null && (apiResult.rooms.isNotEmpty() || offset > 0 || cleanQuery.isNotEmpty())) {
                return@runCatching apiResult
            }
            val pageNumber = (offset / effectiveLimit.coerceAtLeast(1)) + 1
            fetchRoomsViaHtmlFallback(page = pageNumber, query = cleanQuery, sortMode = sortMode)
        }
    }

    private fun fetchRoomsViaApi(
        offset: Int,
        limit: Int,
        sortMode: ChaturbateSortMode,
        query: String
    ): ChaturbateRoomPage? {
        val urlBuilder = ROOM_LIST_API.toHttpUrlOrNull()?.newBuilder() ?: return null
        urlBuilder.addQueryParameter("genders", "f")
        urlBuilder.addQueryParameter("limit", limit.toString())
        urlBuilder.addQueryParameter("offset", offset.toString())
        urlBuilder.addQueryParameter("enable_recommendations", "false")
        if (query.isNotBlank()) {
            urlBuilder.addQueryParameter("keywords", query)
        }
        when (sortMode) {
            ChaturbateSortMode.RANDOMIZED -> urlBuilder.addQueryParameter("random", "true")
            else -> Unit
        }
        val req = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", FEMALE_CAMS_URL)
            .header("X-Requested-With", "XMLHttpRequest")
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank() || !body.trimStart().startsWith("{")) return null
                val json = JSONObject(body)
                val roomsArr = json.optJSONArray("rooms") ?: JSONArray()
                val totalCount = json.optInt("total_count", roomsArr.length())
                val parsed = ArrayList<ChaturbateRoom>(roomsArr.length())
                for (i in 0 until roomsArr.length()) {
                    val obj = roomsArr.optJSONObject(i) ?: continue
                    val room = parseRoomJson(obj) ?: continue
                    if (room.gender.equals("f", ignoreCase = true)) {
                        parsed.add(room)
                    }
                }
                val sorted = if (query.isBlank() && sortMode == ChaturbateSortMode.VIEWERS) {
                    parsed.sortedByDescending { it.viewerCount }
                } else {
                    parsed
                }
                val nextOffset = offset + roomsArr.length()
                ChaturbateRoomPage(
                    rooms = sorted,
                    totalCount = totalCount,
                    hasMore = roomsArr.length() >= limit && (totalCount <= 0 || nextOffset < totalCount),
                    nextOffset = nextOffset
                )
            }
        }.getOrNull()
    }

    private fun parseRoomJson(obj: JSONObject): ChaturbateRoom? {
        val username = obj.optString("username").trim().ifBlank { return null }
        val genderRaw = obj.optString("gender").trim().lowercase(Locale.US).ifBlank { "f" }
        val normalizedGender = when (genderRaw) {
            "f", "female", "woman", "women" -> "f"
            else -> genderRaw
        }
        val rawImg = obj.optString("img").trim()
        val imageUrl = when {
            rawImg.startsWith("http://") || rawImg.startsWith("https://") -> rawImg
            rawImg.startsWith("//") -> "https:$rawImg"
            else -> "https://thumb.live.mmcdn.com/riw/$username.jpg"
        }
        val ageVal = obj.optInt("display_age", obj.optInt("age", -1)).takeIf { it in 18..99 }
        val tagsArr = obj.optJSONArray("tags")
        val tags = if (tagsArr != null) {
            buildList {
                for (j in 0 until tagsArr.length()) {
                    val t = tagsArr.optString(j).trim()
                    if (t.isNotEmpty()) add(t)
                }
            }
        } else {
            emptyList()
        }
        val subject = cleanHtmlText(obj.optString("subject"))
        val secondsOnline = obj.optLong("seconds_online", obj.optLong("uptime", 0L)).coerceAtLeast(0L)
        return ChaturbateRoom(
            username = username,
            displayName = obj.optString("display_name").trim().ifBlank { username },
            subject = subject,
            age = ageVal,
            gender = normalizedGender,
            location = obj.optString("location").trim(),
            country = obj.optString("country").trim().uppercase(Locale.US),
            viewerCount = obj.optInt("num_users", obj.optInt("viewers", 0)).coerceAtLeast(0),
            isHd = obj.optBoolean("is_hd", false) || obj.optString("resolution").contains("hd", ignoreCase = true),
            isNew = obj.optBoolean("is_new", false),
            currentShow = obj.optString("current_show").trim().ifBlank { "public" },
            imageUrl = imageUrl,
            tags = tags,
            spokenLanguages = obj.optString("spoken_languages").trim(),
            followersCount = obj.optInt("num_followers", -1).takeIf { it >= 0 },
            secondsOnline = secondsOnline,
            roomUrl = "$BASE_URL/$username/"
        )
    }

    private fun fetchRoomsViaHtmlFallback(
        page: Int,
        query: String,
        sortMode: ChaturbateSortMode
    ): ChaturbateRoomPage {
        val baseUrl = if (query.isNotBlank()) {
            "$BASE_URL/tag/${query.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "")}/f/?page=$page"
        } else {
            "$FEMALE_CAMS_URL?page=$page"
        }
        val req = Request.Builder()
            .url(baseUrl)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Referer", BASE_URL)
            .build()

        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Chaturbate returned HTTP ${resp.code}")
            }
            val html = resp.body?.string().orEmpty()
            val doc = Jsoup.parse(html, BASE_URL)
            val cards = doc.select("li.room_list_room, div.room_list_room, li.roomCard")
            val rooms = ArrayList<ChaturbateRoom>(cards.size)
            val seen = HashSet<String>()
            for (card in cards) {
                val genderEl = card.selectFirst(".age_gender_container .genderf, span.genderf, [data-gender=f]")
                val hasNonFemaleMarker = card.selectFirst(".genderm, .genderc, .genders") != null
                if (hasNonFemaleMarker && genderEl == null) continue

                val anchor = card.selectFirst("div.title a, a[data-room], a.room_title") ?: continue
                val username = anchor.attr("data-room").trim()
                    .ifBlank { anchor.attr("href").trim().trim('/') }
                    .substringBefore('/')
                    .trim()
                if (username.isBlank() || !seen.add(username.lowercase(Locale.US))) continue

                val imgEl = card.selectFirst("img")
                val imgUrl = imgEl?.absUrl("src").orEmpty()
                    .ifBlank { imgEl?.attr("data-src").orEmpty() }
                    .ifBlank { "https://thumb.live.mmcdn.com/riw/$username.jpg" }
                val age = card.selectFirst("span.age")?.text()?.trim()?.toIntOrNull()?.takeIf { it in 18..99 }
                val subject = card.selectFirst("ul.subject li, .subject")?.text()?.trim().orEmpty()
                val viewerText = card.selectFirst("span.viewers, li.cams")?.text().orEmpty()
                val viewerCount = Regex("(\\d[\\d,]*)").find(viewerText)?.groupValues?.get(1)
                    ?.replace(",", "")?.toIntOrNull() ?: 0
                val isHd = card.selectFirst(".thumbnail_label_c_hd, .hd_label") != null
                val isNew = card.selectFirst(".thumbnail_label_c_new") != null

                rooms.add(
                    ChaturbateRoom(
                        username = username,
                        displayName = username,
                        subject = subject,
                        age = age,
                        gender = "f",
                        viewerCount = viewerCount,
                        isHd = isHd,
                        isNew = isNew,
                        imageUrl = imgUrl,
                        roomUrl = "$BASE_URL/$username/"
                    )
                )
            }
            val sorted = when {
                query.isNotBlank() -> rooms
                sortMode == ChaturbateSortMode.VIEWERS -> rooms.sortedByDescending { it.viewerCount }
                sortMode == ChaturbateSortMode.RANDOMIZED -> rooms.shuffled()
                else -> rooms
            }
            val hasMore = doc.selectFirst("a.next.endless_page_link, a.next") != null
            ChaturbateRoomPage(
                rooms = sorted,
                totalCount = sorted.size,
                hasMore = hasMore,
                nextOffset = page * DEFAULT_PAGE_SIZE
            )
        }
    }

    /**
     * Checks live status for ALL followed usernames using bounded parallel requests.
     * Reports network failures separately so callers never falsely flip live creators to offline.
     */
    suspend fun fetchLiveStatus(usernames: List<String>): ChaturbateLiveStatusResult =
        withContext(Dispatchers.IO) {
            val clean = usernames.map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }.distinct()
            if (clean.isEmpty()) return@withContext ChaturbateLiveStatusResult(emptyMap(), emptySet())

            val semaphore = Semaphore(STATUS_CHECK_CONCURRENCY)
            val outcomes = coroutineScope {
                clean.map { username ->
                    async {
                        semaphore.withPermit {
                            val ctxResult = fetchChatVideoContextResult(username)
                            username to ctxResult
                        }
                    }
                }.awaitAll()
            }

            val liveRooms = LinkedHashMap<String, ChaturbateRoom>()
            val failed = LinkedHashSet<String>()
            for ((username, ctxResult) in outcomes) {
                val ctx = ctxResult.getOrElse {
                    failed.add(username)
                    continue
                } ?: continue
                val status = ctx.optString("room_status").trim().lowercase(Locale.US)
                val hasHls = ctx.optString("hls_source").isNotBlank()
                if (isPubliclyWatchable(status, hasHls)) {
                    val viewerCount = ctx.optInt("num_viewers", ctx.optInt("num_users", 0)).coerceAtLeast(0)
                    val subject = cleanHtmlText(ctx.optString("room_title"))
                    liveRooms[username] = ChaturbateRoom(
                        username = username,
                        displayName = ctx.optString("broadcaster_username").trim().ifBlank { username },
                        subject = subject,
                        gender = "f",
                        viewerCount = viewerCount,
                        isHd = true,
                        currentShow = status.ifBlank { "public" },
                        imageUrl = "https://thumb.live.mmcdn.com/riw/$username.jpg",
                        followersCount = ctx.optInt("num_followers", -1).takeIf { it >= 0 },
                        secondsOnline = ctx.optLong("seconds_online", ctx.optLong("uptime", 0L)).coerceAtLeast(0L),
                        roomUrl = "$BASE_URL/$username/"
                    )
                }
            }
            ChaturbateLiveStatusResult(liveRooms = liveRooms, failedUsernames = failed)
        }

    /**
     * Performs a single direct handle lookup via `/api/chatvideocontext/{slug}/` (works for live & offline).
     * Respects Women-only filtering when the API includes a broadcaster gender field.
     */
    suspend fun lookupCreatorByHandle(query: String): ChaturbateCreatorSearchResult? =
        withContext(Dispatchers.IO) {
            val raw = query.trim().removePrefix("@").trim().lowercase(Locale.US)
            val slugCandidate = raw.replace(Regex("[^a-z0-9_]"), "")
            if (slugCandidate.length !in 2..32) return@withContext null

            val ctx = fetchChatVideoContext(slugCandidate) ?: return@withContext null
            val roomStatus = ctx.optString("room_status").trim().lowercase(Locale.US)
            val resolvedUsername = ctx.optString("broadcaster_username").trim().ifBlank { slugCandidate }
            val hasError = ctx.optString("error").isNotBlank() ||
                roomStatus == "nonexistent" ||
                roomStatus == "banned" ||
                roomStatus == "deleted"
            if (hasError || resolvedUsername.isBlank()) return@withContext null

            val ctxGender = ctx.optString("broadcaster_gender")
                .ifBlank { ctx.optString("gender") }
                .trim()
                .lowercase(Locale.US)
            if (!isFemaleGender(ctxGender)) return@withContext null

            val hasHls = ctx.optString("hls_source").isNotBlank()
            val isOnline = isPubliclyWatchable(roomStatus, hasHls)
            val viewerCount = ctx.optInt("num_viewers", ctx.optInt("num_users", 0)).coerceAtLeast(0)
            ChaturbateCreatorSearchResult(
                username = resolvedUsername,
                displayName = resolvedUsername,
                gender = "f",
                isOnline = isOnline,
                viewerCount = if (isOnline) viewerCount else 0,
                secondsOnline = if (isOnline) ctx.optLong("seconds_online", ctx.optLong("uptime", 0L)).coerceAtLeast(0L) else 0L,
                followersCount = ctx.optInt("num_followers", -1).takeIf { it >= 0 },
                currentShow = roomStatus.ifBlank { if (isOnline) "public" else "offline" },
                imageUrl = "https://thumb.live.mmcdn.com/riw/$resolvedUsername.jpg",
                roomUrl = "$BASE_URL/$resolvedUsername/"
            )
        }

    /**
     * Merges a single direct lookup result with matching live Women rooms and locally followed creators
     * strictly in memory (zero extra network requests).
     */
    fun mergeCreatorResults(
        query: String,
        directResult: ChaturbateCreatorSearchResult?,
        matchingLiveRooms: List<ChaturbateRoom>,
        localFollowedUsernames: Set<String>
    ): List<ChaturbateCreatorSearchResult> {
        val raw = query.trim().removePrefix("@").trim()
        if (raw.isBlank()) return emptyList()
        val lower = raw.lowercase(Locale.US)
        val slugCandidate = lower.replace(Regex("[^a-z0-9_]"), "")
        val merged = LinkedHashMap<String, ChaturbateCreatorSearchResult>()

        if (directResult != null && isFemaleGender(directResult.gender)) {
            merged[directResult.username.lowercase(Locale.US)] = directResult
        }

        matchingLiveRooms
            .filter { room ->
                room.gender.equals("f", ignoreCase = true) && (
                    room.username.lowercase(Locale.US).contains(lower) ||
                        room.displayName.lowercase(Locale.US).contains(lower) ||
                        room.subject.lowercase(Locale.US).contains(lower) ||
                        room.tags.any { it.lowercase(Locale.US).contains(lower) }
                    )
            }
            .forEach { room ->
                val key = room.username.lowercase(Locale.US)
                merged[key] = ChaturbateCreatorSearchResult(
                    username = room.username,
                    displayName = room.displayName.ifBlank { room.username },
                    gender = "f",
                    isOnline = true,
                    viewerCount = room.viewerCount,
                    secondsOnline = room.secondsOnline,
                    followersCount = room.followersCount,
                    currentShow = room.currentShow.ifBlank { "public" },
                    imageUrl = room.imageUrl,
                    roomUrl = room.roomUrl
                )
            }

        localFollowedUsernames
            .filter { it.lowercase(Locale.US).contains(lower) }
            .forEach { uname ->
                val key = uname.lowercase(Locale.US)
                if (!merged.containsKey(key)) {
                    merged[key] = ChaturbateCreatorSearchResult(
                        username = uname,
                        displayName = uname,
                        gender = "f",
                        isOnline = false,
                        currentShow = "offline",
                        imageUrl = "https://thumb.live.mmcdn.com/riw/$uname.jpg",
                        roomUrl = "$BASE_URL/$uname/"
                    )
                }
            }

        return merged.values.sortedWith(
            compareByDescending<ChaturbateCreatorSearchResult> { it.username.equals(slugCandidate, ignoreCase = true) }
                .thenByDescending { it.isOnline }
                .thenByDescending { it.username.lowercase(Locale.US).startsWith(lower) }
                .thenByDescending { it.viewerCount }
        ).take(20)
    }

    /**
     * Resolves a room's live HLS master playlist and parses **every single quality variant**
     * without exception. Skips chat/push auth and unnecessary HTML fetches.
     */
    suspend fun fetchRoomDetails(
        room: ChaturbateRoom,
        context: Context? = null
    ): Result<ChaturbateRoomDetails> =
        withContext(Dispatchers.IO) {
            runCatching {
                val username = room.username.trim()
                val roomUrl = "$BASE_URL/$username/"
                val roomHeaders = defaultHeaders(referer = roomUrl)
                val rootHeaders = defaultHeaders(referer = "$BASE_URL/")
                val plainHeaders = minimalProbeHeaders()
                val rawPlainHeaders = plainHeaders + (com.example.ui.components.OkHttpMediaDataSource.HEADER_RAW_HEADERS to "1")

                val ctxOutcome = fetchChatVideoContextOutcome(username)
                val ctx = ctxOutcome.json
                var htmlDossier: JSONObject? = null
                var fetchedDossier = false

                val ctxHls = unescapeJsonUrl(ctx?.optString("hls_source").orEmpty())
                val rawCandidates = linkedSetOf<String>()
                if (ctxHls.isNotBlank()) rawCandidates.add(ctxHls)

                var resolvedMasterUrl = ""
                var winningHeaders = roomHeaders
                var variants: List<ChaturbateQualityVariant> = emptyList()
                val attemptedUrls = linkedSetOf<String>()
                val allExpandedCandidates = linkedSetOf<String>()
                val rejectedUrls = linkedSetOf<String>()
                var ajaxOutcome: EdgeAjaxOutcome? = null
                var lastProbeStatus = 0
                var lastProbeError: String? = null

                suspend fun tryResolveFrom(baseUrls: Collection<String>): Boolean {
                    val toProbe = baseUrls
                        .flatMap { buildPlaylistCandidates(it) }
                        .distinct()
                        .filter { candidate ->
                            allExpandedCandidates.add(candidate)
                            attemptedUrls.add(candidate)
                        }
                    if (toProbe.isEmpty()) return false

                    // Probe candidate URLs in parallel (bounded by mediaProbeClient 6s/7s timeouts)
                    // so dead/blocked edge hosts fail quickly instead of stalling startup sequentially.
                    val primaryProbes = coroutineScope {
                        toProbe.map { candidate ->
                            val hdrs = defaultHeaders(referer = roomUrl, targetUrl = candidate)
                            async {
                                candidate to probeMasterPlaylist(candidate, hdrs, useMinimalHeaders = false)
                            }
                        }.awaitAll()
                    }

                    // Prefer exact candidate order (/playlist.m3u8 first, then sfm4s, llhls; or exact signed URL)
                    for ((candidate, probe) in primaryProbes) {
                        if (probe.isValidM3u8) {
                            val effectiveUrl = probe.finalUrl.ifBlank { candidate }
                            val absolutizedMaster = absolutizeM3u8Uris(effectiveUrl, probe.body)
                            val parsed = parseHlsMasterPlaylist(effectiveUrl, absolutizedMaster)
                            if (parsed.isNotEmpty()) {
                                com.example.ui.components.ChaturbateMasterPlaylistCache.put(
                                    requestUrl = candidate,
                                    effectiveUri = effectiveUrl,
                                    playlistText = absolutizedMaster,
                                    contentType = probe.contentType
                                )
                                resolvedMasterUrl = effectiveUrl
                                winningHeaders = probe.headers.ifEmpty { roomHeaders }
                                variants = parsed
                                return true
                            }
                        } else {
                            if (probe.statusCode in listOf(401, 403, 404, 410)) {
                                rejectedUrls.add(candidate)
                            }
                            if (probe.statusCode > 0) lastProbeStatus = probe.statusCode
                            if (!probe.errorMessage.isNullOrBlank()) lastProbeError = probe.errorMessage
                        }
                    }

                    // Retry 401/403 candidates with root Referer, then truly minimal headers (no Referer/Origin/Sec-*)
                    val authRejected = primaryProbes
                        .filter { it.second.statusCode == 403 || it.second.statusCode == 401 }
                        .map { it.first }

                    if (authRejected.isNotEmpty()) {
                        val rootProbes = coroutineScope {
                            authRejected.map { candidate ->
                                val hdrs = defaultHeaders(referer = "$BASE_URL/", targetUrl = candidate)
                                async { candidate to probeMasterPlaylist(candidate, hdrs, useMinimalHeaders = false) }
                            }.awaitAll()
                        }
                        for ((candidate, probe) in rootProbes) {
                            if (probe.isValidM3u8) {
                                val effectiveUrl = probe.finalUrl.ifBlank { candidate }
                                val absolutizedMaster = absolutizeM3u8Uris(effectiveUrl, probe.body)
                                val parsed = parseHlsMasterPlaylist(effectiveUrl, absolutizedMaster)
                                if (parsed.isNotEmpty()) {
                                    com.example.ui.components.ChaturbateMasterPlaylistCache.put(
                                        requestUrl = candidate,
                                        effectiveUri = effectiveUrl,
                                        playlistText = absolutizedMaster,
                                        contentType = probe.contentType
                                    )
                                    rejectedUrls.remove(candidate)
                                    resolvedMasterUrl = effectiveUrl
                                    winningHeaders = probe.headers.ifEmpty { rootHeaders }
                                    variants = parsed
                                    return true
                                }
                            } else {
                                if (probe.statusCode in listOf(401, 403, 404, 410)) {
                                    rejectedUrls.add(candidate)
                                }
                                if (probe.statusCode > 0) {
                                    lastProbeStatus = probe.statusCode
                                }
                            }
                        }

                        val stillRejected = rootProbes
                            .filter { it.second.statusCode == 403 || it.second.statusCode == 401 }
                            .map { it.first }
                        if (stillRejected.isNotEmpty()) {
                            val minimalProbes = coroutineScope {
                                stillRejected.map { candidate ->
                                    async { candidate to probeMasterPlaylist(candidate, plainHeaders, useMinimalHeaders = true) }
                                }.awaitAll()
                            }
                            for ((candidate, probe) in minimalProbes) {
                                if (probe.isValidM3u8) {
                                    val effectiveUrl = probe.finalUrl.ifBlank { candidate }
                                    val absolutizedMaster = absolutizeM3u8Uris(effectiveUrl, probe.body)
                                    val parsed = parseHlsMasterPlaylist(effectiveUrl, absolutizedMaster)
                                    if (parsed.isNotEmpty()) {
                                        com.example.ui.components.ChaturbateMasterPlaylistCache.put(
                                            requestUrl = candidate,
                                            effectiveUri = effectiveUrl,
                                            playlistText = absolutizedMaster,
                                            contentType = probe.contentType
                                        )
                                        rejectedUrls.remove(candidate)
                                        resolvedMasterUrl = effectiveUrl
                                        winningHeaders = rawPlainHeaders
                                        variants = parsed
                                        return true
                                    }
                                } else {
                                    if (probe.statusCode in listOf(401, 403, 404, 410)) {
                                        rejectedUrls.add(candidate)
                                    }
                                    if (probe.statusCode > 0) {
                                        lastProbeStatus = probe.statusCode
                                    }
                                }
                            }
                        }
                    }

                    return false
                }

                // 1. Try chatvideocontext HLS first (fastest path when unblocked)
                var resolved = if (rawCandidates.isNotEmpty()) {
                    tryResolveFrom(rawCandidates)
                } else false

                // 1b. Fast AJAX path when csrftoken cookie is already warm (skips 200KB age-gate HTML fetch)
                if (!resolved) {
                    val roomStatusHint = ctx?.optString("room_status").orEmpty().lowercase(Locale.US)
                    val warmCsrf = extractCsrfToken(roomUrl)
                    if (roomStatusHint !in NON_PUBLIC_STATUSES && !warmCsrf.isNullOrBlank()) {
                        val fastAjax = fetchEdgeHlsUrlAjaxOutcome(username, roomUrl, warmCsrf)
                        ajaxOutcome = fastAjax
                        val fastUrl = unescapeJsonUrl(fastAjax.url)
                        if (fastUrl.isNotBlank() && rawCandidates.add(fastUrl)) {
                            resolved = tryResolveFrom(listOf(fastUrl))
                        }
                    }
                }

                // 2. Fetch room HTML dossier (provides hls_source when available AND refreshes csrftoken cookie)
                if (!resolved) {
                    val currentStatusHint = ctx?.optString("room_status").orEmpty()
                        .ifBlank { ajaxOutcome?.roomStatus.orEmpty() }
                        .lowercase(Locale.US)
                    if (currentStatusHint !in NON_PUBLIC_STATUSES) {
                        fetchedDossier = true
                        htmlDossier = fetchInitialRoomDossier(roomUrl)
                        val dossierHls = unescapeJsonUrl(htmlDossier?.optString("hls_source").orEmpty())
                        if (dossierHls.isNotBlank() && rawCandidates.add(dossierHls)) {
                            resolved = tryResolveFrom(listOf(dossierHls))
                        }
                    }
                }

                // 3. Fallback: POST /get_edge_hls_url_ajax/ using freshly populated csrftoken cookie
                if (!resolved) {
                    val roomStatusHint = ctx?.optString("room_status").orEmpty()
                        .ifBlank { htmlDossier?.optString("room_status").orEmpty() }
                        .ifBlank { ajaxOutcome?.roomStatus.orEmpty() }
                        .lowercase(Locale.US)
                    val knownOfflineOrPrivate = roomStatusHint in NON_PUBLIC_STATUSES
                    if (!knownOfflineOrPrivate) {
                        if (!fetchedDossier && extractCsrfToken(roomUrl).isNullOrBlank()) {
                            fetchedDossier = true
                            htmlDossier = fetchInitialRoomDossier(roomUrl)
                        }
                        val csrfToken = extractCsrfToken(roomUrl)
                            ?: htmlDossier?.optString("_csrf_token")?.takeIf { it.isNotBlank() }
                        val freshAjax = fetchEdgeHlsUrlAjaxOutcome(username, roomUrl, csrfToken)
                        ajaxOutcome = freshAjax
                        val freshAjaxUrl = unescapeJsonUrl(freshAjax.url)
                        if (freshAjaxUrl.isNotBlank()) {
                            rawCandidates.add(freshAjaxUrl)
                            resolved = tryResolveFrom(listOf(freshAjaxUrl))
                        }
                    }
                }

                // 4. Last-resort Cloudflare / JS challenge fallback via headless WebView when HTTP paths fail
                if (!resolved && context != null) {
                    val roomStatusHint = ctx?.optString("room_status").orEmpty()
                        .ifBlank { htmlDossier?.optString("room_status").orEmpty() }
                        .ifBlank { ajaxOutcome?.roomStatus.orEmpty() }
                        .lowercase(Locale.US)
                    val knownOfflineOrPrivate = roomStatusHint in NON_PUBLIC_STATUSES
                    if (!knownOfflineOrPrivate) {
                        val webFallback = fetchRoomViaWebViewFallback(context, roomUrl)
                        if (webFallback != null) {
                            if (htmlDossier == null && webFallback.dossierJson != null) {
                                htmlDossier = webFallback.dossierJson
                            }
                            val wvCandidates = listOfNotNull(
                                webFallback.interceptedM3u8Url.takeIf { it.isNotBlank() },
                                unescapeJsonUrl(webFallback.dossierJson?.optString("hls_source").orEmpty()).takeIf { it.isNotBlank() }
                            ).distinct()
                            val newCandidates = wvCandidates.filter { rawCandidates.add(it) }
                            if (newCandidates.isNotEmpty()) {
                                resolved = tryResolveFrom(newCandidates)
                            } else if (wvCandidates.isNotEmpty()) {
                                attemptedUrls.clear()
                                resolved = tryResolveFrom(wvCandidates)
                            }
                        }
                        // If WebView populated fresh Cloudflare/CSRF cookies (e.g. age-gate page),
                        // retry get_edge_hls_url_ajax with the newly synced cookies.
                        if (!resolved) {
                            val syncedCsrf = extractCsrfToken(roomUrl)
                            if (!syncedCsrf.isNullOrBlank()) {
                                val postWvAjax = fetchEdgeHlsUrlAjaxOutcome(username, roomUrl, syncedCsrf)
                                ajaxOutcome = postWvAjax
                                val postWvUrl = unescapeJsonUrl(postWvAjax.url)
                                if (postWvUrl.isNotBlank()) {
                                    rawCandidates.add(postWvUrl)
                                    resolved = tryResolveFrom(listOf(postWvUrl))
                                }
                            }
                        }
                    }
                }

                val roomStatus = ctx?.optString("room_status").orEmpty()
                    .ifBlank { htmlDossier?.optString("room_status").orEmpty() }
                    .ifBlank { ajaxOutcome?.roomStatus.orEmpty() }
                    .ifBlank { if (resolved || rawCandidates.isNotEmpty()) "public" else "offline" }
                    .lowercase(Locale.US)
                val isOnline = isPubliclyWatchable(roomStatus, resolved || rawCandidates.isNotEmpty())

                // Distinguish blocked/rate-limited API responses from genuinely offline rooms
                if (!resolved && isOnline) {
                    val reason = when (lastProbeStatus) {
                        401, 403 -> "Stream access denied (HTTP $lastProbeStatus)"
                        404, 410 -> "Stream playlist expired or unavailable (HTTP $lastProbeStatus)"
                        429 -> "Rate limited by stream server (HTTP 429)"
                        in 500..599 -> "Stream server error (HTTP $lastProbeStatus)"
                        else -> lastProbeError?.takeIf { it.isNotBlank() }
                            ?: "Could not reach live HLS playlist"
                    }
                    throw IllegalStateException(reason)
                }

                if (!resolved && ctx == null && htmlDossier == null && ajaxOutcome?.statusCode in listOf(0, 403, 429) && ctxOutcome.statusCode in listOf(403, 429) && roomStatus !in NON_PUBLIC_STATUSES) {
                    throw IllegalStateException("Chaturbate temporarily blocked the request (HTTP ${ctxOutcome.statusCode})")
                }

                val topic = cleanHtmlText(
                    ctx?.optString("room_title").orEmpty()
                        .ifBlank { htmlDossier?.optString("room_title").orEmpty() }
                        .ifBlank { room.subject }
                )
                val viewerCount = ctx?.optInt("num_viewers", -1)?.takeIf { it >= 0 }
                    ?: ctx?.optInt("num_users", -1)?.takeIf { it >= 0 }
                    ?: room.viewerCount

                val fallbackUrls = allExpandedCandidates
                    .filter { it.isNotBlank() && it != resolvedMasterUrl && it !in rejectedUrls }
                    .let { others ->
                        val standard = others.filter { it.contains("playlist.m3u8", ignoreCase = true) }
                        val rest = others.filterNot { it.contains("playlist.m3u8", ignoreCase = true) }
                        (standard + rest).distinct()
                    }

                val updatedRoom = room.copy(
                    subject = topic,
                    viewerCount = viewerCount,
                    currentShow = roomStatus,
                    followersCount = ctx?.optInt("num_followers", -1)?.takeIf { it >= 0 } ?: room.followersCount
                )

                ChaturbateRoomDetails(
                    room = updatedRoom,
                    isOnline = isOnline,
                    currentShow = roomStatus,
                    topic = topic,
                    viewerCount = viewerCount,
                    hlsMasterUrl = resolvedMasterUrl,
                    variants = variants,
                    headers = winningHeaders,
                    fallbackStreamUrls = fallbackUrls
                )
            }
        }

    private fun fetchChatVideoContext(username: String): JSONObject? =
        fetchChatVideoContextOutcome(username).json

    private fun fetchChatVideoContextResult(username: String): Result<JSONObject?> {
        val outcome = fetchChatVideoContextOutcome(username)
        return when {
            outcome.json != null -> Result.success(outcome.json)
            outcome.statusCode == 404 || outcome.statusCode == 410 -> Result.success(null)
            outcome.statusCode in 200..299 -> Result.success(null)
            else -> Result.failure(IllegalStateException(outcome.errorMessage ?: "HTTP ${outcome.statusCode}"))
        }
    }

    private fun fetchChatVideoContextOutcome(username: String): ChatContextOutcome {
        return try {
            val req = Request.Builder()
                .url("$CHAT_CONTEXT_API$username/")
                .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", "$BASE_URL/$username/")
                .header("X-Requested-With", "XMLHttpRequest")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use ChatContextOutcome(
                        json = null,
                        statusCode = resp.code,
                        errorMessage = "HTTP ${resp.code}"
                    )
                }
                val body = resp.body?.string().orEmpty()
                val json = if (body.trimStart().startsWith("{")) runCatching { JSONObject(body) }.getOrNull() else null
                ChatContextOutcome(json = json, statusCode = resp.code)
            }
        } catch (e: Exception) {
            ChatContextOutcome(json = null, statusCode = -1, errorMessage = e.message)
        }
    }

    private fun fetchInitialRoomDossier(roomUrl: String): JSONObject? {
        val req = Request.Builder()
            .url(roomUrl)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Referer", FEMALE_CAMS_URL)
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val html = resp.body?.string().orEmpty()
                val rawJsonLiteral = extractInitialRoomDossierJson(html)
                val json = if (!rawJsonLiteral.isNullOrBlank()) {
                    runCatching { JSONObject(rawJsonLiteral) }.getOrNull()
                } else {
                    null
                }
                val csrfInput = Regex("""name\s*=\s*["']csrfmiddlewaretoken["'][^>]*value\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)
                if (json != null) {
                    if (!csrfInput.isNullOrBlank() && json.optString("_csrf_token").isBlank()) {
                        json.put("_csrf_token", csrfInput)
                    }
                    return json
                }
                // Fallback direct scan if initialRoomDossier JS layout changed
                val hlsMatch = Regex("""\\?["']hls_source\\?["']\s*:\s*\\?["']([^"'\\]+(?:\\.[^"'\\]+)*)\\?["']""").find(html)?.groupValues?.getOrNull(1)
                    ?: Regex("""((?:https?:)?(?:\\/|/){2}[^"'\s<>\\{}]+\.m3u8(?:[^"'\s<>\\]*))""", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.getOrNull(1)
                val statusMatch = Regex("""\\?["']room_status\\?["']\s*:\s*\\?["']([^"'\\]+)\\?["']""").find(html)?.groupValues?.getOrNull(1)
                if (!hlsMatch.isNullOrBlank() || !statusMatch.isNullOrBlank() || !csrfInput.isNullOrBlank()) {
                    JSONObject().apply {
                        if (!hlsMatch.isNullOrBlank()) put("hls_source", hlsMatch)
                        if (!statusMatch.isNullOrBlank()) put("room_status", statusMatch)
                        if (!csrfInput.isNullOrBlank()) put("_csrf_token", csrfInput)
                    }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    /**
     * Safely extracts `window.initialRoomDossier` whether embedded as:
     * - a double-quoted JS string literal containing `\"` escapes
     * - a single-quoted JS string literal containing `\'` escapes
     * - `JSON.parse("...")` / `JSON.parse('...')`
     * - a raw JS JSON object literal
     */
    private fun extractInitialRoomDossierJson(html: String): String? {
        val markerMatch = Regex("""initialRoomDossier\s*=\s*(?:JSON\.parse\s*\(\s*)?""").find(html)
            ?: return null
        var idx = markerMatch.range.last + 1
        while (idx < html.length && html[idx].isWhitespace()) idx++
        if (idx >= html.length) return null

        val first = html[idx]
        if (first == '"' || first == '\'') {
            val quote = first
            val sb = StringBuilder()
            idx++
            while (idx < html.length) {
                val ch = html[idx]
                if (ch == '\\' && idx + 1 < html.length) {
                    sb.append(ch)
                    sb.append(html[idx + 1])
                    idx += 2
                    continue
                }
                if (ch == quote) break
                sb.append(ch)
                idx++
            }
            val unescaped = decodeUnicodeEscapes(sb.toString()).trim()
            return unescaped.takeIf { it.startsWith("{") }
        } else if (first == '{') {
            var depth = 0
            var inStr = false
            var strQuote = '"'
            val start = idx
            while (idx < html.length) {
                val ch = html[idx]
                if (inStr) {
                    if (ch == '\\' && idx + 1 < html.length) {
                        idx += 2
                        continue
                    }
                    if (ch == strQuote) inStr = false
                } else {
                    when (ch) {
                        '"', '\'' -> { inStr = true; strQuote = ch }
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                return html.substring(start, idx + 1)
                            }
                        }
                    }
                }
                idx++
            }
        }
        return null
    }

    private fun extractCsrfToken(roomUrl: String): String? {
        val cookies = NetworkClient.getCookiesSnapshot(roomUrl)
        return cookies["csrftoken"]?.takeIf { it.isNotBlank() }
    }

    private fun fetchEdgeHlsUrlAjaxOutcome(
        username: String,
        roomUrl: String,
        csrfToken: String?
    ): EdgeAjaxOutcome {
        val formBody = FormBody.Builder()
            .add("room_slug", username)
            .add("bandwidth", "high")
            .build()
        val reqBuilder = Request.Builder()
            .url(EDGE_HLS_AJAX)
            .post(formBody)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", roomUrl)
            .header("Origin", BASE_URL)
            .header("X-Requested-With", "XMLHttpRequest")
        if (!csrfToken.isNullOrBlank()) {
            reqBuilder.header("X-CSRFToken", csrfToken)
        }
        return runCatching {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val status = resp.code
                if (!resp.isSuccessful) return EdgeAjaxOutcome(statusCode = status)
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return EdgeAjaxOutcome(statusCode = status)
                val json = JSONObject(body)
                EdgeAjaxOutcome(
                    url = json.optString("url").trim(),
                    roomStatus = json.optString("room_status").trim(),
                    success = json.optBoolean("success", false),
                    statusCode = status
                )
            }
        }.getOrElse { EdgeAjaxOutcome() }
    }

    internal fun buildPlaylistCandidates(rawUrl: String): List<String> {
        val clean = unescapeJsonUrl(rawUrl)
        if (clean.isBlank()) return emptyList()
        val querySuffix = if (clean.contains("?")) "?${clean.substringAfter("?")}" else ""
        val basePart = clean.substringBefore("?")
        val lower = basePart.lowercase(Locale.US)

        // New /v1/edge/streams/... endpoints bind an encrypted single-use JWE `token=` strictly
        // to the returned playlist filename (e.g. llhls.m3u8); rewriting to playlist.m3u8 yields
        // HTTP 403 `w3: playlist_unexpected`. Preserve exact signed URLs untouched.
        if (lower.contains("/v1/edge/streams/")) {
            return listOf(clean)
        }

        // Legacy /live-hls/ endpoints: prioritize standard MPEG-TS /playlist.m3u8 first (muxed A/V,
        // no LL-HLS blocking reload stalls), then sfm4s CMAF, then llhls.
        val preferredOrder = listOf("/playlist.m3u8", "/playlist_sfm4s.m3u8", "/llhls.m3u8")
        val matchedSuffix = preferredOrder.firstOrNull { lower.endsWith(it) }
            ?: preferredOrder.firstOrNull { lower.contains(it) }

        if (matchedSuffix == null) {
            return listOf(clean)
        }

        val endsWithMatch = lower.endsWith(matchedSuffix)
        val suffixRegex = Regex(Regex.escape(matchedSuffix), RegexOption.IGNORE_CASE)
        val list = linkedSetOf<String>()
        for (alt in preferredOrder) {
            if (alt.equals(matchedSuffix, ignoreCase = true)) {
                list.add(clean)
            } else {
                val replacedBase = if (endsWithMatch) {
                    basePart.dropLast(matchedSuffix.length) + alt
                } else {
                    basePart.replace(suffixRegex, alt)
                }
                list.add(replacedBase + querySuffix)
            }
        }
        return list.toList()
    }

    private fun probeMasterPlaylist(
        masterUrl: String,
        headers: Map<String, String>,
        useMinimalHeaders: Boolean = false
    ): PlaylistProbeResult {
        val effectiveHeaders = if (useMinimalHeaders) {
            headers
        } else {
            com.example.ui.components.OkHttpMediaDataSource.buildEffectiveHeaders(
                requestUrl = masterUrl,
                userAgent = NetworkClient.DEFAULT_BROWSER_UA,
                defaultHeaders = headers
            )
        }
        val reqBuilder = Request.Builder().url(masterUrl)
        effectiveHeaders.forEach { (k, v) ->
            if (!k.equals(com.example.ui.components.OkHttpMediaDataSource.HEADER_RAW_HEADERS, ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        return try {
            NetworkClient.mediaProbeClient.newCall(reqBuilder.build()).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                val contentType = resp.header("Content-Type")?.takeIf { it.isNotBlank() }
                    ?: "application/vnd.apple.mpegurl"
                val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                PlaylistProbeResult(
                    statusCode = resp.code,
                    body = body,
                    finalUrl = finalUrl,
                    headers = effectiveHeaders,
                    contentType = contentType
                )
            }
        } catch (e: Exception) {
            PlaylistProbeResult(
                statusCode = -1,
                body = "",
                finalUrl = masterUrl,
                headers = effectiveHeaders,
                errorMessage = e.message
            )
        }
    }

    internal fun absolutizeM3u8Uris(baseUrl: String, playlistText: String): String {
        val cleanText = playlistText.trimStart { it == '\uFEFF' || it.isWhitespace() }
        val baseHttpUrl = baseUrl.toHttpUrlOrNull() ?: return cleanText
        val uriAttrRegex = Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE)
        return cleanText.lineSequence().joinToString("\n") { rawLine ->
            val trimmed = rawLine.trim()
            when {
                trimmed.isEmpty() -> ""
                trimmed.startsWith("#") -> {
                    uriAttrRegex.replace(trimmed) { match ->
                        val rawUri = match.groupValues[1]
                        val resolved = if (rawUri.startsWith("http://", ignoreCase = true) ||
                            rawUri.startsWith("https://", ignoreCase = true)
                        ) {
                            rawUri
                        } else {
                            baseHttpUrl.resolve(rawUri)?.toString() ?: rawUri
                        }
                        "URI=\"$resolved\""
                    }
                }
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                else -> baseHttpUrl.resolve(trimmed)?.toString() ?: trimmed
            }
        }
    }

    private data class WebViewRoomFallbackResult(
        val interceptedM3u8Url: String = "",
        val dossierJson: JSONObject? = null
    )

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchRoomViaWebViewFallback(
        context: Context,
        roomUrl: String
    ): WebViewRoomFallbackResult? {
        val appContext = context.applicationContext
        val deferred = CompletableDeferred<WebViewRoomFallbackResult?>()
        var webViewRef: WebView? = null

        fun syncCookiesToNetworkClient() {
            runCatching {
                val cookieStr = CookieManager.getInstance().getCookie(roomUrl)
                    ?: CookieManager.getInstance().getCookie("$BASE_URL/")
                    ?: return@runCatching
                cookieStr.split(';').forEach { pair ->
                    val eqIdx = pair.indexOf('=')
                    if (eqIdx > 0) {
                        val name = pair.substring(0, eqIdx).trim()
                        val value = pair.substring(eqIdx + 1).trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) {
                            NetworkClient.seedCookie(roomUrl, name, value, "chaturbate.com")
                        }
                    }
                }
            }
        }

        return try {
            withContext(Dispatchers.Main) {
                val wv = WebView(appContext)
                webViewRef = wv
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(wv, true)
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    userAgentString = NetworkClient.DEFAULT_BROWSER_UA
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                }
                var latestM3u8 = ""

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (reqUrl.contains(".m3u8", ignoreCase = true) && !deferred.isCompleted) {
                            latestM3u8 = reqUrl
                            if (reqUrl.contains("playlist", ignoreCase = true) ||
                                reqUrl.contains("llhls", ignoreCase = true)
                            ) {
                                syncCookiesToNetworkClient()
                                val hdrs = defaultHeaders(referer = roomUrl, targetUrl = reqUrl)
                                val preProbe = probeMasterPlaylist(reqUrl, hdrs, useMinimalHeaders = false)
                                val effectiveUrl = preProbe.finalUrl.ifBlank { reqUrl }
                                if (preProbe.isValidM3u8) {
                                    val absolutized = absolutizeM3u8Uris(effectiveUrl, preProbe.body)
                                    com.example.ui.components.ChaturbateMasterPlaylistCache.put(
                                        requestUrl = reqUrl,
                                        effectiveUri = effectiveUrl,
                                        playlistText = absolutized,
                                        contentType = preProbe.contentType
                                    )
                                }
                                deferred.complete(WebViewRoomFallbackResult(interceptedM3u8Url = effectiveUrl))
                                return WebResourceResponse(
                                    "application/vnd.apple.mpegurl",
                                    "UTF-8",
                                    ByteArray(0).inputStream()
                                )
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        syncCookiesToNetworkClient()
                        view?.evaluateJavascript(
                            "(function(){try{if(window.initialRoomDossier){return typeof window.initialRoomDossier==='string'?window.initialRoomDossier:JSON.stringify(window.initialRoomDossier);}}catch(e){}return '';})()"
                        ) { raw ->
                            if (deferred.isCompleted) return@evaluateJavascript
                            val unquoted = raw?.trim().orEmpty()
                            if (unquoted.isNotBlank() && unquoted != "null" && unquoted != "\"\"") {
                                val decoded = if (unquoted.startsWith("\"") && unquoted.endsWith("\"") && unquoted.length >= 2) {
                                    decodeUnicodeEscapes(unquoted.substring(1, unquoted.length - 1))
                                } else {
                                    unquoted
                                }
                                val json = runCatching { JSONObject(decoded) }.getOrNull()
                                if (json != null && (!json.optString("hls_source").isNullOrBlank() || latestM3u8.isNotBlank())) {
                                    deferred.complete(
                                        WebViewRoomFallbackResult(
                                            interceptedM3u8Url = latestM3u8,
                                            dossierJson = json
                                        )
                                    )
                                }
                            } else if (latestM3u8.isNotBlank()) {
                                deferred.complete(WebViewRoomFallbackResult(interceptedM3u8Url = latestM3u8))
                            }
                        }
                    }
                }
                wv.loadUrl(roomUrl)
            }

            withTimeoutOrNull(11_000L) {
                deferred.await()
            }.also {
                syncCookiesToNetworkClient()
            }
        } catch (_: Exception) {
            null
        } finally {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    webViewRef?.stopLoading()
                    webViewRef?.webViewClient = WebViewClient()
                    webViewRef?.destroy()
                }
            }
        }
    }

    internal fun parseHlsMasterPlaylist(
        masterUrl: String,
        playlistText: String
    ): List<ChaturbateQualityVariant> {
        val trimmed = playlistText.trimStart { it == '\uFEFF' || it.isWhitespace() }
        if (!trimmed.startsWith("#EXTM3U")) return emptyList()

        val results = mutableListOf(
            ChaturbateQualityVariant(
                id = "auto",
                label = "Auto",
                url = masterUrl,
                isAuto = true
            )
        )

        val baseHttpUrl = masterUrl.toHttpUrlOrNull()
        val lines = playlistText.lineSequence().map { it.trim() }.toList()
        // Detect demuxed audio renditions (common in playlist_sfm4s.m3u8 CMAF masters).
        // When audio lives in a separate #EXT-X-MEDIA URI, switching directly to a video-only
        // chunklist would mute audio; use masterUrl#res=WxH so ExoPlayer locks resolution
        // via DefaultTrackSelector while preserving audio playback.
        val hasDemuxedAudio = lines.any { line ->
            line.startsWith("#EXT-X-MEDIA:", ignoreCase = true) &&
                line.contains("TYPE=AUDIO", ignoreCase = true) &&
                line.contains("URI=", ignoreCase = true)
        }
        val parsedVariants = mutableListOf<ChaturbateQualityVariant>()
        val peakBandwidthRegex = Regex("""(?<![A-Z-])BANDWIDTH\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)
        val avgBandwidthRegex = Regex("""AVERAGE-BANDWIDTH\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)
        val resRegex = Regex("""RESOLUTION\s*=\s*(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
        val fpsRegex = Regex("""FRAME-RATE\s*=\s*([\d.]+)""", RegexOption.IGNORE_CASE)
        val codecsRegex = Regex("""CODECS\s*=\s*(?:"([^"]+)"|([^,\s]+))""", RegexOption.IGNORE_CASE)
        val nameRegex = Regex("""NAME\s*=\s*(?:"([^"]+)"|([^,\s]+))""", RegexOption.IGNORE_CASE)

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val attrs = line.substringAfter(":")
                val peakBw = peakBandwidthRegex.find(attrs)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val avgBw = avgBandwidthRegex.find(attrs)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val bandwidth = if (peakBw > 0L) peakBw else avgBw
                val resolutionMatch = resRegex.find(attrs)
                val width = resolutionMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val height = resolutionMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                val fps = fpsRegex.find(attrs)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f
                val codecsMatch = codecsRegex.find(attrs)
                val codecs = (codecsMatch?.groupValues?.getOrNull(1).orEmpty()
                    .ifBlank { codecsMatch?.groupValues?.getOrNull(2).orEmpty() }).trim()
                val nameMatch = nameRegex.find(attrs)
                val nameAttr = (nameMatch?.groupValues?.getOrNull(1).orEmpty()
                    .ifBlank { nameMatch?.groupValues?.getOrNull(2).orEmpty() }).trim()

                var nextUri = ""
                var j = i + 1
                while (j < lines.size) {
                    val candidate = lines[j]
                    if (candidate.isNotEmpty() && !candidate.startsWith("#")) {
                        nextUri = candidate
                        break
                    }
                    j++
                }
                i = j

                // Skip audio-only renditions when listing video stream qualities
                val isAudioOnly = height == 0 && width == 0 &&
                    codecs.isNotBlank() &&
                    !codecs.contains("avc", ignoreCase = true) &&
                    !codecs.contains("hvc", ignoreCase = true) &&
                    !codecs.contains("hev", ignoreCase = true) &&
                    !codecs.contains("av01", ignoreCase = true) &&
                    !codecs.contains("vp", ignoreCase = true) &&
                    codecs.startsWith("mp4a", ignoreCase = true)

                if (nextUri.isNotBlank() && !isAudioOnly) {
                    val resolvedChildUrl = if (nextUri.startsWith("http://", ignoreCase = true) ||
                        nextUri.startsWith("https://", ignoreCase = true)
                    ) {
                        nextUri
                    } else {
                        baseHttpUrl?.resolve(nextUri)?.toString() ?: nextUri
                    }
                    val variantUrl = if (hasDemuxedAudio && width > 0 && height > 0) {
                        "$masterUrl#res=${width}x${height}"
                    } else {
                        resolvedChildUrl
                    }
                    val label = buildQualityLabel(nameAttr, height, fps, bandwidth)
                    val stableCodecKey = codecShortLabel(codecs).lowercase(Locale.US)
                    val uniqueId = "${width}x${height}_${fps.toInt()}_${bandwidth}_$stableCodecKey"
                    parsedVariants.add(
                        ChaturbateQualityVariant(
                            id = uniqueId,
                            label = label,
                            url = variantUrl,
                            width = width,
                            height = height,
                            fps = fps,
                            bandwidthBps = bandwidth,
                            codecs = codecs,
                            isAuto = false
                        )
                    )
                }
            }
            i++
        }

        // If the server returned a direct media playlist (#EXTINF / #EXT-X-TARGETDURATION)
        // with no master #EXT-X-STREAM-INF tags, return Auto cleanly so playback still starts.
        if (parsedVariants.isEmpty()) {
            val isMediaPlaylist = lines.any {
                it.startsWith("#EXTINF:", ignoreCase = true) ||
                    it.startsWith("#EXT-X-TARGETDURATION:", ignoreCase = true)
            }
            return if (isMediaPlaylist) results else emptyList()
        }

        val distinctSorted = parsedVariants
            .distinctBy { "${it.width}x${it.height}_${it.fps.toInt()}_${it.bandwidthBps}_${it.codecs}_${it.url}" }
            .sortedWith(
                compareByDescending<ChaturbateQualityVariant> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bandwidthBps }
            )

        val labelCounts = distinctSorted.groupingBy { it.label }.eachCount()
        val finalVariants = distinctSorted.map { variant ->
            if ((labelCounts[variant.label] ?: 0) > 1) {
                val codecTag = codecShortLabel(variant.codecs)
                val bwSuffix = if (variant.bandwidthBps > 0L) {
                    val kbps = variant.bandwidthBps / 1000f
                    if (kbps >= 1000f) String.format(Locale.US, "%.1fM", kbps / 1000f) else "${kbps.toInt()}k"
                } else ""
                val detail = listOf(bwSuffix, codecTag).filter { it.isNotBlank() }.joinToString(" ")
                if (detail.isNotBlank()) variant.copy(label = "${variant.label} ($detail)") else variant
            } else {
                variant
            }
        }

        results.addAll(finalVariants)
        return results
    }

    private fun codecShortLabel(codecs: String): String = when {
        codecs.contains("av01", ignoreCase = true) -> "AV1"
        codecs.contains("hvc1", ignoreCase = true) || codecs.contains("hev1", ignoreCase = true) -> "HEVC"
        codecs.contains("vp09", ignoreCase = true) || codecs.contains("vp9", ignoreCase = true) -> "VP9"
        else -> ""
    }

    private fun buildQualityLabel(nameAttr: String, height: Int, fps: Float, bandwidthBps: Long): String {
        if (nameAttr.isNotBlank()) return nameAttr
        if (height > 0) {
            val fpsSuffix = if (fps >= 45f) "${fps.toInt()}" else ""
            return "${height}p$fpsSuffix"
        }
        return if (bandwidthBps > 0L) "${bandwidthBps / 1000L} kbps" else "Stream"
    }

    private fun cleanHtmlText(raw: String): String {
        if (raw.isBlank()) return ""
        return Jsoup.parse(raw).text().replace(Regex("\\s+"), " ").trim()
    }

    internal fun unescapeJsonUrl(raw: String): String {
        if (raw.isBlank()) return ""
        var s = raw
            .replace("\\/", "/")
            .replace("&amp;", "&")
        s = Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        s = Regex("""\\x([0-9a-fA-F]{2})""").replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        s = s.trim().trim('"', '\'')
        if (s.startsWith("//")) {
            s = "https:$s"
        }
        return s
    }

    /**
     * Decodes standard JSON/JS string escapes ONLY — intentionally avoids URLDecoder.decode()
     * so signed HLS query parameters (`+`, `%2F`, `%3D`) and literal `%` in room subjects
     * are never corrupted.
     */
    internal fun decodeUnicodeEscapes(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\\' && i + 1 < input.length) {
                when (input[i + 1]) {
                    'u' -> if (i + 5 < input.length) {
                        val hex = input.substring(i + 2, i + 6)
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 6
                            continue
                        }
                    }
                    'x' -> if (i + 3 < input.length) {
                        val hex = input.substring(i + 2, i + 4)
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 4
                            continue
                        }
                    }
                    '"' -> { sb.append('"'); i += 2; continue }
                    '\'' -> { sb.append('\''); i += 2; continue }
                    '\\' -> { sb.append('\\'); i += 2; continue }
                    '/' -> { sb.append('/'); i += 2; continue }
                    'n' -> { sb.append('\n'); i += 2; continue }
                    'r' -> { sb.append('\r'); i += 2; continue }
                    't' -> { sb.append('\t'); i += 2; continue }
                    'b' -> { sb.append('\b'); i += 2; continue }
                    'f' -> { sb.append('\u000C'); i += 2; continue }
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }
}
