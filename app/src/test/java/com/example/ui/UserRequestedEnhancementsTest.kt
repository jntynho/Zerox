package com.example.ui

import com.example.data.local.entity.LinkEntity
import com.example.data.local.entity.NotificationEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.StudioLogoConfig
import com.example.data.local.entity.normalizeShadowColorHex
import com.example.data.local.entity.parseStudioLogoConfigs
import com.example.data.local.entity.serializeStudioLogoConfigs
import com.example.data.util.CloudSyncSafetyEngine
import com.example.data.util.SceneReleasePolicy
import com.example.network.StashDbApiService
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.notifications.NotificationSyncEngine
import com.example.ui.components.shadowColorToSpectrumPosition
import com.example.ui.components.spectrumPositionToShadowColorHex
import com.example.util.CloudBackupCodec
import com.example.util.DecodedBackupData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserRequestedEnhancementsTest {

    @Test
    fun shadowColorSpectrum_mapsBlackWhiteEndsAndRoundTripsMidHue() {
        assertEquals("#000000", spectrumPositionToShadowColorHex(0f))
        assertEquals("#FFFFFF", spectrumPositionToShadowColorHex(1f))
        assertEquals(0f, shadowColorToSpectrumPosition("#000000"), 0.001f)
        assertEquals(1f, shadowColorToSpectrumPosition("#FFFFFF"), 0.001f)

        val midPos = 0.5f
        val midHex = spectrumPositionToShadowColorHex(midPos)
        assertTrue(midHex.matches(Regex("^#[0-9A-F]{6}$")))
        assertEquals(midPos, shadowColorToSpectrumPosition(midHex), 0.03f)
    }

    @Test
    fun studioLogoConfig_normalizesAndOmitsDefaultBlackShadowColor() {
        assertEquals("#000000", normalizeShadowColorHex(null))
        assertEquals("#000000", normalizeShadowColorHex("invalid"))
        assertEquals("#FF33AA", normalizeShadowColorHex("#ff33aa"))

        val defaultCfg = StudioLogoConfig(shadowColorHex = "#000000")
        assertTrue(defaultCfg.isDefaultFor(studioKey = "st_a"))

        val coloredCfg = StudioLogoConfig(shadowIntensity = 0.7f, shadowColorHex = "#00E5FF")
        assertFalse(coloredCfg.isDefaultFor(studioKey = "st_b"))

        val serializedDefault = serializeStudioLogoConfigs(mapOf("st_a" to defaultCfg))
        assertFalse(serializedDefault.contains("shadowColorHex"))

        val serializedColored = serializeStudioLogoConfigs(mapOf("st_b" to coloredCfg))
        assertTrue(serializedColored.contains("#00E5FF"))

        val parsed = parseStudioLogoConfigs(serializedColored)
        assertEquals("#00E5FF", parsed["st_b"]?.shadowColorHex)
        assertEquals(0.7f, parsed["st_b"]?.shadowIntensity ?: 0f, 0.001f)
    }

    @Test
    fun sceneReleasePolicy_newBadgeAllowsOnlyZeroToThreeDaysOldAndNeverUpcoming() {
        val today = 20260410

        assertTrue(SceneReleasePolicy.isRecentNewDate("2026-04-10", maxAgeDays = 3, todayDateKey = today))
        assertTrue(SceneReleasePolicy.isRecentNewDate("2026-04-09", maxAgeDays = 3, todayDateKey = today))
        assertTrue(SceneReleasePolicy.isRecentNewDate("2026-04-08", maxAgeDays = 3, todayDateKey = today))
        assertTrue(SceneReleasePolicy.isRecentNewDate("2026-04-07", maxAgeDays = 3, todayDateKey = today))

        assertFalse(SceneReleasePolicy.isRecentNewDate("2026-04-06", maxAgeDays = 3, todayDateKey = today))
        assertFalse(SceneReleasePolicy.isRecentNewDate("2026-04-11", maxAgeDays = 3, todayDateKey = today))
        assertFalse(SceneReleasePolicy.isRecentNewDate(null, maxAgeDays = 3, todayDateKey = today))
        assertFalse(SceneReleasePolicy.isRecentNewDate("", maxAgeDays = 3, todayDateKey = today))

        assertTrue(
            SceneReleasePolicy.isRecentNewScene(
                StashScene(id = "s1", title = "Fresh", date = "2026-04-08"),
                maxAgeDays = 3,
                todayDateKey = today
            )
        )
        assertFalse(
            SceneReleasePolicy.isRecentNewScene(
                StashScene(id = "s2", title = "Old", date = "2026-04-01"),
                maxAgeDays = 3,
                todayDateKey = today
            )
        )
    }

    @Test
    fun cloudBackupCodec_roundTripsLinksShadowColorNewBadgeAndNotifications() {
        val savedScene = StashScene(
            id = "scene-abc",
            title = "Shared Catalog Scene",
            coverUrl = "https://images.stashdb.org/covers/shared.jpg",
            date = "2026-04-09"
        )
        val links = listOf(
            LinkEntity(
                id = "scene-abc",
                title = "Shared Catalog Scene",
                coverImage = "https://images.stashdb.org/covers/shared.jpg",
                urlHD = "https://cdn.example.com/hd.mp4",
                url4K = "https://cdn.example.com/4k.mp4",
                magnet = "magnet:?xt=urn:btih:123456",
                torrentUrl4K = "https://cdn.example.com/4k.torrent",
                partUrls = listOf(" https://cdn.example.com/p1.mp4 ", "", "   "),
                actorIds = listOf("act_1", "act_1"),
                studioIds = listOf("st_1", "st_1"),
                createdAt = 1_750_000_010_000L
            ),
            LinkEntity(
                id = "scene-def",
                title = "Second Scene",
                urlVR = "https://cdn.example.com/vr.mp4",
                createdAt = 1_750_000_025_000L
            )
        )
        val settings = SettingsEntity(
            showCatalogNewBadge = true,
            studioLogoConfigsJson = serializeStudioLogoConfigs(
                mapOf("st_1" to StudioLogoConfig(shadowIntensity = 0.8f, shadowColorHex = "#FF2266"))
            )
        )
        val notifications = listOf(
            NotificationEntity(
                id = "ACTOR_jane_scene-abc",
                sceneId = "scene-abc",
                sceneTitle = "Shared Catalog Scene",
                sceneCoverUrl = "https://images.stashdb.org/covers/shared.jpg",
                sceneDate = "2026-04-09",
                studioId = "st_1",
                studioName = "Studio One",
                sourceType = "ACTOR",
                sourceId = "act_1",
                sourceName = "Jane Doe",
                sourceImageUrl = "https://images.stashdb.org/performers/jane.jpg",
                isRead = false,
                createdAt = 1_750_000_100_000L,
                sceneJson = """{"id":"scene-abc","title":"Shared Catalog Scene","tagNames":["TagA","TagB"]}"""
            ),
            NotificationEntity(
                id = "STUDIO_one_scene-def",
                sceneId = "scene-def",
                sceneTitle = "Second Scene",
                sceneDate = "2026-04-10",
                sourceType = "STUDIO",
                sourceId = "st_1",
                sourceName = "Studio One",
                isRead = true,
                createdAt = 1_750_000_200_000L
            )
        )

        val encoded = CloudBackupCodec.encodeToGzipBytes(
            links = links,
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = listOf(savedScene),
            settings = settings,
            notifications = notifications,
            lastNotificationWatermarkDateKey = 20260409
        )

        val decoded = CloudBackupCodec.decodeBytes(encoded.gzipBytes).getOrThrow()

        assertTrue(decoded.settings?.showCatalogNewBadge == true)
        val decodedLogoCfg = parseStudioLogoConfigs(decoded.settings?.studioLogoConfigsJson.orEmpty())
        assertEquals("#FF2266", decodedLogoCfg["st_1"]?.shadowColorHex)

        val link1 = decoded.links.first { it.id == "scene-abc" }
        assertEquals("Shared Catalog Scene", link1.title)
        assertEquals("https://images.stashdb.org/covers/shared.jpg", link1.coverImage)
        assertEquals("https://cdn.example.com/hd.mp4", link1.urlHD)
        assertEquals("https://cdn.example.com/4k.mp4", link1.url4K)
        assertEquals("magnet:?xt=urn:btih:123456", link1.magnet)
        assertEquals("https://cdn.example.com/4k.torrent", link1.torrentUrl4K)
        assertEquals(listOf("https://cdn.example.com/p1.mp4"), link1.partUrls)
        assertEquals(listOf("act_1"), link1.actorIds)
        assertEquals(listOf("st_1"), link1.studioIds)
        assertEquals(1_750_000_010_000L, link1.createdAt)

        val link2 = decoded.links.first { it.id == "scene-def" }
        assertEquals("https://cdn.example.com/vr.mp4", link2.urlVR)
        assertEquals(1_750_000_025_000L, link2.createdAt)

        assertEquals(20260409, decoded.lastNotificationWatermarkDateKey)
        assertEquals(2, decoded.notifications.size)
        val notif1 = decoded.notifications.first { it.id == "ACTOR_jane_scene-abc" }
        assertEquals("ACTOR", notif1.sourceType)
        assertEquals("Shared Catalog Scene", notif1.sceneTitle)
        assertEquals(false, notif1.isRead)
        assertTrue(notif1.sceneJson.contains("TagA"))
        assertTrue(notif1.sceneJson.contains("TagB"))
        val notif2 = decoded.notifications.first { it.id == "STUDIO_one_scene-def" }
        assertEquals("STUDIO", notif2.sourceType)
        assertEquals(true, notif2.isRead)
    }

    @Test
    fun notificationSyncAndMerge_catchesUpAfterLogoutAndCapsAtThirtyDays() {
        val today = 20260415
        // Logged out 5 days ago (2026-04-10) -> catch up from 2026-04-10
        assertEquals(
            20260410,
            NotificationSyncEngine.resolveEffectiveMinNotifyDateKeyValue(20260410, today)
        )
        // Logged out 60 days ago -> capped to 30 days ago (2026-03-16)
        assertEquals(
            SceneReleasePolicy.shiftDateKeyDays(today, -30),
            NotificationSyncEngine.resolveEffectiveMinNotifyDateKeyValue(20260214, today)
        )
        // No pending watermark -> same-day only
        assertEquals(
            today,
            NotificationSyncEngine.resolveEffectiveMinNotifyDateKeyValue(0, today)
        )

        val local = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(),
            notifications = listOf(
                NotificationEntity(
                    id = "n1",
                    sceneId = "s1",
                    sceneTitle = "Scene 1",
                    sourceType = "ACTOR",
                    sourceId = "a1",
                    sourceName = "Actor 1",
                    isRead = true,
                    createdAt = 1000L
                )
            ),
            lastNotificationWatermarkDateKey = 20260408
        )
        val remote = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(),
            notifications = listOf(
                NotificationEntity(
                    id = "n1",
                    sceneId = "s1",
                    sceneTitle = "Scene 1 Extended",
                    sourceType = "ACTOR",
                    sourceId = "a1",
                    sourceName = "Actor 1",
                    isRead = false,
                    createdAt = 2000L,
                    sceneJson = """{"id":"s1","title":"Scene 1 Extended","tagNames":["Extra"]}"""
                ),
                NotificationEntity(
                    id = "n2",
                    sceneId = "s2",
                    sceneTitle = "Scene 2",
                    sourceType = "STUDIO",
                    sourceId = "st1",
                    sourceName = "Studio 1",
                    isRead = false,
                    createdAt = 3000L
                )
            ),
            lastNotificationWatermarkDateKey = 20260410
        )

        val merged = CloudSyncSafetyEngine.smartMergeBackup(
            local = local,
            remote = remote,
            preferCloudSettingsWhenLocalUnchanged = true
        ).mergedData

        assertEquals(20260410, merged.lastNotificationWatermarkDateKey)
        assertEquals(2, merged.notifications.size)
        val mergedN1 = merged.notifications.first { it.id == "n1" }
        assertTrue(mergedN1.isRead) // OR merge preserves read state
        assertTrue(mergedN1.sceneJson.contains("Extra"))
        assertEquals("n2", merged.notifications.first().id) // sorted newest first
    }

    @Test
    fun quickActionsPerformerFilter_blocksMalePerformersWhenEnabled() {
        val female = StashPerformer(id = "p_f", name = "Jane Doe", gender = "FEMALE")
        val male = StashPerformer(id = "p_m", name = "John Doe", gender = "MALE")
        assertTrue(StashDbApiService.isPerformerAllowed(female, blockMalePerformers = true))
        assertFalse(StashDbApiService.isPerformerAllowed(male, blockMalePerformers = true))
        assertTrue(StashDbApiService.isPerformerAllowed(male, blockMalePerformers = false))
    }
}
