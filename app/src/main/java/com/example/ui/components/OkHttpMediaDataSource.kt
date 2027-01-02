package com.example.ui.components

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.Locale

/**
 * Process-wide LRU in-memory cache for pre-probed HLS master playlists (primarily Chaturbate
 * `/v1/edge/streams/.../llhls.m3u8?token=...`, whose signed JWE `token=` is single-use and returns
 * HTTP 403 if fetched a second time by ExoPlayer).
 *
 * Only populated by [com.example.network.ChaturbateClient] with already-absolutized #EXTM3U
 * master playlist content; non-Chaturbate streams never enter this cache.
 */
object ChaturbateMasterPlaylistCache {
    data class Entry(
        val effectiveUri: String,
        val bytes: ByteArray,
        val responseHeaders: Map<String, List<String>>,
        val cachedAtMs: Long = System.currentTimeMillis()
    )

    private const val MAX_ENTRIES = 24
    private const val TTL_MS = 15L * 60L * 1000L

    private val entries = object : LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    private fun normalizeKey(url: String?): String =
        url?.trim()?.substringBefore('#').orEmpty()

    fun put(
        requestUrl: String,
        effectiveUri: String,
        playlistText: String,
        contentType: String = "application/vnd.apple.mpegurl"
    ) {
        val cleanText = playlistText.trimStart { it == '\uFEFF' || it.isWhitespace() }
        if (!cleanText.startsWith("#EXTM3U")) return
        val keyA = normalizeKey(requestUrl)
        val keyB = normalizeKey(effectiveUri)
        if (keyA.isBlank() && keyB.isBlank()) return
        val entry = Entry(
            effectiveUri = keyB.ifBlank { keyA },
            bytes = cleanText.toByteArray(Charsets.UTF_8),
            responseHeaders = mapOf("Content-Type" to listOf(contentType))
        )
        synchronized(entries) {
            if (keyA.isNotBlank()) entries[keyA] = entry
            if (keyB.isNotBlank() && keyB != keyA) entries[keyB] = entry
        }
    }

    fun get(url: String?): Entry? {
        val key = normalizeKey(url)
        if (key.isBlank()) return null
        val now = System.currentTimeMillis()
        synchronized(entries) {
            val entry = entries[key] ?: return null
            if (now - entry.cachedAtMs > TTL_MS) {
                entries.remove(key)
                return null
            }
            return entry
        }
    }

    fun invalidate(url: String?) {
        val key = normalizeKey(url)
        if (key.isBlank()) return
        synchronized(entries) {
            val removed = entries.remove(key)
            if (removed != null && removed.effectiveUri != key) {
                entries.remove(removed.effectiveUri)
            }
        }
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
        }
    }
}

/**
 * Media3 HttpDataSource backed by OkHttp (NetworkClient.mediaHttpClient).
 *
 * Key advantages over Android's legacy DefaultHttpDataSource (HttpURLConnection):
 * 1. Shares NetworkClient.ipv4FirstDns with VideoResolvers so IP-bound CDN tokens
 *    (such as Pornhub `ipa=<IPv4>` signed HLS/MP4 streams) never fail with HTTP 403/410
 *    due to dual-stack IPv6 vs IPv4 mismatches.
 * 2. Uses HTTP/2, OkHttp's TLS/ALPN stack, and the shared ConnectionPool for fast HLS segments.
 * 3. Applies host-scoped header hygiene (e.g. guaranteeing Referer/Origin on Pornhub & Chaturbate
 *    CDN hosts while never leaking site session cookies cross-domain to edge servers).
 */
@OptIn(UnstableApi::class)
class OkHttpMediaDataSource(
    private val callFactory: Call.Factory,
    private val userAgent: String,
    private val defaultRequestProperties: HttpDataSource.RequestProperties? = null
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {

    private val requestProperties = HttpDataSource.RequestProperties()

    private var dataSpec: DataSpec? = null
    @Volatile
    private var activeCall: Call? = null
    private var response: Response? = null
    private var responseByteStream: InputStream? = null
    private var cachedEffectiveUri: Uri? = null
    private var cachedResponseHeaders: Map<String, List<String>> = emptyMap()
    private var opened: Boolean = false
    private var bytesToRead: Long = 0L
    private var bytesRead: Long = 0L

    override fun getUri(): Uri? {
        return cachedEffectiveUri
            ?: response?.request?.url?.toString()?.let { Uri.parse(it) }
            ?: dataSpec?.uri
    }

    override fun getResponseCode(): Int {
        return if (cachedEffectiveUri != null) 200 else (response?.code ?: -1)
    }

    override fun getResponseHeaders(): Map<String, List<String>> {
        return if (cachedEffectiveUri != null) {
            cachedResponseHeaders
        } else {
            response?.headers?.toMultimap() ?: emptyMap()
        }
    }

    override fun setRequestProperty(name: String, value: String) {
        requestProperties.set(name, value)
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0L
        bytesToRead = 0L
        cachedEffectiveUri = null
        cachedResponseHeaders = emptyMap()
        transferInitializing(dataSpec)

        val rawUriString = dataSpec.uri.toString()
        val cachedMaster = ChaturbateMasterPlaylistCache.get(rawUriString)
        if (cachedMaster != null) {
            val allBytes = cachedMaster.bytes
            val totalSize = allBytes.size.toLong()
            if (dataSpec.position > totalSize) {
                throw HttpDataSource.HttpDataSourceException(
                    androidx.media3.datasource.DataSourceException(
                        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                    ),
                    dataSpec,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            val start = dataSpec.position.coerceAtLeast(0L).toInt()
            val available = (allBytes.size - start).toLong().coerceAtLeast(0L)
            val length = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                dataSpec.length.coerceAtMost(available).coerceAtLeast(0L)
            } else {
                available
            }
            response = null
            responseByteStream = ByteArrayInputStream(allBytes, start, length.toInt())
            bytesToRead = length
            cachedEffectiveUri = Uri.parse(cachedMaster.effectiveUri)
            cachedResponseHeaders = cachedMaster.responseHeaders
            opened = true
            transferStarted(dataSpec)
            return bytesToRead
        }

        val request = buildOkHttpRequest(dataSpec)
        val call = callFactory.newCall(request)
        activeCall = call
        val executedResponse = try {
            call.execute()
        } catch (e: IOException) {
            if (activeCall === call) activeCall = null
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        response = executedResponse
        val responseBody = executedResponse.body
        val responseCode = executedResponse.code

        if (!executedResponse.isSuccessful) {
            val errorBodyBytes = try {
                responseBody?.bytes() ?: ByteArray(0)
            } catch (_: IOException) {
                ByteArray(0)
            }
            val headersMap = executedResponse.headers.toMultimap()
            closeConnectionQuietly()

            if (responseCode == 416) {
                val documentSize = HttpUtil.getDocumentSize(
                    executedResponse.header("Content-Range")
                )
                if (dataSpec.position == documentSize) {
                    opened = true
                    transferStarted(dataSpec)
                    return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else 0L
                }
            }

            val cause = if (responseCode == 416) {
                androidx.media3.datasource.DataSourceException(
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                )
            } else {
                null
            }
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                executedResponse.message,
                cause,
                headersMap,
                dataSpec,
                errorBodyBytes
            )
        }

        responseByteStream = responseBody?.byteStream()

        // Determine bytes to skip if the server ignored our Range request (HTTP 200 instead of 206)
        val bytesToSkip = if (responseCode == 200 && dataSpec.position != 0L) {
            dataSpec.position
        } else {
            0L
        }

        val contentLength = responseBody?.contentLength() ?: C.LENGTH_UNSET.toLong()
        bytesToRead = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            contentLength != C.LENGTH_UNSET.toLong() -> (contentLength - bytesToSkip).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)

        if (bytesToSkip > 0L) {
            try {
                skipFully(bytesToSkip, dataSpec)
            } catch (e: HttpDataSource.HttpDataSourceException) {
                closeConnectionQuietly()
                throw e
            }
        }

        return bytesToRead
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val bytesRemaining = bytesToRead - bytesRead
            if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT
        }

        val readLength = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesToRead - bytesRead).toInt()
        } else {
            length
        }

        val stream = responseByteStream ?: return C.RESULT_END_OF_INPUT
        val readResult = try {
            stream.read(buffer, offset, readLength)
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec ?: DataSpec(Uri.EMPTY),
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }

        if (readResult == -1) {
            return C.RESULT_END_OF_INPUT
        }

        bytesRead += readResult.toLong()
        bytesTransferred(readResult)
        return readResult
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
            closeConnectionQuietly()
        } else {
            closeConnectionQuietly()
        }
        cachedEffectiveUri = null
        cachedResponseHeaders = emptyMap()
        dataSpec = null
    }

    private fun closeConnectionQuietly() {
        val callToCancel = activeCall
        activeCall = null
        try {
            callToCancel?.cancel()
        } catch (_: Exception) {
        }
        try {
            responseByteStream?.close()
        } catch (_: Exception) {
        } finally {
            responseByteStream = null
        }
        try {
            response?.close()
        } catch (_: Exception) {
        } finally {
            response = null
        }
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    private fun skipFully(bytesToSkip: Long, dataSpec: DataSpec) {
        val stream = responseByteStream ?: return
        var remaining = bytesToSkip
        val skipBuffer = ByteArray(4096)
        while (remaining > 0L) {
            if (Thread.currentThread().isInterrupted) {
                throw HttpDataSource.HttpDataSourceException(
                    InterruptedIOException(),
                    dataSpec,
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            val read = try {
                stream.read(skipBuffer, 0, minOf(remaining, skipBuffer.size.toLong()).toInt())
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    dataSpec,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            if (read == -1) {
                throw HttpDataSource.HttpDataSourceException(
                    dataSpec,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            remaining -= read.toLong()
            bytesTransferred(read)
        }
    }

    private fun buildOkHttpRequest(dataSpec: DataSpec): Request {
        val rawUrl = dataSpec.uri.toString()
        val parsedUrl = rawUrl.toHttpUrlOrNull()
            ?: throw HttpDataSource.HttpDataSourceException(
                "Malformed URL: $rawUrl",
                dataSpec,
                PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )

        val mergedHeaders = buildEffectiveHeaders(
            requestUrl = rawUrl,
            userAgent = userAgent,
            defaultHeaders = defaultRequestProperties?.snapshot.orEmpty(),
            instanceHeaders = requestProperties.snapshot,
            specHeaders = dataSpec.httpRequestHeaders
        )

        val builder = Request.Builder().url(parsedUrl)
        mergedHeaders.forEach { (k, v) ->
            builder.header(k, v)
        }

        val rangeHeader = HttpUtil.buildRangeRequestHeader(dataSpec.position, dataSpec.length)
        if (!rangeHeader.isNullOrBlank()) {
            builder.header("Range", rangeHeader)
        }

        if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            builder.header("Accept-Encoding", "identity")
        }

        val method = dataSpec.httpMethodString
        val body = when {
            dataSpec.httpBody != null -> dataSpec.httpBody!!.toRequestBody(null)
            dataSpec.httpMethod == DataSpec.HTTP_METHOD_POST -> ByteArray(0).toRequestBody("application/octet-stream".toMediaTypeOrNull())
            else -> null
        }
        builder.method(method, body)
        return builder.build()
    }

    class Factory(
        private val callFactory: Call.Factory
    ) : HttpDataSource.Factory {
        private val defaultRequestProperties = HttpDataSource.RequestProperties()
        private var userAgent: String = PlayerFactory.DEFAULT_UA

        fun setUserAgent(userAgent: String): Factory {
            this.userAgent = userAgent
            return this
        }

        override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): Factory {
            this.defaultRequestProperties.clearAndSet(defaultRequestProperties)
            return this
        }

        override fun createDataSource(): HttpDataSource {
            return OkHttpMediaDataSource(
                callFactory = callFactory,
                userAgent = userAgent,
                defaultRequestProperties = defaultRequestProperties
            )
        }
    }

    companion object {
        /**
         * Internal sentinel header indicating that caller-supplied minimal headers must be sent
         * verbatim without injecting cross-origin Referer / Origin / Sec-* headers.
         * Stripped automatically before sending requests on the wire.
         */
        const val HEADER_RAW_HEADERS = "X-Goony-Raw-Headers"

        /**
         * Returns true if the URL belongs to a Pornhub media CDN host where
         * `www.pornhub.com` session cookies should NOT be forwarded cross-domain.
         */
        fun isPornhubCdnHost(url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
                ?: return url.contains("phncdn.com", ignoreCase = true) ||
                    url.contains("phprcdn.com", ignoreCase = true) ||
                    url.contains("pornhubcdn.com", ignoreCase = true)
            return host == "phncdn.com" ||
                host.endsWith(".phncdn.com") ||
                host == "phprcdn.com" ||
                host.endsWith(".phprcdn.com") ||
                host == "pornhubcdn.com" ||
                host.endsWith(".pornhubcdn.com")
        }

        /**
         * Returns true if the URL belongs to a Chaturbate media CDN host where
         * `chaturbate.com` session cookies should NOT be forwarded cross-domain and
         * Chromium CORS/fetch headers should match the API request fingerprint.
         */
        fun isChaturbateCdnHost(url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
                ?: return url.contains("mmcdn.", ignoreCase = true) ||
                    url.contains("highwebmedia.", ignoreCase = true) ||
                    url.contains("doppiocdn.", ignoreCase = true)
            return host.startsWith("mmcdn.") ||
                host.contains(".mmcdn.") ||
                host.startsWith("highwebmedia.") ||
                host.contains(".highwebmedia.") ||
                host.startsWith("doppiocdn.") ||
                host.contains(".doppiocdn.")
        }

        /**
         * Unified live-stream detection covering Chaturbate CDNs, LL-HLS, sfm4s CMAF playlists,
         * cb_live_ tags, and RTSP streams.
         */
        fun isLiveStreamUrl(url: String, isLiveHint: Boolean = false): Boolean {
            if (isLiveHint) return true
            if (url.isBlank()) return false
            val lower = url.lowercase(Locale.US)
            return isChaturbateCdnHost(url) ||
                lower.contains("cb_live_") ||
                lower.contains("llhls.m3u8") ||
                lower.contains("playlist_sfm4s.m3u8") ||
                lower.startsWith("rtsp://") ||
                lower.startsWith("rtsps://")
        }

        /**
         * Builds clean, host-scoped HTTP headers for a media request.
         * Strips foreign site cookies when targeting cross-domain CDN edge hosts and guarantees
         * browser-matching `Referer`, `Origin`, `Accept`, `User-Agent`, and (for Chaturbate CDNs)
         * matching Chromium `Sec-Ch-Ua` / `Sec-Fetch-*` CORS headers.
         */
        fun buildEffectiveHeaders(
            requestUrl: String,
            userAgent: String,
            defaultHeaders: Map<String, String> = emptyMap(),
            instanceHeaders: Map<String, String> = emptyMap(),
            specHeaders: Map<String, String> = emptyMap()
        ): Map<String, String> {
            val merged = LinkedHashMap<String, String>()

            fun putCaseInsensitive(key: String, value: String) {
                val existingKey = merged.keys.firstOrNull { it.equals(key, ignoreCase = true) }
                if (existingKey != null && existingKey != key) {
                    merged.remove(existingKey)
                }
                merged[key] = value
            }

            defaultHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }
            instanceHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }
            specHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }

            val rawHeaderKey = merged.keys.firstOrNull { it.equals(HEADER_RAW_HEADERS, ignoreCase = true) }
            val useRawHeaders = rawHeaderKey != null
            if (rawHeaderKey != null) {
                merged.remove(rawHeaderKey)
            }

            if (merged.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                putCaseInsensitive("User-Agent", userAgent)
            }
            if (merged.keys.none { it.equals("Accept", ignoreCase = true) }) {
                putCaseInsensitive("Accept", "*/*")
            }

            if (isPornhubCdnHost(requestUrl)) {
                // Never forward www.pornhub.com cookies cross-domain to *.phncdn.com CDN edge servers
                val cookieKey = merged.keys.firstOrNull { it.equals("Cookie", ignoreCase = true) }
                if (cookieKey != null) {
                    merged.remove(cookieKey)
                }
                if (merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    putCaseInsensitive("Referer", "https://www.pornhub.com/")
                }
                if (merged.keys.none { it.equals("Origin", ignoreCase = true) }) {
                    putCaseInsensitive("Origin", "https://www.pornhub.com")
                }
            } else if (isChaturbateCdnHost(requestUrl)) {
                // Never forward chaturbate.com session cookies cross-domain to live edge CDN servers
                val cookieKey = merged.keys.firstOrNull { it.equals("Cookie", ignoreCase = true) }
                if (cookieKey != null) {
                    merged.remove(cookieKey)
                }
                if (!useRawHeaders) {
                if (merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    putCaseInsensitive("Referer", "https://chaturbate.com/")
                }
                if (merged.keys.none { it.equals("Origin", ignoreCase = true) }) {
                    putCaseInsensitive("Origin", "https://chaturbate.com")
                }
                if (merged.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
                    putCaseInsensitive("Accept-Language", "en-US,en;q=0.9")
                }
                val effectiveUa = merged.entries
                    .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                    ?.value
                    ?: userAgent
                val chromeMajor = Regex("""Chrome/(\d+)""").find(effectiveUa)?.groupValues?.getOrNull(1) ?: "128"
                if (effectiveUa.contains("Android", ignoreCase = true)) {
                    val brandName = if (effectiveUa.contains("; wv", ignoreCase = true)) {
                        "Android WebView"
                    } else {
                        "Google Chrome"
                    }
                    if (merged.keys.none { it.equals("Sec-Ch-Ua", ignoreCase = true) }) {
                        putCaseInsensitive("Sec-Ch-Ua", "\"Chromium\";v=\"$chromeMajor\", \"Not;A=Brand\";v=\"24\", \"$brandName\";v=\"$chromeMajor\"")
                    }
                    if (merged.keys.none { it.equals("Sec-Ch-Ua-Mobile", ignoreCase = true) }) {
                        putCaseInsensitive("Sec-Ch-Ua-Mobile", "?1")
                    }
                    if (merged.keys.none { it.equals("Sec-Ch-Ua-Platform", ignoreCase = true) }) {
                        putCaseInsensitive("Sec-Ch-Ua-Platform", "\"Android\"")
                    }
                } else {
                    if (merged.keys.none { it.equals("Sec-Ch-Ua", ignoreCase = true) }) {
                        putCaseInsensitive("Sec-Ch-Ua", "\"Chromium\";v=\"$chromeMajor\", \"Not;A=Brand\";v=\"24\", \"Google Chrome\";v=\"$chromeMajor\"")
                    }
                    if (merged.keys.none { it.equals("Sec-Ch-Ua-Mobile", ignoreCase = true) }) {
                        putCaseInsensitive("Sec-Ch-Ua-Mobile", "?0")
                    }
                    if (merged.keys.none { it.equals("Sec-Ch-Ua-Platform", ignoreCase = true) }) {
                        putCaseInsensitive("Sec-Ch-Ua-Platform", "\"Windows\"")
                    }
                }
                if (merged.keys.none { it.equals("Sec-Fetch-Dest", ignoreCase = true) }) {
                    putCaseInsensitive("Sec-Fetch-Dest", "empty")
                }
                if (merged.keys.none { it.equals("Sec-Fetch-Mode", ignoreCase = true) }) {
                    putCaseInsensitive("Sec-Fetch-Mode", "cors")
                }
                if (merged.keys.none { it.equals("Sec-Fetch-Site", ignoreCase = true) }) {
                    val sourceHost = merged.entries
                        .firstOrNull { it.key.equals("Origin", ignoreCase = true) }?.value
                        ?.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
                        ?: merged.entries
                            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
                            ?.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
                    val targetHost = requestUrl.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
                    val secFetchSite = when {
                        sourceHost != null && targetHost != null && sourceHost == targetHost -> "same-origin"
                        sourceHost != null && targetHost != null &&
                            (sourceHost.endsWith(".$targetHost") || targetHost.endsWith(".$sourceHost")) -> "same-site"
                        else -> "cross-site"
                    }
                    putCaseInsensitive("Sec-Fetch-Site", secFetchSite)
                }
                }
            }

            return merged
        }
    }
}
