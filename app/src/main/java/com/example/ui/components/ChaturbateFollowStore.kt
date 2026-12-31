package com.example.ui.components

import android.content.Context
import androidx.compose.runtime.Immutable
import com.example.network.ChaturbateRoom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

@Immutable
data class ChaturbateFollowedCreator(
    val username: String,
    val displayName: String = username,
    val customProfileUrl: String = "",
    val lastThumbUrl: String = "",
    val lastSubject: String = "",
    val followedAtMs: Long = System.currentTimeMillis()
) {
    fun toRoom(): ChaturbateRoom = ChaturbateRoom(
        username = username,
        displayName = displayName.ifBlank { username },
        subject = lastSubject,
        gender = "f",
        imageUrl = lastThumbUrl.ifBlank { "https://thumb.live.mmcdn.com/riw/$username.jpg" },
        roomUrl = "https://chaturbate.com/$username/"
    )
}

/**
 * Zero-migration persistent follow store for Chaturbate Women creators.
 * Stores optional user-edited display names and custom profile avatar URLs.
 * Never substitutes a live stream cover as a creator's profile avatar.
 */
object ChaturbateFollowStore {
    private const val PREFS_NAME = "chaturbate_follows_v1"
    private const val KEY_CREATORS = "followed_creators_json"

    private val _followed = MutableStateFlow<Map<String, ChaturbateFollowedCreator>>(emptyMap())
    val followed: StateFlow<Map<String, ChaturbateFollowedCreator>> = _followed

    @Volatile
    private var hydrated = false

    private fun keyOf(username: String): String = username.trim().lowercase(Locale.US)

    fun hydrate(context: Context) {
        if (hydrated) return
        synchronized(this) {
            if (hydrated) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val raw = prefs.getString(KEY_CREATORS, null).orEmpty()
                if (raw.isNotBlank()) {
                    val arr = JSONArray(raw)
                    val map = LinkedHashMap<String, ChaturbateFollowedCreator>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val username = obj.optString("username").trim().ifBlank { continue }
                        map[keyOf(username)] = ChaturbateFollowedCreator(
                            username = username,
                            displayName = obj.optString("displayName").trim().ifBlank { username },
                            customProfileUrl = obj.optString("customProfileUrl").trim(),
                            lastThumbUrl = obj.optString("lastThumbUrl").trim(),
                            lastSubject = obj.optString("lastSubject").trim(),
                            followedAtMs = obj.optLong("followedAtMs", System.currentTimeMillis())
                        )
                    }
                    _followed.value = map
                }
                hydrated = true
            }
        }
    }

    fun isFollowing(username: String): Boolean = _followed.value.containsKey(keyOf(username))

    fun getCreator(username: String): ChaturbateFollowedCreator? = _followed.value[keyOf(username)]

    fun toggleFollow(context: Context, room: ChaturbateRoom): Boolean {
        hydrate(context)
        val key = keyOf(room.username)
        val current = _followed.value.toMutableMap()
        val nowFollowing = if (current.containsKey(key)) {
            current.remove(key)
            false
        } else {
            current[key] = ChaturbateFollowedCreator(
                username = room.username,
                displayName = room.displayName.ifBlank { room.username },
                customProfileUrl = "",
                lastThumbUrl = room.imageUrl,
                lastSubject = room.subject,
                followedAtMs = System.currentTimeMillis()
            )
            true
        }
        _followed.value = current
        persist(context, current)
        return nowFollowing
    }

    fun updateProfile(
        context: Context,
        username: String,
        newDisplayName: String,
        newProfileUrl: String
    ) {
        hydrate(context)
        val key = keyOf(username)
        val existing = _followed.value[key] ?: return
        val updated = existing.copy(
            displayName = newDisplayName.trim().ifBlank { existing.username },
            customProfileUrl = newProfileUrl.trim()
        )
        val current = _followed.value.toMutableMap()
        current[key] = updated
        _followed.value = current
        persist(context, current)
    }

    fun updateProfileOrFollow(
        context: Context,
        room: ChaturbateRoom,
        newDisplayName: String,
        newProfileUrl: String
    ) {
        hydrate(context)
        val key = keyOf(room.username)
        val existing = _followed.value[key]
        val updated = (existing ?: ChaturbateFollowedCreator(
            username = room.username,
            displayName = room.displayName.ifBlank { room.username },
            customProfileUrl = "",
            lastThumbUrl = room.imageUrl,
            lastSubject = room.subject,
            followedAtMs = System.currentTimeMillis()
        )).copy(
            displayName = newDisplayName.trim().ifBlank { room.username },
            customProfileUrl = newProfileUrl.trim()
        )
        val current = _followed.value.toMutableMap()
        current[key] = updated
        _followed.value = current
        persist(context, current)
    }

    private fun persist(context: Context, map: Map<String, ChaturbateFollowedCreator>) {
        runCatching {
            val arr = JSONArray()
            map.values.sortedByDescending { it.followedAtMs }.forEach { creator ->
                arr.put(
                    JSONObject().apply {
                        put("username", creator.username)
                        put("displayName", creator.displayName)
                        put("customProfileUrl", creator.customProfileUrl)
                        put("lastThumbUrl", creator.lastThumbUrl)
                        put("lastSubject", creator.lastSubject)
                        put("followedAtMs", creator.followedAtMs)
                    }
                )
            }
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CREATORS, arr.toString())
                .apply()
        }
    }
}
