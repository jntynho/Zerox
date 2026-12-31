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
 * Search result entry representing a Chaturbate creator who may be either Live or Offline.
 * Allows following directly from search regardless of broadcast status.
 */
@Immutable
data class ChaturbateCreatorSearchResult(
    val username: String,
    val displayName: String = username,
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
        gender = "f",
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
            headers = headers
        )

    fun detailSubtitle(): String {
        if (isAuto) return "Adaptive master playlist"
        val parts = mutableListOf<String>()
        if (width > 0 && height > 0) parts += "${width}×${height}"
        if (fps > 0f) {
            val fpsText = if (fps % 1f == 0f) "${fps.toInt()} fps" else "${"%.1f".format(fps)} fps"
            parts += fpsText
        }
        if (bandwidthBps > 0L) {
            val kbps = bandwidthBps / 1000L
            parts += if (kbps >= 1000L) "${"%.1f".format(kbps / 1000f)} Mbps" else "$kbps kbps"
        }
        return parts.joinToString(" • ").ifBlank { "HLS Stream" }
    }
}

@Immutable
data class ChaturbateChatMessage(
    val id: String,
    val username: String,
    val text: String,
    val colorHex: String? = null,
    val isBroadcaster: Boolean = false,
    val isModerator: Boolean = false,
    val isTip: Boolean = false,
    val isSystem: Boolean = false,
    val tipAmount: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

enum class ChaturbateChatConnectionState {
    IDLE,
    CONNECTING,
    LIVE,
    UNAVAILABLE,
    ERROR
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
    val initialMessages: List<ChaturbateChatMessage>,
    val websocketUrl: String? = null,
    val websocketAuthToken: String? = null,
    val chatChannel: String? = null,
    val roomUid: String? = null
) {
    fun toStreamQualities(): List<StreamQuality> =
        variants.mapIndexed { index, variant ->
            variant.toStreamQuality(
                headers = headers,
                isDefault = variant.isAuto || (index == 0 && variants.none { it.isAuto })
            )
        }
}
