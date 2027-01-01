package com.example.network

import androidx.compose.runtime.Immutable

/**
 * Represents a live Women broadcast room on Chaturbate.
 */
@Immutable
data class ChaturbateRoom(
    val username: String,
    val displayName: String = username,
    val subject: String = "",
    val age: Int? = null,
    val gender: String = "f",
    val location: String = "",
    val country: String = "",
    val viewerCount: Int = 0,
    val isHd: Boolean = false,
    val isNew: Boolean = false,
    val currentShow: String = "public",
    val imageUrl: String = "",
    val tags: List<String> = emptyList(),
    val spokenLanguages: String = "",
    val followersCount: Int? = null,
    val secondsOnline: Long = 0L,
    val roomUrl: String = "https://chaturbate.com/$username/"
)

enum class ChaturbateSortMode(val id: String, val label: String) {
    POPULAR("popular", "Popular"),
    VIEWERS("viewers", "Viewers"),
    RANDOMIZED("randomized", "Randomized")
}

@Immutable
data class ChaturbateRoomPage(
    val rooms: List<ChaturbateRoom>,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val nextOffset: Int = 0
)

/**
 * Result of batch-checking live status for followed creators.
 * Separates confirmed live rooms from usernames whose network lookup failed
 * so temporary errors never falsely mark live creators as offline.
 */
@Immutable
data class ChaturbateLiveStatusResult(
    val liveRooms: Map<String, ChaturbateRoom>,
    val failedUsernames: Set<String> = emptySet()
)

/**
 * Search result entry representing a Chaturbate creator who may be either Live or Offline.
 * Allows following directly from search regardless of broadcast status.
 */
@Immutable
data class ChaturbateCreatorSearchResult(
    val username: String,
    val displayName: String = username,
    val gender: String = "f",
    val isOnline: Boolean = false,
    val viewerCount: Int = 0,
    val secondsOnline: Long = 0L,
    val followersCount: Int? = null,
    val currentShow: String = "offline",
    val imageUrl: String = "https://thumb.live.mmcdn.com/riw/$username.jpg",
    val roomUrl: String = "https://chaturbate.com/$username/"
) {
    fun toRoom(): ChaturbateRoom = ChaturbateRoom(
        username = username,
        displayName = displayName.ifBlank { username },
        gender = gender,
        viewerCount = viewerCount,
        secondsOnline = secondsOnline,
        followersCount = followersCount,
        currentShow = currentShow,
        imageUrl = imageUrl,
        roomUrl = roomUrl
    )
}

/**
 * Rich metadata for a single resolved HLS stream variant so the UI can display
 * EVERY available stream quality without exception (resolution, FPS, bitrate).
 */
@Immutable
data class ChaturbateQualityVariant(
    val id: String,
    val label: String,
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    val bandwidthBps: Long = 0L,
    val codecs: String = "",
    val isAuto: Boolean = false
) {
    fun toStreamQuality(headers: Map<String, String>, isDefault: Boolean): StreamQuality =
        StreamQuality(
            quality = label,
            url = url,
            format = "HLS",
            isDefault = isDefault,
            headers = headers,
            width = width,
            height = height,
            fps = fps,
            bandwidthBps = bandwidthBps,
            codecs = codecs,
            isAuto = isAuto,
            isLive = true
        )
}

@Immutable
data class ChaturbateRoomDetails(
    val room: ChaturbateRoom,
    val isOnline: Boolean,
    val currentShow: String,
    val topic: String,
    val viewerCount: Int,
    val hlsMasterUrl: String,
    val variants: List<ChaturbateQualityVariant>,
    val headers: Map<String, String>,
    val fallbackStreamUrls: List<String> = emptyList()
) {
    fun toStreamQualities(): List<StreamQuality> {
        val backupMasterCandidates = fallbackStreamUrls
            .filter { it.isNotBlank() && it != hlsMasterUrl }
            .distinct()
            .map { fbUrl ->
                StreamQuality(
                    quality = "Auto",
                    url = fbUrl,
                    format = "HLS",
                    isDefault = false,
                    headers = headers,
                    sourcePageUrl = room.roomUrl,
                    isAuto = true,
                    isLive = true
                )
            }

        return variants.mapIndexed { index, variant ->
            val fallbacks = if (variant.isAuto) {
                backupMasterCandidates.filter { it.url != variant.url }
            } else {
                // Keep manual variants free of mislabeled master playlists so switching
                // or retrying never silently swaps a specific resolution for another host's master
                emptyList()
            }
            variant.toStreamQuality(
                headers = headers,
                isDefault = variant.isAuto || (index == 0 && variants.none { it.isAuto })
            ).copy(
                sourcePageUrl = room.roomUrl,
                fallbackCandidates = fallbacks
            )
        }
    }
}
