package com.example.network.p2p

import android.content.Context
import android.util.Log
import com.example.downloads.DownloadStorage
import com.example.network.debrid.DebridFileInfo
import com.example.network.debrid.VideoFilePicker
import com.example.network.torrent.MagnetParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.TorrentAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

data class P2pStreamStats(
    val infoHash: String,
    val filename: String = "",
    val seeders: Int = 0,
    val peers: Int = 0,
    val downloadSpeedBytesPerSec: Long = 0L,
    val progressPercent: Int = 0,
    val bufferedPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val isMetadataLoading: Boolean = true,
    val isReady: Boolean = false,
    val statusText: String = "Connecting to P2P swarm..."
)

data class P2pStreamSession(
    val infoHash: String,
    val streamUrl: String,
    val filename: String,
    val sizeBytes: Long,
    val format: String,
    val seeders: Int
)

/**
 * Lazy-initialized P2P torrent streaming engine powered by libtorrent4j (ARM64 native).
 * Starts native session only when a P2P stream or download is actually requested.
 */
object P2pTorrentEngine {
    private const val TAG = "P2pTorrentEngine"
    private const val METADATA_TIMEOUT_MS = 45_000L
    private const val INITIAL_BUFFER_TIMEOUT_MS = 45_000L
    // Must remain strictly lower than PlayerFactory's P2P OkHttp readTimeout (48s)
    private const val READ_PIECE_TIMEOUT_MS = 38_000L
    private const val MIN_INITIAL_BUFFER_BYTES = 4L * 1024L * 1024L
    private const val HEAD_PRIORITY_BYTES = 10L * 1024L * 1024L
    private const val TAIL_PRIORITY_BYTES = 6L * 1024L * 1024L
    private const val LOOKAHEAD_PIECES = 12
    private const val PIECE_WAIT_POLL_MS = 50L

    private val PUBLIC_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://explodie.org:6969/announce",
        "udp://open.demonii.com:1337/announce",
        "https://tracker.tamersunion.org:443/announce"
    )

    private val sessionMutex = Mutex()
    private val httpServer = P2pLocalHttpServer()

    @Volatile
    private var sessionManager: SessionManager? = null

    @Volatile
    private var activeStreamHandle: TorrentHandle? = null

    @Volatile
    private var activeStreamHash: String? = null

    @Volatile
    private var activeStreamSession: P2pStreamSession? = null

    @Volatile
    private var activeStreamMonitorJob: Thread? = null

    private val activeDownloadHandles = ConcurrentHashMap<String, TorrentHandle>()
    private val activeDownloadHashes = ConcurrentHashMap<String, String>()
    private val torrentErrors = ConcurrentHashMap<String, String>()

    private val _activeStreamStats = MutableStateFlow<P2pStreamStats?>(null)
    val activeStreamStats: StateFlow<P2pStreamStats?> = _activeStreamStats.asStateFlow()

    @Volatile
    private var streamCancelledFlag = AtomicBoolean(false)

    private suspend fun ensureSession(): SessionManager = sessionMutex.withLock {
        val existing = sessionManager
        if (existing != null && existing.isRunning) {
            return@withLock existing
        }
        try {
            val sp = SettingsPack().apply {
                setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
                setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
                setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
                setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
                setInteger(settings_pack.int_types.connections_limit.swigValue(), 120)
                setInteger(settings_pack.int_types.active_downloads.swigValue(), 4)
                setInteger(settings_pack.int_types.active_seeds.swigValue(), 0)
                setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), 256 * 1024)
                setInteger(settings_pack.int_types.request_timeout.swigValue(), 15)
                setInteger(settings_pack.int_types.peer_timeout.swigValue(), 25)
                setString(
                    settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                    "router.bittorrent.com:6881,dht.transmissionbt.com:6881,router.utorrent.com:6881,dht.aelitis.com:6881,dht.libtorrent.org:25401"
                )
            }
            val manager = SessionManager()
            manager.addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(
                    AlertType.TORRENT_ERROR.swig(),
                    AlertType.METADATA_FAILED.swig()
                )

                override fun alert(alert: Alert<*>) {
                    val message = "${alert.what()}: ${alert.message()}"
                    Log.w(TAG, "libtorrent alert: $message")
                    val hash = runCatching {
                        (alert as? TorrentAlert<*>)?.handle()?.infoHash()?.toHex()?.lowercase(Locale.US)
                    }.getOrNull()
                    if (!hash.isNullOrBlank()) {
                        torrentErrors[hash] = message
                    }
                }
            })
            manager.start(SessionParams(sp))
            sessionManager = manager
            return@withLock manager
        } catch (ule: UnsatisfiedLinkError) {
            throw IOException(
                "P2P native engine (ARM64) is not supported on this device architecture (${android.os.Build.SUPPORTED_ABIS.joinToString()}).",
                ule
            )
        } catch (t: Throwable) {
            throw IOException("Failed to initialize P2P engine: ${t.message}", t)
        }
    }

    private fun normalizeMagnetUri(magnetOrHash: String): Pair<String, String> {
        val rawHash = MagnetParser.parseHash(magnetOrHash)?.lowercase(Locale.US)
            ?: throw IOException("Invalid magnet link or torrent hash.")
        val baseMagnet = if (magnetOrHash.trim().startsWith("magnet:", ignoreCase = true)) {
            magnetOrHash.trim()
        } else {
            "magnet:?xt=urn:btih:$rawHash"
        }
        val lowerBase = baseMagnet.lowercase(Locale.US)
        val sb = StringBuilder(baseMagnet)
        for (tracker in PUBLIC_TRACKERS) {
            val encoded = URLEncoder.encode(tracker, "UTF-8")
            if (!lowerBase.contains(tracker.lowercase(Locale.US)) &&
                !lowerBase.contains(encoded.lowercase(Locale.US))
            ) {
                sb.append("&tr=").append(encoded)
            }
        }
        return rawHash to sb.toString()
    }

    private fun effectiveSeeders(st: org.libtorrent4j.TorrentStatus?): Int {
        if (st == null) return 0
        return maxOf(st.numSeeds(), st.listSeeds())
    }

    private fun effectivePeers(st: org.libtorrent4j.TorrentStatus?): Int {
        if (st == null) return 0
        return maxOf(st.numPeers(), st.listPeers())
    }

    private fun formatMetaStatus(seeders: Int, peers: Int): String {
        return if (P2pSettings.currentConfig().showSeedersOverlay) {
            "P2P: Finding metadata • $seeders Seeders • $peers Peers"
        } else {
            "P2P: Finding metadata..."
        }
    }

    private fun formatBufferStatus(bufPct: Int, seeders: Int, speedStr: String): String {
        return buildString {
            append("P2P: Buffering $bufPct%")
            if (P2pSettings.currentConfig().showSeedersOverlay) {
                append(" • $seeders Seeders")
            }
            if (speedStr.isNotEmpty()) append(" • $speedStr")
        }
    }

    private fun formatLiveStatus(seeders: Int, speedStr: String): String {
        return buildString {
            append("P2P")
            if (P2pSettings.currentConfig().showSeedersOverlay) {
                append(" • $seeders Seeders")
            }
            if (speedStr.isNotEmpty()) append(" • $speedStr")
        }
    }

    /**
     * Starts a Stremio-style sequential P2P stream and returns a localhost HTTP Range URL for ExoPlayer.
     */
    suspend fun startStream(
        context: Context,
        magnetOrHash: String,
        episodeHint: String? = null,
        forceRestart: Boolean = false,
        onProgressUpdate: ((String) -> Unit)? = null
    ): P2pStreamSession = withContext(Dispatchers.IO) {
        val (infoHash, magnetUri) = normalizeMagnetUri(magnetOrHash)
        P2pSettings.initialize(context)
        P2pSettings.enforceCacheLimit(context, excludeHash = infoHash)

        // Reuse already active healthy stream for the same infoHash unless forceRestart is requested
        val currentHandle = activeStreamHandle
        val existingSession = activeStreamSession
        val existingStats = _activeStreamStats.value
        if (!forceRestart &&
            activeStreamHash == infoHash &&
            currentHandle != null &&
            currentHandle.isValid &&
            existingSession != null &&
            existingStats?.isReady == true &&
            httpServer.isSourceRegistered(infoHash)
        ) {
            onProgressUpdate?.invoke(existingStats.statusText)
            return@withContext existingSession
        }

        stopActiveStream()
        torrentErrors.remove(infoHash)

        val cancelled = AtomicBoolean(false)
        streamCancelledFlag = cancelled

        val session = ensureSession()
        val saveDir = File(P2pSettings.getCacheDir(context), infoHash).apply { mkdirs() }

        _activeStreamStats.value = P2pStreamStats(
            infoHash = infoHash,
            isMetadataLoading = true,
            statusText = "P2P: Searching peers & metadata..."
        )
        onProgressUpdate?.invoke("P2P: Searching peers & metadata...")

        val params = AddTorrentParams.parseMagnetUri(magnetUri).apply {
            setSavePath(saveDir.absolutePath)
            setFlags(getFlags().or_(TorrentFlags.SEQUENTIAL_DOWNLOAD))
        }

        val handle = addOrReuseTorrent(session, params, infoHash, saveDir)
        activeStreamHandle = handle
        activeStreamHash = infoHash

        try {
            // 1. Wait for torrent metadata — fail immediately if handle invalidates or libtorrent reports error
            val metadataStart = System.currentTimeMillis()
            var lastMetaLog = 0L
            while (true) {
                if (!currentCoroutineContext().isActive || cancelled.get()) {
                    throw CancellationException("P2P stream cancelled")
                }
                if (!handle.isValid) {
                    val err = torrentErrors.remove(infoHash)
                    throw IOException(err ?: "P2P torrent handle became invalid.")
                }
                torrentErrors.remove(infoHash)?.let { err ->
                    throw IOException("P2P error: $err")
                }
                val tf = runCatching { handle.torrentFile() }.getOrNull()
                if (tf != null && tf.isValid) break

                val st = runCatching { handle.status() }.getOrNull()
                val seeders = effectiveSeeders(st)
                val peers = effectivePeers(st)
                val now = System.currentTimeMillis()
                if (now - lastMetaLog >= 700L) {
                    lastMetaLog = now
                    val msg = formatMetaStatus(seeders, peers)
                    _activeStreamStats.value = P2pStreamStats(
                        infoHash = infoHash,
                        seeders = seeders,
                        peers = peers,
                        isMetadataLoading = true,
                        statusText = msg
                    )
                    onProgressUpdate?.invoke(msg)
                }
                if (now - metadataStart > METADATA_TIMEOUT_MS) {
                    throw IOException("P2P metadata timed out (Seeders: $seeders, Peers: $peers).")
                }
                delay(400L)
            }

            val ti: TorrentInfo = handle.torrentFile()
            val fs = ti.files()
            val fileCount = fs.numFiles()
            val fileCandidates = (0 until fileCount).map { idx ->
                DebridFileInfo(
                    id = idx.toString(),
                    name = fs.fileName(idx),
                    sizeBytes = fs.fileSize(idx)
                )
            }
            val bestFile = VideoFilePicker.pickBestVideoFile(fileCandidates, episodeHint)
                ?: throw IOException("No playable video file found in torrent.")
            val selectedFileIndex = bestFile.id.toInt()
            val selectedFileName = bestFile.name
            val selectedFileSize = bestFile.sizeBytes.coerceAtLeast(1L)
            val relativePath = fs.filePath(selectedFileIndex)
            val backingFile = File(saveDir, relativePath)

            val ext = DownloadStorage.detectExtension(selectedFileName, null, null)
            val format = when (ext) {
                "mkv" -> "MKV"
                "webm" -> "WEBM"
                "mov" -> "MOV"
                "ts" -> "TS"
                else -> "MP4"
            }
            val mimeType = DownloadStorage.mimeTypeForExtension(ext)

            // 2. Ignore all non-selected files, prioritize selected file sequentially
            val filePriorities = Array(fileCount) { idx ->
                if (idx == selectedFileIndex) Priority.TOP_PRIORITY else Priority.IGNORE
            }
            handle.prioritizeFiles(filePriorities)
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            handle.resume()

            val pieceLength = ti.pieceLength().toLong().coerceAtLeast(16 * 1024L)
            val fileStartByte = fs.fileOffset(selectedFileIndex)
            val fileEndByte = fileStartByte + selectedFileSize - 1L
            val firstPiece = (fileStartByte / pieceLength).toInt().coerceIn(0, ti.numPieces() - 1)
            val lastPiece = (fileEndByte / pieceLength).toInt().coerceIn(firstPiece, ti.numPieces() - 1)
            val totalFilePieces = (lastPiece - firstPiece + 1).coerceAtLeast(1)

            // Prioritize head (~10 MB) and tail (~6 MB for MP4/MOV moov atom) pieces immediately
            val headCount = ceil(HEAD_PRIORITY_BYTES.toDouble() / pieceLength.toDouble()).toInt()
                .coerceIn(1, totalFilePieces)
            val tailCount = ceil(TAIL_PRIORITY_BYTES.toDouble() / pieceLength.toDouble()).toInt()
                .coerceIn(1, minOf(12, totalFilePieces))

            for (i in 0 until headCount) {
                val pIdx = firstPiece + i
                if (pIdx <= lastPiece) {
                    handle.piecePriority(pIdx, Priority.TOP_PRIORITY)
                    handle.setPieceDeadline(pIdx, (i + 1) * 150)
                }
            }
            if (ext == "mp4" || ext == "mov" || ext == "m4v") {
                for (i in 0 until tailCount) {
                    val pIdx = lastPiece - i
                    if (pIdx >= firstPiece) {
                        handle.piecePriority(pIdx, Priority.SIX)
                        handle.setPieceDeadline(pIdx, 400 + i * 180)
                    }
                }
            }

            // 3. Wait for initial playback buffer
            val targetInitialPieces = ceil(MIN_INITIAL_BUFFER_BYTES.toDouble() / pieceLength.toDouble()).toInt()
                .coerceIn(1, minOf(4, totalFilePieces))
            val bufferStart = System.currentTimeMillis()
            while (currentCoroutineContext().isActive && !cancelled.get()) {
                if (!handle.isValid) {
                    throw IOException("P2P torrent handle became invalid while buffering.")
                }
                torrentErrors.remove(infoHash)?.let { err ->
                    throw IOException("P2P error: $err")
                }
                var readyCount = 0
                for (i in 0 until targetInitialPieces) {
                    if (handle.havePiece(firstPiece + i)) readyCount++
                }
                val st = runCatching { handle.status() }.getOrNull()
                val seeders = effectiveSeeders(st)
                val peers = effectivePeers(st)
                val speed = st?.downloadPayloadRate()?.toLong() ?: 0L
                val bufPct = ((readyCount * 100) / targetInitialPieces).coerceIn(0, 100)
                val speedStr = DownloadStorage.formatSpeed(speed)
                val msg = formatBufferStatus(bufPct, seeders, speedStr)
                _activeStreamStats.value = P2pStreamStats(
                    infoHash = infoHash,
                    filename = selectedFileName,
                    seeders = seeders,
                    peers = peers,
                    downloadSpeedBytesPerSec = speed,
                    progressPercent = ((st?.progress() ?: 0f) * 100f).toInt().coerceIn(0, 100),
                    bufferedPercent = bufPct,
                    downloadedBytes = st?.totalWantedDone() ?: 0L,
                    totalBytes = selectedFileSize,
                    isMetadataLoading = false,
                    isReady = false,
                    statusText = msg
                )
                onProgressUpdate?.invoke(msg)

                if (readyCount >= targetInitialPieces) break
                if (System.currentTimeMillis() - bufferStart > INITIAL_BUFFER_TIMEOUT_MS) {
                    if (readyCount > 0) break
                    throw IOException("P2P buffering timed out waiting for pieces ($seeders Seeders).")
                }
                delay(350L)
            }

            if (!currentCoroutineContext().isActive || cancelled.get()) {
                throw CancellationException("P2P stream cancelled")
            }

            // 4. Register localhost HTTP Range server source with on-demand piece waiting + seeking
            val source = object : P2pLocalHttpServer.StreamSource {
                override val id: String = infoHash
                override val mimeType: String = mimeType
                override val totalSize: Long = selectedFileSize

                override fun isActive(): Boolean =
                    !cancelled.get() && activeStreamHash == infoHash && handle.isValid

                override fun getBackingFile(): File = backingFile

                override fun awaitAndRead(
                    fileOffset: Long,
                    buffer: ByteArray,
                    length: Int,
                    rafProvider: () -> RandomAccessFile?,
                    cancelled: () -> Boolean
                ): Int {
                    if (fileOffset >= selectedFileSize) return -1
                    val clampedLen = minOf(length.toLong(), selectedFileSize - fileOffset).toInt()
                    val absStart = fileStartByte + fileOffset
                    val absEnd = absStart + clampedLen - 1L
                    val startPiece = (absStart / pieceLength).toInt().coerceIn(firstPiece, lastPiece)
                    val endPiece = (absEnd / pieceLength).toInt().coerceIn(startPiece, lastPiece)

                    // Set urgent deadlines on requested pieces + lookahead window for smooth seeking
                    for (pIdx in startPiece..minOf(lastPiece, endPiece + LOOKAHEAD_PIECES)) {
                        if (!handle.havePiece(pIdx)) {
                            val dist = (pIdx - startPiece).coerceAtLeast(0)
                            runCatching {
                                handle.piecePriority(pIdx, if (dist <= 2) Priority.TOP_PRIORITY else Priority.SIX)
                                handle.setPieceDeadline(pIdx, dist * 120)
                            }
                        }
                    }

                    // Wait until all pieces needed for this read chunk are downloaded
                    val waitStart = System.currentTimeMillis()
                    while (!cancelled() && isActive()) {
                        var allHave = true
                        for (pIdx in startPiece..endPiece) {
                            if (!handle.havePiece(pIdx)) {
                                allHave = false
                                break
                            }
                        }
                        if (allHave) {
                            val raf = rafProvider()
                            if (raf != null) {
                                return runCatching {
                                    P2pLocalHttpServer.readFromRaf(raf, fileOffset, buffer, clampedLen)
                                }.getOrDefault(-1)
                            }
                        }
                        if (System.currentTimeMillis() - waitStart > READ_PIECE_TIMEOUT_MS) {
                            return -1
                        }
                        try {
                            Thread.sleep(PIECE_WAIT_POLL_MS)
                        } catch (_: InterruptedException) {
                            return -1
                        }
                    }
                    return -1
                }
            }

            val streamUrl = httpServer.registerSource(source)
            val initialSt = runCatching { handle.status() }.getOrNull()
            val initialSeeders = effectiveSeeders(initialSt)
            val initialSpeedStr = DownloadStorage.formatSpeed(initialSt?.downloadPayloadRate()?.toLong() ?: 0L)

            val streamSession = P2pStreamSession(
                infoHash = infoHash,
                streamUrl = streamUrl,
                filename = selectedFileName,
                sizeBytes = selectedFileSize,
                format = format,
                seeders = initialSeeders
            )
            activeStreamSession = streamSession

            _activeStreamStats.value = P2pStreamStats(
                infoHash = infoHash,
                filename = selectedFileName,
                seeders = initialSeeders,
                peers = effectivePeers(initialSt),
                downloadSpeedBytesPerSec = initialSt?.downloadPayloadRate()?.toLong() ?: 0L,
                progressPercent = ((initialSt?.progress() ?: 0f) * 100f).toInt().coerceIn(0, 100),
                bufferedPercent = 100,
                downloadedBytes = initialSt?.totalWantedDone() ?: 0L,
                totalBytes = selectedFileSize,
                isMetadataLoading = false,
                isReady = true,
                statusText = formatLiveStatus(initialSeeders, initialSpeedStr)
            )

            // 5. Start lightweight background stats updater while stream plays
            startStreamMonitor(handle, infoHash, selectedFileName, selectedFileSize, cancelled)

            return@withContext streamSession
        } catch (t: Throwable) {
            if (activeStreamHash == infoHash) {
                stopActiveStream()
            }
            throw t
        }
    }

    private fun startStreamMonitor(
        handle: TorrentHandle,
        infoHash: String,
        filename: String,
        totalSize: Long,
        cancelled: AtomicBoolean
    ) {
        activeStreamMonitorJob?.interrupt()
        activeStreamMonitorJob = Thread({
            while (!cancelled.get() && activeStreamHash == infoHash && handle.isValid) {
                try {
                    val st = handle.status()
                    val seeders = effectiveSeeders(st)
                    val peers = effectivePeers(st)
                    val speed = st.downloadPayloadRate().toLong()
                    val done = st.totalWantedDone()
                    val pct = if (totalSize > 0L) ((done * 100L) / totalSize).toInt().coerceIn(0, 100) else 0
                    val speedStr = DownloadStorage.formatSpeed(speed)
                    _activeStreamStats.value = P2pStreamStats(
                        infoHash = infoHash,
                        filename = filename,
                        seeders = seeders,
                        peers = peers,
                        downloadSpeedBytesPerSec = speed,
                        progressPercent = pct,
                        bufferedPercent = 100,
                        downloadedBytes = done,
                        totalBytes = totalSize,
                        isMetadataLoading = false,
                        isReady = true,
                        statusText = formatLiveStatus(seeders, speedStr)
                    )
                    Thread.sleep(1000L)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    break
                }
            }
        }, "p2p-stats-monitor").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Downloads a magnet torrent directly to [destFile] via P2P, reporting live speed and seeders.
     */
    suspend fun downloadToFile(
        context: Context,
        downloadId: String,
        magnetOrHash: String,
        destFile: File,
        episodeHint: String? = null,
        isCancelled: suspend () -> Boolean,
        onStatus: suspend (
            downloadedBytes: Long,
            totalBytes: Long,
            speedBytesPerSec: Long,
            percent: Int,
            seeders: Int,
            peers: Int,
            filename: String?
        ) -> Unit
    ): Pair<Long, String> = withContext(Dispatchers.IO) {
        val (infoHash, magnetUri) = normalizeMagnetUri(magnetOrHash)
        P2pSettings.initialize(context)
        val session = ensureSession()
        val workDir = File(DownloadStorage.getDownloadsDir(context), ".p2p_$infoHash").apply { mkdirs() }
        torrentErrors.remove(infoHash)

        val params = AddTorrentParams.parseMagnetUri(magnetUri).apply {
            setSavePath(workDir.absolutePath)
            setFlags(getFlags().or_(TorrentFlags.SEQUENTIAL_DOWNLOAD))
        }

        val handle = addOrReuseTorrent(session, params, infoHash, workDir)
        activeDownloadHandles[downloadId] = handle
        activeDownloadHashes[downloadId] = infoHash

        val cancelledByCaller = AtomicBoolean(false)
        var completed = false

        try {
            // Wait for metadata — fail immediately if handle invalidates or libtorrent reports error
            val metaStart = System.currentTimeMillis()
            while (true) {
                if (isCancelled() || !currentCoroutineContext().isActive) {
                    cancelledByCaller.set(true)
                    throw CancellationException("P2P download cancelled")
                }
                if (!handle.isValid) {
                    val err = torrentErrors.remove(infoHash)
                    throw IOException(err ?: "P2P download handle became invalid.")
                }
                torrentErrors.remove(infoHash)?.let { err ->
                    throw IOException("P2P error: $err")
                }
                val tf = runCatching { handle.torrentFile() }.getOrNull()
                if (tf != null && tf.isValid) break

                val st = runCatching { handle.status() }.getOrNull()
                val seeders = effectiveSeeders(st)
                val peers = effectivePeers(st)
                onStatus(0L, 0L, 0L, 0, seeders, peers, null)
                if (System.currentTimeMillis() - metaStart > METADATA_TIMEOUT_MS) {
                    throw IOException("P2P metadata timed out ($seeders Seeders, $peers Peers).")
                }
                delay(500L)
            }

            val ti = handle.torrentFile()
            val fs = ti.files()
            val candidates = (0 until fs.numFiles()).map { idx ->
                DebridFileInfo(id = idx.toString(), name = fs.fileName(idx), sizeBytes = fs.fileSize(idx))
            }
            val bestFile = VideoFilePicker.pickBestVideoFile(candidates, episodeHint)
                ?: throw IOException("No downloadable video file found in torrent.")
            val selectedIdx = bestFile.id.toInt()
            val selectedName = bestFile.name
            val selectedSize = bestFile.sizeBytes.coerceAtLeast(1L)
            val relativePath = fs.filePath(selectedIdx)
            val sourceFile = File(workDir, relativePath)

            if (!DownloadStorage.hasEnoughDiskSpace(context, selectedSize)) {
                throw IOException("Not enough free storage space for P2P download.")
            }

            val priorities = Array(fs.numFiles()) { idx ->
                if (idx == selectedIdx) Priority.DEFAULT else Priority.IGNORE
            }
            handle.prioritizeFiles(priorities)
            handle.resume()

            while (currentCoroutineContext().isActive) {
                if (isCancelled()) {
                    cancelledByCaller.set(true)
                    throw CancellationException("P2P download paused or removed")
                }
                if (!handle.isValid) {
                    throw IOException("P2P download handle became invalid.")
                }
                val st = handle.status()
                val seeders = effectiveSeeders(st)
                val peers = effectivePeers(st)
                val speed = st.downloadPayloadRate().toLong()
                val done = st.totalWantedDone().coerceAtMost(selectedSize)
                val pct = ((done * 100L) / selectedSize).toInt().coerceIn(0, 99)

                onStatus(done, selectedSize, speed, pct, seeders, peers, selectedName)

                val fileFinished = st.totalWanted() > 0L && st.totalWantedDone() >= st.totalWanted()
                if (fileFinished && sourceFile.exists() && sourceFile.length() > 0L) {
                    val ext = DownloadStorage.detectExtension(selectedName, null, null)
                    val finalDest = if (destFile.name.endsWith(".$ext", ignoreCase = true)) {
                        destFile
                    } else {
                        DownloadStorage.getFinalFile(context, downloadId, ext)
                    }
                    if (finalDest.exists()) finalDest.delete()
                    val moved = sourceFile.renameTo(finalDest) || runCatching {
                        sourceFile.inputStream().use { input ->
                            finalDest.outputStream().use { output -> input.copyTo(output) }
                        }
                        true
                    }.getOrDefault(false)
                    if (!moved) {
                        throw IOException("Failed to finalize P2P downloaded file.")
                    }
                    val size = finalDest.length().coerceAtLeast(selectedSize)
                    completed = true
                    runCatching { session.remove(handle) }
                    runCatching { workDir.deleteRecursively() }
                    return@withContext size to finalDest.absolutePath
                }

                delay(750L)
            }
            cancelledByCaller.set(true)
            throw CancellationException("P2P download interrupted")
        } finally {
            activeDownloadHandles.remove(downloadId)
            activeDownloadHashes.remove(downloadId)
            if (!completed && handle.isValid) {
                if (cancelledByCaller.get()) {
                    runCatching { handle.pause() }
                } else {
                    runCatching { session.remove(handle) }
                }
            }
        }
    }

    private fun addOrReuseTorrent(
        session: SessionManager,
        params: AddTorrentParams,
        infoHash: String,
        saveDir: File
    ): TorrentHandle {
        val existing = runCatching { session.find(org.libtorrent4j.Sha1Hash.parseHex(infoHash)) }.getOrNull()
        if (existing != null && existing.isValid) {
            return existing
        }
        val swigSession = session.swig()
        params.setSavePath(saveDir.absolutePath)
        val ec = org.libtorrent4j.swig.error_code()
        val swigHandle = swigSession.add_torrent(params.swig(), ec)
        if (ec.value() != 0) {
            throw IOException("Failed to add torrent: ${ec.message()}")
        }
        return TorrentHandle(swigHandle)
    }

    fun hasActiveDownloadForHash(infoHash: String): Boolean {
        val normalized = infoHash.lowercase(Locale.US)
        return activeDownloadHashes.values.any { it == normalized }
    }

    fun isLocalP2pStreamUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("http://127.0.0.1:", ignoreCase = true) && url.contains("/stream/")
    }

    fun isLocalP2pStreamAlive(url: String?): Boolean {
        if (!isLocalP2pStreamUrl(url)) return false
        val streamId = url!!.substringAfter("/stream/").substringBefore('.').substringBefore('?').trim()
        if (streamId.isEmpty()) return false
        return activeStreamHash == streamId &&
            activeStreamHandle?.isValid == true &&
            httpServer.isSourceRegistered(streamId)
    }

    fun stopActiveStream() {
        streamCancelledFlag.set(true)
        activeStreamMonitorJob?.interrupt()
        activeStreamMonitorJob = null

        val hash = activeStreamHash
        val handle = activeStreamHandle
        activeStreamHash = null
        activeStreamHandle = null
        activeStreamSession = null
        _activeStreamStats.value = null

        if (hash != null) {
            httpServer.unregisterSource(hash)
            torrentErrors.remove(hash)
        }
        if (handle != null && handle.isValid) {
            runCatching { sessionManager?.remove(handle) }
        }
    }

    fun stopAllStreams() {
        stopActiveStream()
        activeDownloadHandles.values.forEach { h ->
            if (h.isValid) runCatching { sessionManager?.remove(h) }
        }
        activeDownloadHandles.clear()
        activeDownloadHashes.clear()
        torrentErrors.clear()
        httpServer.close()
    }
}
