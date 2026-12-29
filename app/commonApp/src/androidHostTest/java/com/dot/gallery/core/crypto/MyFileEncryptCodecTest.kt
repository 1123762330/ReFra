package com.dot.gallery.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.AEADBadTagException
import kotlin.random.Random

class MyFileEncryptCodecTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `roundtrip GCM2 and SEC2 across multiple 256KB chunks`() {
        val plain = Random(42).nextBytes(600 * 1024)
        for (secret in listOf(false, true)) {
            val out = ByteArrayOutputStream()
            MyFileEncryptCodec.encryptStreamGCM(
                ByteArrayInputStream(plain),
                out,
                "TestPwd#123".toCharArray(),
                secretLevel = secret,
            )
            val encrypted = out.toByteArray()
            val expectedMagic = if (secret) "SEC2" else "GCM2"
            assertEquals(expectedMagic, String(encrypted.copyOfRange(0, 4), Charsets.US_ASCII))

            val decrypted = ByteArrayOutputStream()
            MyFileEncryptCodec.decryptStreamAdaptive(
                ByteArrayInputStream(encrypted),
                decrypted,
                "TestPwd#123",
            )
            assertArrayEquals(plain, decrypted.toByteArray())
        }
    }

    @Test(expected = AEADBadTagException::class)
    fun `wrong password fails authentication`() {
        val out = ByteArrayOutputStream()
        MyFileEncryptCodec.encryptStreamGCM(
            ByteArrayInputStream("top secret".toByteArray()),
            out,
            "RightPwd".toCharArray(),
            secretLevel = true,
        )
        MyFileEncryptCodec.decryptStreamAdaptive(
            ByteArrayInputStream(out.toByteArray()),
            ByteArrayOutputStream(),
            "WrongPwd",
        )
    }

    @Test
    fun `file helpers place encrypted output inside subfolder and shred removes file`() {
        val albumDir = tempFolder.newFolder("Travel")
        val photo = File(albumDir, "IMG_001.jpg").apply { writeBytes(Random(7).nextBytes(2048)) }

        val encFile = MyFileEncryptCodec.encryptFileToSubfolder(
            source = photo,
            password = "pwd".toCharArray(),
            secretLevel = false,
        )
        assertEquals("encrypted", encFile.parentFile?.name)
        assertEquals("IMG_001.jpg.sa", encFile.name)
        assertTrue(MyFileEncryptCodec.isEncryptedFileName(encFile.name))
        assertFalse(MyFileEncryptCodec.isSecretLevelFile(encFile))
        assertEquals("IMG_001.jpg", MyFileEncryptCodec.decryptedFileName(encFile.name))

        assertTrue(FastFileShredder.shredFile(photo))
        assertFalse(photo.exists())

        val restored = MyFileEncryptCodec.decryptFileToParent(encFile, "pwd")
        assertEquals(albumDir.absolutePath, restored.parentFile?.absolutePath)
        assertEquals("IMG_001.jpg", restored.name)
    }
}
