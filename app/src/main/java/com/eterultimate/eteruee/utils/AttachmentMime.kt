package com.eterultimate.eteruee.utils

import java.net.URLConnection

// Older Android MIME maps can crash on '#' preceding the extension.
fun guessMimeTypeFromFileName(fileName: String): String {
    val ext = fileName.substringAfterLast('/').substringAfterLast('.', "").filter { it.isLetterOrDigit() }
    return ext.takeIf { it.isNotEmpty() }
        ?.let { URLConnection.guessContentTypeFromName("file.${it.lowercase()}") }
        ?: "application/octet-stream"
}
