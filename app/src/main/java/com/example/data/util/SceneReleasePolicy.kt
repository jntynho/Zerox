package com.example.data.util

import com.example.network.StashDbApiService
import com.example.network.StashScene
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

enum class ReleaseStatus {
    RELEASED,
    UPCOMING,
    UNKNOWN
}

/**
 * Pure, timezone-safe domain policy for classifying, formatting, filtering, and ordering
 * pre-release ("Upcoming") scenes across feeds, search, details, and notifications.
 */
object SceneReleasePolicy {

    private const val INVALID_DATE_KEY = -1

    private val extraDisplayPatterns = arrayOf(
        "MMM d, yyyy",
        "MMMM d, yyyy",
        "d MMM yyyy",
        "d MMMM yyyy",
        "MMM d yyyy",
        "MMMM d yyyy",
        "yyyy/MM/dd",
        "yyyy.MM.dd",
        "dd-MM-yyyy"
    )

    private val threadLocalDisplayFormatters = object : ThreadLocal<Array<SimpleDateFormat>>() {
        override fun initialValue(): Array<SimpleDateFormat> {
            val utc = TimeZone.getTimeZone("UTC")
            return Array(extraDisplayPatterns.size) { i ->
                SimpleDateFormat(extraDisplayPatterns[i], Locale.US).apply {
                    timeZone = utc
                    isLenient = false
                }
            }
        }
    }

    private val exactDayCache = object : LinkedHashMap<String, Int>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean {
            return size > 2048
        }
    }

    private val ordinalSuffixRegex = Regex("""(\d+)(st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)
    private val relativeAgoRegex = Regex(
        """\b(\d+)\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days|w|wk|wks|week|weeks|mo|mon|month|months|y|yr|yrs|year|years)\s+ago\b""",
        RegexOption.IGNORE_CASE
    )
    private val slashDateRegex = Regex("""^(\d{1,2})[/.](\d{1,2})[/.](\d{4})$""")
    private val pureDurationRegex = Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""")

    fun currentLocalDateKey(
        timeZone: TimeZone = TimeZone.getDefault(),
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }
        return cal.get(Calendar.YEAR) * 10_000 +
            (cal.get(Calendar.MONTH) + 1) * 100 +
            cal.get(Calendar.DAY_OF_MONTH)
    }

    private fun millisToLocalDateKey(millis: Long, timeZone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = millis }
        return cal.get(Calendar.YEAR) * 10_000 +
            (cal.get(Calendar.MONTH) + 1) * 100 +
            cal.get(Calendar.DAY_OF_MONTH)
    }

    /**
     * Parses relative expressions ("today", "yesterday", "2 days ago", "3h ago", "added 1 day ago", "last week")
     * against [nowMillis] in local timezone. Never cached by string so values stay accurate across midnight.
     */
    private fun parseRelativeDateKey(
        clean: String,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Int? {
        val lower = clean.lowercase(Locale.US)
        if (lower == "today" || lower == "just now" || lower.contains("today") || lower.contains("just now")) {
            return millisToLocalDateKey(nowMillis, timeZone)
        }
        if (lower == "yesterday" || lower.contains("yesterday")) {
            return shiftDateKeyDays(millisToLocalDateKey(nowMillis, timeZone), -1)
        }
        if (lower == "last week" || lower.contains("last week")) {
            return shiftDateKeyDays(millisToLocalDateKey(nowMillis, timeZone), -7)
        }
        val rel = relativeAgoRegex.find(lower)
        if (rel != null) {
            val amount = rel.groupValues[1].toLongOrNull() ?: return null
            val unit = rel.groupValues[2]
            val daysAgo = when (unit) {
                "s", "sec", "secs", "second", "seconds",
                "m", "min", "mins", "minute", "minutes",
                "h", "hr", "hrs", "hour", "hours" -> {
                    val unitMs = when {
                        unit.startsWith("s") -> 1_000L
                        unit.startsWith("m") -> 60_000L
                        else -> 3_600_000L
                    }
                    return millisToLocalDateKey(nowMillis - amount * unitMs, timeZone)
                }
                "d", "day", "days" -> amount
                "w", "wk", "wks", "week", "weeks" -> amount * 7L
                "mo", "mon", "month", "months" -> amount * 30L
                "y", "yr", "yrs", "year", "years" -> amount * 365L
                else -> return null
            }
            return shiftDateKeyDays(millisToLocalDateKey(nowMillis, timeZone), -daysAgo.coerceAtMost(36500L).toInt())
        }
        return null
    }

    /**
     * Parses a date string strictly requiring day-level precision (rejects month-only `yyyy-MM` and
     * year-only `yyyy` strings so missing day precision never falsely triggers the NEW badge).
     */
    fun parseExactDayDateKey(
        dateStr: String?,
        nowMillis: Long = System.currentTimeMillis()
    ): Int? {
        val clean = dateStr?.trim().orEmpty()
        if (clean.isEmpty() || clean.equals("null", ignoreCase = true) || pureDurationRegex.matches(clean)) {
            return null
        }

        // Relative expressions are evaluated dynamically against nowMillis (never cached statically).
        val relative = parseRelativeDateKey(clean, nowMillis)
        if (relative != null) return relative

        // Cached absolute/exact-day path
        synchronized(exactDayCache) {
            val cached = exactDayCache[clean]
            if (cached != null) return if (cached == INVALID_DATE_KEY) null else cached
        }

        val resolved = parseExactDayAbsoluteDateKey(clean)
        synchronized(exactDayCache) {
            exactDayCache[clean] = resolved ?: INVALID_DATE_KEY
        }
        return resolved
    }

    private fun parseExactDayAbsoluteDateKey(clean: String): Int? {
        // Reject year-only (yyyy) and month-only (yyyy-MM)
        if (clean.length == 4 && clean.all { it.isDigit() }) return null
        if (clean.length == 7 && clean[4] == '-') return null

        // Fast-path ISO yyyy-MM-dd or yyyy-MM-ddTHH:mm:ss... or yyyy-MM-dd HH:mm:ss
        if (clean.length >= 10 && clean[4] == '-' && clean[7] == '-') {
            val y = clean.substring(0, 4).toIntOrNull()
            val m = clean.substring(5, 7).toIntOrNull()
            val d = clean.substring(8, 10).toIntOrNull()
            if (y != null && y in 1900..2100 && m in 1..12 && d in 1..31) {
                return y * 10_000 + m!! * 100 + d!!
            }
        }

        // Numeric unix epoch (seconds or milliseconds)
        if (clean.length in 10..13 && clean.all { it.isDigit() }) {
            val num = clean.toLongOrNull()
            if (num != null && num > 100_000_000L) {
                val epochMs = if (clean.length <= 10) num * 1000L else num
                return millisToLocalDateKey(epochMs)
            }
        }

        // Slash/dot dd/MM/yyyy or MM/dd/yyyy (only accept unambiguous or US default MM/dd/yyyy)
        val slashMatch = slashDateRegex.matchEntire(clean)
        if (slashMatch != null) {
            val p1 = slashMatch.groupValues[1].toIntOrNull()
            val p2 = slashMatch.groupValues[2].toIntOrNull()
            val y = slashMatch.groupValues[3].toIntOrNull()
            if (p1 != null && p2 != null && y != null && y in 1900..2100) {
                val (m, d) = when {
                    p1 > 12 && p2 in 1..12 -> p2 to p1
                    p2 > 12 && p1 in 1..12 -> p1 to p2
                    p1 in 1..12 && p2 in 1..31 -> p1 to p2
                    else -> return null
                }
                if (m in 1..12 && d in 1..31) return y * 10_000 + m * 100 + d
            }
        }

        // Human display formats (with optional ordinal suffix like "Dec 29th, 2026")
        val normalized = if (ordinalSuffixRegex.containsMatchIn(clean)) {
            ordinalSuffixRegex.replace(clean, "$1")
        } else {
            clean
        }
        val utcTz = TimeZone.getTimeZone("UTC")
        val formatters = threadLocalDisplayFormatters.get()
        if (formatters != null) {
            for (sdf in formatters) {
                try {
                    val parsed = sdf.parse(normalized)
                    if (parsed != null) {
                        val cal = Calendar.getInstance(utcTz).apply { timeInMillis = parsed.time }
                        return cal.get(Calendar.YEAR) * 10_000 +
                            (cal.get(Calendar.MONTH) + 1) * 100 +
                            cal.get(Calendar.DAY_OF_MONTH)
                    }
                } catch (_: Exception) {
                }
            }
        }
        return null
    }

    fun parseDateKey(dateStr: String?): Int? {
        val clean = dateStr?.trim().orEmpty()
        if (clean.isEmpty() || clean.equals("null", ignoreCase = true)) return null

        val exact = parseExactDayDateKey(clean)
        if (exact != null) return exact

        // yyyy-MM -> treat as 1st of month (for sorting/upcoming classification)
        if (clean.length == 7 && clean[4] == '-') {
            val y = clean.substring(0, 4).toIntOrNull()
            val m = clean.substring(5, 7).toIntOrNull()
            if (y != null && m in 1..12) {
                return y * 10_000 + m!! * 100 + 1
            }
        }

        // yyyy -> treat as Jan 1 of year (only upcoming when year > currentYear)
        if (clean.length == 4 && clean.all { it.isDigit() }) {
            val y = clean.toIntOrNull()
            if (y != null) {
                return y * 10_000 + 101
            }
        }

        val utcTz = TimeZone.getTimeZone("UTC")
        val stashMillis = StashDbApiService.parseDateToMillis(clean)
        if (stashMillis != null) {
            val cal = Calendar.getInstance(utcTz).apply { timeInMillis = stashMillis }
            return cal.get(Calendar.YEAR) * 10_000 +
                (cal.get(Calendar.MONTH) + 1) * 100 +
                cal.get(Calendar.DAY_OF_MONTH)
        }
        return null
    }

    fun dateKeyToUtcMillis(dateKey: Int): Long {
        val year = dateKey / 10_000
        val month = ((dateKey / 100) % 100).coerceIn(1, 12) - 1
        val day = (dateKey % 100).coerceIn(1, 31)
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
        }.timeInMillis
    }

    fun classifyDate(
        dateStr: String?,
        todayDateKey: Int = currentLocalDateKey()
    ): ReleaseStatus {
        val dateKey = parseDateKey(dateStr) ?: return ReleaseStatus.UNKNOWN
        return if (dateKey > todayDateKey) ReleaseStatus.UPCOMING else ReleaseStatus.RELEASED
    }

    /**
     * Returns true when a scene's exact-day release date is today or within [maxAgeDays] days ago
     * (inclusive) and is NOT an upcoming future release.
     */
    fun isRecentNewScene(
        scene: StashScene,
        maxAgeDays: Int = 3,
        todayDateKey: Int = currentLocalDateKey()
    ): Boolean = isRecentNewDate(scene.date, maxAgeDays = maxAgeDays, todayDateKey = todayDateKey)

    fun isRecentNewDate(
        dateStr: String?,
        maxAgeDays: Int = 3,
        todayDateKey: Int = currentLocalDateKey()
    ): Boolean {
        val dateKey = parseExactDayDateKey(dateStr) ?: return false
        if (dateKey > todayDateKey) return false
        val ageDays = ((dateKeyToUtcMillis(todayDateKey) - dateKeyToUtcMillis(dateKey)) / 86_400_000L)
        return ageDays in 0L..maxAgeDays.toLong().coerceAtLeast(0L)
    }

    fun shiftDateKeyDays(dateKey: Int, deltaDays: Int): Int {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = dateKeyToUtcMillis(dateKey)
            add(Calendar.DAY_OF_MONTH, deltaDays)
        }
        return cal.get(Calendar.YEAR) * 10_000 +
            (cal.get(Calendar.MONTH) + 1) * 100 +
            cal.get(Calendar.DAY_OF_MONTH)
    }

    fun classifyScene(
        scene: StashScene,
        todayDateKey: Int = currentLocalDateKey()
    ): ReleaseStatus = classifyDate(scene.date, todayDateKey)

    fun isUpcomingScene(
        scene: StashScene,
        todayDateKey: Int = currentLocalDateKey()
    ): Boolean = classifyScene(scene, todayDateKey) == ReleaseStatus.UPCOMING

    fun formatReleaseDateLabel(dateStr: String?): String {
        val clean = dateStr?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        val key = parseDateKey(clean) ?: return clean
        val millis = dateKeyToUtcMillis(key)
        return try {
            SimpleDateFormat("MMM d, yyyy", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(java.util.Date(millis))
        } catch (_: Exception) {
            clean
        }
    }

    /**
     * Orders scenes for Release Date / Latest feeds:
     * All dated scenes (including upcoming pre-releases) are sorted naturally newest-first,
     * followed by scenes without a parseable date at the bottom preserving original order.
     */
    fun sortWithReleasedFirst(
        scenes: List<StashScene>,
        @Suppress("UNUSED_PARAMETER") todayDateKey: Int = currentLocalDateKey()
    ): List<StashScene> {
        if (scenes.size <= 1) return scenes
        val dated = ArrayList<IndexedValue<StashScene>>(scenes.size)
        val unknown = ArrayList<IndexedValue<StashScene>>()

        for ((index, scene) in scenes.withIndex()) {
            val key = parseDateKey(scene.date)
            if (key == null) {
                unknown.add(IndexedValue(index, scene))
            } else {
                dated.add(IndexedValue(index, scene))
            }
        }

        dated.sortWith(
            compareByDescending<IndexedValue<StashScene>> { parseDateKey(it.value.date) ?: 0 }
                .thenBy { it.index }
        )

        if (unknown.isEmpty()) {
            return dated.map { it.value }
        }

        return buildList(scenes.size) {
            dated.forEach { add(it.value) }
            unknown.forEach { add(it.value) }
        }
    }

    /**
     * Orders scenes for Oldest-first (`Old`) Release Date feeds:
     * All dated scenes are sorted chronologically oldest-first,
     * followed by scenes without a parseable date at the bottom preserving original order.
     */
    fun sortWithOldestFirst(
        scenes: List<StashScene>,
        @Suppress("UNUSED_PARAMETER") todayDateKey: Int = currentLocalDateKey()
    ): List<StashScene> {
        if (scenes.size <= 1) return scenes
        val dated = ArrayList<IndexedValue<StashScene>>(scenes.size)
        val unknown = ArrayList<IndexedValue<StashScene>>()

        for ((index, scene) in scenes.withIndex()) {
            val key = parseDateKey(scene.date)
            if (key == null) {
                unknown.add(IndexedValue(index, scene))
            } else {
                dated.add(IndexedValue(index, scene))
            }
        }

        dated.sortWith(
            compareBy<IndexedValue<StashScene>> { parseDateKey(it.value.date) ?: Int.MAX_VALUE }
                .thenBy { it.index }
        )

        if (unknown.isEmpty()) {
            return dated.map { it.value }
        }

        return buildList(scenes.size) {
            dated.forEach { add(it.value) }
            unknown.forEach { add(it.value) }
        }
    }

    /**
     * Preserves natural server/relevance order across Trending, Popularity, and Search feeds
     * without demoting upcoming releases to the bottom.
     */
    fun demoteUpcomingAfterReleased(
        scenes: List<StashScene>,
        @Suppress("UNUSED_PARAMETER") todayDateKey: Int = currentLocalDateKey()
    ): List<StashScene> = scenes
}
