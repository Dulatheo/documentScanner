package com.dulatheo.documentscanner.service

import com.dulatheo.documentscanner.data.model.OcrLine
import com.dulatheo.documentscanner.data.model.OcrWord
import kotlin.math.abs

/**
 * Rebuilds a spreadsheet-like grid from one page's OCR lines — port of
 * iOS `XlsxGridLayout` (XlsxExportService.swift), same constants, so both
 * platforms export the same structure.
 *
 * 1. **Fragments**: each OCR line is split at unusually wide word gaps
 *    (same idea as [DocxTableDetector]), since ML Kit sometimes keeps
 *    neighboring table cells in one line.
 * 2. **Deskew**: a slightly rotated photo makes a row's right end sit
 *    higher or lower than its left end — on a wide table that drift can
 *    exceed a row's height. The page's slope is estimated from word
 *    positions along long lines and removed before grouping rows.
 * 3. **Rows**: fragments whose (deskewed) vertical centers line up form
 *    one row.
 * 4. **Columns**: fragments' left edges (from rows with ≥2 fragments) are
 *    clustered; each cluster used by at least [MIN_COLUMN_ROWS] rows
 *    becomes a column, and other fragments snap to the nearest column at
 *    or left of them. Two fragments landing in the same cell are joined
 *    with a space.
 *
 * [OcrLine] boxes are normalized with a top-left origin (ML Kit), so unlike
 * iOS (Vision, bottom-left origin) no y flip is needed: y grows downward.
 */
internal object XlsxGridLayout {
    /** Left edges within this distance (normalized page width) share a column. */
    private const val COLUMN_TOLERANCE = 0.012
    /** A column must be used by at least this many rows. */
    private const val MIN_COLUMN_ROWS = 3
    private const val GAP_FACTOR = 3.0
    private const val MIN_GAP_WIDTH = 0.02

    data class Fragment(val text: String, val minX: Double, val center: Double, val height: Double)

    private class Box(val left: Double, val top: Double, val right: Double, val bottom: Double)

    /** Rows top to bottom; each row maps 0-based column → text. */
    fun grid(lines: List<OcrLine>): List<Map<Int, String>> {
        val slope = estimateSlope(lines)
        val fragments = splitFragments(lines).map { it.copy(center = it.center - slope * (it.minX - 0.5)) }
        if (fragments.isEmpty()) return emptyList()

        val heights = fragments.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2]

        // Rows.
        val rows = mutableListOf<MutableList<Fragment>>()
        val rowCenters = mutableListOf<Double>()
        for (fragment in fragments.sortedBy { it.center }) {
            val center = rowCenters.lastOrNull()
            if (center != null && abs(fragment.center - center) < medianHeight * 0.5) {
                val row = rows.last()
                row += fragment
                rowCenters[rowCenters.size - 1] = row.sumOf { it.center } / row.size
            } else {
                rows += mutableListOf(fragment)
                rowCenters += fragment.center
            }
        }

        // Columns. Only rows with several fragments say anything about
        // columns; a lone title or paragraph line would just add noise anchors.
        val anchors = columnAnchors(rows.filter { it.size >= 2 }.map { row -> row.map { it.minX } })
        fun column(x: Double): Int {
            var best = 0
            anchors.forEachIndexed { index, anchor -> if (anchor <= x + COLUMN_TOLERANCE) best = index }
            return best
        }

        return rows.map { row ->
            val cells = LinkedHashMap<Int, String>()
            for (fragment in row.sortedBy { it.minX }) {
                val col = column(fragment.minX)
                cells[col] = cells[col]?.let { "$it ${fragment.text}" } ?: fragment.text
            }
            cells
        }
    }

    private fun splitFragments(lines: List<OcrLine>): List<Fragment> {
        val gaps = mutableListOf<Double>()
        for (line in lines) {
            val words = line.words.sortedBy { it.left }
            for (i in 1 until words.size) {
                val gap = (words[i].left - words[i - 1].right).toDouble()
                if (gap > 0) gaps += gap
            }
        }
        val medianGap = if (gaps.isEmpty()) 0.0 else gaps.sorted()[gaps.size / 2]
        val threshold = maxOf(medianGap * GAP_FACTOR, MIN_GAP_WIDTH)

        fun fragment(text: String, boxes: List<Box>): Fragment {
            val minX = boxes.minOf { it.left }
            val top = boxes.minOf { it.top }
            val bottom = boxes.maxOf { it.bottom }
            return Fragment(text, minX, (top + bottom) / 2, bottom - top)
        }
        fun lineBox(l: OcrLine) = Box(l.left.toDouble(), l.top.toDouble(), l.right.toDouble(), l.bottom.toDouble())

        val result = mutableListOf<Fragment>()
        for (line in lines) {
            val text = line.text.trim()
            if (text.isEmpty()) continue
            val words = line.words.sortedBy { it.left }
            if (words.size < 2) {
                result += fragment(text, listOf(lineBox(line)))
                continue
            }
            val pieces = mutableListOf<MutableList<OcrWord>>(mutableListOf(words[0]))
            for (word in words.drop(1)) {
                if (word.left - pieces.last().last().right > threshold) pieces += mutableListOf(word)
                else pieces.last() += word
            }
            if (pieces.size == 1) {
                // Word slicing can drop punctuation, so an unsplit line
                // keeps its original text.
                result += fragment(text, listOf(lineBox(line)))
            } else {
                for (piece in pieces) {
                    result += fragment(
                        piece.joinToString(" ") { it.text },
                        piece.map { Box(it.left.toDouble(), it.top.toDouble(), it.right.toDouble(), it.bottom.toDouble()) },
                    )
                }
            }
        }
        return result
    }

    /** Median top-down slope (Δy per unit x) of word centers along long
     * lines; 0 when there isn't enough evidence. */
    private fun estimateSlope(lines: List<OcrLine>): Double {
        val slopes = mutableListOf<Double>()
        for (line in lines) {
            if (line.words.size < 3 || line.right - line.left <= 0.15f) continue
            val xs = line.words.map { (it.left + it.right) / 2.0 }
            val ys = line.words.map { (it.top + it.bottom) / 2.0 }
            val meanX = xs.average()
            val meanY = ys.average()
            val sxx = xs.sumOf { (it - meanX) * (it - meanX) }
            if (sxx <= 0) continue
            val sxy = xs.indices.sumOf { (xs[it] - meanX) * (ys[it] - meanY) }
            slopes += sxy / sxx
        }
        if (slopes.size < 3) return 0.0
        return slopes.sorted()[slopes.size / 2].coerceIn(-0.05, 0.05)
    }

    /** Clusters left edges (given per row); a cluster that recurs in at
     * least [MIN_COLUMN_ROWS] different rows becomes a column anchor (its
     * leftmost x), sorted left to right; never empty. */
    private fun columnAnchors(rows: List<List<Double>>): List<Double> {
        val points = rows.flatMapIndexed { row, xs -> xs.map { it to row } }.sortedBy { it.first }
        val clusters = mutableListOf<MutableList<Pair<Double, Int>>>()
        for (point in points) {
            val last = clusters.lastOrNull()?.last()
            if (last != null && point.first - last.first <= COLUMN_TOLERANCE) clusters.last() += point
            else clusters += mutableListOf(point)
        }
        val anchors = clusters
            .filter { cluster -> cluster.map { it.second }.toSet().size >= MIN_COLUMN_ROWS }
            .map { cluster -> cluster.minOf { it.first } }
        // Anything left of the first anchor snaps to column 0 anyway.
        return anchors.ifEmpty { listOf(0.0) }
    }
}
