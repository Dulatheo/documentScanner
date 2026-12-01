package com.dulatheo.documentscanner.service

import android.content.Context
import android.graphics.Bitmap
import com.dulatheo.documentscanner.data.model.OcrLine
import com.dulatheo.documentscanner.data.model.Signature
import com.dulatheo.documentscanner.util.PageRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class ExportFormat { PDF, JPG, DOCX, XLSX, PPTX }

data class ExportPage(
    val imagePath: String,
    val ocrLines: List<OcrLine> = emptyList(),
    val signature: Signature? = null,
    /** Manual Brightness/Contrast (DESIGN_SPEC §4.3 "Adjust tool") — see
     * [com.dulatheo.documentscanner.data.model.PageEntity.brightness]. */
    val brightness: Float = 0f,
    val contrast: Float = 1f,
)

/**
 * Builds the export artifact (PDF or per-page JPGs) for a document and hands
 * it to the native share sheet (DESIGN_SPEC.md §4.5-4.6). Committed
 * highlights/signature are flattened onto the raster before export since
 * PDF/JPG output has to be flat pixels (see [PageRenderer]).
 */
class ExportManager(private val context: Context, private val imageStorage: ImageStorage) {

    private val pdfService = PdfExportService()

    suspend fun export(
        documentName: String,
        pages: List<ExportPage>,
        format: ExportFormat,
        password: String? = null,
    ): List<File> =
        withContext(Dispatchers.IO) {
            when (format) {
                ExportFormat.PDF -> {
                    val file = exportPdf(documentName, pages)
                    // A protected export was requested: protect() fails
                    // closed (deletes the plain file and throws) rather than
                    // ever returning an unencrypted PDF. Blank passwords are
                    // rejected by the prompt, and again by protect().
                    if (password != null) {
                        PdfPasswordProtector.protect(file, password)
                    }
                    listOf(file)
                }
                ExportFormat.JPG -> exportJpgs(documentName, pages)
                ExportFormat.DOCX -> listOf(DocxExportService.buildDocx(documentName, pages, imageStorage.newExportFile(documentName, "docx")))
                ExportFormat.XLSX -> listOf(XlsxExportService.buildXlsx(pages, imageStorage.newExportFile(documentName, "xlsx")))
                ExportFormat.PPTX -> listOf(PptxExportService.buildPptx(pages, imageStorage.newExportFile(documentName, "pptx")))
            }
        }

    fun shareAndFinish(files: List<File>, format: ExportFormat) {
        val mime = when (format) {
            ExportFormat.PDF -> "application/pdf"
            ExportFormat.JPG -> "image/jpeg"
            ExportFormat.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            ExportFormat.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            ExportFormat.PPTX -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        }
        ShareUtil.shareFiles(context, files, mime)
    }

    /** Flattened page rasters are only an intermediate for the PDF writer:
     * they go to a private cache dir (not `files/pages`, which is backed up
     * and only cleaned for pages the database references) and are deleted
     * as soon as the PDF is built, whether or not that succeeded. */
    private fun exportPdf(documentName: String, pages: List<ExportPage>): File {
        val tempDir = File(context.cacheDir, "pdf_export_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val flattenedInputs = pages.mapIndexed { index, page ->
                val flat = PageRenderer.flatten(page.imagePath, page.ocrLines, page.signature, page.brightness, page.contrast)
                val tempFile = File(tempDir, "page_$index.jpg")
                try {
                    FileOutputStream(tempFile).use { out ->
                        flat.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                } finally {
                    flat.recycle()
                }
                PdfExportService.PageInput(imagePath = tempFile.absolutePath, ocrLines = page.ocrLines)
            }
            val outFile = imageStorage.newExportFile(documentName, "pdf")
            return pdfService.buildPdf(flattenedInputs, outFile)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun exportJpgs(documentName: String, pages: List<ExportPage>): List<File> =
        pages.mapIndexed { index, page ->
            val flat = PageRenderer.flatten(page.imagePath, page.ocrLines, page.signature, page.brightness, page.contrast)
            val suffix = if (pages.size > 1) "_page${index + 1}" else ""
            val outFile = imageStorage.newExportFile("$documentName$suffix", "jpg")
            java.io.FileOutputStream(outFile).use { out ->
                flat.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
            }
            flat.recycle()
            outFile
        }
}
