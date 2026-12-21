package jp.utye.macawpost.upload

import jp.utye.macawpost.data.SmbError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadPresentationTest {
    @Test
    fun showsOnlyActiveOrActionableStatusesInUploadStatusArea() {
        assertTrue(isShownInUploadStatusArea(UploadStatus.WAITING))
        assertTrue(isShownInUploadStatusArea(UploadStatus.UPLOADING))
        assertFalse(isShownInUploadStatusArea(UploadStatus.COMPLETED))
        assertTrue(isShownInUploadStatusArea(UploadStatus.FAILED))
        assertTrue(isShownInUploadStatusArea(UploadStatus.WIFI_WAITING))
        assertFalse(isShownInUploadStatusArea(UploadStatus.ALREADY_EXISTS))
    }

    @Test
    fun formatsCompletionToastForUploadedFile() {
        assertEquals("送信しました：photo.jpg", uploadCompletionToastText("photo.jpg", alreadyExists = false))
    }

    @Test
    fun formatsCompletionToastForSameSizeExistingFile() {
        assertEquals(
            "送信済み（同じファイルあり）：photo.jpg",
            uploadCompletionToastText("photo.jpg", alreadyExists = true),
        )
    }

    @Test
    fun showsFolderWritePermissionMessageForAuthenticationFailure() {
        assertEquals(
            "このフォルダには送れませんでした。書き込み権限がない可能性があります。",
            folderDestinationFailureMessage(SmbError.AuthenticationFailure),
        )
    }

    @Test
    fun leavesOtherFolderFailuresToExistingHandling() {
        assertEquals(null, folderDestinationFailureMessage(SmbError.Unreachable))
        assertEquals(null, folderDestinationFailureMessage(SmbError.Other))
    }
}
