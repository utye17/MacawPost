package jp.utye.macawpost.history

import java.net.URI

enum class MediaStoreCollectionKind {
    IMAGES,
    VIDEOS,
    OTHER,
}

object MediaStoreUriRules {
    fun extractPhotoPickerMediaId(uriString: String): Long? {
        val uri = runCatching { URI(uriString) }.getOrNull() ?: return null
        if (uri.scheme?.equals("content", ignoreCase = true) != true ||
            uri.rawAuthority?.equals("media", ignoreCase = true) != true
        ) {
            return null
        }

        val path = uri.rawPath ?: return null
        if (!path.startsWith("/picker/") || path.endsWith("/")) return null
        val segments = path.split('/').filter(String::isNotEmpty)
        if (segments.firstOrNull() != "picker" || segments.getOrNull(segments.lastIndex - 1) != "media") {
            return null
        }
        val id = segments.lastOrNull() ?: return null
        if (id.any { it !in '0'..'9' }) return null
        return id.toLongOrNull()
    }

    fun collectionKindForMimeType(mimeType: String?): MediaStoreCollectionKind = when {
        mimeType?.startsWith("image/", ignoreCase = true) == true -> MediaStoreCollectionKind.IMAGES
        mimeType?.startsWith("video/", ignoreCase = true) == true -> MediaStoreCollectionKind.VIDEOS
        else -> MediaStoreCollectionKind.OTHER
    }
}
