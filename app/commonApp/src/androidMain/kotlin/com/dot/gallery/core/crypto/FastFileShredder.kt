package com.dot.gallery.core.crypto

import android.content.Context
import android.media.MediaScannerConnection
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Kotlin port of myFileEncrypt's FileShredder:
 * single-pass 0x00 overwrite (full for <= 8MB; 4MB head + 4MB tail + 256KB samples for > 8MB),
 * fsync, truncate to 0, random UUID rename, and delete.
 */
object FastFileShredder {

    private const val BUFFER_SIZE = 256 * 1024
    private const val LARGE_FILE_THRESHOLD = 8L * 1024 * 1024
    private const val HEAD_TAIL_WIPE_SIZE = 4L * 1024 * 1024
    private const val SAMPLE_STEP = 16L * 1024 * 1024

    fun shredFile(file: File?, context: Context? = null): Boolean {
        if (file == null || !file.exists()) return true
        if (file.isDirectory) return false
        val originalPath = file.absolutePath
        return try {
            if (!file.canWrite()) file.setWritable(true)
            val fileLength = file.length()
            if (fileLength > 0L) {
                val zeros = ByteArray(BUFFER_SIZE)
                RandomAccessFile(file, "rw").use { raf ->
                    if (fileLength <= LARGE_FILE_THRESHOLD) {
                        writeZeros(raf, zeros, fileLength)
                    } else {
                        raf.seek(0L)
                        writeZeros(raf, zeros, minOf(HEAD_TAIL_WIPE_SIZE, fileLength))
                        val tailStart = maxOf(0L, fileLength - HEAD_TAIL_WIPE_SIZE)
                        raf.seek(tailStart)
                        writeZeros(raf, zeros, fileLength - tailStart)
                        var pos = HEAD_TAIL_WIPE_SIZE
                        while (pos < tailStart) {
                            raf.seek(pos)
                            raf.write(zeros, 0, minOf(BUFFER_SIZE.toLong(), tailStart - pos).toInt())
                            pos += SAMPLE_STEP
                        }
                    }
                    raf.fd.sync()
                    raf.setLength(0L)
                }
            }
            val parent = file.parentFile
            val renamed = if (parent != null) {
                File(parent, "shred_${UUID.randomUUID().toString().replace("-", "")}.tmp")
            } else null
            val deleted = if (renamed != null && file.renameTo(renamed)) renamed.delete() else file.delete()
            if (deleted && context != null) {
                MediaScannerConnection.scanFile(context, arrayOf(originalPath), null, null)
            }
            deleted
        } catch (_: Throwable) {
            val deleted = file.delete()
            if (deleted && context != null) {
                MediaScannerConnection.scanFile(context, arrayOf(originalPath), null, null)
            }
            deleted
        }
    }

    private fun writeZeros(raf: RandomAccessFile, zeros: ByteArray, length: Long) {
        var remaining = length
        while (remaining > 0L) {
            val chunk = minOf(zeros.size.toLong(), remaining).toInt()
            raf.write(zeros, 0, chunk)
            remaining -= chunk
        }
    }
}
