package jp.utye.macawpost.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaStoreUriRulesTest {
    @Test
    fun extractsIdFromPhotoPickerUri() {
        assertEquals(
            12345L,
            MediaStoreUriRules.extractPhotoPickerMediaId(
                "content://media/picker/0/com.android.providers.media.photopicker/media/12345",
            ),
        )
    }

    @Test
    fun rejectsNonNumericPickerId() {
        assertNull(
            MediaStoreUriRules.extractPhotoPickerMediaId(
                "content://media/picker/0/com.android.providers.media.photopicker/media/not-an-id",
            ),
        )
    }

    @Test
    fun rejectsNonPickerUriEvenWhenItEndsInNumericId() {
        assertNull(
            MediaStoreUriRules.extractPhotoPickerMediaId(
                "content://media/external/images/media/12345",
            ),
        )
    }

    @Test
    fun mapsImageAndVideoMimeTypesToTheirCollections() {
        assertEquals(
            MediaStoreCollectionKind.IMAGES,
            MediaStoreUriRules.collectionKindForMimeType("image/jpeg"),
        )
        assertEquals(
            MediaStoreCollectionKind.VIDEOS,
            MediaStoreUriRules.collectionKindForMimeType("video/mp4"),
        )
        assertEquals(
            MediaStoreCollectionKind.OTHER,
            MediaStoreUriRules.collectionKindForMimeType("application/octet-stream"),
        )
        assertEquals(MediaStoreCollectionKind.OTHER, MediaStoreUriRules.collectionKindForMimeType(null))
    }
}
