package com.example.network.p2p

import android.util.Log
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Localhost-only HTTP Range streaming server for libtorrent4j sequential playback.
 * Zero external dependencies — uses standard java.net.ServerSocket bound strictly to 127.0.0.1.
 */
internal class P2pLocalHttpServer : Closeable {

    interface StreamSource {
        val id: String
        val mimeType: String
        val totalSize: Long
        fun isActive(): Boolean
        fun awaitAndRead(
            fileOffset: Long,
            buffer: ByteArray,
            length: Int,
            rafProvider: () -> RandomAccessFile?,
            cancelled: () -> Boolean
        ): Int
        fun getBackingFile(): File?
    }

    private val running = AtomicBoolean(false)
    private val sources = ConcurrentHashMap<String, StreamSource>()
    private val activeClientFlags = ConcurrentHashMap<String, CopyOnWriteArraySet<AtomicBoolean>>()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    val port: Int
        get() = serverSocket?.localPort ?: -1

    @Synchronized
    fun ensureStarted(): Int {
        val existing = serverSocket
        if (running.get() && existing != null && !existing.isClosed) {
            return existing.localPort
        }
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        socket.reuseAddress = true
        serverSocket = socket
        running.set(true)
        workerPool = Executors.newCachedThreadPool { r ->
            Thread(r, "p2p-http-worker").apply { isDaemon = true }
        }
        acceptThread = Thread({
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    client.tcpNoDelay = true
                    client.soTimeout = CLIENT_SO_TIMEOUT_MS
                    workerPool?.execute { handleClient(client) }
                } catch (e: SocketException) {
                    if (running.get()) {
                        Log.w(TAG, "Accept loop socket error: ${e.message}")
                    }
                    break
                } catch (e: Exception) {
                    if (running.get()) {
                        Log.w(TAG, "Accept loop error: ${e.message}")
                    }
                }
            }
        }, "p2p-http-accept").apply {
            isDaemon = true
            start()
        }
        return socket.localPort
    }

    fun registerSource(source: StreamSource): String {
        val activePort = ensureStarted()
        sources[source.id] = source
        activeClientFlags.putIfAbsent(source.id, CopyOnWriteArraySet())
        val ext = when {
            source.mimeType.contains("matroska", ignoreCase = true) -> "mkv"
            source.mimeType.contains("webm", ignoreCase = true) -> "webm"
            source.mimeType.contains("quicktime", ignoreCase = true) -> "mov"
            source.mimeType.contains("mp2t", ignoreCase = true) -> "ts"
            else -> "mp4"
        }
        return "http://127.0.0.1:$activePort/stream/${source.id}.$ext"
    }

    fun isSourceRegistered(id: String): Boolean {
        val source = sources[id] ?: return false
        return running.get() && source.isActive()
    }

    fun unregisterSource(id: String) {
        sources.remove(id)
        activeClientFlags.remove(id)?.forEach { flag -> flag.set(true) }
    }

    private fun handleClient(socket: Socket) {
        val clientClosed = AtomicBoolean(false)
        var registeredSet: CopyOnWriteArraySet<AtomicBoolean>? = null
        var openRaf: RandomAccessFile? = null
        var openRafFile: File? = null

        try {
            socket.use { client ->
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.US_ASCII))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.US)
                val rawPath = parts[1].substringBefore('?')

                var rangeHeader: String? = null
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                    if (header.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = header.substringAfter(':').trim()
                    }
                }

                if (method != "GET" && method != "HEAD") {
                    sendSimpleResponse(client.getOutputStream(), "405 Method Not Allowed")
                    return
                }

                val streamId = rawPath
                    .removePrefix("/stream/")
                    .substringBefore('.')
                    .trim()
                val source = sources[streamId]
                if (source == null || !source.isActive() || source.totalSize <= 0L) {
                    sendSimpleResponse(client.getOutputStream(), "404 Not Found")
                    return
                }

                registeredSet = activeClientFlags.computeIfAbsent(streamId) { CopyOnWriteArraySet() }
                registeredSet?.add(clientClosed)

                val total = source.totalSize
                val parsedRange = parseRangeHeader(rangeHeader, total)
                if (parsedRange == null && !rangeHeader.isNullOrBlank()) {
                    sendSimpleResponse(
                        client.getOutputStream(),
                        "416 Range Not Satisfiable",
                        extraHeaders = "Content-Range: bytes */$total\r\n"
                    )
                    return
                }

                val start = parsedRange?.first ?: 0L
                val end = parsedRange?.second ?: (total - 1L)
                val contentLength = (end - start + 1L).coerceAtLeast(0L)
                val isPartial = parsedRange != null

                val out = client.getOutputStream()
                val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
                val headers = buildString {
                    append(statusLine).append("\r\n")
                    append("Content-Type: ").append(source.mimeType).append("\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Length: ").append(contentLength).append("\r\n")
                    if (isPartial) {
                        append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n")
                    }
                    append("Cache-Control: no-cache\r\n")
                    append("Connection: close\r\n")
                    append("\r\n")
                }
                runCatching {
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    out.flush()
                }.onFailure {
                    clientClosed.set(true)
                    return
                }

                if (method == "HEAD") return

                val rafProvider: () -> RandomAccessFile? = {
                    val backing = source.getBackingFile()
                    if (backing == null || !backing.exists()) {
                        null
                    } else if (openRaf != null && openRafFile == backing) {
                        openRaf
                    } else {
                        runCatching { openRaf?.close() }
                        openRaf = runCatching { RandomAccessFile(backing, "r") }.getOrNull()
                        openRafFile = if (openRaf != null) backing else null
                        openRaf
                    }
                }

                val buffer = ByteArray(STREAM_CHUNK_BYTES)
                var currentOffset = start
                var remaining = contentLength

                while (remaining > 0L && running.get() && source.isActive() && !clientClosed.get()) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = source.awaitAndRead(
                        fileOffset = currentOffset,
                        buffer = buffer,
                        length = toRead,
                        rafProvider = rafProvider,
                        cancelled = {
                            !running.get() || !source.isActive() || clientClosed.get() || client.isClosed
                        }
                    )
                    if (read <= 0) break
                    try {
                        out.write(buffer, 0, read)
                        out.flush()
                    } catch (_: Exception) {
                        clientClosed.set(true)
                        break
                    }
                    currentOffset += read
                    remaining -= read
                }
            }
        } catch (_: Exception) {
            clientClosed.set(true)
        } finally {
            clientClosed.set(true)
            registeredSet?.remove(clientClosed)
            runCatching { openRaf?.close() }
        }
    }

    private fun parseRangeHeader(header: String?, totalSize: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || !header.startsWith("bytes=", ignoreCase = true)) return null
        val rangeSpec = header.substringAfter('=').substringBefore(',').trim()
        val dashIdx = rangeSpec.indexOf('-')
        if (dashIdx < 0) return null

        val startStr = rangeSpec.substring(0, dashIdx).trim()
        val endStr = rangeSpec.substring(dashIdx + 1).trim()

        return runCatching {
            if (startStr.isEmpty() && endStr.isNotEmpty()) {
                val suffix = endStr.toLong().coerceAtLeast(1L)
                val start = (totalSize - suffix).coerceAtLeast(0L)
                start to (totalSize - 1L)
            } else if (startStr.isNotEmpty()) {
                val start = startStr.toLong()
                val end = if (endStr.isEmpty()) {
                    totalSize - 1L
                } else {
                    endStr.toLong().coerceAtMost(totalSize - 1L)
                }
                if (start < 0L || start >= totalSize || end < start) null else (start to end)
            } else {
                null
            }
        }.getOrNull()
    }

    private fun sendSimpleResponse(
        out: OutputStream,
        status: String,
        extraHeaders: String = ""
    ) {
        runCatching {
            val payload = "HTTP/1.1 $status\r\n${extraHeaders}Content-Length: 0\r\nConnection: close\r\n\r\n"
            out.write(payload.toByteArray(Charsets.US_ASCII))
            out.flush()
        }
    }

    @Synchronized
    override fun close() {
        running.set(false)
        activeClientFlags.values.forEach { set -> set.forEach { it.set(true) } }
        activeClientFlags.clear()
        sources.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        workerPool?.shutdownNow()
        workerPool = null
    }

    companion object {
        private const val TAG = "P2pLocalHttpServer"
        private const val STREAM_CHUNK_BYTES = 128 * 1024
        private const val CLIENT_SO_TIMEOUT_MS = 48_000

        fun readFromRaf(raf: RandomAccessFile, offset: Long, buffer: ByteArray, length: Int): Int {
            raf.seek(offset)
            return raf.read(buffer, 0, length)
        }
    }
}
