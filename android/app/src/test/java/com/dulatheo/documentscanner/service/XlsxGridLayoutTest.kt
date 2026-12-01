package com.dulatheo.documentscanner.service

import com.dulatheo.documentscanner.data.model.OcrLine
import com.dulatheo.documentscanner.data.model.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic transcript page (boxes normalized, top-left origin like ML Kit's
 * [OcrLine]): a title, two 6-column course tables side by side, and a footer,
 * photographed with a slight tilt (right side sits lower) — the layout that
 * used to export with every fragment on its own row in column A.
 */
class XlsxGridLayoutTest {
    private val tilt = 0.01f
    private val rowHeight = 0.012f

    private fun word(text: String, left: Float, right: Float, y: Float): OcrWord {
        val top = y + tilt * (left + right) / 2f
        return OcrWord(text, left, top, right, top + rowHeight)
    }

    /** One ML Kit line: words laid out evenly across [left, right] with small gaps. */
    private fun line(text: String, left: Float, right: Float, y: Float): OcrLine {
        val parts = text.split(" ")
        val gap = 0.006f
        val width = (right - left - gap * (parts.size - 1)) / parts.size
        val words = parts.mapIndexed { i, part ->
            val l = left + i * (width + gap)
            word(part, l, l + width, y)
        }
        return lineOf(words)
    }

    private fun lineOf(words: List<OcrWord>) = OcrLine(
        text = words.joinToString(" ") { it.text },
        left = words.minOf { it.left },
        top = words.minOf { it.top },
        right = words.maxOf { it.right },
        bottom = words.maxOf { it.bottom },
        words = words,
    )

    private fun tableRow(prefix: String, offset: Float, index: Int, y: Float): List<OcrLine> {
        val code = line("$prefix$index", offset + 0.03f, offset + 0.07f, y)
        val title = line("Intro To Topic $prefix$index", offset + 0.10f, offset + 0.27f, y)
        return listOf(
            // ML Kit keeps the course code and title in one line; the wide
            // gap between them has to split it back into two cells.
            lineOf(code.words + title.words),
            line("5", offset + 0.30f, offset + 0.32f, y),
            line("A-", offset + 0.35f, offset + 0.37f, y),
            line("3.67", offset + 0.40f, offset + 0.43f, y),
            line("F23", offset + 0.45f, offset + 0.48f, y),
        )
    }

    private val rowCount = 8
    private val page: List<OcrLine> = buildList {
        add(line("UNIVERSITY OF EXAMPLE TRANSCRIPT", 0.25f, 0.75f, 0.08f))
        for (i in 0 until rowCount) {
            val y = 0.20f + i * 0.025f
            addAll(tableRow("L", 0f, i, y))
            addAll(tableRow("R", 0.50f, i, y))
        }
        add(line("Cumulative GPA 3.67", 0.03f, 0.25f, 0.50f))
    }.shuffled(java.util.Random(7))

    @Test
    fun sideBySideTablesBecomeTwelveColumns() {
        val grid = XlsxGridLayout.grid(page)
        assertEquals(rowCount + 2, grid.size)
        // The centered title (x = 0.25) snaps to the nearest column at or
        // left of it — the course-title column B — same as iOS.
        assertEquals(mapOf(1 to "UNIVERSITY OF EXAMPLE TRANSCRIPT"), grid.first())
        assertEquals(mapOf(0 to "Cumulative GPA 3.67"), grid.last())
        for (i in 0 until rowCount) {
            val row = grid[i + 1]
            assertEquals(
                mapOf(
                    0 to "L$i", 1 to "Intro To Topic L$i", 2 to "5", 3 to "A-", 4 to "3.67", 5 to "F23",
                    6 to "R$i", 7 to "Intro To Topic R$i", 8 to "5", 9 to "A-", 10 to "3.67", 11 to "F23",
                ),
                row,
            )
        }
    }

    @Test
    fun sheetHasNumericCellsAndColumnWidths() {
        val xml = XlsxExportService.sheetXml(ExportPage(imagePath = "", ocrLines = page))
        assertTrue(xml.contains("<c r=\"C2\"><v>5</v></c>"))
        assertTrue(xml.contains("<c r=\"E2\"><v>3.67</v></c>"))
        assertTrue(xml.contains("<c r=\"D2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">A-</t></is></c>"))
        assertTrue(xml.contains("<cols><col min=\"1\" max=\"1\""))
        assertTrue(xml.contains("<col min=\"12\" max=\"12\""))
    }

    @Test
    fun xmlEscapeDropsCharactersXmlForbids() {
        assertEquals("a&amp;b&lt;c", OoxmlUtil.xmlEscape("a&b<c￿\u0001\uD800"))
        assertEquals("tab\there 😀", OoxmlUtil.xmlEscape("tab\there 😀"))
        assertFalse(OoxmlUtil.xmlEscape("x￾").contains('￾'))
    }
}
