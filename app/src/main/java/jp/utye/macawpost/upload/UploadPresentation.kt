package jp.utye.macawpost.upload

fun isShownInUploadStatusArea(status: UploadStatus): Boolean = when (status) {
    UploadStatus.WAITING,
    UploadStatus.UPLOADING,
    UploadStatus.FAILED,
    UploadStatus.WIFI_WAITING,
    -> true
    UploadStatus.COMPLETED,
    UploadStatus.ALREADY_EXISTS,
    -> false
}

fun uploadCompletionToastText(displayName: String, alreadyExists: Boolean): String =
    if (alreadyExists) {
        "送信済み（同じファイルあり）：$displayName"
    } else {
        "送信しました：$displayName"
    }
