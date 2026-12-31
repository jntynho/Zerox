package com.example.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * OkHttp + Jsoup client for Chaturbate Women live streams (`https://chaturbate.com/female-cams/`).
 * - Strictly filters to Women (`gender == "f"`).
 * - Fetches ALL available HLS stream variants directly from the server's `.m3u8` master playlist
 *   without skipping or capping any quality.
 * - Connects to room real-time chat via OkHttp WebSocket when push credentials are provided.
 */
object ChaturbateClient {
    const val BASE_URL = "https://chaturbate.com"
    const val FEMALE_CAMS_URL = "$BASE_URL/female-cams/"
    private const val ROOM_LIST_API = "$BASE_URL/api/ts/roomlist/room-list/"
    private const val CHAT_CONTEXT_API = "$BASE_URL/api/chatvideocontext/"
    private const val EDGE_HLS_AJAX = "$BASE_URL/get_edge_hls_url_ajax/"
    private const val PUSH_AUTH_API = "$BASE_URL/push_service/auth/"
    const val DEFAULT_PAGE_SIZE = 60

    private val client: OkHttpClient
        get() = NetworkClient.okHttpClient

    private val wsClient: OkHttpClient by lazy {
        NetworkClient.okHttpClient.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    fun defaultHeaders(referer: String = FEMALE_CAMS_URL): Map<String, String> = mapOf(
        "User-Agent" to NetworkClient.DEFAULT_BROWSER_UA,
        "Referer" to referer,
        "Origin" to BASE_URL,
        "Accept-Language" to "en-US,en;q=0.9"
    )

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
            val apiResult = fetchRoomsViaApi(
                offset = offset.coerceAtLeast(0),
                limit = limit.coerceIn(12, 90),
                sortMode = sortMode,
                query = cleanQuery
            )
            if (apiResult != null && (apiResult.rooms.isNotEmpty() || offset > 0 || cleanQuery.isNotEmpty())) {
                return@runCatching apiResult
            }
            val pageNumber = (offset / limit.coerceAtLeast(1)) + 1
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
                    // Enforce strict Women-only filtering
                    if (room.gender.equals("f", ignoreCase = true)) {
                        parsed.add(room)
                    }
                }
                val sorted = applyLocalSort(parsed, sortMode)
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
            val sorted = applyLocalSort(rooms, sortMode)
            val hasMore = doc.selectFirst("a.next.endless_page_link, a.next") != null
            ChaturbateRoomPage(
                rooms = sorted,
                totalCount = sorted.size,
                hasMore = hasMore,
                nextOffset = page * DEFAULT_PAGE_SIZE
            )
        }
    }

    private fun applyLocalSort(rooms: List<ChaturbateRoom>, sortMode: ChaturbateSortMode): List<ChaturbateRoom> =
        when (sortMode) {
            ChaturbateSortMode.VIEWERS -> rooms.sortedByDescending { it.viewerCount }
            ChaturbateSortMode.RANDOMIZED -> rooms.shuffled()
            ChaturbateSortMode.POPULAR -> rooms
        }

    /**
     * Checks live status & latest metadata for a list of followed Women usernames.
     */
    suspend fun fetchLiveStatusForUsernames(usernames: List<String>): Map<String, ChaturbateRoom> =
        withContext(Dispatchers.IO) {
            val clean = usernames.map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }.distinct()
            if (clean.isEmpty()) return@withContext emptyMap()
            val result = LinkedHashMap<String, ChaturbateRoom>()
            for (username in clean.take(40)) {
                val ctx = fetchChatVideoContext(username) ?: continue
                val status = ctx.optString("room_status").trim().lowercase(Locale.US)
                val isOnline = status == "public" || ctx.optString("hls_source").isNotBlank()
                if (isOnline) {
                    val viewerCount = ctx.optInt("num_viewers", ctx.optInt("num_users", 0)).coerceAtLeast(0)
                    val subject = cleanHtmlText(ctx.optString("room_title"))
                    result[username] = ChaturbateRoom(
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
            result
        }

    /**
     * Looks up a Chaturbate creator directly by username/handle via `/api/chatvideocontext/{slug}/`
     * (works for both **live** and **offline** rooms), and merges any matching live rooms.
     */
    suspend fun searchCreators(
        query: String,
        matchingLiveRooms: List<ChaturbateRoom> = emptyList(),
        localFollowedUsernames: Set<String> = emptySet()
    ): List<ChaturbateCreatorSearchResult> = withContext(Dispatchers.IO) {
        val raw = query.trim().removePrefix("@").trim()
        if (raw.isBlank()) return@withContext emptyList()
        val lower = raw.lowercase(Locale.US)
        val merged = LinkedHashMap<String, ChaturbateCreatorSearchResult>()

        // 1. Direct handle/username lookup (finds OFFLINE creators too!)
        val slugCandidate = lower.replace(Regex("[^a-z0-9_]"), "")
        if (slugCandidate.length >= 2 && slugCandidate.length <= 32) {
            val ctx = fetchChatVideoContext(slugCandidate)
            if (ctx != null) {
                val roomStatus = ctx.optString("room_status").trim().lowercase(Locale.US)
                val resolvedUsername = ctx.optString("broadcaster_username").trim().ifBlank { slugCandidate }
                val hasError = ctx.optString("error").isNotBlank() ||
                    roomStatus == "nonexistent" ||
                    roomStatus == "banned" ||
                    roomStatus == "deleted"
                if (!hasError && resolvedUsername.isNotBlank()) {
                    val isOnline = roomStatus == "public" || ctx.optString("hls_source").isNotBlank()
                    val viewerCount = ctx.optInt("num_viewers", ctx.optInt("num_users", 0)).coerceAtLeast(0)
                    merged[resolvedUsername.lowercase(Locale.US)] = ChaturbateCreatorSearchResult(
                        username = resolvedUsername,
                        displayName = resolvedUsername,
                        isOnline = isOnline,
                        viewerCount = if (isOnline) viewerCount else 0,
                        secondsOnline = if (isOnline) ctx.optLong("seconds_online", ctx.optLong("uptime", 0L)).coerceAtLeast(0L) else 0L,
                        followersCount = ctx.optInt("num_followers", -1).takeIf { it >= 0 },
                        currentShow = roomStatus.ifBlank { if (isOnline) "public" else "offline" },
                        imageUrl = "https://thumb.live.mmcdn.com/riw/$resolvedUsername.jpg",
                        roomUrl = "$BASE_URL/$resolvedUsername/"
                    )
                }
            }
        }

        // 2. Include matching live Women rooms from the roomlist API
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
                    isOnline = true,
                    viewerCount = room.viewerCount,
                    secondsOnline = room.secondsOnline,
                    followersCount = room.followersCount,
                    currentShow = room.currentShow.ifBlank { "public" },
                    imageUrl = room.imageUrl,
                    roomUrl = room.roomUrl
                )
            }

        // 3. Include locally followed creators matching the query (even if offline & not returned by API)
        localFollowedUsernames
            .filter { it.lowercase(Locale.US).contains(lower) }
            .forEach { uname ->
                val key = uname.lowercase(Locale.US)
                if (!merged.containsKey(key)) {
                    merged[key] = ChaturbateCreatorSearchResult(
                        username = uname,
                        displayName = uname,
                        isOnline = false,
                        currentShow = "offline",
                        imageUrl = "https://thumb.live.mmcdn.com/riw/$uname.jpg",
                        roomUrl = "$BASE_URL/$uname/"
                    )
                }
            }

        merged.values.sortedWith(
            compareByDescending<ChaturbateCreatorSearchResult> { it.username.equals(slugCandidate, ignoreCase = true) }
                .thenByDescending { it.isOnline }
                .thenByDescending { it.username.lowercase(Locale.US).startsWith(lower) }
                .thenByDescending { it.viewerCount }
        ).take(20)
    }

    /**
     * Resolves a room's live HLS master playlist, parses **every single quality variant**
     * without exception, and gathers chat/WebSocket parameters.
     */
    suspend fun fetchRoomDetails(room: ChaturbateRoom): Result<ChaturbateRoomDetails> =
        withContext(Dispatchers.IO) {
            runCatching {
                val username = room.username.trim()
                val roomUrl = "$BASE_URL/$username/"
                val headers = defaultHeaders(referer = roomUrl)

                val ctx = fetchChatVideoContext(username)
                val csrfToken = extractCsrfToken(roomUrl)
                val htmlDossier = if (ctx == null || ctx.optString("hls_source").isBlank()) {
                    fetchInitialRoomDossier(roomUrl)
                } else {
                    null
                }

                var hlsMasterUrl = ctx?.optString("hls_source").orEmpty().trim()
                    .ifBlank { htmlDossier?.optString("hls_source").orEmpty().trim() }

                if (hlsMasterUrl.isBlank()) {
                    hlsMasterUrl = fetchEdgeHlsUrlAjax(username, roomUrl, csrfToken)
                }
                hlsMasterUrl = unescapeJsonUrl(hlsMasterUrl)

                val roomStatus = ctx?.optString("room_status").orEmpty()
                    .ifBlank { htmlDossier?.optString("room_status").orEmpty() }
                    .ifBlank { if (hlsMasterUrl.isNotBlank()) "public" else "offline" }
                    .lowercase(Locale.US)
                val isOnline = hlsMasterUrl.isNotBlank() && roomStatus != "offline"

                val topic = cleanHtmlText(
                    ctx?.optString("room_title").orEmpty()
                        .ifBlank { htmlDossier?.optString("room_title").orEmpty() }
                        .ifBlank { room.subject }
                )
                val viewerCount = ctx?.optInt("num_viewers", -1)?.takeIf { it >= 0 }
                    ?: ctx?.optInt("num_users", -1)?.takeIf { it >= 0 }
                    ?: room.viewerCount

                val variants = if (isOnline && hlsMasterUrl.isNotBlank()) {
                    fetchAndParseAllHlsQualities(hlsMasterUrl, headers)
                } else {
                    emptyList()
                }

                val roomUid = ctx?.optString("room_uid").orEmpty()
                    .ifBlank { htmlDossier?.optString("room_uid").orEmpty() }
                    .ifBlank { null }
                val chatChannel = ctx?.optString("broadcaster_username").orEmpty()
                    .ifBlank { username }
                val initialMessages = extractInitialMessages(ctx, htmlDossier)
                val wsInfo = fetchPushServiceAuth(
                    roomUid = roomUid,
                    broadcaster = chatChannel,
                    roomUrl = roomUrl,
                    csrfToken = csrfToken
                )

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
                    hlsMasterUrl = hlsMasterUrl,
                    variants = variants,
                    headers = headers,
                    initialMessages = initialMessages,
                    websocketUrl = wsInfo.first,
                    websocketAuthToken = wsInfo.second,
                    chatChannel = wsInfo.third ?: chatChannel,
                    roomUid = roomUid
                )
            }
        }

    private fun fetchChatVideoContext(username: String): JSONObject? {
        val req = Request.Builder()
            .url("$CHAT_CONTEXT_API$username/")
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "$BASE_URL/$username/")
            .header("X-Requested-With", "XMLHttpRequest")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.trimStart().startsWith("{")) JSONObject(body) else null
            }
        }.getOrNull()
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

    /**
     * Downloads the HLS master playlist and extracts **ALL** `#EXT-X-STREAM-INF` variants
     * (never filtering or truncating any quality). Keeps `"Auto"` pointing to the master playlist.
     */
    internal fun fetchAndParseAllHlsQualities(
        masterUrl: String,
        headers: Map<String, String>
    ): List<ChaturbateQualityVariant> {
        val results = mutableListOf(
            ChaturbateQualityVariant(
                id = "auto",
                label = "Auto",
                url = masterUrl,
                isAuto = true
            )
        )

        val reqBuilder = Request.Builder().url(masterUrl)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val playlistText = runCatching {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
        }.getOrDefault("")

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

        // Deduplicate strictly identical URLs while preserving EVERY distinct quality variant
        val distinctSorted = parsedVariants
            .distinctBy { "${it.width}x${it.height}_${it.fps.toInt()}_${it.bandwidthBps}_${it.url}" }
            .sortedWith(
                compareByDescending<ChaturbateQualityVariant> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bandwidthBps }
            )

        // Ensure unique human-readable labels when two variants share the same resolution (e.g. different bitrates)
        val labelCounts = distinctSorted.groupingBy { it.label }.eachCount()
        val seenLabels = HashMap<String, Int>()
        val finalVariants = distinctSorted.map { variant ->
            if ((labelCounts[variant.label] ?: 0) > 1 && variant.bandwidthBps > 0L) {
                val mbps = variant.bandwidthBps / 1000f
                val suffix = if (mbps >= 1000f) "${"%.1f".format(mbps / 1000f)}M" else "${mbps.toInt()}k"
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

    private fun extractInitialMessages(ctx: JSONObject?, dossier: JSONObject?): List<ChaturbateChatMessage> {
        val list = mutableListOf<ChaturbateChatMessage>()
        val topic = cleanHtmlText(
            ctx?.optString("room_title").orEmpty()
                .ifBlank { dossier?.optString("room_title").orEmpty() }
        )
        if (topic.isNotBlank()) {
            list.add(
                ChaturbateChatMessage(
                    id = "topic_${topic.hashCode()}",
                    username = "Room Topic",
                    text = topic,
                    isSystem = true
                )
            )
        }
        val notice = cleanHtmlText(
            ctx?.optString("welcome_message").orEmpty()
                .ifBlank { dossier?.optString("welcome_message").orEmpty() }
        )
        if (notice.isNotBlank() && notice != topic) {
            list.add(
                ChaturbateChatMessage(
                    id = "welcome_${notice.hashCode()}",
                    username = "Notice",
                    text = notice,
                    isSystem = true
                )
            )
        }
        return list
    }

    private fun fetchPushServiceAuth(
        roomUid: String?,
        broadcaster: String,
        roomUrl: String,
        csrfToken: String?
    ): Triple<String?, String?, String?> {
        val formBuilder = FormBody.Builder()
            .add("backend", "a")
            .add("presence_id", "guest_${UUID.randomUUID().toString().take(8)}")
        if (!roomUid.isNullOrBlank()) {
            formBuilder.add("room_uid", roomUid)
        }
        val reqBuilder = Request.Builder()
            .url(PUSH_AUTH_API)
            .post(formBuilder.build())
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
                if (!resp.isSuccessful) return Triple(null, null, null)
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return Triple(null, null, null)
                val json = JSONObject(body)
                val wsUrl = json.optString("url")
                    .ifBlank { json.optString("ws_url") }
                    .ifBlank { json.optString("endpoint") }
                    .takeIf { it.startsWith("ws://") || it.startsWith("wss://") }
                val token = json.optString("token")
                    .ifBlank { json.optString("auth") }
                    .ifBlank { json.optString("auth_token") }
                    .takeIf { it.isNotBlank() }
                val channel = json.optString("channel")
                    .ifBlank { if (!roomUid.isNullOrBlank()) "RoomMessageTopic:$roomUid" else broadcaster }
                Triple(wsUrl, token, channel)
            }
        }.getOrDefault(Triple(null, null, null))
    }

    /**
     * Opens a live WebSocket listener for room chat messages when push credentials are available.
     * Gracefully reports connection states and never throws on guest/restricted sockets.
     */
    fun openChatSocket(
        details: ChaturbateRoomDetails,
        onStateChange: (ChaturbateChatConnectionState) -> Unit,
        onMessage: (ChaturbateChatMessage) -> Unit
    ): WebSocket? {
        val wsUrl = details.websocketUrl?.takeIf { it.startsWith("ws://") || it.startsWith("wss://") }
        if (wsUrl == null) {
            onStateChange(ChaturbateChatConnectionState.UNAVAILABLE)
            return null
        }

        onStateChange(ChaturbateChatConnectionState.CONNECTING)
        val req = Request.Builder()
            .url(wsUrl)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Origin", BASE_URL)
            .build()

        return runCatching {
            wsClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    onStateChange(ChaturbateChatConnectionState.LIVE)
                    val token = details.websocketAuthToken
                    if (!token.isNullOrBlank()) {
                        val connectFrame = JSONObject().apply {
                            put("id", 1)
                            put("connect", JSONObject().apply { put("token", token) })
                        }
                        webSocket.send(connectFrame.toString())
                    }
                    val channel = details.chatChannel
                    if (!channel.isNullOrBlank()) {
                        val subFrame = JSONObject().apply {
                            put("id", 2)
                            put("subscribe", JSONObject().apply { put("channel", channel) })
                        }
                        webSocket.send(subFrame.toString())
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    parseChatFrame(text, details.room.username).forEach(onMessage)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    onStateChange(ChaturbateChatConnectionState.UNAVAILABLE)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    onStateChange(ChaturbateChatConnectionState.IDLE)
                }
            })
        }.getOrNull()
    }

    private fun parseChatFrame(raw: String, broadcasterUsername: String): List<ChaturbateChatMessage> {
        val out = mutableListOf<ChaturbateChatMessage>()
        val chunks = raw.lineSequence().map { it.trim() }.filter { it.startsWith("{") }
        for (chunk in chunks) {
            runCatching {
                val json = JSONObject(chunk)
                val pubData = json.optJSONObject("push")
                    ?.optJSONObject("pub")
                    ?.optJSONObject("data")
                    ?: json.optJSONObject("data")
                    ?: json

                val msgText = cleanHtmlText(
                    pubData.optString("message")
                        .ifBlank { pubData.optString("text") }
                        .ifBlank { pubData.optString("msg") }
                )
                if (msgText.isBlank()) return@runCatching

                val userObj = pubData.optJSONObject("user")
                val sender = userObj?.optString("username")?.trim().orEmpty()
                    .ifBlank { pubData.optString("username").trim() }
                    .ifBlank { pubData.optString("from_user").trim() }
                    .ifBlank { "Guest" }
                val isBroadcaster = sender.equals(broadcasterUsername, ignoreCase = true) ||
                    userObj?.optBoolean("isBroadcaster", false) == true
                val isMod = userObj?.optBoolean("isMod", false) == true
                val tipAmount = pubData.optInt("amount", pubData.optInt("tip_amount", 0))
                val isTip = tipAmount > 0 || pubData.optString("type").contains("tip", ignoreCase = true)
                val color = pubData.optString("color").ifBlank { userObj?.optString("color").orEmpty() }
                    .takeIf { it.startsWith("#") && (it.length == 7 || it.length == 4) }

                out.add(
                    ChaturbateChatMessage(
                        id = pubData.optString("id").ifBlank { UUID.randomUUID().toString() },
                        username = sender,
                        text = msgText,
                        colorHex = color,
                        isBroadcaster = isBroadcaster,
                        isModerator = isMod,
                        isTip = isTip,
                        tipAmount = tipAmount.coerceAtLeast(0)
                    )
                )
            }
        }
        return out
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
