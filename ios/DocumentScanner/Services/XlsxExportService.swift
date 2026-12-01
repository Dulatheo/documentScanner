import Foundation

/// Exports a document's recognized text as an Excel (.xlsx) file — a
/// Premium format (DESIGN_SPEC §5/§9 "Office format export"). One
/// worksheet per page, laid out as a grid rebuilt from OCR geometry
/// (`XlsxGridLayout`): every recognized fragment lands in the row it sits
/// on and in the column whose left edge it starts at, so scanned tables
/// (including several tables side by side, like a transcript) come out as
/// real rows and columns, while ordinary full-width lines stay in
/// column A. Plain numbers are written as numeric cells.
enum XlsxExportService {
    static func makeXlsx(for document: DocumentModel) async -> URL {
        var zip = OOXMLZipWriter()
        let pages = document.orderedPages

        zip.add(path: "[Content_Types].xml", string: contentTypesXML(pageCount: pages.count))
        zip.add(path: "_rels/.rels", string: rootRelsXML)
        zip.add(path: "xl/workbook.xml", string: workbookXML(pageCount: pages.count))
        zip.add(path: "xl/_rels/workbook.xml.rels", string: workbookRelsXML(pageCount: pages.count))
        for (index, page) in pages.enumerated() {
            // Normal editing only runs OCR when the Text tool is opened — a
            // page nobody happened to visit it on would otherwise export as
            // a sheet with no rows at all.
            let lines = await OCRService.ensureLines(for: page)
            zip.add(path: "xl/worksheets/sheet\(index + 1).xml", string: sheetXML(for: lines))
        }

        let filename = PDFExportService.sanitizedFilename(document.name) + ".xlsx"
        return ImageStore.writeExportFile(data: zip.finalize(), filename: filename)
    }

    static func sheetXML(for lines: [OCRLine]) -> String {
        let grid = XlsxGridLayout.grid(from: lines)
        var rows = ""
        var widths: [Int: Int] = [:]
        for (rowIndex, cells) in grid.enumerated() {
            let sheetRow = rowIndex + 1
            rows += "<row r=\"\(sheetRow)\">"
            for (column, text) in cells.sorted(by: { $0.key < $1.key }) {
                rows += cellXML(column: column, row: sheetRow, text: text)
                widths[column] = max(widths[column] ?? 0, text.count)
            }
            rows += "</row>"
        }
        // Column widths sized to content (Excel's unit ≈ one character),
        // capped so one long title line in column A doesn't make it huge.
        var cols = ""
        if let lastColumn = widths.keys.max() {
            for column in 0...lastColumn {
                let width = min(max(Double(widths[column] ?? 0) * 1.1 + 1, 4), 45)
                cols += "<col min=\"\(column + 1)\" max=\"\(column + 1)\" width=\"\(String(format: "%.1f", width))\" customWidth=\"1\"/>"
            }
            cols = "<cols>\(cols)</cols>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">\(cols)<sheetData>\(rows)</sheetData></worksheet>
        """
    }

    private static func cellXML(column: Int, row: Int, text: String) -> String {
        let ref = columnLetter(column) + String(row)
        // "75", "3.67", "3,67" → a real number Excel can sum/sort.
        if text.range(of: #"^-?\d{1,9}([.,]\d{1,6})?$"#, options: .regularExpression) != nil,
           let value = Double(text.replacingOccurrences(of: ",", with: ".")) {
            return "<c r=\"\(ref)\"><v>\(value == value.rounded() && !text.contains(where: { $0 == "." || $0 == "," }) ? String(Int(value)) : String(value))</v></c>"
        }
        return "<c r=\"\(ref)\" t=\"inlineStr\"><is><t xml:space=\"preserve\">\(XMLEscape.text(text))</t></is></c>"
    }

    /// Spreadsheet column letter for a 0-based column index (0 -> "A",
    /// 25 -> "Z", 26 -> "AA", …) — the base-26 letter part of an OOXML cell
    /// reference like "B7".
    private static func columnLetter(_ index: Int) -> String {
        var n = index
        var letters: [Character] = []
        repeat {
            let scalarValue = Unicode.Scalar("A").value + UInt32(n % 26)
            letters.insert(Character(Unicode.Scalar(scalarValue)!), at: 0)
            n = n / 26 - 1
        } while n >= 0
        return String(letters)
    }

    private static func workbookXML(pageCount: Int) -> String {
        var sheets = ""
        for i in 1...max(pageCount, 1) {
            sheets += "<sheet name=\"Page \(i)\" sheetId=\"\(i)\" r:id=\"rId\(i)\"/>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>\(sheets)</sheets></workbook>
        """
    }

    private static func workbookRelsXML(pageCount: Int) -> String {
        var rels = ""
        for i in 1...max(pageCount, 1) {
            rels += "<Relationship Id=\"rId\(i)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet\(i).xml\"/>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\(rels)</Relationships>
        """
    }

    private static func contentTypesXML(pageCount: Int) -> String {
        var overrides = ""
        for i in 1...max(pageCount, 1) {
            overrides += "<Override PartName=\"/xl/worksheets/sheet\(i).xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>\(overrides)</Types>
        """
    }

    private static let rootRelsXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>
    """
}

/// Rebuilds a spreadsheet-like grid from one page's OCR lines.
///
/// 1. **Fragments**: each OCR line is split at unusually wide word gaps
///    (same idea as `DocxTableDetector`), since Vision sometimes keeps
///    neighboring table cells in one line.
/// 2. **Deskew**: a slightly rotated photo makes a row's right end sit
///    higher or lower than its left end — on a wide table that drift can
///    exceed a row's height. The page's slope is estimated from word
///    positions along long lines and removed before grouping rows.
/// 3. **Rows**: fragments whose (deskewed) vertical centers line up form
///    one row.
/// 4. **Columns**: fragments' left edges are clustered; each cluster
///    supported by at least two fragments becomes a column, and stray
///    fragments snap to the nearest column at or left of them. Two
///    fragments landing in the same cell are joined with a space.
enum XlsxGridLayout {
    /// Rows top to bottom; each row maps 0-based column → text.
    static func grid(from lines: [OCRLine]) -> [[Int: String]] {
        let slope = estimateSlope(lines)
        let fragments = splitFragments(lines).map { fragment -> Fragment in
            var f = fragment
            f.center -= slope * (f.minX - 0.5)
            return f
        }
        guard !fragments.isEmpty else { return [] }

        let heights = fragments.map(\.height).sorted()
        let medianHeight = heights[heights.count / 2]

        // Rows.
        var rows: [[Fragment]] = []
        var rowCenters: [Double] = []
        for fragment in fragments.sorted(by: { $0.center < $1.center }) {
            if let center = rowCenters.last, abs(fragment.center - center) < medianHeight * 0.5 {
                rows[rows.count - 1].append(fragment)
                let row = rows[rows.count - 1]
                rowCenters[rowCenters.count - 1] = row.map(\.center).reduce(0, +) / Double(row.count)
            } else {
                rows.append([fragment])
                rowCenters.append(fragment.center)
            }
        }

        // Columns.
        // Only rows with several fragments say anything about columns; a
        // lone title or paragraph line would just add noise anchors.
        let anchors = columnAnchors(rows.filter { $0.count >= 2 }.map { $0.map(\.minX) })
        func column(for x: Double) -> Int {
            var best = 0
            for (index, anchor) in anchors.enumerated() where anchor <= x + columnTolerance {
                best = index
            }
            return best
        }

        return rows.map { row in
            var cells: [Int: String] = [:]
            for fragment in row.sorted(by: { $0.minX < $1.minX }) {
                let col = column(for: fragment.minX)
                cells[col] = cells[col].map { $0 + " " + fragment.text } ?? fragment.text
            }
            return cells
        }
    }

    struct Fragment {
        var text: String
        var minX: Double
        var center: Double
        var height: Double
    }

    /// Left edges within this distance (normalized page width) share a column.
    private static let columnTolerance = 0.012
    /// A column must be used by at least this many rows.
    private static let minColumnRows = 3
    private static let gapFactor = 3.0
    private static let minGapWidth = 0.02

    private static func splitFragments(_ lines: [OCRLine]) -> [Fragment] {
        var gaps: [Double] = []
        for line in lines {
            let words = line.words.sorted { $0.normalizedBox.x < $1.normalizedBox.x }
            for i in words.indices.dropFirst() {
                let gap = words[i].normalizedBox.x - (words[i - 1].normalizedBox.x + words[i - 1].normalizedBox.width)
                if gap > 0 { gaps.append(gap) }
            }
        }
        let medianGap = gaps.isEmpty ? 0 : gaps.sorted()[gaps.count / 2]
        let threshold = max(medianGap * gapFactor, minGapWidth)

        func fragment(_ text: String, _ boxes: [CGRectCodable]) -> Fragment {
            let minX = boxes.map(\.x).min() ?? 0
            let low = boxes.map(\.y).min() ?? 0
            let high = boxes.map { $0.y + $0.height }.max() ?? 0
            return Fragment(text: text, minX: minX, center: 1 - (low + high) / 2, height: high - low)
        }

        var result: [Fragment] = []
        for line in lines {
            let text = line.text.trimmingCharacters(in: .whitespaces)
            guard !text.isEmpty else { continue }
            let words = line.words.sorted { $0.normalizedBox.x < $1.normalizedBox.x }
            guard words.count >= 2 else {
                result.append(fragment(text, [line.normalizedBox]))
                continue
            }
            var current = [words[0]]
            for word in words.dropFirst() {
                let last = current[current.count - 1].normalizedBox
                if word.normalizedBox.x - (last.x + last.width) > threshold {
                    result.append(fragment(current.map(\.text).joined(separator: " "), current.map(\.normalizedBox)))
                    current = [word]
                } else {
                    current.append(word)
                }
            }
            // Word slicing drops punctuation ("B-", "A-", "C+" lose their
            // sign), so an unsplit line keeps its original text.
            if current.count == words.count {
                result.append(fragment(text, [line.normalizedBox]))
            } else {
                result.append(fragment(current.map(\.text).joined(separator: " "), current.map(\.normalizedBox)))
            }
        }
        return result
    }

    /// Median top-down slope (Δy per unit x) of word centers along long
    /// lines; 0 when there isn't enough evidence.
    private static func estimateSlope(_ lines: [OCRLine]) -> Double {
        var slopes: [Double] = []
        for line in lines where line.words.count >= 3 && line.normalizedBox.width > 0.15 {
            let points = line.words.map { ($0.normalizedBox.x + $0.normalizedBox.width / 2,
                                           1 - ($0.normalizedBox.y + $0.normalizedBox.height / 2)) }
            let meanX = points.map(\.0).reduce(0, +) / Double(points.count)
            let meanY = points.map(\.1).reduce(0, +) / Double(points.count)
            let sxx = points.map { ($0.0 - meanX) * ($0.0 - meanX) }.reduce(0, +)
            guard sxx > 0 else { continue }
            let sxy = points.map { ($0.0 - meanX) * ($0.1 - meanY) }.reduce(0, +)
            slopes.append(sxy / sxx)
        }
        guard slopes.count >= 3 else { return 0 }
        let median = slopes.sorted()[slopes.count / 2]
        return min(max(median, -0.05), 0.05)
    }

    /// Clusters left edges (given per row); a cluster that recurs in at
    /// least `minColumnRows` different rows becomes a column anchor (its
    /// median x), sorted left to right; never empty.
    private static func columnAnchors(_ rows: [[Double]]) -> [Double] {
        let points = rows.enumerated().flatMap { row, xs in xs.map { (x: $0, row: row) } }
            .sorted { $0.x < $1.x }
        var clusters: [[(x: Double, row: Int)]] = []
        for point in points {
            if let last = clusters.last?.last, point.x - last.x <= columnTolerance {
                clusters[clusters.count - 1].append(point)
            } else {
                clusters.append([point])
            }
        }
        let anchors = clusters
            .filter { Set($0.map(\.row)).count >= minColumnRows }
            .map { cluster in cluster.map(\.x).sorted()[0] }
        // Anything left of the first anchor snaps to column 0 anyway.
        return anchors.isEmpty ? [0] : anchors
    }
}
