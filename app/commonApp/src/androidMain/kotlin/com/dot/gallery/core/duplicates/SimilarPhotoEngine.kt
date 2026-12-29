package com.dot.gallery.core.duplicates

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin perceptual signature for one local photo:
 * - [pHash]: 63-bit DCT perceptual hash (stored in a Long, DC term excluded) for fast pre-filtering.
 * - [luma]: 32×32 grayscale luminance grid (1 KiB/photo) for SSIM refinement.
 */
data class PhotoSignature(
    val id: Long,
    val pHash: Long,
    val aspectRatio: Float,
    val luma: ByteArray,
    val width: Int,
    val height: Int,
    val size: Long,
    val isFavorite: Boolean,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean =
        other is PhotoSignature && id == other.id && pHash == other.pHash &&
            width == other.width && height == other.height && size == other.size &&
            isFavorite == other.isFavorite && mimeType == other.mimeType &&
            aspectRatio == other.aspectRatio && luma.contentEquals(other.luma)

    override fun hashCode(): Int = id.hashCode()
}

data class SimilarGroup(
    val id: Long,
    val memberIds: List<Long>,
    val recommendedKeepId: Long,
    /** Mean SSIM similarity [0.0..1.0] against the recommended copy. */
    val similarity: Double,
)

enum class SimilarityPreset(
    val label: String,
    val maxHamming: Int,
    val minSsim: Double,
    val maxAspectRatioDiff: Float,
) {
    STRICT("严格 (≥94%)", maxHamming = 6, minSsim = 0.94, maxAspectRatioDiff = 1.08f),
    STANDARD("标准 (≥88%)", maxHamming = 10, minSsim = 0.88, maxAspectRatioDiff = 1.15f),
    LOOSE("宽松 (≥82%)", maxHamming = 14, minSsim = 0.82, maxAspectRatioDiff = 1.22f),
}

object SimilarPhotoEngine {

    const val LUMA_SIZE = 32
    private const val DCT_LOW = 8
    private const val SSIM_WINDOW = 8
    private const val SSIM_STRIDE = 4
    private const val C1 = 6.5025   // (0.01 * 255)^2
    private const val C2 = 58.5225  // (0.03 * 255)^2

    // Precomputed 32×8 cosine basis for separable DCT-II (rows then columns).
    private val cosTable: Array<DoubleArray> = Array(DCT_LOW) { u ->
        DoubleArray(LUMA_SIZE) { x ->
            cos(((2 * x + 1) * u * PI) / (2.0 * LUMA_SIZE))
        }
    }

    /** Computes a 63-bit DCT perceptual hash from a 32×32 grayscale buffer. */
    fun computePHash(luma: ByteArray): Long {
        require(luma.size == LUMA_SIZE * LUMA_SIZE) { "Expected ${LUMA_SIZE * LUMA_SIZE} luma bytes" }

        // Step 1: 1D DCT along each of the 32 rows (keeping lowest 8 frequencies).
        val temp = DoubleArray(LUMA_SIZE * DCT_LOW)
        for (y in 0 until LUMA_SIZE) {
            val rowOffset = y * LUMA_SIZE
            val outOffset = y * DCT_LOW
            for (u in 0 until DCT_LOW) {
                val basis = cosTable[u]
                var sum = 0.0
                for (x in 0 until LUMA_SIZE) {
                    sum += (luma[rowOffset + x].toInt() and 0xFF) * basis[x]
                }
                temp[outOffset + u] = sum
            }
        }

        // Step 2: 1D DCT along each of the 8 columns (keeping lowest 8 frequencies).
        val coeffs = DoubleArray(DCT_LOW * DCT_LOW)
        for (v in 0 until DCT_LOW) {
            val basis = cosTable[v]
            for (u in 0 until DCT_LOW) {
                var sum = 0.0
                for (y in 0 until LUMA_SIZE) {
                    sum += temp[y * DCT_LOW + u] * basis[y]
                }
                coeffs[v * DCT_LOW + u] = sum
            }
        }

        // Exclude DC term [0] so brightness offsets do not flip all bits.
        val ac = coeffs.copyOfRange(1, coeffs.size).sortedArray()
        val median = ac[ac.size / 2]

        var hash = 0L
        for (i in 1 until coeffs.size) {
            if (coeffs[i] > median) {
                hash = hash or (1L shl (i - 1))
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int = (a xor b).countOneBits()

    fun aspectRatioCompatible(r1: Float, r2: Float, maxRatioDiff: Float): Boolean {
        if (r1 <= 0f || r2 <= 0f) return true
        val hi = max(r1, r2)
        val lo = min(r1, r2)
        return (hi / lo) <= maxRatioDiff
    }

    /**
     * Mean SSIM across overlapping 8×8 windows (stride 4) on 32×32 luminance grids.
     * Returns value clamped to [0.0, 1.0].
     */
    fun computeSSIM(a: ByteArray, b: ByteArray): Double {
        require(a.size == LUMA_SIZE * LUMA_SIZE && b.size == LUMA_SIZE * LUMA_SIZE)
        var ssimSum = 0.0
        var windows = 0
        val n = (SSIM_WINDOW * SSIM_WINDOW).toDouble()

        var wy = 0
        while (wy <= LUMA_SIZE - SSIM_WINDOW) {
            var wx = 0
            while (wx <= LUMA_SIZE - SSIM_WINDOW) {
                var sumA = 0.0
                var sumB = 0.0
                var sumA2 = 0.0
                var sumB2 = 0.0
                var sumAB = 0.0
                for (dy in 0 until SSIM_WINDOW) {
                    val row = (wy + dy) * LUMA_SIZE + wx
                    for (dx in 0 until SSIM_WINDOW) {
                        val va = (a[row + dx].toInt() and 0xFF).toDouble()
                        val vb = (b[row + dx].toInt() and 0xFF).toDouble()
                        sumA += va
                        sumB += vb
                        sumA2 += va * va
                        sumB2 += vb * vb
                        sumAB += va * vb
                    }
                }
                val meanA = sumA / n
                val meanB = sumB / n
                val varA = max(0.0, sumA2 / n - meanA * meanA)
                val varB = max(0.0, sumB2 / n - meanB * meanB)
                val covAB = sumAB / n - meanA * meanB

                val num = (2.0 * meanA * meanB + C1) * (2.0 * covAB + C2)
                val den = (meanA * meanA + meanB * meanB + C1) * (varA + varB + C2)
                ssimSum += if (den > 0.0) num / den else 1.0
                windows++
                wx += SSIM_STRIDE
            }
            wy += SSIM_STRIDE
        }
        return if (windows == 0) 0.0 else (ssimSum / windows).coerceIn(0.0, 1.0)
    }

    /**
     * Two-stage clustering:
     * 1) Pre-filter pairs by aspect ratio and pHash Hamming distance.
     * 2) Confirm pairs with sliding-window SSIM >= [preset.minSsim].
     */
    fun groupSimilar(
        signatures: List<PhotoSignature>,
        preset: SimilarityPreset,
    ): List<SimilarGroup> {
        val n = signatures.size
        if (n < 2) return emptyList()

        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        for (i in 0 until n) {
            val a = signatures[i]
            for (j in i + 1 until n) {
                val b = signatures[j]
                if (!aspectRatioCompatible(a.aspectRatio, b.aspectRatio, preset.maxAspectRatioDiff)) continue
                if (hammingDistance(a.pHash, b.pHash) > preset.maxHamming) continue
                if (computeSSIM(a.luma, b.luma) >= preset.minSsim) {
                    union(i, j)
                }
            }
        }

        val clusters = LinkedHashMap<Int, MutableList<PhotoSignature>>()
        for (i in 0 until n) {
            clusters.getOrPut(find(i)) { mutableListOf() }.add(signatures[i])
        }

        return clusters.values
            .filter { it.size >= 2 }
            .map { members ->
                val ordered = members.sortedWith(
                    compareByDescending<PhotoSignature> { it.width.toLong() * it.height.toLong() }
                        .thenByDescending { isRawMime(it.mimeType) }
                        .thenByDescending { it.size }
                        .thenByDescending { it.isFavorite }
                        .thenBy { it.id }
                )
                val best = ordered.first()
                val avgSsim = ordered.drop(1)
                    .map { computeSSIM(best.luma, it.luma) }
                    .average()
                SimilarGroup(
                    id = best.id,
                    memberIds = ordered.map { it.id },
                    recommendedKeepId = best.id,
                    similarity = avgSsim,
                )
            }
            .sortedWith(compareByDescending<SimilarGroup> { it.similarity }.thenByDescending { it.memberIds.size })
    }

    private fun isRawMime(mimeType: String): Boolean {
        val m = mimeType.lowercase()
        return m.contains("dng") || m.contains("raw") || m.contains("cr2") ||
            m.contains("nef") || m.contains("arw") || m.contains("raf")
    }
}
