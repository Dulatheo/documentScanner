package com.dulatheo.documentscanner.service

import android.graphics.BitmapFactory
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Shared helpers for the hand-rolled OOXML (DOCX/XLSX/PPTX) writers
 * (DESIGN_SPEC §5/§9 "Office format export") — `java.util.zip.ZipOutputStream`
 * already ships in the JDK, so unlike iOS's `OOXMLZipWriter` this needs no
 * custom ZIP-format code, just XML escaping and a small entry-writing
 * convenience shared across the three writers.
 */
internal object OoxmlUtil {
    private val ocrService by lazy { OcrService() }

    /** Returns [page] with `ocrLines` filled in, running OCR live if it's
     * empty first. Normal editing only runs OCR when the Text/Highlight
     * tool is opened, so a page nobody happened to visit either tool on
     * would otherwise export as empty content in DOCX/XLSX — unlike
     * PDF/JPG, they have no page image to fall back on. */
    suspend fun ensureOcrLines(page: ExportPage): ExportPage {
        if (page.ocrLines.isNotEmpty()) return page
        val bitmap = BitmapFactory.decodeFile(page.imagePath) ?: return page
        val result = ocrService.recognize(bitmap)
        bitmap.recycle()
        return page.copy(ocrLines = result.lines)
    }

    /** Spreadsheet column letter for a 0-based column index (0 -> "A",
     * 25 -> "Z", 26 -> "AA", …) — the base-26 letter part of an OOXML cell
     * reference like "B7". */
    fun columnLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        do {
            sb.insert(0, ('A' + n % 26))
            n = n / 26 - 1
        } while (n >= 0)
        return sb.toString()
    }

    /** Escapes markup characters and drops characters XML 1.0 forbids
     * outright (control characters, U+FFFE/U+FFFF, unpaired surrogates) —
     * OCR occasionally emits them, and a single one makes Word/Excel/
     * PowerPoint reject the file. */
    fun xmlEscape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                '&'.code -> sb.append("&amp;")
                '<'.code -> sb.append("&lt;")
                '>'.code -> sb.append("&gt;")
                '"'.code -> sb.append("&quot;")
                '\''.code -> sb.append("&apos;")
                else -> if (isAllowedInXml(cp)) sb.appendCodePoint(cp)
            }
        }
        return sb.toString()
    }

    private fun isAllowedInXml(cp: Int): Boolean =
        cp == 0x9 || cp == 0xA || cp == 0xD ||
            cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF
}

internal fun ZipOutputStream.writeEntry(name: String, content: String) {
    putNextEntry(ZipEntry(name))
    write(content.toByteArray(Charsets.UTF_8))
    closeEntry()
}

internal fun ZipOutputStream.writeEntry(name: String, content: ByteArray) {
    putNextEntry(ZipEntry(name))
    write(content)
    closeEntry()
}
