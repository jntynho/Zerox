package com.example.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.util.Locale

/**
 * OkHttp + Jsoup client for Chaturbate Women live streams (`https://chaturbate.com/female-cams/`).
 * - Strictly filters to Women (`gender == "f"`).
 * - Fetches ALL available HLS stream variants directly from the server's `.m3u8` master playlist
 *   without skipping or capping any quality.
 * - Uses bounded parallel requests for live-status checks and avoids unnecessary HTML/chat requests.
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

    fun defaultHeaders(referer: String = FEMALE_CAMS_URL): Map<String, String> = mapOf(
        "User-Agent" to NetworkClient.DEFAULT_BROWSER_UA,
        "Accept" to "*/*",
        "Referer" to referer,
        "Origin" to BASE_URL,
        "Accept-Language" to "en-US,en;q=0.9",
        "Sec-Ch-Ua" to "\"Chromium\";v=\"128\", \"Not;A=Brand\";v=\"24\", \"Google Chrome\";v=\"128\"",
        "Sec-Ch-Ua-Mobile" to "?0",
        "Sec-Ch-Ua-Platform" to "\"Windows\"",
        "Sec-Fetch-Dest" to "empty",
        "Sec-Fetch-Mode" to "cors",
        "Sec-Fetch-Site" to "cross-site"
    )

    private data class PlaylistProbeResult(
        val statusCode: Int,
        val body: String
    ) {
        val isValidM3u8: Boolean
            get() = statusCode in 200..299 && body.trimStart().startsWith("#EXTM3U")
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
    suspend fun fetchRoomDetails(room: ChaturbateRoom): Result<ChaturbateRoomDetails> =
        withContext(Dispatchers.IO) {
            runCatching {
                val username = room.username.trim()
                val roomUrl = "$BASE_URL/$username/"
                val roomHeaders = defaultHeaders(referer = roomUrl)
                val rootHeaders = defaultHeaders(referer = "$BASE_URL/")

                val ctx = fetchChatVideoContext(username)
                val htmlDossier = if (ctx == null || ctx.optString("hls_source").isBlank()) {
                    fetchInitialRoomDossier(roomUrl)
                } else {
                    null
                }

                val ctxHls = unescapeJsonUrl(ctx?.optString("hls_source").orEmpty())
                val dossierHls = unescapeJsonUrl(htmlDossier?.optString("hls_source").orEmpty())

                val rawCandidates = linkedSetOf<String>()
                if (ctxHls.isNotBlank()) rawCandidates.add(ctxHls)
                if (dossierHls.isNotBlank()) rawCandidates.add(dossierHls)

                var fetchedEdgeAjax = false
                if (rawCandidates.isEmpty()) {
                    fetchedEdgeAjax = true
                    val csrfToken = extractCsrfToken(roomUrl)
                    val ajaxUrl = unescapeJsonUrl(fetchEdgeHlsUrlAjax(username, roomUrl, csrfToken))
                    if (ajaxUrl.isNotBlank()) rawCandidates.add(ajaxUrl)
                }

                val roomStatus = ctx?.optString("room_status").orEmpty()
                    .ifBlank { htmlDossier?.optString("room_status").orEmpty() }
                    .ifBlank { if (rawCandidates.isNotEmpty()) "public" else "offline" }
                    .lowercase(Locale.US)
                val isOnline = isPubliclyWatchable(roomStatus, rawCandidates.isNotEmpty())

                val topic = cleanHtmlText(
                    ctx?.optString("room_title").orEmpty()
                        .ifBlank { htmlDossier?.optString("room_title").orEmpty() }
                        .ifBlank { room.subject }
                )
                val viewerCount = ctx?.optInt("num_viewers", -1)?.takeIf { it >= 0 }
                    ?: ctx?.optInt("num_users", -1)?.takeIf { it >= 0 }
                    ?: room.viewerCount

                var resolvedMasterUrl = ""
                var winningHeaders = roomHeaders
                var variants: List<ChaturbateQualityVariant> = emptyList()
                val attemptedUrls = linkedSetOf<String>()
                val allExpandedCandidates = linkedSetOf<String>()

                fun tryResolveFrom(baseUrls: Collection<String>): Boolean {
                    for (raw in baseUrls) {
                        for (candidate in buildPlaylistCandidates(raw)) {
                            allExpandedCandidates.add(candidate)
                            if (!attemptedUrls.add(candidate)) continue

                            val roomProbe = probeMasterPlaylist(candidate, roomHeaders)
                            if (roomProbe.isValidM3u8) {
                                resolvedMasterUrl = candidate
                                winningHeaders = roomHeaders
                                variants = parseHlsMasterPlaylist(candidate, roomProbe.body)
                                return true
                            }

                            if (roomProbe.statusCode == 403 || roomProbe.statusCode == 401) {
                                val rootProbe = probeMasterPlaylist(candidate, rootHeaders)
                                if (rootProbe.isValidM3u8) {
                                    resolvedMasterUrl = candidate
                                    winningHeaders = rootHeaders
                                    variants = parseHlsMasterPlaylist(candidate, rootProbe.body)
                                    return true
                                }
                            }
                        }
                    }
                    return false
                }

                if (isOnline) {
                    val resolvedInitial = tryResolveFrom(rawCandidates)
                    if (!resolvedInitial && !fetchedEdgeAjax) {
                        val csrfToken = extractCsrfToken(roomUrl)
                        val freshAjaxUrl = unescapeJsonUrl(fetchEdgeHlsUrlAjax(username, roomUrl, csrfToken))
                        if (freshAjaxUrl.isNotBlank()) {
                            rawCandidates.add(freshAjaxUrl)
                            tryResolveFrom(listOf(freshAjaxUrl))
                        }
                    }
                }

                val fallbackUrls = allExpandedCandidates
                    .filter { it.isNotBlank() && it != resolvedMasterUrl }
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
        fetchChatVideoContextResult(username).getOrNull()

    private fun fetchChatVideoContextResult(username: String): Result<JSONObject?> = runCatching {
        val req = Request.Builder()
            .url("$CHAT_CONTEXT_API$username/")
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "$BASE_URL/$username/")
            .header("X-Requested-With", "XMLHttpRequest")
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 404 || resp.code == 403 || resp.code == 410) {
                return@use null
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            if (body.trimStart().startsWith("{")) JSONObject(body) else null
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
                val match = Regex("""initialRoomDossier\s*=\s*"([^"]+)"""").find(html)
                    ?: return null
                val unescaped = decodeUnicodeEscapes(match.groupValues[1])
                JSONObject(unescaped)
            }
        }.getOrNull()
    }

    private fun extractCsrfToken(roomUrl: String): String? {
        val cookies = NetworkClient.getCookiesSnapshot(roomUrl)
        return cookies["csrftoken"]?.takeIf { it.isNotBlank() }
    }

    private fun fetchEdgeHlsUrlAjax(username: String, roomUrl: String, csrfToken: String?): String {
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
                if (!resp.isSuccessful) return ""
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return ""
                val json = JSONObject(body)
                json.optString("url").trim()
            }
        }.getOrDefault("")
    }

    private fun buildPlaylistCandidates(rawUrl: String): List<String> {
        val clean = unescapeJsonUrl(rawUrl)
        if (clean.isBlank()) return emptyList()
        val list = mutableListOf(clean)
        val lower = clean.lowercase(Locale.US)
        when {
            lower.contains("/playlist_sfm4s.m3u8") -> {
                list.add(clean.replace(Regex("/playlist_sfm4s\\.m3u8", RegexOption.IGNORE_CASE), "/playlist.m3u8"))
            }
            lower.contains("/llhls.m3u8") -> {
                list.add(clean.replace(Regex("/llhls\\.m3u8", RegexOption.IGNORE_CASE), "/playlist.m3u8"))
            }
        }
        return list.distinct()
    }

    private fun probeMasterPlaylist(
        masterUrl: String,
        headers: Map<String, String>
    ): PlaylistProbeResult {
        val effectiveHeaders = com.example.ui.components.OkHttpMediaDataSource.buildEffectiveHeaders(
            requestUrl = masterUrl,
            userAgent = NetworkClient.DEFAULT_BROWSER_UA,
            defaultHeaders = headers
        )
        val reqBuilder = Request.Builder().url(masterUrl)
        effectiveHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
        return runCatching {
            NetworkClient.mediaHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                PlaylistProbeResult(statusCode = resp.code, body = body)
            }
        }.getOrDefault(PlaylistProbeResult(statusCode = -1, body = ""))
    }

    private fun parseHlsMasterPlaylist(
        masterUrl: String,
        playlistText: String
    ): List<ChaturbateQualityVariant> {
        val results = mutableListOf(
            ChaturbateQualityVariant(
                id = "auto",
                label = "Auto",
                url = masterUrl,
                isAuto = true
            )
        )

        if (playlistText.isBlank()) return results

        val baseHttpUrl = masterUrl.toHttpUrlOrNull()
        val lines = playlistText.lineSequence().map { it.trim() }.toList()
        val parsedVariants = mutableListOf<ChaturbateQualityVariant>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val attrs = line.removePrefix("#EXT-X-STREAM-INF:")
                val bandwidth = Regex("""(?:AVERAGE-)?BANDWIDTH=(\d+)""").findAll(attrs)
                    .mapNotNull { it.groupValues[1].toLongOrNull() }
                    .maxOrNull() ?: 0L
                val resolutionMatch = Regex("""RESOLUTION=(\d+)x(\d+)""").find(attrs)
                val width = resolutionMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val height = resolutionMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
                val fps = Regex("""FRAME-RATE=([\d.]+)""").find(attrs)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                val codecs = Regex("""CODECS="([^"]+)"""").find(attrs)?.groupValues?.get(1).orEmpty()
                val nameAttr = Regex("""NAME="([^"]+)"""").find(attrs)?.groupValues?.get(1).orEmpty()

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

                if (nextUri.isNotBlank()) {
                    val resolvedUrl = if (nextUri.startsWith("http://") || nextUri.startsWith("https://")) {
                        nextUri
                    } else {
                        baseHttpUrl?.resolve(nextUri)?.toString() ?: nextUri
                    }
                    val label = buildQualityLabel(nameAttr, height, fps, bandwidth)
                    val uniqueId = "${width}x${height}_${fps}_${bandwidth}_${parsedVariants.size}"
                    parsedVariants.add(
                        ChaturbateQualityVariant(
                            id = uniqueId,
                            label = label,
                            url = resolvedUrl,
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

        val distinctSorted = parsedVariants
            .distinctBy { "${it.width}x${it.height}_${it.fps.toInt()}_${it.bandwidthBps}_${it.url}" }
            .sortedWith(
                compareByDescending<ChaturbateQualityVariant> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bandwidthBps }
            )

        val labelCounts = distinctSorted.groupingBy { it.label }.eachCount()
        val seenLabels = HashMap<String, Int>()
        val finalVariants = distinctSorted.map { variant ->
            if ((labelCounts[variant.label] ?: 0) > 1 && variant.bandwidthBps > 0L) {
                val mbps = variant.bandwidthBps / 1000f
                val suffix = if (mbps >= 1000f) String.format(Locale.US, "%.1fM", mbps / 1000f) else "${mbps.toInt()}k"
                val count = (seenLabels[variant.label] ?: 0) + 1
                seenLabels[variant.label] = count
                variant.copy(label = "${variant.label} ($suffix)")
            } else {
                variant
            }
        }

        results.addAll(finalVariants)
        return results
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

    private fun unescapeJsonUrl(raw: String): String =
        raw.replace("\\u002D", "-")
            .replace("\\u002d", "-")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\/", "/")
            .trim()

    private fun decodeUnicodeEscapes(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\\' && i + 1 < input.length) {
                when (val next = input[i + 1]) {
                    'u' -> if (i + 5 < input.length) {
                        val hex = input.substring(i + 2, i + 6)
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 6
                            continue
                        }
                    }
                    '"' -> { sb.append('"'); i += 2; continue }
                    '\\' -> { sb.append('\\'); i += 2; continue }
                    '/' -> { sb.append('/'); i += 2; continue }
                    'n' -> { sb.append('\n'); i += 2; continue }
                    'r' -> { sb.append('\r'); i += 2; continue }
                    't' -> { sb.append('\t'); i += 2; continue }
                }
            }
            sb.append(ch)
            i++
        }
        return runCatching { URLDecoder.decode(sb.toString(), "UTF-8") }.getOrDefault(sb.toString())
    }
}
