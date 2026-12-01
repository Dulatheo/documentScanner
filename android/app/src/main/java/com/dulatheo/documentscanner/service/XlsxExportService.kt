package com.dulatheo.documentscanner.service

import java.io.File
import java.math.BigDecimal
import java.util.Locale
import java.io.FileOutputStream
import java.util.zip.ZipOutputStream

/**
 * Exports a document's recognized text as an Excel (.xlsx) file — a
 * Premium format (DESIGN_SPEC §5/§9 "Office format export"). One worksheet
 * per page, laid out as a grid rebuilt from OCR geometry ([XlsxGridLayout],
 * same algorithm as iOS): every recognized fragment lands in the row it
 * sits on and in the column whose left edge it starts at, so scanned tables
 * (including several tables side by side, like a transcript) come out as
 * real rows and columns, while ordinary full-width lines stay in column A.
 * Plain numbers are written as numeric cells.
 */
object XlsxExportService {
    suspend fun buildXlsx(pages: List<ExportPage>, outFile: File): File {
        val sheetCount = maxOf(pages.size, 1)
        val resolvedPages = pages.map { OoxmlUtil.ensureOcrLines(it) }
        ZipOutputStream(FileOutputStream(outFile)).use { zip ->
            zip.writeEntry("[Content_Types].xml", contentTypesXml(sheetCount))
            zip.writeEntry("_rels/.rels", ROOT_RELS)
            zip.writeEntry("xl/workbook.xml", workbookXml(sheetCount))
            zip.writeEntry("xl/_rels/workbook.xml.rels", workbookRelsXml(sheetCount))
            resolvedPages.forEachIndexed { index, page ->
                zip.writeEntry("xl/worksheets/sheet${index + 1}.xml", sheetXml(page))
            }
            if (resolvedPages.isEmpty()) {
                zip.writeEntry("xl/worksheets/sheet1.xml", sheetXml(ExportPage(imagePath = "")))
            }
        }
        return outFile
    }

    internal fun sheetXml(page: ExportPage): String {
        val grid = XlsxGridLayout.grid(page.ocrLines)
        val rows = StringBuilder()
        val widths = HashMap<Int, Int>()
        grid.forEachIndexed { rowIndex, cells ->
            val sheetRow = rowIndex + 1
            rows.append("<row r=\"$sheetRow\">")
            for ((column, text) in cells.toSortedMap()) {
                rows.append(cellXml(column, sheetRow, text))
                widths[column] = maxOf(widths[column] ?: 0, text.codePointCount(0, text.length))
            }
            rows.append("</row>")
        }
        // Column widths sized to content (Excel's unit ≈ one character),
        // capped so one long title line in column A doesn't make it huge.
        val cols = StringBuilder()
        widths.keys.maxOrNull()?.let { lastColumn ->
            cols.append("<cols>")
            for (column in 0..lastColumn) {
                val width = ((widths[column] ?: 0) * 1.1 + 1).coerceIn(4.0, 45.0)
                cols.append("<col min=\"${column + 1}\" max=\"${column + 1}\" width=\"${String.format(Locale.US, "%.1f", width)}\" customWidth=\"1\"/>")
            }
            cols.append("</cols>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">$cols<sheetData>$rows</sheetData></worksheet>"
    }

    /** "75", "3.67", "3,67" → a real number Excel can sum/sort. */
    private val NUMBER = Regex("^-?\\d{1,9}([.,]\\d{1,6})?$")

    private fun cellXml(column: Int, row: Int, text: String): String {
        val ref = OoxmlUtil.columnLetter(column) + row
        if (NUMBER.matches(text)) {
            val value = BigDecimal(text.replace(',', '.')).toPlainString()
            return "<c r=\"$ref\"><v>$value</v></c>"
        }
        return "<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${OoxmlUtil.xmlEscape(text)}</t></is></c>"
    }

    private fun workbookXml(sheetCount: Int): String {
        val sheets = StringBuilder()
        for (i in 1..sheetCount) {
            sheets.append("<sheet name=\"Page $i\" sheetId=\"$i\" r:id=\"rId$i\"/>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheets>$sheets</sheets></workbook>"
    }

    private fun workbookRelsXml(sheetCount: Int): String {
        val rels = StringBuilder()
        for (i in 1..sheetCount) {
            rels.append("<Relationship Id=\"rId$i\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$i.xml\"/>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$rels</Relationships>"
    }

    private fun contentTypesXml(sheetCount: Int): String {
        val overrides = StringBuilder()
        for (i in 1..sheetCount) {
            overrides.append("<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>$overrides</Types>"
    }

    private const val ROOT_RELS =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"
}
