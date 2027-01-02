package com.example.network

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.example.ui.components.ChaturbateMasterPlaylistCache
import com.example.ui.components.OkHttpMediaDataSource
import okhttp3.Call
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(UnstableApi::class)
class ChaturbateClientTest {

    @Test
    fun buildPlaylistCandidates_prefersStandardMpegTsPlaylistBeforeSfm4sAndLlhls() {
        val rawSfm4s = "https://edge12.live.mmcdn.com/live-hls/amlst:demo-sd-123/playlist_sfm4s.m3u8?token=a%2Bb"
        val candidates = ChaturbateClient.buildPlaylistCandidates(rawSfm4s)

        assertEquals(3, candidates.size)
        assertEquals(
            "https://edge12.live.mmcdn.com/live-hls/amlst:demo-sd-123/playlist.m3u8?token=a%2Bb",
            candidates[0]
        )
        assertEquals(rawSfm4s, candidates[1])
        assertEquals(
            "https://edge12.live.mmcdn.com/live-hls/amlst:demo-sd-123/llhls.m3u8?token=a%2Bb",
            candidates[2]
        )
    }

    @Test
    fun buildPlaylistCandidates_preservesSignedV1EdgeStreamUrlWithoutRewritingFilename() {
        val edgeSigned = "https://edge30-ams.live.mmcdn.com/v1/edge/streams/origin.demo.123/llhls.m3u8?token=eyJhbGciOiJSU0EtT0FFUC0yNTYifQ.payload"
        val candidates = ChaturbateClient.buildPlaylistCandidates(edgeSigned)

        assertEquals(listOf(edgeSigned), candidates)
    }

    @Test
    fun unescapeJsonUrl_normalizesProtocolRelativeAndPreservesSignedPercentEncoding() {
        val raw = "\\/\\/edge99.doppiocdn.live\\/hls\\/room\\/playlist_sfm4s.m3u8?sig=abc%2Fdef+123\\u0026v=1"
        val unescaped = ChaturbateClient.unescapeJsonUrl(raw)

        assertEquals(
            "https://edge99.doppiocdn.live/hls/room/playlist_sfm4s.m3u8?sig=abc%2Fdef+123&v=1",
            unescaped
        )
    }

    @Test
    fun absolutizeM3u8Uris_stripsBomAndResolvesRelativeMediaAndStreamUris() {
        val baseUrl = "https://edge30-ams.live.mmcdn.com/v1/edge/streams/origin.demo.123/llhls.m3u8?token=singleuse"
        val rawPlaylist = "\uFEFF#EXTM3U\n" +
            "#EXT-X-VERSION:7\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aac\",NAME=\"audio\",DEFAULT=YES,URI=\"/v1/edge/streams/origin.demo.123/chunklist_audio.m3u8?session=abc\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,AUDIO=\"aac\"\n" +
            "/v1/edge/streams/origin.demo.123/chunklist_1080p.m3u8?session=abc\n"

        val absolutized = ChaturbateClient.absolutizeM3u8Uris(baseUrl, rawPlaylist)

        assertTrue(absolutized.startsWith("#EXTM3U"))
        assertTrue(
            absolutized.contains(
                "URI=\"https://edge30-ams.live.mmcdn.com/v1/edge/streams/origin.demo.123/chunklist_audio.m3u8?session=abc\""
            )
        )
        assertTrue(
            absolutized.contains(
                "\nhttps://edge30-ams.live.mmcdn.com/v1/edge/streams/origin.demo.123/chunklist_1080p.m3u8?session=abc"
            )
        )
    }

    @Test
    fun parseHlsMasterPlaylist_usesDirectChunksForMuxedTsAndResHashForDemuxedAudio() {
        val muxedMaster = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,FRAME-RATE=60.000,CODECS="avc1.64002a,mp4a.40.2"
            chunklist_1080p60.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,FRAME-RATE=30.000,CODECS="avc1.4d401f,mp4a.40.2"
            chunklist_720p.m3u8
        """.trimIndent()
        val muxedUrl = "https://edge5.live.mmcdn.com/live-hls/amlst:demo/playlist.m3u8"
        val muxedVariants = ChaturbateClient.parseHlsMasterPlaylist(muxedUrl, muxedMaster)

        assertEquals(3, muxedVariants.size)
        assertTrue(muxedVariants[0].isAuto)
        assertEquals("1080p60", muxedVariants[1].label)
        assertEquals("https://edge5.live.mmcdn.com/live-hls/amlst:demo/chunklist_1080p60.m3u8", muxedVariants[1].url)
        assertEquals("720p", muxedVariants[2].label)
        assertEquals("https://edge5.live.mmcdn.com/live-hls/amlst:demo/chunklist_720p.m3u8", muxedVariants[2].url)

        val demuxedMaster = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="audio",DEFAULT=YES,AUTOSELECT=YES,URI="chunklist_audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,FRAME-RATE=30.000,CODECS="avc1.640028,mp4a.40.2",AUDIO="aac"
            chunklist_1080p_video.m3u8
        """.trimIndent()
        val demuxedUrl = "https://edge5.doppiocdn.com/hls/demo/playlist_sfm4s.m3u8"
        val demuxedVariants = ChaturbateClient.parseHlsMasterPlaylist(demuxedUrl, demuxedMaster)

        assertEquals(2, demuxedVariants.size)
        assertEquals("1080p", demuxedVariants[1].label)
        assertEquals("$demuxedUrl#res=1920x1080", demuxedVariants[1].url)
    }

    @Test
    fun okHttpMediaDataSource_honorsRawHeadersAndCdnDomainMatching() {
        assertTrue(OkHttpMediaDataSource.isChaturbateCdnHost("https://edge22.doppiocdn.live/hls/a/playlist.m3u8"))
        assertTrue(OkHttpMediaDataSource.isChaturbateCdnHost("https://edge1-alb.live.mmcdn.com/live-hls/a/playlist.m3u8"))
        assertTrue(OkHttpMediaDataSource.isChaturbateCdnHost("https://edge7.stream.highwebmedia.com/live-hls/a/playlist.m3u8"))

        val rawHeaders = OkHttpMediaDataSource.buildEffectiveHeaders(
            requestUrl = "https://edge22.doppiocdn.live/hls/a/playlist.m3u8",
            userAgent = NetworkClient.DEFAULT_BROWSER_UA,
            defaultHeaders = mapOf(
                "User-Agent" to NetworkClient.DEFAULT_BROWSER_UA,
                "Accept" to "*/*",
                "Cookie" to "session=secret",
                OkHttpMediaDataSource.HEADER_RAW_HEADERS to "1"
            )
        )
        assertFalse(rawHeaders.containsKey(OkHttpMediaDataSource.HEADER_RAW_HEADERS))
        assertFalse(rawHeaders.containsKey("Cookie"))
        assertFalse(rawHeaders.containsKey("Origin"))
        assertFalse(rawHeaders.containsKey("Referer"))
        assertFalse(rawHeaders.containsKey("Sec-Fetch-Site"))
    }

    @Test
    fun okHttpMediaDataSource_servesCachedMasterPlaylistWithoutHittingNetwork() {
        val url = "https://edge30-ams.live.mmcdn.com/v1/edge/streams/origin.demo.123/llhls.m3u8?token=one_time"
        val playlist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nhttps://edge30-ams.live.mmcdn.com/chunklist.m3u8?session=abc\n"
        ChaturbateMasterPlaylistCache.clear()
        ChaturbateMasterPlaylistCache.put(url, url, playlist)

        val failingFactory = Call.Factory { _: Request ->
            throw AssertionError("Network should not be called for cached Chaturbate master playlist")
        }
        val dataSource = OkHttpMediaDataSource(failingFactory, NetworkClient.DEFAULT_BROWSER_UA)
        try {
            val length = dataSource.open(DataSpec(Uri.parse(url)))
            assertEquals(playlist.toByteArray(Charsets.UTF_8).size.toLong(), length)
            assertEquals(200, dataSource.responseCode)
            assertEquals(url, dataSource.uri.toString())

            val buffer = ByteArray(512)
            val read = dataSource.read(buffer, 0, buffer.size)
            assertEquals(playlist, String(buffer, 0, read, Charsets.UTF_8))
        } finally {
            dataSource.close()
            ChaturbateMasterPlaylistCache.clear()
        }
    }
}
