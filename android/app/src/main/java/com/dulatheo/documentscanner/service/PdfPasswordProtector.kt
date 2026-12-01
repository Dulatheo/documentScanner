package com.dulatheo.documentscanner.service

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.IOException

/**
 * Encrypts an already-generated PDF with a password (Premium feature —
 * DESIGN_SPEC §5/§9). Deliberately a separate, narrow step rather than a
 * rewrite of [PdfExportService]'s generation pipeline: it loads the plain
 * PDF [PdfExportService] already wrote (PDFBox can load a PDF regardless of
 * what tool created it), applies encryption, and replaces the plain file.
 *
 * Fails closed: the encrypted output is written to a sibling temp file,
 * re-opened to check that it really needs the password, and only then
 * moved over [file]. On any failure the plain [file] is deleted and an
 * exception is thrown, so a caller can never end up sharing an unprotected
 * PDF the user asked to protect.
 *
 * `com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)` must
 * have been called once before this — PDFBox-Android, unlike desktop
 * PDFBox, needs its font resources loaded from assets first. Called once in
 * [com.dulatheo.documentscanner.DocumentScannerApp.onCreate].
 */
object PdfPasswordProtector {
    /** AES-256 (PDF 2.0 / ISO 32000-2 security handler revision 6). */
    private const val KEY_LENGTH_BITS = 256

    /** Same password is used for both the "open" (user) and "permissions"
     * (owner) password — this app has no separate "restrict editing but
     * allow opening" concept to justify two different passwords. */
    fun protect(file: File, password: String) {
        require(password.isNotBlank()) { "PDF password must not be blank" }
        val encrypted = File(file.parentFile, "${file.name}.encrypting")
        try {
            PDDocument.load(file).use { document ->
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = KEY_LENGTH_BITS
                document.protect(policy)
                document.save(encrypted)
            }
            verifyLocked(encrypted, password)
            if (!file.delete() || !encrypted.renameTo(file)) {
                throw IOException("Couldn't replace ${file.name} with its encrypted copy")
            }
        } catch (e: Throwable) {
            encrypted.delete()
            file.delete()
            throw e
        }
    }

    /** Opening without a password must fail, and opening with it must work
     * and report encryption. */
    private fun verifyLocked(encrypted: File, password: String) {
        val opensWithoutPassword = try {
            PDDocument.load(encrypted).close()
            true
        } catch (_: InvalidPasswordException) {
            false
        }
        if (opensWithoutPassword) throw IOException("Encrypted PDF opens without a password")
        PDDocument.load(encrypted, password).use { document ->
            if (!document.isEncrypted) throw IOException("PDF is not encrypted")
        }
    }
}
