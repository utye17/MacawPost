package jp.utye.macawpost.data

fun buildUploadPath(dateFolder: String, fileName: String): String =
    "${ServerConfig.UPLOAD_FOLDER_NAME}/$dateFolder/$fileName"

fun buildDirectUploadPath(folderPath: String, fileName: String): String =
    "$folderPath/$fileName"

fun calculateOverallProgress(sentBytes: Long, totalBytes: Long): Float {
    if (totalBytes <= 0L) return 0f
    return (sentBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
}
