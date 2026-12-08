package com.dulatheo.documentscanner.service

import com.dulatheo.documentscanner.data.model.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Test

/** ML Kit returns a table's columns as separate blocks; the plain text
 * shown/copied from the Text tool must still read row by row. */
class ReadingOrderTextTest {
    private fun line(text: String, left: Float, top: Float, right: Float) =
        OcrLine(text = text, left = left, top = top, right = right, bottom = top + 0.02f)

    @Test
    fun tableReadsRowByRow() {
        // Given in block (column) order, as ML Kit reports them.
        val lines = listOf(
            line("INVOICE No. 2041", 0.05f, 0.05f, 0.40f),
            line("Item", 0.05f, 0.15f, 0.15f),
            line("Paper A4", 0.05f, 0.18f, 0.20f),
            line("Qty", 0.35f, 0.15f, 0.40f),
            line("10", 0.35f, 0.18f, 0.38f),
            line("Price", 0.55f, 0.15f, 0.62f),
            line("25.00", 0.55f, 0.18f, 0.63f),
        )
        assertEquals(
            "INVOICE No. 2041\nItem Qty Price\nPaper A4 10 25.00",
            DocxLineLayout.readingOrderText(lines),
        )
    }

    @Test
    fun emptyInputGivesEmptyText() {
        assertEquals("", DocxLineLayout.readingOrderText(emptyList()))
    }
}
