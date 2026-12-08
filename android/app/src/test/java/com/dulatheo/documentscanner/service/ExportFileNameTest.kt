package com.dulatheo.documentscanner.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ExportFileNameTest {
    @Test
    fun pageSuffixSurvivesTruncationOfLongNames() {
        val longName = "A".repeat(120)
        val page1 = ImageStorage.exportFileName(longName, "jpg", "_page1")
        val page2 = ImageStorage.exportFileName(longName, "jpg", "_page2")
        assertNotEquals(page1, page2)
        assertEquals("A".repeat(80) + "_page1.jpg", page1)
    }

    @Test
    fun keepsNonLatinLettersAndReplacesUnsafeCharacters() {
        assertEquals("Счёт 2041_ copy.pdf", ImageStorage.exportFileName("Счёт 2041/ copy", "pdf"))
    }

    @Test
    fun blankNameFallsBackToDocument() {
        assertEquals("document.docx", ImageStorage.exportFileName("  ", "docx"))
    }
}
