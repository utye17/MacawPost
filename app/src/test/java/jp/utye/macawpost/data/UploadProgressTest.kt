package jp.utye.macawpost.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UploadProgressTest {
    @Test
    fun buildsUploadPathUnderDatedFamilyFolder() {
        assertEquals(
            "家族アップロード/2026-12-22/IMG_0001.jpg",
            buildUploadPath("2026-12-22", "IMG_0001.jpg"),
        )
    }

    @Test
    fun buildsDirectUploadPathInSelectedFolder() {
        assertEquals(
            "写真/旅行/IMG_0001.jpg",
            buildDirectUploadPath("写真/旅行", "IMG_0001.jpg"),
        )
    }

    @Test
    fun progressIsZeroAtStartAndForEmptyTotal() {
        assertEquals(0f, calculateOverallProgress(0L, 100L))
        assertEquals(0f, calculateOverallProgress(0L, 0L))
        assertEquals(0f, calculateOverallProgress(100L, 0L))
    }

    @Test
    fun progressComputesRatioAndClampsToValidRange() {
        assertEquals(0.25f, calculateOverallProgress(25L, 100L), 0.0001f)
        assertEquals(1f, calculateOverallProgress(100L, 100L))
        assertEquals(1f, calculateOverallProgress(150L, 100L))
        assertEquals(0f, calculateOverallProgress(-10L, 100L))
    }
}
