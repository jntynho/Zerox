package com.example.network.p2p

import android.content.Context
import android.content.SharedPreferences
import com.example.downloads.DownloadStorage
import com.example.network.debrid.DebridErrorType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale

data class P2pConfig(
    val enabled: Boolean = false,
    val autoFallbackOnDebridExpired: Boolean = true,
    val showSeedersOverlay: Boolean = true,
    val cacheLimitMb: Int = DEFAULT_CACHE_LIMIT_MB,
    val autoFallbackActive: Boolean = false
) {
    companion object {
        const val DEFAULT_CACHE_LIMIT_MB = 1536
        val CACHE_LIMIT_OPTIONS_MB = listOf(512, 1024, 1536, 3072, 5120)
    }
}

/**
 * Lightweight SharedPreferences-backed configuration store for the P2P torrent engine.
 * Keeps startup overhead negligible and avoids unnecessary database migrations.
 */
object P2pSettings {
    private const val PREFS_NAME = "p2p_torrent_prefs_v1"
    private const val KEY_ENABLED = "p2p_enabled"
    private const val KEY_AUTO_FALLBACK = "p2p_auto_fallback_debrid_expired"
    private const val KEY_SHOW_SEEDERS = "p2p_show_seeders_overlay"
    private const val KEY_CACHE_LIMIT_MB = "p2p_cache_limit_mb"
    private const val CACHE_DIR_NAME = "p2p_stream_cache"
    private const val DOWNLOAD_TEMP_PREFIX = ".p2p_"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var hydrated = false

    private val _config = MutableStateFlow(P2pConfig())
    val config: StateFlow<P2pConfig> = _config.asStateFlow()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun initialize(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!hydrated) {
            hydrate(ctx)
        }
    }

    fun hydrate(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val p = prefs(ctx)
        val loaded = P2pConfig(
            enabled = p.getBoolean(KEY_ENABLED, false),
            autoFallbackOnDebridExpired = p.getBoolean(KEY_AUTO_FALLBACK, true),
            showSeedersOverlay = p.getBoolean(KEY_SHOW_SEEDERS, true),
            cacheLimitMb = p.getInt(KEY_CACHE_LIMIT_MB, P2pConfig.DEFAULT_CACHE_LIMIT_MB)
                .takeIf { it in P2pConfig.CACHE_LIMIT_OPTIONS_MB }
                ?: P2pConfig.DEFAULT_CACHE_LIMIT_MB,
            autoFallbackActive = _config.value.autoFallbackActive
        )
        _config.value = loaded
        hydrated = true
    }

    fun currentConfig(): P2pConfig {
        val ctx = appContext
        if (!hydrated && ctx != null) {
            hydrate(ctx)
        }
        return _config.value
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        hydrated = true
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        _config.value = _config.value.copy(
            enabled = enabled,
            autoFallbackActive = if (enabled) false else _config.value.autoFallbackActive
        )
        if (!enabled) {
            P2pTorrentEngine.stopActiveStream()
        }
    }

    fun setAutoFallbackOnDebridExpired(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        hydrated = true
        prefs(ctx).edit().putBoolean(KEY_AUTO_FALLBACK, enabled).apply()
        _config.value = _config.value.copy(
            autoFallbackOnDebridExpired = enabled,
            autoFallbackActive = if (!enabled) false else _config.value.autoFallbackActive
        )
    }

    fun setShowSeedersOverlay(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        hydrated = true
        prefs(ctx).edit().putBoolean(KEY_SHOW_SEEDERS, enabled).apply()
        _config.value = _config.value.copy(showSeedersOverlay = enabled)
    }

    fun setCacheLimitMb(context: Context, limitMb: Int) {
        val ctx = context.applicationContext
        appContext = ctx
        hydrated = true
        val safeLimit = if (limitMb in P2pConfig.CACHE_LIMIT_OPTIONS_MB) {
            limitMb
        } else {
            P2pConfig.DEFAULT_CACHE_LIMIT_MB
        }
        prefs(ctx).edit().putInt(KEY_CACHE_LIMIT_MB, safeLimit).apply()
        _config.value = _config.value.copy(cacheLimitMb = safeLimit)
    }

    /**
     * Marks a session-scoped auto-fallback as active without permanently overriding
     * the user's manual [P2pConfig.enabled] preference.
     */
    fun markDebridFallbackActive(active: Boolean) {
        _config.value = _config.value.copy(autoFallbackActive = active)
    }

    fun isDebridExpiredOrUnavailable(errorType: DebridErrorType): Boolean {
        return when (errorType) {
            DebridErrorType.NotPremium,
            DebridErrorType.InvalidKey,
            DebridErrorType.AccountLimit,
            DebridErrorType.RateLimited -> true
            else -> false
        }
    }

    fun shouldAutoFallbackOnDebridError(errorType: DebridErrorType): Boolean {
        return when (errorType) {
            DebridErrorType.NotPremium,
            DebridErrorType.InvalidKey,
            DebridErrorType.AccountLimit,
            DebridErrorType.RateLimited,
            DebridErrorType.Timeout,
            DebridErrorType.Network,
            DebridErrorType.NotCached,
            DebridErrorType.Unknown -> true
            DebridErrorType.Infringing,
            DebridErrorType.FileNotFound,
            DebridErrorType.Unsupported -> false
        }
    }

    fun shouldUseP2pOnDebridResult(
        hasAnyDebridKey: Boolean,
        errorType: DebridErrorType?
    ): Boolean {
        val cfg = currentConfig()
        if (cfg.enabled) return true
        if (!cfg.autoFallbackOnDebridExpired) return false
        if (!hasAnyDebridKey) return true
        return errorType != null && shouldAutoFallbackOnDebridError(errorType)
    }

    fun requireContext(): Context? = appContext

    fun getCacheDir(context: Context): File {
        val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            runCatching { noMedia.createNewFile() }
        }
        return dir
    }

    private fun orphanedDownloadTempDirs(context: Context): List<File> {
        val downloadsDir = runCatching { DownloadStorage.getDownloadsDir(context) }.getOrNull()
            ?: return emptyList()
        if (!downloadsDir.exists()) return emptyList()
        return downloadsDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(DOWNLOAD_TEMP_PREFIX) }
            ?.filter { dir ->
                val hash = dir.name.removePrefix(DOWNLOAD_TEMP_PREFIX).lowercase(Locale.US)
                !P2pTorrentEngine.hasActiveDownloadForHash(hash)
            }
            ?: emptyList()
    }

    fun getCacheSizeBytes(context: Context): Long {
        val streamDir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        val streamBytes = if (streamDir.exists()) {
            runCatching {
                streamDir.walkTopDown().filter { it.isFile && it.name != ".nomedia" }.sumOf { it.length() }
            }.getOrDefault(0L)
        } else {
            0L
        }
        val tempDownloadBytes = orphanedDownloadTempDirs(context).sumOf { dir ->
            runCatching {
                dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }.getOrDefault(0L)
        }
        return streamBytes + tempDownloadBytes
    }

    fun clearCache(context: Context) {
        P2pTorrentEngine.stopAllStreams()
        val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        if (dir.exists()) {
            runCatching {
                dir.listFiles()?.forEach { child ->
                    if (child.name != ".nomedia") {
                        child.deleteRecursively()
                    }
                }
            }
        }
        val downloadsDir = runCatching { DownloadStorage.getDownloadsDir(context) }.getOrNull()
        if (downloadsDir != null && downloadsDir.exists()) {
            runCatching {
                downloadsDir.listFiles()
                    ?.filter { it.isDirectory && it.name.startsWith(DOWNLOAD_TEMP_PREFIX) }
                    ?.forEach { it.deleteRecursively() }
            }
        }
    }

    fun enforceCacheLimit(context: Context, excludeHash: String? = null) {
        val limitBytes = currentConfig().cacheLimitMb.toLong() * 1024L * 1024L
        val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) return
        val normalizedExclude = excludeHash?.lowercase(Locale.US)
        val entries = dir.listFiles()
            ?.filter { it.name != ".nomedia" }
            ?.filter { entry ->
                normalizedExclude == null || !entry.name.lowercase(Locale.US).contains(normalizedExclude)
            }
            ?.sortedBy { it.lastModified() }
            ?: return

        var totalBytes = runCatching {
            dir.walkTopDown().filter { it.isFile && it.name != ".nomedia" }.sumOf { it.length() }
        }.getOrDefault(0L)
        for (entry in entries) {
            if (totalBytes <= limitBytes) break
            val entryBytes = runCatching {
                if (entry.isDirectory) {
                    entry.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                } else {
                    entry.length()
                }
            }.getOrDefault(0L)
            if (runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                totalBytes -= entryBytes
            }
        }
    }

    fun formatCacheLimitLabel(limitMb: Int): String {
        return when {
            limitMb >= 1024 -> {
                val gb = limitMb / 1024.0
                if (gb % 1.0 == 0.0) "${gb.toInt()} GB" else String.format(Locale.US, "%.1f GB", gb)
            }
            else -> "$limitMb MB"
        }
    }
}
