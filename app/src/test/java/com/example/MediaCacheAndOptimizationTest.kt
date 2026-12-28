package com.example

import androidx.compose.ui.geometry.Offset
import com.example.data.model.ComplianceReport
import com.example.data.model.ReportResolutionStatus
import com.example.domain.MediaCacheManager
import com.example.domain.MediaCompressor
import com.example.domain.ReportExportData
import com.example.ui.screens.reports.clampImageOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCacheAndOptimizationTest {

    @Test
    fun `canonicalObjectKey strips proxy and signed token queries cleanly`() {
        assertEquals(
            "evidence/rep-1/abc123/photo.jpg",
            MediaCacheManager.canonicalObjectKey("/api/storage/b2/file?path=evidence%2Frep-1%2Fabc123%2Fphoto.jpg&download=1")
        )
        assertEquals(
            "avatars/uid-99/avatar_12345.jpg",
            MediaCacheManager.canonicalObjectKey("https://f005.backblazeb2.com/file/jcb-bucket/avatars%2Fuid-99%2Favatar_12345.jpg?Authorization=secret")
        )
        assertEquals(
            "evidence/rep-2/clip.mp4",
            MediaCacheManager.canonicalObjectKey("b2://jcb-bucket/evidence/rep-2/clip.mp4?token=xyz")
        )
        assertEquals(
            "evidence/rep-3/memo.m4a",
            MediaCacheManager.canonicalObjectKey("evidence/rep-3/memo.m4a?proxy=1")
        )
    }

    @Test
    fun `isCacheableMediaPath excludes term-archive and sql backups`() {
        assertTrue(MediaCacheManager.isCacheableMediaPath("evidence/rep-1/clip.mp4"))
        assertTrue(MediaCacheManager.isCacheableMediaPath("avatars/user-1/avatar.jpg"))
        assertTrue(MediaCacheManager.isCacheableMediaPath("evidence/rep-1/thumb_clip.webp"))
        assertFalse(MediaCacheManager.isCacheableMediaPath("term-archive/2026_term_1.zip"))
        assertFalse(MediaCacheManager.isCacheableMediaPath("backups/term-archive/snapshot.json"))
        assertFalse(MediaCacheManager.isCacheableMediaPath("backups/compliance_dump.sql"))
        assertFalse(MediaCacheManager.isCacheableMediaPath("/api/storage/b2/file?path=backups%2Flatest.sql"))
    }

    @Test
    fun `resolveEffectiveCacheBudgetBytes scales cleanly up to 2 GB and enforces floor`() {
        val twoGb = 2L * 1024L * 1024L * 1024L
        assertEquals(twoGb, MediaCacheManager.MAX_CACHE_TOTAL_BYTES)

        val spaciousDeviceBudget = MediaCacheManager.resolveEffectiveCacheBudgetBytes(
            totalStorageBytes = 64L * 1024L * 1024L * 1024L,
            availableStorageBytes = 20L * 1024L * 1024L * 1024L,
            currentCacheUsageBytes = 100L * 1024L * 1024L
        )
        assertEquals(twoGb, spaciousDeviceBudget)

        val constrainedDeviceBudget = MediaCacheManager.resolveEffectiveCacheBudgetBytes(
            totalStorageBytes = 200L * 1024L * 1024L,
            availableStorageBytes = 40L * 1024L * 1024L,
            currentCacheUsageBytes = 10L * 1024L * 1024L
        )
        assertEquals(MediaCacheManager.MIN_CONSTRAINED_CACHE_BYTES, constrainedDeviceBudget)

        val fallbackBudget = MediaCacheManager.resolveEffectiveCacheBudgetBytes(
            totalStorageBytes = 0L,
            availableStorageBytes = -1L,
            currentCacheUsageBytes = 0L
        )
        assertEquals(MediaCacheManager.MIN_FALLBACK_CACHE_BYTES, fallbackBudget)
    }

    @Test
    fun `computeVideoCompressionPlan skips compact 720p clips and adapts large clips`() {
        val smallPlan = MediaCompressor.computeVideoCompressionPlan(
            origSizeBytes = 1_800_000L,
            durationMs = 15_000L,
            srcWidth = 1280,
            srcHeight = 720
        )
        assertFalse(smallPlan.shouldCompress)

        val fourKPlan = MediaCompressor.computeVideoCompressionPlan(
            origSizeBytes = 2_000_000L,
            durationMs = 10_000L,
            srcWidth = 3840,
            srcHeight = 2160
        )
        assertTrue(fourKPlan.shouldCompress)

        val longHeavyPlan = MediaCompressor.computeVideoCompressionPlan(
            origSizeBytes = 32_000_000L,
            durationMs = 185_000L,
            srcWidth = 1920,
            srcHeight = 1080
        )
        assertTrue(longHeavyPlan.shouldCompress)
        assertEquals(640, longHeavyPlan.maxEdge)
        assertEquals(20, longHeavyPlan.frameRate)
        assertTrue(longHeavyPlan.targetBitrateBps in 360_000..420_000)
    }

    @Test
    fun `isExportEligible excludes all non-reportable statuses including flagged and closed`() {
        fun report(
            isSeen: Boolean = true,
            reviewStatus: String = "SEEN",
            status: ReportResolutionStatus = ReportResolutionStatus.OPEN,
            isFlagged: Boolean = false,
            rawStatusKey: String = status.key
        ) = ComplianceReport(
            id = "rep-test",
            reportNumber = "JCB-2026-1001",
            reportedBy = "user-1",
            reporterName = "Officer",
            reporterRole = "standard",
            incidentDate = "2026-11-26",
            weekNumber = 9,
            term = "First Term",
            exceptionText = "Observed deviation.",
            effectText = "Recorded impact.",
            category = "Punctuality",
            division = "Academic",
            targetType = "staff",
            complianceCheck = "Punctuality",
            status = status,
            reviewStatus = reviewStatus,
            isSeen = isSeen,
            isFlagged = isFlagged,
            rawStatusKey = rawStatusKey
        )

        assertTrue(ReportExportData.isExportEligible(report(isSeen = true, reviewStatus = "SEEN", status = ReportResolutionStatus.OPEN)))
        assertTrue(ReportExportData.isExportEligible(report(isSeen = true, reviewStatus = "APPROVED", status = ReportResolutionStatus.ACCEPTED)))

        assertFalse(ReportExportData.isExportEligible(report(isSeen = false, reviewStatus = "SEEN")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, reviewStatus = "PENDING REVIEW")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, reviewStatus = "SEEN", isFlagged = true)))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, reviewStatus = "FLAGGED")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, status = ReportResolutionStatus.ACTION_REQUIRED)))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, rawStatusKey = "ESCALATED")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, status = ReportResolutionStatus.REJECTED)))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, rawStatusKey = "DECLINED")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, rawStatusKey = "DISMISSED")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, rawStatusKey = "CLOSED")))
        assertFalse(ReportExportData.isExportEligible(report(isSeen = true, rawStatusKey = "COMPLIANT")))
    }

    @Test
    fun `clampImageOffset resets near 1x and bounds pan smoothly to container size`() {
        assertEquals(Offset.Zero, clampImageOffset(Offset(250f, -180f), 1.01f, 1080, 1920))

        val clamped = clampImageOffset(
            offset = Offset(2000f, -2000f),
            scale = 2.0f,
            canvasWidth = 1000,
            canvasHeight = 1600
        )
        assertEquals(500f, clamped.x, 0.01f)
        assertEquals(-800f, clamped.y, 0.01f)
    }
}
