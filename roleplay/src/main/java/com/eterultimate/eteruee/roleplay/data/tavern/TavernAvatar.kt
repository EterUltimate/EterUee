package com.eterultimate.eteruee.roleplay.data.tavern

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File

internal object TavernAvatar {
    private fun decode(bytes: ByteArray, minSize: Int): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth > 0 && options.outHeight > 0) { "头像格式无效" }
        options.inJustDecodeBounds = false
        while (minOf(options.outWidth, options.outHeight) / options.inSampleSize > minSize * 2 ||
            options.outWidth.toLong() * options.outHeight / options.inSampleSize / options.inSampleSize > 8_000_000
        ) {
            options.inSampleSize *= 2
        }
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "头像读取失败" }
    }

    fun asPng(bytes: ByteArray): ByteArray {
        val bitmap = decode(bytes, 2048)
        return try {
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    fun saveThumbnail(file: File) {
        val thumbnail = File(file.parentFile, "thumbnail.jpg")
        val tmp = File.createTempFile("thumbnail", ".tmp", file.parentFile)
        try {
            val bitmap = decode(file.inputStream().use { it.readLimited(32 * 1024 * 1024) }, 768)
            val width = minOf(bitmap.width, (bitmap.height * 2 / 3).coerceAtLeast(1))
            val height = minOf(bitmap.height, (width * 3 / 2).coerceAtLeast(1))
            val crop = Bitmap.createBitmap(bitmap, (bitmap.width - width) / 2, (bitmap.height - height) / 2, width, height)
            if (crop !== bitmap) bitmap.recycle()
            val resized = if (width > 512) Bitmap.createScaledBitmap(crop, 512, 768, true) else crop
            if (resized !== crop) crop.recycle()
            try {
                tmp.outputStream().use { check(resized.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
                check(tmp.renameTo(thumbnail))
            } finally {
                resized.recycle()
            }
        } catch (_: Exception) {
            // A missing thumbnail falls back to the original image, never to an older thumbnail.
            thumbnail.delete()
        } finally {
            tmp.delete()
        }
    }
}
