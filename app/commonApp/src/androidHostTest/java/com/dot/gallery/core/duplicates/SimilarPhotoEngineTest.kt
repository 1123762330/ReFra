package com.dot.gallery.core.duplicates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SimilarPhotoEngineTest {

    private fun gradientLuma(shift: Int = 0, noise: (Int, Int) -> Int = { _, _ -> 0 }): ByteArray =
        ByteArray(SimilarPhotoEngine.LUMA_SIZE * SimilarPhotoEngine.LUMA_SIZE) { idx ->
            val x = idx % SimilarPhotoEngine.LUMA_SIZE
            val y = idx / SimilarPhotoEngine.LUMA_SIZE
            val v = (x * 6 + y * 3 + (sin(x * 0.4) * 30).toInt() + shift + noise(x, y)).coerceIn(0, 255)
            v.toByte()
        }

    private fun invertedLuma(src: ByteArray): ByteArray =
        ByteArray(src.size) { i -> (255 - (src[i].toInt() and 0xFF)).toByte() }

    private fun makeSig(
        id: Long,
        luma: ByteArray,
        w: Int = 1080,
        h: Int = 1920,
        size: Long = 100_000L,
        fav: Boolean = false,
        mime: String = "image/jpeg",
    ) = PhotoSignature(
        id = id,
        pHash = SimilarPhotoEngine.computePHash(luma),
        aspectRatio = w.toFloat() / h.toFloat(),
        luma = luma,
        width = w,
        height = h,
        size = size,
        isFavorite = fav,
        mimeType = mime,
    )

    @Test
    fun identicalAndRecompressedPhotosGroupTogetherAndPreferHigherRes() {
        val original = gradientLuma()
        val recompressed = gradientLuma(shift = 2, noise = { x, y -> if ((x + y) % 5 == 0) 3 else -2 })
        val unrelated = invertedLuma(original)

        val groups = SimilarPhotoEngine.groupSimilar(
            listOf(
                makeSig(1, recompressed, w = 1080, h = 1440, size = 200_000L),
                makeSig(2, original, w = 3024, h = 4032, size = 2_500_000L),
                makeSig(3, unrelated, w = 1080, h = 1440, size = 300_000L),
            ),
            SimilarityPreset.STANDARD,
        )

        assertEquals(1, groups.size)
        assertEquals(2L, groups.first().recommendedKeepId)
        assertEquals(listOf(2L, 1L), groups.first().memberIds)
        assertTrue(groups.first().similarity >= 0.88)
    }

    @Test
    fun aspectRatioMismatchPreventsFalseGrouping() {
        val base = gradientLuma()
        val groups = SimilarPhotoEngine.groupSimilar(
            listOf(
                makeSig(1, base, w = 1000, h = 1000),
                makeSig(2, base, w = 1000, h = 2000),
            ),
            SimilarityPreset.STANDARD,
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun ssimReturnsOneForIdenticalBuffers() {
        val base = gradientLuma()
        assertEquals(1.0, SimilarPhotoEngine.computeSSIM(base, base), 1e-6)
    }
}
