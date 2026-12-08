package com.dulatheo.documentscanner.service

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.dulatheo.documentscanner.data.model.OcrLine
import java.io.File
import java.io.FileOutputStream

/**
 * Builds a multi-page PDF from page images via `android.graphics.pdf.PdfDocument`.
 *
 * Searchable text layer: `PdfDocument` has no "invisible text" render mode,
 * and its Skia PDF backend drops any draw whose paint is fully transparent —
 * so drawing the OCR text with alpha 0 (an earlier approach) produced no text
 * in the PDF at all. Instead each recognized line is drawn as ordinary opaque
 * glyphs at its bounding box *first*, and the opaque page image is drawn on
 * top of it. The text-showing operators stay in the content stream (Skia does
 * no occlusion culling), so viewers can search/select the text, while the
 * image hides the glyphs visually. See DESIGN_SPEC.md §4.5.
 */
class PdfExportService {

    data class PageInput(
        val imagePath: String,
        val ocrLines: List<OcrLine> = emptyList(),
    )

    fun buildPdf(pages: List<PageInput>, outFile: File): File {
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, pageInput ->
                val bitmap = BitmapFactory.decodeFile(pageInput.imagePath)
                    ?: return@forEachIndexed
                val pageInfo = PdfDocument.PageInfo.Builder(
                    bitmap.width,
                    bitmap.height,
                    index + 1,
                ).create()
                val page = document.startPage(pageInfo)
                val canvas = page.canvas

                if (pageInput.ocrLines.isNotEmpty()) {
                    val textPaint = Paint().apply {
                        isAntiAlias = true
                        color = android.graphics.Color.BLACK // hidden under the page image
                        style = Paint.Style.FILL
                    }
                    for (line in pageInput.ocrLines) {
                        val box = RectF(
                            line.left * bitmap.width,
                            line.top * bitmap.height,
                            line.right * bitmap.width,
                            line.bottom * bitmap.height,
                        )
                        val lineHeightPx = (box.bottom - box.top).coerceAtLeast(1f)
                        textPaint.textSize = lineHeightPx * 0.9f
                        // Shrink/expand horizontally so the glyph run roughly
                        // spans the original line width (keeps search hits'
                        // approximate position sane even though we're not
                        // doing true per-glyph layout).
                        val measured = textPaint.measureText(line.text)
                        val targetWidth = (box.right - box.left).coerceAtLeast(1f)
                        if (measured > 0f) {
                            textPaint.textScaleX = targetWidth / measured
                        }
                        canvas.drawText(line.text, box.left, box.bottom, textPaint)
                        textPaint.textScaleX = 1f
                    }
                }
                // Drawn after the text so the image covers it (see class doc).
                canvas.drawBitmap(bitmap, 0f, 0f, null)

                document.finishPage(page)
                bitmap.recycle()
            }

            FileOutputStream(outFile).use { out -> document.writeTo(out) }
        } finally {
            document.close()
        }
        return outFile
    }
}
