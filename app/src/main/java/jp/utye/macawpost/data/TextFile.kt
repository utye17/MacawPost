package jp.utye.macawpost.data

import java.util.Locale

fun isTextFile(fileName: String): Boolean {
    val extensionSeparator = fileName.lastIndexOf('.')
    if (extensionSeparator <= 0 || extensionSeparator == fileName.lastIndex) return false
    return fileName.substring(extensionSeparator + 1).lowercase(Locale.ROOT) in TEXT_FILE_EXTENSIONS
}

private val TEXT_FILE_EXTENSIONS = setOf(
    "txt",
    "md",
    "log",
    "csv",
    "json",
    "xml",
    "yml",
    "yaml",
    "ini",
    "properties",
)
