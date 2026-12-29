package com.dot.gallery.core.crypto

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.util.Arrays
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Kotlin port of myFileEncrypt's AESFileUtil wire protocol (100% interoperable):
 * - GCM2 (normal -> .sa) and SEC2 (secret level -> .ssa):
 *   [MAGIC 4B] [SALT 16B] [BASE_NONCE 12B] ([PLAIN_LEN 4B] [CIPHERTEXT+TAG])* [0 4B]
 * - Chunk size: 256 KiB; per-chunk nonce writes big-endian chunkIndex at bytes 8..11.
 * - Adaptive decryption also supports legacy GCM1 and AES-128-CBC files.
 */
object MyFileEncryptCodec {

    const val ENCRYPTED_SUBDIR_NAME = "encrypted"
    const val EXT_NORMAL = ".sa"
    const val EXT_SECRET = ".ssa"

    private val MAGIC_GCM2 = "GCM2".toByteArray(StandardCharsets.US_ASCII)
    private val MAGIC_SEC2 = "SEC2".toByteArray(StandardCharsets.US_ASCII)
    private val MAGIC_GCM1 = "GCM1".toByteArray(StandardCharsets.US_ASCII)

    private const val SALT_SIZE = 16
    private const val GCM_IV_SIZE = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_TRANSFORMATION = "AES/GCM/NoPadding"

    private const val LEGACY_TRANSFORMATION = "AES/CBC/PKCS5Padding"
    private const val LEGACY_IV_SIZE = 16

    private const val CHUNK_SIZE = 256 * 1024
    private const val BUFFER_SIZE = 256 * 1024

    fun encryptedFolderFor(sourceFileOrDir: File): File {
        val baseDir = if (sourceFileOrDir.isDirectory) sourceFileOrDir else sourceFileOrDir.parentFile ?: sourceFileOrDir
        return if (baseDir.name.equals(ENCRYPTED_SUBDIR_NAME, ignoreCase = true)) {
            baseDir
        } else {
            File(baseDir, ENCRYPTED_SUBDIR_NAME)
        }
    }

    fun encryptedFileName(plainName: String, secretLevel: Boolean): String =
        plainName + if (secretLevel) EXT_SECRET else EXT_NORMAL

    fun isEncryptedFileName(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".sa") || lower.endsWith(".ssa") ||
            lower.endsWith(".aes") || lower.endsWith(".enc")
    }

    fun decryptedFileName(encryptedName: String): String {
        val lower = encryptedName.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".ssa") -> encryptedName.substring(0, encryptedName.length - 4)
            lower.endsWith(".sa") -> encryptedName.substring(0, encryptedName.length - 3)
            lower.endsWith(".enc") || lower.endsWith(".aes") -> encryptedName.substring(0, encryptedName.length - 4)
            else -> "decrypted_$encryptedName"
        }
    }

    fun isSecretLevelFile(file: File): Boolean {
        val name = file.name.lowercase(Locale.ROOT)
        if (name.endsWith(".ssa") || name.contains("密藏") || name.contains("[重要]")) {
            return true
        }
        if (file.isFile && file.length() >= 4 && isEncryptedFileName(name)) {
            return runCatching {
                FileInputStream(file).use { fis ->
                    val magic = ByteArray(4)
                    fis.read(magic) == 4 && Arrays.equals(magic, MAGIC_SEC2)
                }
            }.getOrDefault(false)
        }
        return false
    }

    fun generateSalt(): ByteArray = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }

    fun deriveKeyPBKDF2(password: CharArray, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val factory = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        } catch (_: NoSuchAlgorithmException) {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        }
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun deriveLegacyKey(password: String): SecretKey {
        val hash = MessageDigest.getInstance("SHA-256").digest(password.toByteArray(StandardCharsets.UTF_8))
        return SecretKeySpec(Arrays.copyOf(hash, 16), "AES")
    }

    private fun chunkNonce(baseNonce: ByteArray, chunkIndex: Int): ByteArray {
        val nonce = Arrays.copyOf(baseNonce, GCM_IV_SIZE)
        ByteBuffer.wrap(nonce, 8, 4).putInt(chunkIndex)
        return nonce
    }

    fun encryptStreamChunkedGCM(
        input: InputStream,
        output: OutputStream,
        secretKey: SecretKey,
        salt: ByteArray,
        secretLevel: Boolean,
    ) {
        val baseNonce = ByteArray(GCM_IV_SIZE).also { SecureRandom().nextBytes(it) }
        val dos = DataOutputStream(output)
        dos.write(if (secretLevel) MAGIC_SEC2 else MAGIC_GCM2)
        dos.write(salt)
        dos.write(baseNonce)

        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        val buffer = ByteArray(CHUNK_SIZE)
        var chunkIndex = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, chunkNonce(baseNonce, chunkIndex)))
            val cipherChunk = cipher.doFinal(buffer, 0, read)
            dos.writeInt(read)
            dos.write(cipherChunk)
            chunkIndex++
        }
        dos.writeInt(0)
        dos.flush()
    }

    fun encryptStreamGCM(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        secretLevel: Boolean,
    ) {
        val salt = generateSalt()
        val key = deriveKeyPBKDF2(password, salt)
        encryptStreamChunkedGCM(input, output, key, salt, secretLevel)
    }

    fun encryptFileToSubfolder(
        source: File,
        password: CharArray,
        secretLevel: Boolean,
        reusedKey: SecretKey? = null,
        reusedSalt: ByteArray? = null,
    ): File = FileInputStream(source).use { input ->
        encryptStreamToSubfolder(
            input = input,
            targetDirSource = source,
            fileName = source.name,
            password = password,
            secretLevel = secretLevel,
            reusedKey = reusedKey,
            reusedSalt = reusedSalt,
        )
    }

    /** Encrypts an already-opened stream (e.g., ContentResolver Uri) into `<dir>/encrypted/`. */
    fun encryptStreamToSubfolder(
        input: InputStream,
        targetDirSource: File,
        fileName: String,
        password: CharArray,
        secretLevel: Boolean,
        reusedKey: SecretKey? = null,
        reusedSalt: ByteArray? = null,
    ): File {
        val outDir = encryptedFolderFor(targetDirSource)
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw IOException("无法创建目录：${outDir.absolutePath}（请开启「所有文件访问权限」）")
        }
        val outFile = uniqueTargetFile(outDir, encryptedFileName(fileName, secretLevel))
        val tmpFile = File(outDir, "${outFile.name}.part")
        try {
            input.buffered(BUFFER_SIZE).use { bufferedInput ->
                FileOutputStream(tmpFile).buffered(BUFFER_SIZE).use { output ->
                    if (reusedKey != null && reusedSalt != null) {
                        encryptStreamChunkedGCM(bufferedInput, output, reusedKey, reusedSalt, secretLevel)
                    } else {
                        encryptStreamGCM(bufferedInput, output, password, secretLevel)
                    }
                }
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            return outFile
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    fun decryptStreamAdaptive(
        rawInput: InputStream,
        output: OutputStream,
        password: String,
    ) {
        val bis = BufferedInputStream(rawInput, BUFFER_SIZE)
        bis.mark(64)
        val magic = ByteArray(4)
        val magicRead = bis.read(magic)

        if (magicRead == 4 && (Arrays.equals(magic, MAGIC_GCM2) || Arrays.equals(magic, MAGIC_SEC2))) {
            val dis = DataInputStream(bis)
            val salt = ByteArray(SALT_SIZE)
            val baseNonce = ByteArray(GCM_IV_SIZE)
            dis.readFully(salt)
            dis.readFully(baseNonce)

            val secretKey = deriveKeyPBKDF2(password.toCharArray(), salt)
            val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
            var chunkIndex = 0
            while (true) {
                val plainLen = dis.readInt()
                if (plainLen == 0) break
                if (plainLen < 0 || plainLen > 10 * 1024 * 1024) {
                    throw IOException("Corrupted encrypted file: invalid chunk length $plainLen")
                }
                val cipherChunk = ByteArray(plainLen + 16)
                dis.readFully(cipherChunk)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, chunkNonce(baseNonce, chunkIndex)))
                output.write(cipher.doFinal(cipherChunk))
                chunkIndex++
            }
            output.flush()
        } else if (magicRead == 4 && Arrays.equals(magic, MAGIC_GCM1)) {
            val salt = ByteArray(SALT_SIZE)
            val iv = ByteArray(GCM_IV_SIZE)
            val dis = DataInputStream(bis)
            dis.readFully(salt)
            dis.readFully(iv)

            val secretKey = deriveKeyPBKDF2(password.toCharArray(), salt)
            val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))

            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = bis.read(buffer)
                if (read == -1) break
                cipher.update(buffer, 0, read)?.takeIf { it.isNotEmpty() }?.let(output::write)
            }
            cipher.doFinal()?.takeIf { it.isNotEmpty() }?.let(output::write)
            output.flush()
        } else {
            bis.reset()
            val legacyIv = ByteArray(LEGACY_IV_SIZE)
            if (bis.read(legacyIv) != LEGACY_IV_SIZE) {
                throw IOException("Invalid legacy encrypted file: missing IV")
            }
            val legacyKey = deriveLegacyKey(password)
            val cipher = Cipher.getInstance(LEGACY_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, legacyKey, IvParameterSpec(legacyIv))
            CipherOutputStream(output, cipher).use { cos ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = bis.read(buffer)
                    if (read == -1) break
                    cos.write(buffer, 0, read)
                }
                cos.flush()
            }
        }
    }

    /** Decrypts an encrypted file back to its parent directory (or out of `encrypted/` subdir). */
    fun decryptFileToParent(source: File, password: String): File {
        val parent = source.parentFile ?: throw IOException("No parent directory for ${source.path}")
        val targetDir = if (parent.name.equals(ENCRYPTED_SUBDIR_NAME, ignoreCase = true) && parent.parentFile != null) {
            parent.parentFile!!
        } else {
            parent
        }
        targetDir.mkdirs()
        val outFile = uniqueTargetFile(targetDir, decryptedFileName(source.name))
        val tmpFile = File(targetDir, "${outFile.name}.part")
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(tmpFile).buffered(BUFFER_SIZE).use { output ->
                    decryptStreamAdaptive(input, output, password)
                }
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            return outFile
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    private fun uniqueTargetFile(dir: File, desiredName: String): File {
        val candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var i = 1
        while (true) {
            val next = File(dir, "${stem}_$i$ext")
            if (!next.exists()) return next
            i++
        }
    }
}
