package com.eterultimate.eteruee.ai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ImageEncodeCacheTest {
    @Test
    fun `same inputs produce the same key`() {
        val a = ImageEncodeCache.cacheKey("/tmp/a.jpg", 1000L, 2048L, 85)
        val b = ImageEncodeCache.cacheKey("/tmp/a.jpg", 1000L, 2048L, 85)
        assertEquals(a, b)
    }

    @Test
    fun `changed file metadata changes the key`() {
        val base = ImageEncodeCache.cacheKey("/tmp/a.jpg", 1000L, 2048L, 85)
        assertNotEquals(base, ImageEncodeCache.cacheKey("/tmp/b.jpg", 1000L, 2048L, 85))
        assertNotEquals(base, ImageEncodeCache.cacheKey("/tmp/a.jpg", 2000L, 2048L, 85))
        assertNotEquals(base, ImageEncodeCache.cacheKey("/tmp/a.jpg", 1000L, 4096L, 85))
        assertNotEquals(base, ImageEncodeCache.cacheKey("/tmp/a.jpg", 1000L, 2048L, 90))
    }

    @Test
    fun `replacement preserving size and timestamp invalidates image cache`() {
        val file = kotlin.io.path.createTempFile().toFile()
        try {
            file.writeBytes(byteArrayOf(1, 2))
            val stamp = file.lastModified()
            val before = ImageEncodeCache.cacheKey(file.absolutePath, stamp, file.length(), 85)
            file.writeBytes(byteArrayOf(2, 1))
            file.setLastModified(stamp)
            assertNotEquals(before, ImageEncodeCache.cacheKey(file.absolutePath, stamp, file.length(), 85))
        } finally {
            file.delete()
        }
    }
}
