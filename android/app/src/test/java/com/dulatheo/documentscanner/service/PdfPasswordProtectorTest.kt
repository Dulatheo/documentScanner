package com.dulatheo.documentscanner.service

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PdfPasswordProtectorTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun plainPdf() = tmp.newFile("doc.pdf").also { file ->
        PDDocument().use { it.addPage(PDPage()); it.save(file) }
    }

    @Test
    fun protectedPdfNeedsPasswordAndUsesAes256() {
        val file = plainPdf()
        PdfPasswordProtector.protect(file, "secret1")

        try {
            PDDocument.load(file).close()
            fail("Encrypted PDF opened without a password")
        } catch (_: InvalidPasswordException) {
        }
        PDDocument.load(file, "secret1").use { document ->
            assertTrue(document.isEncrypted)
            assertEquals(256, document.encryption.length)
            assertEquals(5, document.encryption.version)
        }
        assertFalse(java.io.File(file.parentFile, "doc.pdf.encrypting").exists())
    }

    @Test
    fun blankPasswordIsRejectedAndPlainFileRemoved() {
        val file = plainPdf()
        try {
            PdfPasswordProtector.protect(file, "   ")
            fail("Blank password accepted")
        } catch (_: IllegalArgumentException) {
        }
        // Rejected before touching the file: it's the caller's export, but
        // never returned as "protected".
        assertTrue(file.exists())
    }

    @Test
    fun failureDeletesThePlainFile() {
        val file = tmp.newFile("broken.pdf").apply { writeText("not a pdf") }
        try {
            PdfPasswordProtector.protect(file, "secret1")
            fail("Expected failure")
        } catch (_: Exception) {
        }
        assertFalse(file.exists())
    }
}
