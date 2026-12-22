package jp.utye.macawpost.history

import jp.utye.macawpost.data.UploadHistoryRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentHistoryModelsTest {
    private fun record(
        name: String = "photo1.jpg",
        uri: String = "content://media/external/images/media/1",
        sizeBytes: Long = 2L * 1024L * 1024L,
        remotePath: String = "家族アップロード/2026-12-22/photo1.jpg",
        sentAt: Long = 1_700_000_000_000L,
        deletedAt: Long? = null,
        sizeConfirmed: Boolean = true,
    ) = UploadHistoryRecord(
        sourceUri = uri,
        displayName = name,
        sizeBytes = sizeBytes,
        remotePath = remotePath,
        sentAtEpochMillis = sentAt,
        deletedFromPhoneAtEpochMillis = deletedAt,
        sizeConfirmed = sizeConfirmed,
    )

    @Test
    fun onlySizeConfirmedExistingNotDeletedRecordsAreEligibleForDeletion() {
        assertTrue(isEligibleForDeletion(record(sizeConfirmed = true, deletedAt = null), deviceFileExists = true))
        assertFalse(isEligibleForDeletion(record(sizeConfirmed = false, deletedAt = null), deviceFileExists = true))
        assertFalse(isEligibleForDeletion(record(sizeConfirmed = true, deletedAt = 123L), deviceFileExists = true))
        assertFalse(isEligibleForDeletion(record(sizeConfirmed = true, deletedAt = null), deviceFileExists = false))
    }

    @Test
    fun filterDisplayableHistoryExcludesUnconfirmedAndSortsNewestFirst() {
        val older = record(name = "old.jpg", uri = "content://media/external/images/media/1", sentAt = 100L)
        val unconfirmed = record(
            name = "unconfirmed.jpg",
            uri = "content://media/external/images/media/2",
            sentAt = 300L,
            sizeConfirmed = false,
        )
        val newer = record(name = "new.jpg", uri = "content://media/external/images/media/3", sentAt = 200L)

        val result = filterDisplayableHistory(listOf(older, unconfirmed, newer))

        assertEquals(listOf("new.jpg", "old.jpg"), result.map { it.displayName })
    }

    @Test
    fun classifyDeviceFileStatusPrioritizesDeletedFlagThenExistence() {
        assertEquals(
            DeviceFileStatus.DELETED_FROM_PHONE,
            classifyDeviceFileStatus(record(deletedAt = 10L), deviceFileExists = true),
        )
        assertEquals(
            DeviceFileStatus.PRESENT,
            classifyDeviceFileStatus(record(deletedAt = null), deviceFileExists = true),
        )
        assertEquals(
            DeviceFileStatus.MISSING,
            classifyDeviceFileStatus(record(deletedAt = null), deviceFileExists = false),
        )
    }

    @Test
    fun summarizeDeleteTargetsCountsOnlyEligibleEntries() {
        val eligible1 = SentHistoryEntry(
            record = record(uri = "u1", sizeBytes = 1024L * 1024L),
            deviceStatus = DeviceFileStatus.PRESENT,
        )
        val eligible2 = SentHistoryEntry(
            record = record(uri = "u2", sizeBytes = 3L * 1024L * 1024L),
            deviceStatus = DeviceFileStatus.PRESENT,
        )
        val missing = SentHistoryEntry(
            record = record(uri = "u3", sizeBytes = 5L * 1024L * 1024L),
            deviceStatus = DeviceFileStatus.MISSING,
        )
        val deleted = SentHistoryEntry(
            record = record(uri = "u4", sizeBytes = 7L * 1024L * 1024L, deletedAt = 1L),
            deviceStatus = DeviceFileStatus.DELETED_FROM_PHONE,
        )
        val unconfirmed = SentHistoryEntry(
            record = record(uri = "u5", sizeBytes = 9L * 1024L * 1024L, sizeConfirmed = false),
            deviceStatus = DeviceFileStatus.PRESENT,
        )

        val summary = summarizeDeleteTargets(listOf(eligible1, eligible2, missing, deleted, unconfirmed))

        assertEquals(2, summary.count)
        assertEquals(4L * 1024L * 1024L, summary.totalBytes)
    }

    @Test
    fun cancelMarksNothingDeletedAndKeepsAllTargetsRemaining() {
        val e1 = SentHistoryEntry(record(uri = "u1"), DeviceFileStatus.PRESENT)
        val e2 = SentHistoryEntry(record(uri = "u2"), DeviceFileStatus.PRESENT)

        val reconciliation = reconcileDeleteResult(
            targets = listOf(e1, e2),
            cancelled = true,
            existsAfterDelete = mapOf(e1.key to false, e2.key to false),
        )

        assertTrue(reconciliation.cancelled)
        assertTrue(reconciliation.deletedKeys.isEmpty())
        assertEquals(setOf(e1.key, e2.key), reconciliation.remainingKeys)
        assertEquals("削除をやめました。スマホにもサーバーにも残っています。", formatDeleteResultMessage(reconciliation))
    }

    @Test
    fun partialDeleteSplitsDeletedAndRemainingWithoutClaimingAllSucceeded() {
        val deleted = SentHistoryEntry(record(uri = "u1"), DeviceFileStatus.PRESENT)
        val remaining = SentHistoryEntry(record(uri = "u2"), DeviceFileStatus.PRESENT)
        val missing = SentHistoryEntry(record(uri = "u3"), DeviceFileStatus.MISSING)

        val reconciliation = reconcileDeleteResult(
            targets = listOf(deleted, remaining, missing),
            cancelled = false,
            existsAfterDelete = mapOf(
                deleted.key to false,
                remaining.key to true,
            ),
        )

        assertFalse(reconciliation.cancelled)
        assertEquals(setOf(deleted.key), reconciliation.deletedKeys)
        assertEquals(setOf(remaining.key), reconciliation.remainingKeys)
        assertEquals(setOf(missing.key), reconciliation.alreadyMissingKeys)
        assertEquals(
            "1件をスマホから削除しました（サーバーには残っています）。1件はスマホに残りました。1件はもうスマホにはありません",
            formatDeleteResultMessage(reconciliation),
        )
    }

    @Test
    fun unknownPostDeleteStatusIsTreatedAsRemainingForSafety() {
        val entry = SentHistoryEntry(record(uri = "u1"), DeviceFileStatus.PRESENT)

        val reconciliation = reconcileDeleteResult(
            targets = listOf(entry),
            cancelled = false,
            existsAfterDelete = emptyMap(),
        )

        assertTrue(reconciliation.deletedKeys.isEmpty())
        assertEquals(setOf(entry.key), reconciliation.remainingKeys)
    }

    @Test
    fun extractRemoteFolderReturnsParentFolderPath() {
        assertEquals("家族アップロード/2026-12-22", extractRemoteFolder("家族アップロード/2026-12-22/photo.jpg"))
        assertEquals("写真/旅行", extractRemoteFolder("/写真/旅行/IMG_0001.jpg"))
        assertEquals("/", extractRemoteFolder("photo.jpg"))
    }

    @Test
    fun formatDeleteSizeMbFormatsExpectedUnits() {
        assertEquals("0.0 MB", formatDeleteSizeMb(0L))
        assertEquals("約0.1 MB未満", formatDeleteSizeMb(10_000L))
        assertEquals("2.5 MB", formatDeleteSizeMb((2.5 * 1024 * 1024).toLong()))
    }
}
